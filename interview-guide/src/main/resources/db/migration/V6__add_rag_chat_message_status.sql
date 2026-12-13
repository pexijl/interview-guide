-- P0-5: 为 rag_chat_messages 增加状态列，区分正常完成、取消与失败，防止错误文案污染历史上下文
ALTER TABLE public.rag_chat_messages
    ADD COLUMN IF NOT EXISTS status VARCHAR(20);

-- 存量数据回填
UPDATE public.rag_chat_messages
SET status = CASE
    WHEN completed = false THEN 'CANCELLED'
    WHEN content LIKE '【错误】%' THEN 'FAILED'
    WHEN content LIKE '【已中断】%' THEN 'CANCELLED'
    ELSE 'COMPLETED'
END
WHERE status IS NULL;

ALTER TABLE public.rag_chat_messages
    ALTER COLUMN status SET DEFAULT 'COMPLETED',
    ALTER COLUMN status SET NOT NULL;

ALTER TABLE public.rag_chat_messages
    DROP CONSTRAINT IF EXISTS rag_chat_messages_status_check;

ALTER TABLE public.rag_chat_messages
    ADD CONSTRAINT rag_chat_messages_status_check
        CHECK ((status)::text = ANY ((ARRAY['STREAMING', 'COMPLETED', 'CANCELLED', 'FAILED'])::text[]));

-- 供 loadHistoryMessages 过滤已完成的正常消息
CREATE INDEX IF NOT EXISTS idx_rag_message_session_status_order
    ON public.rag_chat_messages USING btree (session_id, status, message_order DESC);
