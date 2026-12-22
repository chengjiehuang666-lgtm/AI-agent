-- V5：下载版空间隔离（2026-12-22 chengjie 批准）
-- 每个浏览器/exe 生成随机 workspace token，后端按 token 建独立用户空间；
-- 存量数据全部归最早注册的原管理员账号，一行不丢。
ALTER TABLE model_configs ADD COLUMN IF NOT EXISTS owner_id BIGINT REFERENCES users(id);
ALTER TABLE external_mcp_servers ADD COLUMN IF NOT EXISTS owner_id BIGINT REFERENCES users(id);
ALTER TABLE channel_configs ADD COLUMN IF NOT EXISTS owner_id BIGINT REFERENCES users(id);

UPDATE knowledge_bases SET created_by = (SELECT MIN(id) FROM users) WHERE created_by IS NULL;
UPDATE documents SET created_by = (SELECT MIN(id) FROM users) WHERE created_by IS NULL;
UPDATE model_configs SET owner_id = (SELECT MIN(id) FROM users) WHERE owner_id IS NULL;
UPDATE external_mcp_servers SET owner_id = (SELECT MIN(id) FROM users) WHERE owner_id IS NULL;
UPDATE channel_configs SET owner_id = (SELECT MIN(id) FROM users) WHERE owner_id IS NULL;

-- 渠道配置改为每空间一份
ALTER TABLE channel_configs DROP CONSTRAINT IF EXISTS channel_configs_pkey;
ALTER TABLE channel_configs ADD PRIMARY KEY (owner_id, channel);
