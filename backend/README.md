# Knova 后端

AI 知识库智能客服后端：Java 17 + Spring Boot 3.3 + Spring Security + JWT + MyBatis-Plus
+ Spring AI（占位）+ PostgreSQL/pgvector + Flyway + Redis。
前后端分离，本项目只提供 REST + SSE；前端在 `../frontend/`。

## 结构（模块化单体，按包分）

```
src/main/java/com/knova/
  KnovaApplication.java      入口（@EnableAsync 供文档流水线）
  common/                    ApiResponse 统一响应 / BizException / 全局异常处理
  auth/                      注册登录（BCrypt）、JWT 签发与过滤器、Security 配置
  knowledge/                 知识库 CRUD（新建/删除仅管理员）
  document/                  上传、FileStorage、Tika 解析、TextChunker 分片、
                             EmbeddingClient、异步流水线 DocumentProcessor
  model/                     模型配置 GET/PUT（Key 只存服务端，响应不回显）
  chat/                      TODO 阶段3：SSE 问答（骨架注释含阶段事件设计）
  agent/                     TODO 阶段4：工具调用（查订单/转人工/联网搜索）
  statistics/                TODO 阶段4：统计与未解决问题
src/main/resources/
  application.yml            全部配置可环境变量覆盖，默认指向本地 docker-compose
  db/migration/V1__init.sql  Flyway 建表（13 张表 + pgvector + HNSW 向量索引）
```

## 本地启动

前置：JDK 17、Maven 3.9+、Docker（或自备 PostgreSQL 16 + pgvector + Redis + embedding 服务）。

```bash
# 1. 起依赖（项目根目录）
cd ..
docker compose up -d postgres redis embedding

# 2. 起后端（Flyway 会自动建表）
cd backend
mvn spring-boot:run
# 健康检查：curl http://localhost:8080/actuator/health
```

或整套容器：`docker compose up -d`（backend 用本目录 Dockerfile 构建）。

## 首个管理员

注册默认是普通用户（USER）。把自己提升为管理员（上传/删库/模型配置需要）：

```sql
UPDATE users SET role = 'ADMIN' WHERE username = '你的用户名';
```

之后重新登录拿新 JWT（角色在 Token 里）。

## 缺 API Key 的标注（重要）

- **对话模型未接通**：`OPENAI_API_KEY` 默认为 `placeholder-not-configured`，
  Spring AI 依赖与配置已就位，但今晚不真调对话模型。接通时设环境变量：
  `OPENAI_API_KEY` / `OPENAI_BASE_URL`（DeepSeek/通义/中转站）/ `CHAT_MODEL`。
- **向量模型平台提供**：`knova.embedding.base-url` 默认 `http://localhost:8001/v1`，
  模型 `bge-small-zh`（512 维），由项目根 `embedding/` 服务提供，客户无需配置。
  该服务没起时，文档处理会走到 EMBEDDING 阶段失败并置 FAILED（状态可见，可重传）。

## 测试

```bash
mvn test   # 纯逻辑单测（TextChunker、JwtUtil），不需要 PostgreSQL
```

## 下一步（对齐方案分阶段）

1. 模型配置连接测试接口 + 前端真登录联调
2. 文档流水线联调（embedding 服务就绪后验 DONE 与分片入库）、检索测试接口
3. 问答 SSE + 混合检索/重排/引用 + 流程面板真实事件
4. Agent 工具 + 统计 + Docker Compose 部署
