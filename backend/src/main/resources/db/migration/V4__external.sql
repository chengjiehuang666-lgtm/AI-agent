-- V4：方向纠正（2026-12-22 chengjie）——去掉对外开放（API Key / OpenAI 兼容 / MCP Server），
-- 改为 Knova 作为客户端接入外部：外部 MCP Server + 飞书/钉钉/企业微信/微信公众号渠道配置。
DROP TABLE IF EXISTS api_keys;

CREATE TABLE external_mcp_servers (
    id         BIGSERIAL PRIMARY KEY,
    name       VARCHAR(128) NOT NULL,
    url        VARCHAR(512) NOT NULL,
    token      VARCHAR(512),
    enabled    BOOLEAN NOT NULL DEFAULT TRUE,
    tools_json JSONB,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE channel_configs (
    channel    VARCHAR(32) PRIMARY KEY,
    config     JSONB NOT NULL DEFAULT '{}'::jsonb,
    enabled    BOOLEAN NOT NULL DEFAULT FALSE,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
