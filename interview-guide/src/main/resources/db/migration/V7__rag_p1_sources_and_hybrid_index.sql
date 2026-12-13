-- 1. P1-1 / P1-5: 消息表新增结构化引用来源与 Token 用量列
ALTER TABLE public.rag_chat_messages
    ADD COLUMN IF NOT EXISTS sources_json TEXT,
    ADD COLUMN IF NOT EXISTS prompt_tokens INTEGER,
    ADD COLUMN IF NOT EXISTS completion_tokens INTEGER;

-- 2. P1-3: vector_store 启用 pg_trgm（PostgreSQL 官方内置扩展，兼容中英文词法召回）
CREATE EXTENSION IF NOT EXISTS pg_trgm WITH SCHEMA public;

-- 3. P1-3: vector_store.metadata 从 json 升级为 jsonb，并补充 kb_id / job_id 索引与内容词法索引
ALTER TABLE public.vector_store
    ALTER COLUMN metadata TYPE jsonb USING metadata::jsonb;

CREATE INDEX IF NOT EXISTS idx_vector_store_kb_id
    ON public.vector_store USING btree ((metadata ->> 'kb_id'));

CREATE INDEX IF NOT EXISTS idx_vector_store_job_id
    ON public.vector_store USING btree ((metadata ->> 'kb_vector_job_id'))
    WHERE (metadata ->> 'kb_vector_job_id') IS NOT NULL;

CREATE INDEX IF NOT EXISTS idx_vector_store_content_trgm
    ON public.vector_store USING gin (content public.gin_trgm_ops);
