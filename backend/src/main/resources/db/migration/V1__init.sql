-- Knova V1 初始化：业务数据 + 向量同存 PostgreSQL（pgvector）
-- bge-small-zh 输出 512 维，故 document_chunks.embedding 为 vector(512)

CREATE EXTENSION IF NOT EXISTS vector;

-- 用户（管理员并入 users，用 role 区分：ADMIN / USER）
CREATE TABLE users (
    id            BIGSERIAL PRIMARY KEY,
    username      VARCHAR(64)  NOT NULL UNIQUE,
    password_hash VARCHAR(128) NOT NULL,
    role          VARCHAR(16)  NOT NULL DEFAULT 'USER',
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at    TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE TABLE knowledge_bases (
    id          BIGSERIAL PRIMARY KEY,
    name        VARCHAR(128) NOT NULL,
    description VARCHAR(512),
    created_by  BIGINT REFERENCES users(id),
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- 文档（含解析状态：PENDING/PARSING/EMBEDDING/DONE/FAILED）
CREATE TABLE documents (
    id               BIGSERIAL PRIMARY KEY,
    knowledge_base_id BIGINT NOT NULL REFERENCES knowledge_bases(id),
    file_name        VARCHAR(255) NOT NULL,
    file_path        VARCHAR(512) NOT NULL,
    file_size        BIGINT,
    content_type     VARCHAR(128),
    status           VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    error_message    TEXT,
    chunk_count      INT NOT NULL DEFAULT 0,
    version          INT NOT NULL DEFAULT 1,
    created_by       BIGINT REFERENCES users(id),
    created_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at       TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_documents_kb ON documents(knowledge_base_id);

-- 分片 + 向量 + 来源元数据（文件名/章节页码/片序号）
CREATE TABLE document_chunks (
    id               BIGSERIAL PRIMARY KEY,
    document_id      BIGINT NOT NULL REFERENCES documents(id),
    knowledge_base_id BIGINT NOT NULL REFERENCES knowledge_bases(id),
    chunk_index      INT NOT NULL,
    content          TEXT NOT NULL,
    source           VARCHAR(512),
    embedding        vector(512),
    created_at       TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_chunks_document ON document_chunks(document_id);
CREATE INDEX idx_chunks_kb ON document_chunks(knowledge_base_id);
-- 向量索引选 HNSW（召回/速度好，建索引慢一点、占内存多一点；数据量大可换 ivfflat）
-- 余弦距离与 bge 归一化向量匹配，检索用 embedding <=> ?::vector
CREATE INDEX idx_chunks_embedding ON document_chunks USING hnsw (embedding vector_cosine_ops);

-- FAQ：不走分片，提问先匹配 FAQ
CREATE TABLE faqs (
    id               BIGSERIAL PRIMARY KEY,
    knowledge_base_id BIGINT REFERENCES knowledge_bases(id),
    question         VARCHAR(512) NOT NULL,
    answer           TEXT NOT NULL,
    enabled          BOOLEAN NOT NULL DEFAULT TRUE,
    created_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at       TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE conversations (
    id         BIGSERIAL PRIMARY KEY,
    user_id    BIGINT NOT NULL REFERENCES users(id),
    title      VARCHAR(255),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_conversations_user ON conversations(user_id);

-- 消息（含引用依据 JSON：文档名+章节/页码，区分知识库/网页/FAQ）
CREATE TABLE messages (
    id              BIGSERIAL PRIMARY KEY,
    conversation_id BIGINT NOT NULL REFERENCES conversations(id),
    role            VARCHAR(16) NOT NULL, -- user / assistant
    content         TEXT NOT NULL,
    citations       JSONB,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_messages_conversation ON messages(conversation_id);

-- 模型配置（对话/向量；base_url 支持中转站；api_key 只存服务端，永不下发前端）
CREATE TABLE model_configs (
    id         BIGSERIAL PRIMARY KEY,
    type       VARCHAR(16) NOT NULL, -- CHAT / EMBEDDING
    provider   VARCHAR(64),
    model_name VARCHAR(128) NOT NULL,
    base_url   VARCHAR(512),
    api_key    VARCHAR(512),
    temperature DOUBLE PRECISION,
    enabled    BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- AI 客服配置（角色/提示词/欢迎语/回答规则）
CREATE TABLE bot_configs (
    id            BIGSERIAL PRIMARY KEY,
    name          VARCHAR(128) NOT NULL DEFAULT 'Knova 客服',
    system_prompt TEXT,
    welcome_message VARCHAR(512),
    answer_rules  TEXT,
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at    TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- 未解决问题（答不上来自动收集，补充知识后关闭）
CREATE TABLE unanswered_questions (
    id              BIGSERIAL PRIMARY KEY,
    conversation_id BIGINT REFERENCES conversations(id),
    question        TEXT NOT NULL,
    status          VARCHAR(16) NOT NULL DEFAULT 'OPEN', -- OPEN / RESOLVED
    resolution      TEXT,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    resolved_at     TIMESTAMPTZ
);

-- 用量日志（问答量/命中/转人工/Token，供统计）
CREATE TABLE usage_logs (
    id              BIGSERIAL PRIMARY KEY,
    user_id         BIGINT REFERENCES users(id),
    conversation_id BIGINT REFERENCES conversations(id),
    model_name      VARCHAR(128),
    prompt_tokens   INT,
    completion_tokens INT,
    hit             BOOLEAN,
    transferred     BOOLEAN NOT NULL DEFAULT FALSE,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- 转人工工单
CREATE TABLE tickets (
    id              BIGSERIAL PRIMARY KEY,
    conversation_id BIGINT REFERENCES conversations(id),
    user_id         BIGINT REFERENCES users(id),
    title           VARCHAR(255) NOT NULL,
    description     TEXT,
    status          VARCHAR(16) NOT NULL DEFAULT 'OPEN', -- OPEN / PROCESSING / CLOSED
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- Agent 工具调用记录（查订单/转人工/联网搜索，支撑流程面板回放）
CREATE TABLE tool_call_logs (
    id              BIGSERIAL PRIMARY KEY,
    conversation_id BIGINT REFERENCES conversations(id),
    tool_name       VARCHAR(64) NOT NULL,
    arguments       JSONB,
    result          TEXT,
    success         BOOLEAN NOT NULL DEFAULT TRUE,
    duration_ms     BIGINT,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);
