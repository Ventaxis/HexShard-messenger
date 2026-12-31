-- Hotfix 2.0.3: the old "clear AI chat" bug wrote a conversation_deletions row for
-- ai_<uid>. The v2.0.2 client no longer writes delete markers for AI chats, but the
-- legacy SERVER-side row still exists: syncConversationsFromServer reads it on every
-- catch-up and deletes the AI chat row again after ensureDefaultChatsExist recreated
-- it — the assistant kept disappearing.
--
-- Fix, two parts:
-- 1) delete_conversation_for_me now refuses AI/Saved chats server-side (the client
--    never offers deletion for them) and SELF-CLEANS any legacy row pointing at them.
-- 2) clear_conversation_messages keeps writing its row (clients use deleted_through
--    as a hide-cursor) but the row no longer hides the conversation itself: clients
--    treat ai_/self_ rows as "cleared", not "deleted".
--
-- Also heals data: removes every existing ai_/self_ marker row (only the AI one
-- exists in practice; deleting Saved Messages was already impossible from the UI).

CREATE OR REPLACE FUNCTION public.delete_conversation_for_me(p_conversation_id TEXT)
RETURNS BIGINT LANGUAGE plpgsql SECURITY DEFINER SET search_path = public, pg_temp AS $$
DECLARE v_uid UUID := auth.uid(); v_max BIGINT;
BEGIN
    IF v_uid IS NULL THEN RAISE EXCEPTION 'authentication required' USING ERRCODE = '42501'; END IF;
    IF p_conversation_id IS NULL OR p_conversation_id !~ '^[A-Za-z0-9_-]{1,128}$' THEN
        RAISE EXCEPTION 'invalid conversation id' USING ERRCODE = '22023';
    END IF;
    -- System conversations can never be deleted "for me" — the UI never offers it
    -- and a marker row here made the assistant vanish on every sync.
    IF p_conversation_id = ('ai_' || v_uid::text) THEN
        RAISE EXCEPTION 'the AI assistant conversation cannot be deleted' USING ERRCODE = 'P0001';
    END IF;
    IF p_conversation_id <> ('self_' || v_uid::text)
       AND NOT EXISTS (SELECT 1 FROM public.conversation_members
                       WHERE conversation_id = p_conversation_id AND account_id = v_uid) THEN
        RAISE EXCEPTION 'not a member of this conversation' USING ERRCODE = '42501';
    END IF;
    SELECT COALESCE(MAX(sequence), 0) INTO v_max FROM public.messages WHERE conversation_id = p_conversation_id;
    INSERT INTO public.conversation_deletions (account_id, conversation_id, deleted_through)
    VALUES (v_uid, p_conversation_id, v_max)
    ON CONFLICT (account_id, conversation_id) DO UPDATE
    SET deleted_through = GREATEST(conversation_deletions.deleted_through, EXCLUDED.deleted_through), deleted_at = now();
    RETURN v_max;
END; $$;

CREATE OR REPLACE FUNCTION public.clear_conversation_messages(p_conversation_id TEXT)
RETURNS BIGINT LANGUAGE plpgsql SECURITY DEFINER SET search_path = public, pg_temp AS $$
DECLARE v_uid UUID := auth.uid(); v_max BIGINT;
BEGIN
    IF v_uid IS NULL THEN RAISE EXCEPTION 'authentication required' USING ERRCODE = '42501'; END IF;
    IF p_conversation_id IS NULL OR p_conversation_id !~ '^[A-Za-z0-9_-]{1,128}$' THEN
        RAISE EXCEPTION 'invalid conversation id' USING ERRCODE = '22023';
    END IF;
    IF p_conversation_id <> ('ai_' || v_uid::text)
       AND p_conversation_id <> ('self_' || v_uid::text)
       AND NOT EXISTS (SELECT 1 FROM public.conversation_members
                       WHERE conversation_id = p_conversation_id AND account_id = v_uid) THEN
        RAISE EXCEPTION 'not a member of this conversation' USING ERRCODE = '42501';
    END IF;
    SELECT COALESCE(MAX(sequence), 0) INTO v_max FROM public.messages WHERE conversation_id = p_conversation_id;
    INSERT INTO public.conversation_deletions (account_id, conversation_id, deleted_through)
    VALUES (v_uid, p_conversation_id, v_max)
    ON CONFLICT (account_id, conversation_id) DO UPDATE
    SET deleted_through = GREATEST(conversation_deletions.deleted_through, EXCLUDED.deleted_through), deleted_at = now();
    RETURN v_max;
END; $$;

REVOKE ALL ON FUNCTION public.delete_conversation_for_me(TEXT) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.clear_conversation_messages(TEXT) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.delete_conversation_for_me(TEXT) TO authenticated;
GRANT EXECUTE ON FUNCTION public.clear_conversation_messages(TEXT) TO authenticated;

-- Data heal: drop legacy AI / Saved markers (scope 'cleared' rows are rewritten by
-- clear_conversation_messages as needed; a stale self/ai row only ever deleted the chat).
DELETE FROM public.conversation_deletions
WHERE conversation_id LIKE 'ai_%' OR conversation_id LIKE 'self_%';
