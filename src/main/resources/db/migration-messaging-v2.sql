ALTER TABLE public.messages
    ADD COLUMN IF NOT EXISTS reply_to_message_id BIGINT
        REFERENCES public.messages(message_id) ON DELETE SET NULL,
    ADD COLUMN IF NOT EXISTS forwarded_from_name VARCHAR(120),
    ADD COLUMN IF NOT EXISTS edited_at TIMESTAMPTZ;

CREATE INDEX IF NOT EXISTS idx_messages_reply_to
    ON public.messages (reply_to_message_id)
    WHERE reply_to_message_id IS NOT NULL;
