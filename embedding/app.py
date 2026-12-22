"""
Knova 向量模型服务（embedding service）

平台提供的本地向量化服务：bge-small-zh-v1.5（512 维）以 ONNX 形式
由 onnxruntime 直接推理，不依赖 torch / sentence-transformers。

对外接口与 OpenAI Embeddings 兼容，后端（Java）只需按 OpenAI 协议调用：
    POST /v1/embeddings
    {"model": "bge-small-zh", "input": ["文本1", "文本2"]}
  ->
    {"object": "list",
     "data": [{"object": "embedding", "embedding": [...512 个 float...], "index": 0}],
     "model": "bge-small-zh",
     "usage": {"prompt_tokens": N, "total_tokens": N}}

模型文件不在代码仓库里，先运行 scripts/download_model.py 下载到 models/。
"""

import os
import threading
from contextlib import asynccontextmanager
from pathlib import Path

import numpy as np
import onnxruntime as ort
from fastapi import FastAPI, HTTPException
from pydantic import BaseModel, Field
from tokenizers import Tokenizer

# ---------------------------------------------------------------- 配置
BASE_DIR = Path(__file__).resolve().parent
MODEL_DIR = Path(os.environ.get("MODEL_DIR", BASE_DIR / "models" / "bge-small-zh-v1.5"))
MODEL_NAME = os.environ.get("MODEL_NAME", "bge-small-zh")  # 对外暴露的模型名
DIMENSION = 512          # bge-small-zh-v1.5 的 hidden_size
MAX_LENGTH = 512         # 模型最大位置长度（max_position_embeddings），超长截断
MAX_BATCH = 256          # 单次请求最多条数
INFER_BATCH = 32         # 内部推理子批大小，控制内存峰值


# ---------------------------------------------------------------- 模型加载
class Embedder:
    """封装 tokenizer + ONNX 会话。加载失败时服务仍可启动，/health 会如实报告。"""

    def __init__(self, model_dir: Path):
        self.loaded = False
        self.error: str | None = None
        self._lock = threading.Lock()  # 串行推理，限制 4GB 服务器上的内存峰值
        try:
            model_path = model_dir / "model.onnx"
            tokenizer_path = model_dir / "tokenizer.json"
            if not model_path.exists() or not tokenizer_path.exists():
                raise FileNotFoundError(
                    f"模型文件缺失（{model_dir}），请先运行 scripts/download_model.py"
                )
            self.tokenizer = Tokenizer.from_file(str(tokenizer_path))
            self.tokenizer.enable_truncation(max_length=MAX_LENGTH)
            # BERT 的 pad token id 为 0（见官方 config.json 的 pad_token_id）
            self.tokenizer.enable_padding(pad_id=0, pad_token="[PAD]")

            options = ort.SessionOptions()
            # 线程数可调：小服务器上留 CPU 给 Java 后端，默认交给 ORT 决定
            threads = int(os.environ.get("ORT_THREADS", "0"))
            if threads > 0:
                options.intra_op_num_threads = threads
            self.session = ort.InferenceSession(
                str(model_path), options, providers=["CPUExecutionProvider"]
            )
            self.input_names = {i.name for i in self.session.get_inputs()}
            self.loaded = True
        except Exception as exc:  # noqa: BLE001 - 启动期错误要暴露给 /health
            self.error = f"{type(exc).__name__}: {exc}"

    def encode(self, texts: list[str]) -> tuple[np.ndarray, int]:
        """文本 -> L2 归一化向量矩阵 (n, 512)，同时返回 token 总数。"""
        vectors: list[np.ndarray] = []
        total_tokens = 0
        with self._lock:
            for start in range(0, len(texts), INFER_BATCH):
                chunk = texts[start : start + INFER_BATCH]
                encodings = self.tokenizer.encode_batch(chunk)
                input_ids = np.array([e.ids for e in encodings], dtype=np.int64)
                attention_mask = np.array(
                    [e.attention_mask for e in encodings], dtype=np.int64
                )
                total_tokens += int(attention_mask.sum())

                feeds = {"input_ids": input_ids, "attention_mask": attention_mask}
                if "token_type_ids" in self.input_names:
                    feeds["token_type_ids"] = np.zeros_like(input_ids)
                feeds = {k: v for k, v in feeds.items() if k in self.input_names}

                output = self.session.run(None, feeds)[0]
                # bge 官方用法是 CLS pooling（1_Pooling/config.json 中
                # pooling_mode_cls_token=true），不是 mean pooling：
                # 取每个序列第一个 token（[CLS]）的向量。
                # 若导出模型已直接输出二维 pooled 结果，则原样使用。
                cls = output[:, 0, :] if output.ndim == 3 else output
                vectors.append(cls.astype(np.float64))

        matrix = np.vstack(vectors)
        # L2 归一化：归一化后余弦相似度 = 向量点积，检索侧可直接用内积
        norms = np.linalg.norm(matrix, axis=1, keepdims=True)
        norms[norms == 0] = 1.0
        return (matrix / norms).astype(np.float32), total_tokens


embedder: Embedder | None = None


@asynccontextmanager
async def lifespan(_app: FastAPI):
    global embedder
    embedder = Embedder(MODEL_DIR)
    yield


app = FastAPI(title="Knova Embedding Service", lifespan=lifespan)


# ---------------------------------------------------------------- 接口
class EmbeddingRequest(BaseModel):
    model: str = MODEL_NAME
    input: str | list[str]
    encoding_format: str = "float"
    dimensions: int | None = Field(default=None)


@app.get("/health")
def health():
    loaded = bool(embedder and embedder.loaded)
    body = {
        "status": "ok" if loaded else "degraded",
        "model": MODEL_NAME,
        "dimension": DIMENSION,
        "loaded": loaded,
    }
    if embedder and embedder.error:
        body["error"] = embedder.error
    return body


@app.post("/v1/embeddings")
def create_embeddings(req: EmbeddingRequest):
    if not embedder or not embedder.loaded:
        raise HTTPException(
            status_code=503,
            detail=f"模型未加载：{embedder.error if embedder else '服务未初始化'}",
        )
    if req.encoding_format != "float":
        raise HTTPException(status_code=400, detail="仅支持 encoding_format=float")
    if req.dimensions is not None and req.dimensions != DIMENSION:
        raise HTTPException(
            status_code=400, detail=f"本模型固定 {DIMENSION} 维，不支持 dimensions={req.dimensions}"
        )

    texts = [req.input] if isinstance(req.input, str) else req.input
    if not texts:
        raise HTTPException(status_code=400, detail="input 不能为空")
    if len(texts) > MAX_BATCH:
        raise HTTPException(status_code=400, detail=f"单次最多 {MAX_BATCH} 条，请分批调用")
    if any(not isinstance(t, str) or not t.strip() for t in texts):
        raise HTTPException(status_code=400, detail="input 中不能有空文本")

    vectors, total_tokens = embedder.encode(texts)
    return {
        "object": "list",
        "data": [
            {"object": "embedding", "embedding": vec.tolist(), "index": i}
            for i, vec in enumerate(vectors)
        ],
        "model": MODEL_NAME,
        "usage": {"prompt_tokens": total_tokens, "total_tokens": total_tokens},
    }
