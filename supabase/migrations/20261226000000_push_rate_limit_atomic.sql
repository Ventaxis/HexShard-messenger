-- SEC-06 follow-up: make the send-push rate limit atomic.
-- The edge function used to SELECT count(*) and then INSERT, so parallel requests
-- could all pass the count gate before any row was written. This function takes a
-- per-caller transaction-scoped advisory lock, runs the two counts and inserts the
-- accepted attempt in ONE transaction. Returns true when the push is allowed.
CREATE OR REPLACE FUNCTION public.check_and_record_push_rate_limit(
    p_caller UUID,
    p_recipient UUID
) RETURNS BOOLEAN
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_caller_count INTEGER;
    v_pair_count INTEGER;
BEGIN
    IF p_caller IS NULL OR p_recipient IS NULL THEN
        RETURN FALSE;
    END IF;

    -- Serialize concurrent calls from the same caller. hashtext collisions can
    -- only over-serialize unrelated callers, never let an over-limit call pass.
    PERFORM pg_advisory_xact_lock(hashtext('push_rl:' || p_caller::text));

    SELECT
        COUNT(*) FILTER (WHERE recipient_id = p_recipient),
        COUNT(*)
    INTO v_pair_count, v_caller_count
    FROM public.push_rate_limits
    WHERE caller_id = p_caller
      AND created_at > now() - interval '1 minute';

    IF v_caller_count >= 20 OR v_pair_count >= 5 THEN
        RETURN FALSE;
    END IF;

    INSERT INTO public.push_rate_limits (caller_id, recipient_id)
    VALUES (p_caller, p_recipient);

    -- Opportunistic cleanup: rows older than the 1-minute window are useless.
    DELETE FROM public.push_rate_limits
    WHERE caller_id = p_caller AND created_at < now() - interval '10 minutes';

    RETURN TRUE;
END;
$$;

REVOKE ALL ON FUNCTION public.check_and_record_push_rate_limit(UUID, UUID) FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.check_and_record_push_rate_limit(UUID, UUID) TO service_role;
