-- Round-1 review SQL fixes consolidated.
-- Earlier migration files were edited in place; production databases have already
-- applied those files, so this migration re-applies every changed ACL / policy /
-- function to make existing environments converge with the repository.

-- CODE-002: conversation_deletions must have deleted_through (20261108 created it without).
ALTER TABLE public.conversation_deletions
    ADD COLUMN IF NOT EXISTS deleted_through BIGINT NOT NULL DEFAULT 0;
DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint
        WHERE conname = 'conversation_deletions_deleted_through_check'
          AND conrelid = 'public.conversation_deletions'::regclass
    ) THEN
        ALTER TABLE public.conversation_deletions
            ADD CONSTRAINT conversation_deletions_deleted_through_check CHECK (deleted_through >= 0);
    END IF;
END $$;

-- SEC-12: GROUP conversations: only owner/admin may delete for everyone.
CREATE OR REPLACE FUNCTION public.delete_conversation_for_both(p_conversation_id TEXT)
RETURNS INTEGER LANGUAGE plpgsql SECURITY DEFINER SET search_path = public, pg_temp AS $$
DECLARE v_uid UUID := auth.uid(); v_count INTEGER;
BEGIN
    IF v_uid IS NULL THEN RAISE EXCEPTION 'authentication required' USING ERRCODE = '42501'; END IF;
    IF p_conversation_id IS NULL OR p_conversation_id !~ '^[A-Za-z0-9_-]{1,128}$' THEN
        RAISE EXCEPTION 'invalid conversation id' USING ERRCODE = '22023';
    END IF;
    IF p_conversation_id = ('ai_' || v_uid::text) THEN
        RAISE EXCEPTION 'the AI assistant conversation cannot be deleted' USING ERRCODE = 'P0001';
    END IF;
    IF p_conversation_id <> ('self_' || v_uid::text)
       AND NOT EXISTS (SELECT 1 FROM public.conversation_members
                       WHERE conversation_id = p_conversation_id AND account_id = v_uid) THEN
        RAISE EXCEPTION 'not a member of this conversation' USING ERRCODE = '42501';
    END IF;
    IF EXISTS (
        SELECT 1 FROM public.conversations
        WHERE id = p_conversation_id AND type = 'GROUP'
    ) AND NOT EXISTS (
        SELECT 1 FROM public.conversation_members
        WHERE conversation_id = p_conversation_id AND account_id = v_uid
          AND role IN ('owner', 'admin')
    ) THEN
        RAISE EXCEPTION 'only group owner or admin can delete for everyone' USING ERRCODE = '42501';
    END IF;
    DELETE FROM public.messages WHERE conversation_id = p_conversation_id;
    GET DIAGNOSTICS v_count = ROW_COUNT;
    DELETE FROM public.conversations WHERE id = p_conversation_id;
    RETURN v_count;
END; $$;

-- SEC-11: helper RPCs must not be executable by PUBLIC / anon.
REVOKE ALL ON FUNCTION public.is_conversation_member(TEXT, UUID) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.is_conversation_member(TEXT, UUID) TO authenticated, service_role;
REVOKE ALL ON FUNCTION public.get_active_device_keys(UUID, TEXT) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.get_active_device_keys(UUID, TEXT) TO authenticated, service_role;
REVOKE ALL ON FUNCTION public.delete_conversation_for_both(TEXT) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.delete_conversation_for_both(TEXT) TO authenticated;

-- SEC-05: quota / dev-limiter RPCs are service-role only (caller identity is fixed server-side).
REVOKE ALL ON FUNCTION public.ai_daily_quota_consume(uuid, int) FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.ai_daily_quota_consume(uuid, int) TO service_role;
REVOKE ALL ON FUNCTION public.dev_rate_limit(uuid, text, jsonb) FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.dev_rate_limit(uuid, text, jsonb) TO service_role;

-- SEC-08: telegram_challenges (contains code_hash) must not be readable by clients.
DROP POLICY IF EXISTS "Users can read their active challenges" ON public.telegram_challenges;
REVOKE ALL ON public.telegram_challenges FROM PUBLIC, anon, authenticated;
GRANT ALL ON public.telegram_challenges TO service_role;

-- SEC-07: restrict profiles SELECT to a public projection (no date_of_birth).
REVOKE SELECT ON TABLE public.profiles FROM anon, authenticated;
GRANT SELECT (id, username, normalized_username, display_name, avatar_url, avatar_path,
              profile_background_path, profile_background_type, hex_number, public_key,
              signing_key, status, last_seen, is_online, bio)
ON TABLE public.profiles TO authenticated;

NOTIFY pgrst, 'reload schema';
