-- V3：对外接入 API Key（OpenAI 兼容接口 / MCP 共用同一套鉴权）
-- 只存 SHA-256 哈希，明文仅生成时返回一次；key_prefix 供列表辨认。
CREATE TABLE api_keys (
    id           BIGSERIAL PRIMARY KEY,
    name         VARCHAR(128) NOT NULL DEFAULT '默认',
    key_hash     VARCHAR(64)  NOT NULL UNIQUE,
    key_prefix   VARCHAR(32)  NOT NULL,
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT now(),
    last_used_at TIMESTAMPTZ
);
