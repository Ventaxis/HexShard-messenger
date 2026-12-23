-- SEC-06: durable rate limiting for the send-push edge function.
-- Kept separate from rate_limits (which is the AI cooldown) so push throttling
-- never interferes with AI chat cooldown timestamps and vice versa.
CREATE TABLE IF NOT EXISTS public.push_rate_limits (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    caller_id UUID NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
    recipient_id UUID NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_push_rate_limits_caller_time
    ON public.push_rate_limits (caller_id, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_push_rate_limits_pair_time
    ON public.push_rate_limits (caller_id, recipient_id, created_at DESC);

ALTER TABLE public.push_rate_limits ENABLE ROW LEVEL SECURITY;
REVOKE ALL ON public.push_rate_limits FROM PUBLIC, anon, authenticated;
GRANT ALL ON public.push_rate_limits TO service_role;
