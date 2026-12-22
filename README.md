# Knova — AI 知识库智能客服

把企业散落的文档变成能自己回答客户的知识库：上传文档 → 自动解析分片 → 向量化入库 → 混合检索 + 重排 → 大模型带引用出处流式回答，并可接入飞书 / 钉钉 / 企业微信 / 官网等渠道，以及外部 MCP 工具。

> 前后端分离的完整项目：前端 Vue 3，后端 Spring Boot，中间只走 REST + SSE。

<!-- 截图位置：产品对话页 / 知识库文档页 / 检索流程面板，后续补充 -->
<!-- ![对话页](docs/screenshot-chat.png) -->

## 功能

- **知识库管理**：新建/删除知识库，上传 PDF / Word / Excel / TXT / Markdown 等文档，查看处理状态、字符数、分段数，可预览每个分片的原文。
- **文档流水线**：Apache Tika 解析 → 按标题/段落分片（约 500–800 字，带重叠与来源元数据）→ bge-small-zh 本地向量化 → PostgreSQL + pgvector 存储。
- **智能问答（RAG）**：FAQ 精确命中优先 → 向量检索 + 全文检索混合召回 → RRF 融合 → 重排 → 组装提示词 → 对话模型流式生成，回答附引用出处；知识库没有的内容会明确说明，不编造。
- **检索流程可视化**：右侧面板实时显示每一步（FAQ / 向量 / 全文 / 融合 / 重排 / 生成 / 联网 / 工具调用）与命中分数、实际使用的模型名，事件由后端 SSE 实时推送。
- **对话模型自配**：设置页填 OpenAI 兼容接口（Base URL + API Key + 模型名），官方 API、中转站、Ollama / LM Studio / vLLM 等本地模型都能接，带测试连接。
- **联网搜索**：知识库答不上时自动联网补充，默认自托管 SearXNG（免费、无需 Key），也可改填 Tavily 等搜索服务。
- **外部 MCP 工具**：添加外部 MCP Server 后自动发现工具，聊天时模型通过 function calling 选用并调用，结果回喂生成回答。
- **多渠道接入**：飞书、钉钉、企业微信、微信公众号客服、官网页面链接/iframe 嵌入，消息进来走同一套知识库问答后回复。
- **会话管理**：历史会话、标题搜索、时间标签、继续旧会话。
- **官网与桌面壳**：`site/` 是产品官网单页；`desktop/` 是 Go + WebView2 的 Windows 桌面壳源码。

## 架构

```
浏览器 / 飞书 / 钉钉 / 企业微信 / 官网
                │
             Nginx（静态前端 + API 反代）
                │
   ┌────────────┼─────────────────────────┐
   │  前端 Vue 3（frontend/）              │
   │  后端 Spring Boot（backend/）         │
   │   ├─ 文档解析/分片/入库               │
   │   ├─ 混合检索 + RRF + 重排            │
   │   ├─ SSE 流式问答 + 检索阶段事件      │
   │   ├─ 外部 MCP 客户端（JSON-RPC）      │
   │   └─ 渠道回调（飞书/钉钉/企微/微信）  │
   ├─ 向量服务 FastAPI（embedding/，bge-small-zh ONNX，512 维）
   ├─ PostgreSQL + pgvector（业务数据 + 向量）
   ├─ Redis（缓存）
   └─ SearXNG（自托管联网搜索）
```

问答链路：提问 → FAQ 匹配 → 问题向量化 → 向量/全文混合检索 → RRF 融合 → 重排 → 提示词组装（附引用）→ 对话模型 SSE 流式输出 → 落库。

## 技术栈

| 层 | 技术 |
|---|---|
| 前端 | Vue 3 + TypeScript + Vite + Pinia + Element Plus |
| 后端 | Java 17 + Spring Boot 3 + Spring Security/JWT + MyBatis-Plus + Flyway |
| AI | Spring AI、OpenAI 兼容对话模型、bge-small-zh（本地 ONNX 推理）、外部 MCP（Streamable HTTP / JSON-RPC） |
| 数据 | PostgreSQL 16 + pgvector、Redis 7 |
| 文档 | Apache Tika |
| 搜索 | SearXNG（自托管，可选 Tavily） |
| 部署 | Docker Compose + Nginx；桌面壳 Go + WebView2 |

设计取舍：模块化单体而不是微服务，向量模型用轻量本地模型而不是云端 API——目标是小服务器（2 核 4G）能整套跑起来、成本可控、每一层都讲得清为什么这么选。

## 目录

```
frontend/     前端（Vue 3）
backend/      后端（Spring Boot）
embedding/    向量服务（Python FastAPI + ONNX，模型文件不进仓库，脚本下载）
site/         官网单页
desktop/      Windows 桌面壳源码（Go + WebView2）
deploy/       Nginx 配置与部署脚本
searxng/      SearXNG 配置
docker-compose.yml
外部接入说明.md
```

## 本地运行

前置：Docker + Docker Compose（或分别装 JDK 17、Node 18+、Python 3.11+、PostgreSQL、Redis）。

```bash
# 1. 准备环境变量
cp .env.example .env   # 改掉里面的口令占位符

# 2. 下载向量模型（约 100MB，不进仓库）
python embedding/scripts/download_model.py

# 3. 构建前端
cd frontend && npm install && npm run build && cd ..

# 4. 一键启动整套（Postgres / Redis / 向量服务 / 后端 / SearXNG / Nginx）
docker compose up -d --build
```

打开 http://localhost/ 即可。首次使用在「设置 → 对话模型」填一个 OpenAI 兼容接口的地址、Key 和模型名（Key 只存服务端），再到「知识库」上传文档就能问答。

只跑前后端开发模式：

```bash
cd backend && mvn spring-boot:run，端口 8080
cd frontend && npm run dev             # Vite 开发服务器，代理 /api 到后端
cd embedding && pip install -r requirements.txt && uvicorn app:app --port 8001
```

## 说明

- 当前为单用户演示模式（无登录），正式对外使用前请加访问控制（反代 Basic Auth / IP 白名单）并配域名 + HTTPS，渠道回调（飞书/钉钉/企业微信）也需要公网 HTTPS 地址。
- 个人微信没有官方接口，不支持接入；微信侧走公众号/小程序客服。
- 所有密钥走环境变量或服务端配置，不进仓库；`.env.example` 只有占位符。


## 在线体验与空间隔离

- 官网：https://knova.chengjiehuang666.workers.dev/
- 下载中心：https://knova.chengjiehuang666.workers.dev/site/download.html
- 无登录空间隔离：首次打开生成 workspace token 存 localStorage，历史/知识库/文档/配置按空间隔离，下载用户是空白空间，需填自己的模型 Key。
