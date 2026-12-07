-- ============================================================================
-- V5: 为业务主表补齐 user_id 多租户归属列、复合唯一约束、查询索引与外键
-- 覆盖表: resumes, interview_sessions, knowledge_bases, rag_chat_sessions, interview_schedule
-- ============================================================================

-- 1. 新增可空 user_id 列（先允许 NULL，待历史数据迁移后再收紧 NOT NULL）
ALTER TABLE public.resumes
    ADD COLUMN IF NOT EXISTS user_id BIGINT;

ALTER TABLE public.interview_sessions
    ADD COLUMN IF NOT EXISTS user_id BIGINT;

ALTER TABLE public.knowledge_bases
    ADD COLUMN IF NOT EXISTS user_id BIGINT;

ALTER TABLE public.rag_chat_sessions
    ADD COLUMN IF NOT EXISTS user_id BIGINT;

ALTER TABLE public.interview_schedule
    ADD COLUMN IF NOT EXISTS user_id BIGINT;

-- 2. 过渡期存量无主数据处理：
--    若库中已有 ADMIN 用户（或任意首个用户），将历史记录归属到该用户；
--    若 users 表为空（全新开发库），清理无主过渡行以满足后续 NOT NULL + FK。
DO
$$
DECLARE
v_fallback_user_id BIGINT;
BEGIN
SELECT id
INTO v_fallback_user_id
FROM public.users
ORDER BY CASE WHEN role = 'ADMIN' THEN 0 ELSE 1 END, id ASC LIMIT 1;

IF
v_fallback_user_id IS NOT NULL THEN
UPDATE public.resumes
SET user_id = v_fallback_user_id
WHERE user_id IS NULL;
UPDATE public.interview_sessions
SET user_id = v_fallback_user_id
WHERE user_id IS NULL;
UPDATE public.knowledge_bases
SET user_id = v_fallback_user_id
WHERE user_id IS NULL;
UPDATE public.rag_chat_sessions
SET user_id = v_fallback_user_id
WHERE user_id IS NULL;
UPDATE public.interview_schedule
SET user_id = v_fallback_user_id
WHERE user_id IS NULL;
ELSE
        -- 关联子表存在外键或级联，先清引用方
DELETE
FROM public.rag_session_knowledge_bases;
DELETE
FROM public.rag_chat_messages;
DELETE
FROM public.rag_chat_sessions;
DELETE
FROM public.knowledge_base_questions;
DELETE
FROM public.knowledge_bases;
DELETE
FROM public.interview_answers;
DELETE
FROM public.interview_sessions;
DELETE
FROM public.resume_analyses;
DELETE
FROM public.resumes;
DELETE
FROM public.interview_schedule;
END IF;
END $$;

-- 3. 收紧 NOT NULL + 外键约束（用户注销级联清理）
ALTER TABLE public.resumes
    ALTER COLUMN user_id SET NOT NULL,
    ADD CONSTRAINT fk_resumes_user
        FOREIGN KEY (user_id) REFERENCES public.users (id) ON
DELETE
CASCADE;

ALTER TABLE public.interview_sessions
    ALTER COLUMN user_id SET NOT NULL,
    ADD CONSTRAINT fk_interview_sessions_user
        FOREIGN KEY (user_id) REFERENCES public.users (id) ON
DELETE
CASCADE;

ALTER TABLE public.knowledge_bases
    ALTER COLUMN user_id SET NOT NULL,
    ADD CONSTRAINT fk_knowledge_bases_user
        FOREIGN KEY (user_id) REFERENCES public.users (id) ON
DELETE
CASCADE;

ALTER TABLE public.rag_chat_sessions
    ALTER COLUMN user_id SET NOT NULL,
    ADD CONSTRAINT fk_rag_chat_sessions_user
        FOREIGN KEY (user_id) REFERENCES public.users (id) ON
DELETE
CASCADE;

ALTER TABLE public.interview_schedule
    ALTER COLUMN user_id SET NOT NULL,
    ADD CONSTRAINT fk_interview_schedule_user
        FOREIGN KEY (user_id) REFERENCES public.users (id) ON
DELETE
CASCADE;

-- 4. 将全局唯一约束重构为「按用户唯一」
ALTER TABLE public.resumes
DROP
CONSTRAINT IF EXISTS idx_resume_hash;
ALTER TABLE public.resumes
    ADD CONSTRAINT uk_resumes_user_file_hash UNIQUE (user_id, file_hash);

ALTER TABLE public.knowledge_bases
DROP
CONSTRAINT IF EXISTS idx_kb_hash;
ALTER TABLE public.knowledge_bases
    ADD CONSTRAINT uk_kb_user_file_hash UNIQUE (user_id, file_hash);

DROP INDEX IF EXISTS public.uk_interview_sessions_request_id;
CREATE UNIQUE INDEX uk_interview_sessions_user_request_id
    ON public.interview_sessions USING btree (user_id, request_id);

-- 5. 补齐按用户查询的高频复合索引
CREATE INDEX idx_resumes_user_uploaded
    ON public.resumes USING btree (user_id, uploaded_at DESC);

CREATE INDEX idx_interview_sessions_user_created
    ON public.interview_sessions USING btree (user_id, created_at DESC);

CREATE INDEX idx_interview_sessions_user_skill_created
    ON public.interview_sessions USING btree (user_id, skill_id, created_at DESC);

CREATE INDEX idx_kb_user_uploaded
    ON public.knowledge_bases USING btree (user_id, uploaded_at DESC);

CREATE INDEX idx_rag_sessions_user_pinned_updated
    ON public.rag_chat_sessions USING btree (user_id, is_pinned DESC, updated_at DESC);

CREATE INDEX idx_interview_schedule_user_time
    ON public.interview_schedule USING btree (user_id, interview_time);
