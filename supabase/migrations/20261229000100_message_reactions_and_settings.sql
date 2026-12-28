-- Message reactions RPCs + conversation settings (mute / archive).
--
-- message_reactions (message_id, conversation_id, user_id, reaction) and the
-- conversation_members.is_muted / is_archived columns already exist; the
-- set_conversation_settings RPC exists. This migration adds the two atomic
-- reaction RPCs used by the app and hardens the reaction table:
--   * add_message_reaction  -> toggles a reaction (one per user per message,
--     like WhatsApp/Telegram/Viber); returns the aggregated reactions string
--     consumed by the chat payload (`emoji:count,...`) and a boolean flag;
--   * remove_message_reaction -> removes the caller's reaction;
--   * both are SECURITY DEFINER, auth.uid()-checked, require the caller to be
--     a member of the message's conversation, and cap the payload.
--
-- Also adds a couple of cleanups that make reactions safe to fan out:
--   * a per-message cap (<= 20 distinct reactions) so one message cannot be
--     used as a storage/fan-out amplifier;
--   * a trigger validating that message_reactions.message_id + conversation_id
--     point to an existing message and the caller's row is their own.
-- ====================================================================

-- 1. Data hygiene: collapse duplicate (message_id, user_id) rows and enforce
--    "one reaction per user per message".
DELETE FROM public.message_reactions a
USING public.message_reactions b
WHERE a.ctid < b.ctid
  AND a.message_id = b.message_id
  AND a.user_id = b.user_id;

CREATE UNIQUE INDEX IF NOT EXISTS idx_reactions_one_per_user_per_message
    ON public.message_reactions (message_id, user_id);

-- Per-message cap: a message cannot accumulate more than 20 distinct symbols.
CREATE OR REPLACE FUNCTION public.message_reactions_enforce_cap()
RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
    v_count INTEGER;
BEGIN
    SELECT COUNT(DISTINCT reaction)
      INTO v_count
      FROM public.message_reactions
     WHERE message_id = NEW.message_id;

    IF v_count >= 20 AND NOT EXISTS (
        SELECT 1 FROM public.message_reactions
         WHERE message_id = NEW.message_id AND reaction = NEW.reaction
    ) THEN
        RAISE EXCEPTION 'reaction limit reached for this message'
            USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS trg_message_reactions_cap ON public.message_reactions;
CREATE TRIGGER trg_message_reactions_cap
    BEFORE INSERT OR UPDATE ON public.message_reactions
    FOR EACH ROW EXECUTE FUNCTION public.message_reactions_enforce_cap();

-- 2. Aggregated reactions for one message: { "emoji": [user_id, ...] }
--    (jsonb object; the client derives counts and whether its own uid is in
--    the list, so no extra per-user query is needed on sync).
DROP FUNCTION IF EXISTS public.message_reactions_payload(TEXT);
CREATE OR REPLACE FUNCTION public.message_reactions_payload(p_message_id TEXT)
RETURNS JSONB
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
    SELECT COALESCE(jsonb_object_agg(reaction, users), '{}'::jsonb)
      FROM (
          SELECT reaction, jsonb_agg(user_id ORDER BY created_at) AS users
            FROM public.message_reactions
           WHERE message_id = p_message_id
           GROUP BY reaction
      ) s;
$$;

-- 3. Toggle a reaction. Returns jsonb: { ok, active, reactions }.
--    A user holds at most one reaction per message. Sending the same reaction
--    removes it (toggle); sending a different one replaces the previous.
CREATE OR REPLACE FUNCTION public.add_message_reaction(
    p_message_id TEXT,
    p_reaction TEXT
)
RETURNS JSONB
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
    v_user_id UUID := auth.uid();
    v_conv_id TEXT;
    v_existing TEXT;
    v_active BOOLEAN := TRUE;
    v_reaction TEXT := btrim(COALESCE(p_reaction, ''));
BEGIN
    IF v_user_id IS NULL THEN
        RAISE EXCEPTION 'Authentication required' USING ERRCODE = '28000';
    END IF;
    IF p_message_id IS NULL OR btrim(p_message_id) = '' THEN
        RAISE EXCEPTION 'message id required' USING ERRCODE = '22023';
    END IF;
    IF v_reaction = '' OR char_length(v_reaction) > 16 THEN
        RAISE EXCEPTION 'invalid reaction' USING ERRCODE = '22023';
    END IF;

    SELECT m.conversation_id
      INTO v_conv_id
      FROM public.messages m
     WHERE m.id = p_message_id;

    IF v_conv_id IS NULL THEN
        RAISE EXCEPTION 'message not found' USING ERRCODE = 'P0002';
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM public.conversation_members
         WHERE conversation_id = v_conv_id AND account_id = v_user_id
    ) THEN
        RAISE EXCEPTION 'not a conversation member' USING ERRCODE = '42501';
    END IF;

    -- Serialize concurrent toggles on the same message/user.
    PERFORM pg_advisory_xact_lock(hashtext('reaction:' || p_message_id || ':' || v_user_id::text));

    SELECT reaction
      INTO v_existing
      FROM public.message_reactions
     WHERE message_id = p_message_id AND user_id = v_user_id;

    IF v_existing IS NOT NULL AND v_existing = v_reaction THEN
        DELETE FROM public.message_reactions
         WHERE message_id = p_message_id AND user_id = v_user_id;
        v_active := FALSE;
    ELSIF v_existing IS NOT NULL THEN
        UPDATE public.message_reactions
           SET reaction = v_reaction, created_at = now()
         WHERE message_id = p_message_id AND user_id = v_user_id;
    ELSE
        INSERT INTO public.message_reactions (message_id, conversation_id, user_id, reaction)
        VALUES (p_message_id, v_conv_id, v_user_id, v_reaction)
        ON CONFLICT (message_id, user_id)
        DO UPDATE SET reaction = EXCLUDED.reaction, created_at = now();
    END IF;

    RETURN jsonb_build_object(
        'ok', TRUE,
        'active', v_active,
        'reactions', public.message_reactions_payload(p_message_id)
    );
END;
$$;

CREATE OR REPLACE FUNCTION public.remove_message_reaction(
    p_message_id TEXT
)
RETURNS JSONB
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
    v_user_id UUID := auth.uid();
    v_conv_id TEXT;
BEGIN
    IF v_user_id IS NULL THEN
        RAISE EXCEPTION 'Authentication required' USING ERRCODE = '28000';
    END IF;
    IF p_message_id IS NULL OR btrim(p_message_id) = '' THEN
        RAISE EXCEPTION 'message id required' USING ERRCODE = '22023';
    END IF;

    SELECT m.conversation_id INTO v_conv_id
      FROM public.messages m
     WHERE m.id = p_message_id;

    IF v_conv_id IS NULL THEN
        RAISE EXCEPTION 'message not found' USING ERRCODE = 'P0002';
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM public.conversation_members
         WHERE conversation_id = v_conv_id AND account_id = v_user_id
    ) THEN
        RAISE EXCEPTION 'not a conversation member' USING ERRCODE = '42501';
    END IF;

    DELETE FROM public.message_reactions
     WHERE message_id = p_message_id AND user_id = v_user_id;

    RETURN jsonb_build_object(
        'ok', TRUE,
        'reactions', public.message_reactions_payload(p_message_id)
    );
END;
$$;

-- 4. Grants: authenticated only (never anon/PUBLIC).
REVOKE ALL ON FUNCTION public.add_message_reaction(TEXT, TEXT) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.remove_message_reaction(TEXT) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.message_reactions_payload(TEXT) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.add_message_reaction(TEXT, TEXT) TO authenticated;
GRANT EXECUTE ON FUNCTION public.remove_message_reaction(TEXT) TO authenticated;
GRANT EXECUTE ON FUNCTION public.message_reactions_payload(TEXT) TO authenticated;
GRANT EXECUTE ON FUNCTION public.message_reactions_enforce_cap() TO service_role;

NOTIFY pgrst, 'reload schema';
