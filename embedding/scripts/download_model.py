#!/usr/bin/env python3
"""
下载 bge-small-zh-v1.5 的 ONNX 模型文件到 embedding/models/bge-small-zh-v1.5/。

为什么不用官方仓库 BAAI/bge-small-zh-v1.5：
    官方仓库只提供 safetensors / pytorch 权重，没有 ONNX 文件。
    这里下载的是社区转换版 Xenova/bge-small-zh-v1.5 的 onnx/model.onnx
    （同一套官方权重导出的 ONNX，tokenizer.json 与官方文件一致）。
    这样运行时只需 onnxruntime，不用装 torch（约 800MB+）。

体积：model.onnx 约 95MB（fp32），tokenizer.json 约 0.44MB。
      --quantized 则下 int8 量化版，约 24MB，精度略有损失，内存更省。

国内直连 HuggingFace 不通时用镜像：
    python3 scripts/download_model.py --mirror
    或 HF_ENDPOINT=https://hf-mirror.com python3 scripts/download_model.py

只用标准库，无需先装任何依赖。
"""

import argparse
import hashlib
import os
import sys
import urllib.request
from pathlib import Path

REPO = "Xenova/bge-small-zh-v1.5"
# (仓库内路径, 本地文件名, 预期字节数)；字节数用于跳过已下载文件与完整性粗检
FILES_FP32 = [
    ("onnx/model.onnx", "model.onnx", 94_851_877),
    ("tokenizer.json", "tokenizer.json", 439_125),
    ("tokenizer_config.json", "tokenizer_config.json", 367),
    ("config.json", "config.json", 716),
]
FILES_QUANTIZED = [
    ("onnx/model_quantized.onnx", "model.onnx", 24_010_842),
    ("tokenizer.json", "tokenizer.json", 439_125),
    ("tokenizer_config.json", "tokenizer_config.json", 367),
    ("config.json", "config.json", 716),
]

TARGET_DIR = Path(__file__).resolve().parent.parent / "models" / "bge-small-zh-v1.5"


def sha256_of(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as fh:
        for block in iter(lambda: fh.read(1 << 20), b""):
            digest.update(block)
    return digest.hexdigest()


def download(url: str, dest: Path, retries: int = 3) -> None:
    """下载并校验字节数；连接中途断开时自动重试，避免拿到截断的模型文件。"""
    tmp = dest.with_suffix(dest.suffix + ".part")
    print(f"下载 {url}\n  -> {dest}")
    last_error: Exception | None = None
    for attempt in range(1, retries + 1):
        try:
            req = urllib.request.Request(url, headers={"User-Agent": "knova-embedding/1.0"})
            downloaded = 0
            with urllib.request.urlopen(req, timeout=60) as resp, tmp.open("wb") as out:
                total = int(resp.headers.get("Content-Length") or 0)
                while True:
                    block = resp.read(1 << 20)
                    if not block:
                        break
                    out.write(block)
                    downloaded += len(block)
                    if total:
                        print(f"\r  {downloaded / 1e6:.1f}/{total / 1e6:.1f} MB",
                              end="", flush=True)
            print()
            if total and downloaded != total:
                raise IOError(f"下载不完整：收到 {downloaded} 字节，预期 {total} 字节")
            tmp.replace(dest)
            return
        except Exception as exc:  # noqa: BLE001
            last_error = exc
            print(f"\n  第 {attempt} 次尝试失败：{exc}", file=sys.stderr)
    raise IOError(f"重试 {retries} 次仍失败：{last_error}")


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--mirror", action="store_true",
                        help="使用 hf-mirror.com 镜像（国内直连不通时）")
    parser.add_argument("--quantized", action="store_true",
                        help="下载 int8 量化版（约 24MB）而非 fp32 版（约 95MB）")
    parser.add_argument("--force", action="store_true", help="即使文件已存在也重新下载")
    args = parser.parse_args()

    endpoint = os.environ.get("HF_ENDPOINT", "https://huggingface.co").rstrip("/")
    if args.mirror:
        endpoint = "https://hf-mirror.com"
    files = FILES_QUANTIZED if args.quantized else FILES_FP32

    TARGET_DIR.mkdir(parents=True, exist_ok=True)
    for remote_path, local_name, expected_size in files:
        dest = TARGET_DIR / local_name
        if dest.exists() and dest.stat().st_size == expected_size and not args.force:
            print(f"已存在，跳过：{dest}（{expected_size / 1e6:.2f} MB）")
            continue
        url = f"{endpoint}/{REPO}/resolve/main/{remote_path}"
        try:
            download(url, dest)
        except Exception as exc:  # noqa: BLE001
            print(f"\n下载失败：{exc}", file=sys.stderr)
            if endpoint == "https://huggingface.co":
                print("可改用镜像重试：python3 scripts/download_model.py --mirror",
                      file=sys.stderr)
            return 1
        actual = dest.stat().st_size
        if actual != expected_size:
            print(f"警告：{local_name} 大小 {actual} 与预期 {expected_size} 不一致，"
                  "上游文件可能已更新，请人工核对。", file=sys.stderr)

    print("\n完成。文件清单：")
    for _, local_name, _ in files:
        path = TARGET_DIR / local_name
        print(f"  {local_name}: {path.stat().st_size / 1e6:.2f} MB  sha256={sha256_of(path)}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
