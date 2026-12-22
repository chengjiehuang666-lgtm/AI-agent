-- V2：混合检索的全文路用 pg_trgm 三元组相似度（中文无需分词插件）
CREATE EXTENSION IF NOT EXISTS pg_trgm;
CREATE INDEX IF NOT EXISTS idx_chunks_content_trgm ON document_chunks USING gin (content gin_trgm_ops);
CREATE INDEX IF NOT EXISTS idx_faqs_question_trgm ON faqs USING gin (question gin_trgm_ops);
