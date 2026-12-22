# Knova 向量模型服务镜像
#
# 内存预期：进程常驻约 300MB（fp32 模型权重约 95MB + onnxruntime 运行时
# + Python/FastAPI）。4GB 服务器与 Java 后端、MySQL、Redis 同机时，
# 建议给本容器设 --memory=512m 上限，workers 必须为 1
# （每个 worker 都会各加载一份模型，多开直接翻倍吃内存）。
#
# 模型获取方式二选一：
#   A. 构建时下载（默认，见下方 RUN download_model.py）：
#      镜像自带模型，部署简单；构建机需要能访问 HuggingFace，
#      国内构建可加 --build-arg HF_ENDPOINT=https://hf-mirror.com。
#   B. 卷挂载：删掉构建时下载那行，运行时把宿主机模型目录挂进来：
#      docker run -v /data/models:/app/models ...
#      好处是换模型不用重建镜像。
FROM python:3.12-slim

ARG HF_ENDPOINT=https://huggingface.co
ENV HF_ENDPOINT=${HF_ENDPOINT} \
    PYTHONUNBUFFERED=1 \
    PIP_NO_CACHE_DIR=1

WORKDIR /app

COPY requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt

COPY app.py .
COPY scripts/ scripts/

# 构建时下载模型（约 95MB）；改用卷挂载时注释掉这一行
RUN python3 scripts/download_model.py

RUN useradd --create-home appuser && chown -R appuser /app
USER appuser

EXPOSE 8001

HEALTHCHECK --interval=30s --timeout=5s --start-period=20s \
    CMD python3 -c "import urllib.request,sys; sys.exit(0 if b'\"loaded\": true' in urllib.request.urlopen('http://127.0.0.1:8001/health', timeout=3).read() else 1)"

CMD ["uvicorn", "app:app", "--host", "0.0.0.0", "--port", "8001", "--workers", "1"]
