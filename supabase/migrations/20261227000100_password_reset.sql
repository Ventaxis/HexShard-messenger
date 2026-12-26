-- ====================================================================
-- PASSWORD RESET VIA TELEGRAM RECOVERY TICKET (P1-5)
-- Project: HexShard Messenger
-- ====================================================================
-- The reset-password edge function consumes a single-use recovery ticket
-- (account_recovery_tickets) and changes the Supabase Auth password via the
-- service-role admin API. This migration adds only what that flow needs:
--   1. audit columns on recovery tickets (when/for what a ticket was burned);
--   2. an index for the SHA-256 ticket lookup (the function never queries by
--      plaintext ticket and existing table had no hash index);
--   3. a service-role-only RPC that revokes all auth sessions of a user
--      after a password reset so stolen refresh tokens stop working.

ALTER TABLE public.account_recovery_tickets
    ADD COLUMN IF NOT EXISTS used_at TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS used_for TEXT;

CREATE INDEX IF NOT EXISTS idx_account_recovery_tickets_hash
    ON public.account_recovery_tickets (ticket_hash);

CREATE OR REPLACE FUNCTION public.revoke_user_sessions(p_user_id UUID)
RETURNS INTEGER
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
    v_tokens INTEGER := 0;
    v_sessions INTEGER := 0;
BEGIN
    IF p_user_id IS NULL THEN
        RETURN 0;
    END IF;

    -- auth.refresh_tokens.user_id is text in some Supabase auth versions and
    -- uuid in others; compare as text so the function is schema-version safe.
    BEGIN
        DELETE FROM auth.refresh_tokens
        WHERE user_id::text = p_user_id::text;
        GET DIAGNOSTICS v_tokens = ROW_COUNT;
    EXCEPTION WHEN undefined_table OR undefined_column THEN
        v_tokens := 0;
    END;

    BEGIN
        DELETE FROM auth.sessions
        WHERE user_id = p_user_id;
        GET DIAGNOSTICS v_sessions = ROW_COUNT;
    EXCEPTION WHEN undefined_table OR undefined_column THEN
        v_sessions := 0;
    END;

    RETURN v_tokens + v_sessions;
END;
$$;

REVOKE ALL ON FUNCTION public.revoke_user_sessions(UUID) FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.revoke_user_sessions(UUID) TO service_role;

NOTIFY pgrst, 'reload schema';
