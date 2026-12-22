# Knova 向量模型服务（embedding）

平台提供的本地向量化服务，客户无需配置。把文本变成 512 维向量，供知识库
入库（文档分片向量化）和提问时检索（问题向量化）使用。

- 模型：**bge-small-zh-v1.5**（BAAI 开源，免费商用），512 维，中文效果好
- 运行时：Python + FastAPI + **onnxruntime** + tokenizers，端口 **8001**
- 接口：OpenAI Embeddings 兼容，后端按 `http://localhost:8001/v1` 调用

## 为什么用 ONNX，而不是 sentence-transformers / torch

| 方案 | 依赖体积 | 常驻内存 | 说明 |
|---|---|---|---|
| sentence-transformers + torch | 约 800MB+ | 500MB+ | 功能全，但为一个小模型装整个深度学习框架太重 |
| **onnxruntime 直跑 ONNX（本方案）** | venv 约 256MB | **实测约 230MB** | 只做推理，不训练；4GB 服务器与 Java/MySQL/Redis 同机无压力 |

推理流程很直白：`tokenizers` 分词 → onnxruntime 跑 BERT 前向 →
取 **[CLS] 向量**（bge 官方用法是 CLS pooling，不是 mean pooling，
见官方仓库 `1_Pooling/config.json`）→ L2 归一化。归一化后余弦相似度
就等于向量点积，检索侧可以直接用内积排序。

### 模型文件来源（重要）

官方仓库 `BAAI/bge-small-zh-v1.5` **不提供 ONNX 文件**，只有
safetensors / pytorch 权重。本服务下载的是社区转换版
`Xenova/bge-small-zh-v1.5` 的 `onnx/model.onnx`（同一套官方权重导出）；
其 `tokenizer.json` 与官方文件 sha256 完全一致，已实测核对。
模型文件约 95MB，不进代码仓库（`.gitignore` 已排除 `models/`），
用下载脚本获取。

## 本地启动

```bash
cd embedding

# 1. 建虚拟环境装依赖（约 256MB）
python3 -m venv .venv
.venv/bin/pip install -r requirements.txt

# 2. 下载模型（约 95MB，只用标准库；已下载会自动跳过）
python3 scripts/download_model.py
# 国内直连 HuggingFace 不通时改用镜像：
# python3 scripts/download_model.py --mirror
# 内存更紧张时可用 int8 量化版（约 24MB，精度略降）：
# python3 scripts/download_model.py --quantized

# 3. 启动（workers 必须为 1，每个 worker 都会各加载一份模型）
.venv/bin/uvicorn app:app --host 0.0.0.0 --port 8001 --workers 1
```

Docker 方式：`docker build -t knova-embedding . && docker run -p 8001:8001 --memory=512m knova-embedding`
（构建时自动下载模型；也支持卷挂载模型目录，见 Dockerfile 注释。）

可选环境变量：`MODEL_DIR`（模型目录）、`MODEL_NAME`（对外模型名，默认
`bge-small-zh`）、`ORT_THREADS`（推理线程数，默认由 onnxruntime 决定）。

## 接口

### 健康检查

```bash
curl http://localhost:8001/health
# {"status":"ok","model":"bge-small-zh","dimension":512,"loaded":true}
```

模型文件缺失时服务仍能启动，`loaded` 为 `false` 且 `status` 为
`degraded`，`/v1/embeddings` 返回 503 并说明原因——先查这里。

### 向量化（OpenAI 兼容）

```bash
curl -X POST http://localhost:8001/v1/embeddings \
  -H 'Content-Type: application/json' \
  -d '{"model":"bge-small-zh","input":["如何申请退款？","退款流程是什么样的？"]}'
```

```json
{
  "object": "list",
  "data": [
    {"object": "embedding", "embedding": [0.038842, 0.052116, "...共512个float"], "index": 0},
    {"object": "embedding", "embedding": ["..."], "index": 1}
  ],
  "model": "bge-small-zh",
  "usage": {"prompt_tokens": 20, "total_tokens": 20}
}
```

约定：

- `input` 支持单条字符串或字符串数组，单次最多 256 条（内部按 32 条
  分批推理，控制内存峰值）；空文本、空列表返回 400。
- 单条文本最长 512 token，超长自动截断（所以后端分片不要超过约
  400 字，否则尾部内容不会进入向量）。
- 返回向量已 L2 归一化（范数为 1）。
- 只支持 `encoding_format=float`，不支持 `dimensions` 改维度（固定 512）。

### 给后端的一个提醒：查询指令前缀

bge 系列官方建议：**检索时给问题加指令前缀**、文档分片不加，效果更好：

```
为这个句子生成表示以用于检索相关文章：如何申请退款？
```

本服务按传入文本原样向量化、不偷偷加前缀，是否加由后端决定
（入库分片不加、用户提问时加）。

## 实测数据（本地，4 核）

- 单条请求约 0.13s（首请求含预热），3 条批量约 0.02s
- 32 条知识库片段批量约 0.47s（约 68 条/秒）
- 语义验证：余弦（"如何申请退款？" vs "退款流程是什么样的？"）= **0.805**，
  余弦（"如何申请退款？" vs "今天北京的天气怎么样？"）= **0.231**，
  相近文本显著高于不相关文本，模型工作正常
- 进程常驻内存 RSS 约 **230MB**（预算按 300MB、容器上限设 512MB 即可）

## 升级路径：换 BGE-M3

BGE-M3 效果更强（多语言、长文本、1024 维），但参数量约 5.7 亿，
fp32 权重约 2.3GB，4GB 服务器与后端同机跑不动，所以现在不用。
将来服务器扩容后升级只需：

1. 下载 BGE-M3 的 ONNX 模型，替换 `models/` 下的模型目录；
2. 改 `MODEL_NAME`，并把代码里 `DIMENSION` 改为 1024；
3. **全量重新向量化**已有知识库（新旧向量不在同一空间，不能混用），
   向量存储的维度也要同步改；
4. 接口协议不变，后端调用代码不用动。
