-- ====================================================================
-- Block / Report / Moderation backend (Play UGC compliance).
-- Adds:
--   1. public.blocked_users with owner-only RLS (no UPDATE policy).
--   2. public.content_reports with owner-only SELECT/INSERT RLS
--      (UPDATE/DELETE unavailable to clients, no public read).
--   3. Helper public.is_blocked_between(UUID, UUID) (symmetric).
--   4. RPCs: public.block_user, public.unblock_user, public.report_user
--      (10 reports/hour anti-spam, HTTP 429 via SQLSTATE PT429).
--   5. Server-side block enforcement for direct messaging:
--      - send_message_idempotent (blocked_by_recipient)
--      - get_or_create_direct_conversation / create_or_get_conversation
--      - messages BEFORE INSERT/UPDATE trigger (direct PostgREST bypass guard)
--      - check_and_record_push_rate_limit refuses pings across a block
--   Direct chats only: AI, Saved Messages and GROUP chats are not affected.
-- ====================================================================

-- ====================================================================
-- 1. BLOCKED USERS
-- ====================================================================
CREATE TABLE IF NOT EXISTS public.blocked_users (
    blocker_id UUID NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
    blocked_id UUID NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (blocker_id, blocked_id),
    CONSTRAINT blocked_users_not_self CHECK (blocker_id <> blocked_id)
);

-- PK covers (blocker_id, blocked_id); this index serves "who blocked me" and
-- the reverse lookup used by is_blocked_between().
CREATE INDEX IF NOT EXISTS idx_blocked_users_blocked_id
    ON public.blocked_users (blocked_id, blocker_id);

ALTER TABLE public.blocked_users ENABLE ROW LEVEL SECURITY;

REVOKE ALL ON public.blocked_users FROM PUBLIC, anon, authenticated;
GRANT SELECT, INSERT, DELETE ON public.blocked_users TO authenticated;
GRANT ALL ON public.blocked_users TO service_role;

DROP POLICY IF EXISTS "blocked_users_select_own" ON public.blocked_users;
CREATE POLICY "blocked_users_select_own"
    ON public.blocked_users FOR SELECT
    TO authenticated
    USING (blocker_id = auth.uid());

DROP POLICY IF EXISTS "blocked_users_insert_own" ON public.blocked_users;
CREATE POLICY "blocked_users_insert_own"
    ON public.blocked_users FOR INSERT
    TO authenticated
    WITH CHECK (blocker_id = auth.uid() AND blocker_id <> blocked_id);

DROP POLICY IF EXISTS "blocked_users_delete_own" ON public.blocked_users;
CREATE POLICY "blocked_users_delete_own"
    ON public.blocked_users FOR DELETE
    TO authenticated
    USING (blocker_id = auth.uid());

-- ====================================================================
-- 2. CONTENT REPORTS
-- ====================================================================
CREATE TABLE IF NOT EXISTS public.content_reports (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    reporter_id UUID NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE DEFAULT auth.uid(),
    target_user_id UUID NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
    message_id TEXT NULL,
    reason TEXT NOT NULL,
    details TEXT NOT NULL DEFAULT '',
    status TEXT NOT NULL DEFAULT 'open',
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT content_reports_reason_length CHECK (char_length(btrim(reason)) BETWEEN 1 AND 64),
    CONSTRAINT content_reports_details_length CHECK (char_length(details) <= 2000),
    CONSTRAINT content_reports_message_id_length CHECK (message_id IS NULL OR char_length(message_id) <= 128),
    CONSTRAINT content_reports_status_length CHECK (char_length(btrim(status)) BETWEEN 1 AND 32)
);

CREATE INDEX IF NOT EXISTS idx_content_reports_reporter_created
    ON public.content_reports (reporter_id, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_content_reports_target_created
    ON public.content_reports (target_user_id, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_content_reports_status_created
    ON public.content_reports (status, created_at DESC);

ALTER TABLE public.content_reports ENABLE ROW LEVEL SECURITY;

REVOKE ALL ON public.content_reports FROM PUBLIC, anon, authenticated;
GRANT SELECT, INSERT ON public.content_reports TO authenticated;
GRANT ALL ON public.content_reports TO service_role;

DROP POLICY IF EXISTS "content_reports_select_own" ON public.content_reports;
CREATE POLICY "content_reports_select_own"
    ON public.content_reports FOR SELECT
    TO authenticated
    USING (reporter_id = auth.uid());

DROP POLICY IF EXISTS "content_reports_insert_own" ON public.content_reports;
CREATE POLICY "content_reports_insert_own"
    ON public.content_reports FOR INSERT
    TO authenticated
    WITH CHECK (reporter_id = auth.uid() AND status = 'open');

-- Enforce the hourly report quota for direct PostgREST inserts too (the RPC
-- checks as well), and keep server-authoritative timestamps/state for clients.
CREATE OR REPLACE FUNCTION public.guard_content_report_insert()
RETURNS TRIGGER
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
    v_recent INTEGER;
BEGIN
    IF auth.uid() IS NOT NULL THEN
        -- Clients cannot backdate a row (would bypass the 1-hour window) or
        -- pre-close their own report.
        NEW.created_at := now();
        NEW.status := 'open';
        IF NEW.reporter_id IS NULL THEN
            NEW.reporter_id := auth.uid();
        END IF;

        IF NEW.reporter_id = auth.uid() THEN
            -- Serialize concurrent reports from the same reporter.
            PERFORM pg_advisory_xact_lock(hashtext('content_reports_rl:' || NEW.reporter_id::text));
            SELECT COUNT(*) INTO v_recent
            FROM public.content_reports
            WHERE reporter_id = NEW.reporter_id
              AND created_at > now() - interval '1 hour';
            IF v_recent >= 10 THEN
                RAISE EXCEPTION 'report_rate_limit_exceeded' USING ERRCODE = 'PT429';
            END IF;
        END IF;
    END IF;
    RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS trg_guard_content_report_insert ON public.content_reports;
CREATE TRIGGER trg_guard_content_report_insert
    BEFORE INSERT ON public.content_reports
    FOR EACH ROW EXECUTE FUNCTION public.guard_content_report_insert();

-- ====================================================================
-- 3. BLOCK HELPER
-- ====================================================================
CREATE OR REPLACE FUNCTION public.is_blocked_between(p_a UUID, p_b UUID)
RETURNS BOOLEAN
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
    SELECT p_a IS NOT NULL
       AND p_b IS NOT NULL
       AND EXISTS (
           SELECT 1
           FROM public.blocked_users b
           WHERE (b.blocker_id = p_a AND b.blocked_id = p_b)
              OR (b.blocker_id = p_b AND b.blocked_id = p_a)
       );
$$;

REVOKE ALL ON FUNCTION public.is_blocked_between(UUID, UUID) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.is_blocked_between(UUID, UUID) TO authenticated;

-- ====================================================================
-- 4. BLOCK / UNBLOCK / REPORT RPCs
-- ====================================================================
CREATE OR REPLACE FUNCTION public.block_user(p_blocked UUID)
RETURNS JSONB
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
    v_uid UUID := auth.uid();
BEGIN
    IF v_uid IS NULL THEN
        RAISE EXCEPTION 'authentication required' USING ERRCODE = '42501';
    END IF;

    IF p_blocked IS NULL THEN
        RAISE EXCEPTION 'invalid user id' USING ERRCODE = '22023';
    END IF;

    IF p_blocked = v_uid THEN
        RAISE EXCEPTION 'cannot block yourself' USING ERRCODE = '22023';
    END IF;

    IF NOT EXISTS (SELECT 1 FROM public.profiles WHERE id = p_blocked) THEN
        RAISE EXCEPTION 'user not found' USING ERRCODE = 'P0002';
    END IF;

    INSERT INTO public.blocked_users (blocker_id, blocked_id)
    VALUES (v_uid, p_blocked)
    ON CONFLICT (blocker_id, blocked_id) DO NOTHING;

    RETURN jsonb_build_object('blocked', true);
END;
$$;

REVOKE ALL ON FUNCTION public.block_user(UUID) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.block_user(UUID) TO authenticated;

CREATE OR REPLACE FUNCTION public.unblock_user(p_blocked UUID)
RETURNS JSONB
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
    v_uid UUID := auth.uid();
BEGIN
    IF v_uid IS NULL THEN
        RAISE EXCEPTION 'authentication required' USING ERRCODE = '42501';
    END IF;

    IF p_blocked IS NULL THEN
        RAISE EXCEPTION 'invalid user id' USING ERRCODE = '22023';
    END IF;

    DELETE FROM public.blocked_users
    WHERE blocker_id = v_uid AND blocked_id = p_blocked;

    RETURN jsonb_build_object('blocked', false);
END;
$$;

REVOKE ALL ON FUNCTION public.unblock_user(UUID) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.unblock_user(UUID) TO authenticated;

CREATE OR REPLACE FUNCTION public.report_user(
    p_target UUID,
    p_reason TEXT,
    p_details TEXT DEFAULT '',
    p_message_id TEXT DEFAULT NULL
)
RETURNS JSONB
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
    v_uid UUID := auth.uid();
    v_reason TEXT;
    v_details TEXT;
    v_message_id TEXT;
    v_report_id UUID;
    v_count INTEGER;
BEGIN
    IF v_uid IS NULL THEN
        RAISE EXCEPTION 'authentication required' USING ERRCODE = '42501';
    END IF;

    IF p_target IS NULL THEN
        RAISE EXCEPTION 'invalid target user' USING ERRCODE = '22023';
    END IF;

    IF p_target = v_uid THEN
        RAISE EXCEPTION 'cannot report yourself' USING ERRCODE = '22023';
    END IF;

    IF NOT EXISTS (SELECT 1 FROM public.profiles WHERE id = p_target) THEN
        RAISE EXCEPTION 'user not found' USING ERRCODE = 'P0002';
    END IF;

    v_reason := lower(btrim(coalesce(p_reason, '')));
    IF char_length(v_reason) = 0 THEN
        RAISE EXCEPTION 'reason is required' USING ERRCODE = '22023';
    END IF;
    IF char_length(v_reason) > 64 THEN
        RAISE EXCEPTION 'reason is too long' USING ERRCODE = '22023';
    END IF;

    v_details := btrim(coalesce(p_details, ''));
    IF char_length(v_details) > 2000 THEN
        RAISE EXCEPTION 'details are too long' USING ERRCODE = '22023';
    END IF;

    v_message_id := NULLIF(btrim(coalesce(p_message_id, '')), '');
    IF v_message_id IS NOT NULL AND char_length(v_message_id) > 128 THEN
        RAISE EXCEPTION 'message id is too long' USING ERRCODE = '22023';
    END IF;

    -- 10 reports per rolling hour per reporter; serialize concurrent requests so
    -- parallel calls cannot all observe count < 10.
    PERFORM pg_advisory_xact_lock(hashtext('content_reports_rl:' || v_uid::text));
    SELECT COUNT(*) INTO v_count
    FROM public.content_reports
    WHERE reporter_id = v_uid
      AND created_at > now() - interval '1 hour';
    IF v_count >= 10 THEN
        RAISE EXCEPTION 'report_rate_limit_exceeded' USING ERRCODE = 'PT429';
    END IF;

    INSERT INTO public.content_reports (reporter_id, target_user_id, message_id, reason, details)
    VALUES (v_uid, p_target, v_message_id, v_reason, v_details)
    RETURNING id INTO v_report_id;

    RETURN jsonb_build_object('reported', true, 'id', v_report_id);
END;
$$;

REVOKE ALL ON FUNCTION public.report_user(UUID, TEXT, TEXT, TEXT) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.report_user(UUID, TEXT, TEXT, TEXT) TO authenticated;

-- ====================================================================
-- 5. MESSAGE BLOCK GUARD (direct chats only)
-- ====================================================================
-- Closes the direct-PostgREST bypass: RLS messages_member_insert lets a member
-- insert straight into messages without going through send_message_idempotent.
-- Also guards content-changing UPDATEs so a blocked user cannot rewrite an old
-- message into a new delivery (read receipts/status updates remain allowed).
CREATE OR REPLACE FUNCTION public.enforce_message_block()
RETURNS TRIGGER
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
BEGIN
    IF TG_OP = 'UPDATE' THEN
        IF NEW.payload IS NOT DISTINCT FROM OLD.payload
           AND NEW.signature IS NOT DISTINCT FROM OLD.signature
           AND NEW.type IS NOT DISTINCT FROM OLD.type
           AND NEW.is_deleted IS NOT DISTINCT FROM OLD.is_deleted
           AND NEW.recipient_id IS NOT DISTINCT FROM OLD.recipient_id
           AND NEW.conversation_id IS NOT DISTINCT FROM OLD.conversation_id
           AND NEW.sender_id IS NOT DISTINCT FROM OLD.sender_id THEN
            RETURN NEW;
        END IF;
    END IF;

    IF EXISTS (
        SELECT 1
        FROM public.conversations c
        WHERE c.id = NEW.conversation_id
          AND c.type = 'DIRECT'
    ) AND EXISTS (
        SELECT 1
        FROM public.conversation_members cm
        WHERE cm.conversation_id = NEW.conversation_id
          AND cm.account_id <> NEW.sender_id
          AND public.is_blocked_between(NEW.sender_id, cm.account_id)
    ) THEN
        RAISE EXCEPTION 'blocked_by_recipient' USING ERRCODE = '42501';
    END IF;

    RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS trg_enforce_message_block ON public.messages;
CREATE TRIGGER trg_enforce_message_block
    BEFORE INSERT OR UPDATE ON public.messages
    FOR EACH ROW EXECUTE FUNCTION public.enforce_message_block();

-- ====================================================================
-- 6. get_or_create_direct_conversation (same contract + block guard)
-- ====================================================================
CREATE OR REPLACE FUNCTION public.get_or_create_direct_conversation(
    p_peer_id TEXT,
    p_title TEXT DEFAULT NULL
)
RETURNS JSONB
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
    v_user_id UUID := auth.uid();
    v_peer_uuid UUID;
    v_conv_id TEXT;
    v_seq BIGINT;
    v_peer_profile RECORD;
    v_now TIMESTAMPTZ := now();
BEGIN
    IF v_user_id IS NULL THEN
        RAISE EXCEPTION 'Authentication required';
    END IF;

    IF p_peer_id IS NULL OR trim(p_peer_id) = '' THEN
        RAISE EXCEPTION 'Peer ID is required';
    END IF;

    -- Resolve peer UUID
    BEGIN
        v_peer_uuid := p_peer_id::uuid;
    EXCEPTION WHEN OTHERS THEN
        SELECT id INTO v_peer_uuid FROM public.profiles
        WHERE lower(username) = lower(p_peer_id)
           OR hex_number = p_peer_id
           OR normalized_username = lower(p_peer_id)
        LIMIT 1;
    END;

    IF v_peer_uuid IS NULL THEN
        RAISE EXCEPTION 'Peer user not found for ID: %', p_peer_id;
    END IF;

    IF v_peer_uuid = v_user_id THEN
        RETURN public.get_or_create_saved_messages_conversation();
    END IF;

    -- Block enforcement (both directions): no direct conversation may be created
    -- or reopened across a block. Saved Messages/AI returned above are unaffected.
    IF public.is_blocked_between(v_user_id, v_peer_uuid) THEN
        RAISE EXCEPTION 'blocked_by_recipient' USING ERRCODE = '42501';
    END IF;

    -- Deterministic direct conversation ID: direct_<min>_<max>
    IF v_user_id < v_peer_uuid THEN
        v_conv_id := 'direct_' || v_user_id::text || '_' || v_peer_uuid::text;
    ELSE
        v_conv_id := 'direct_' || v_peer_uuid::text || '_' || v_user_id::text;
    END IF;

    INSERT INTO public.conversations (id, type, title, created_by, current_sequence, created_at, updated_at)
    VALUES (v_conv_id, 'DIRECT', coalesce(p_title, ''), v_user_id, 0, v_now, v_now)
    ON CONFLICT (id) DO UPDATE SET updated_at = now()
    RETURNING current_sequence INTO v_seq;

    INSERT INTO public.conversation_members (conversation_id, account_id, role)
    VALUES (v_conv_id, v_user_id, 'member')
    ON CONFLICT (conversation_id, account_id) DO NOTHING;

    INSERT INTO public.conversation_members (conversation_id, account_id, role)
    VALUES (v_conv_id, v_peer_uuid, 'member')
    ON CONFLICT (conversation_id, account_id) DO NOTHING;

    SELECT username, display_name, coalesce(avatar_url, avatar_path, '') as avatar_url
    INTO v_peer_profile
    FROM public.profiles
    WHERE id = v_peer_uuid;

    RETURN jsonb_build_object(
        'id', v_conv_id,
        'type', 'DIRECT',
        'title', coalesce(p_title, v_peer_profile.display_name, v_peer_profile.username, 'Chat'),
        'recipient_id', v_peer_uuid::text,
        'recipient_display_name', coalesce(v_peer_profile.display_name, v_peer_profile.username, 'User'),
        'recipient_avatar_url', coalesce(v_peer_profile.avatar_url, ''),
        'current_sequence', v_seq,
        'created_at', v_now,
        'updated_at', v_now
    );
END;
$$;

REVOKE ALL ON FUNCTION public.get_or_create_direct_conversation(TEXT, TEXT) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.get_or_create_direct_conversation(TEXT, TEXT) TO authenticated;

-- ====================================================================
-- 7. create_or_get_conversation (same contract + block guard on DIRECT)
-- ====================================================================
CREATE OR REPLACE FUNCTION public.create_or_get_conversation(
    p_type TEXT,
    p_recipient_id TEXT,
    p_title TEXT DEFAULT NULL
)
RETURNS JSONB
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
    v_user_id UUID := auth.uid();
    v_recipient_uuid UUID;
    v_conv_id TEXT;
    v_clean_type TEXT;
    v_current_seq BIGINT := 0;
    v_created_at TIMESTAMPTZ;
    v_updated_at TIMESTAMPTZ;
BEGIN
    IF v_user_id IS NULL THEN
        RAISE EXCEPTION 'Authentication required';
    END IF;

    v_clean_type := upper(trim(coalesce(p_type, 'DIRECT')));
    IF v_clean_type NOT IN ('DIRECT', 'SAVED_MESSAGES', 'AI', 'GROUP') THEN
        v_clean_type := 'DIRECT';
    END IF;

    -- 1. SAVED_MESSAGES
    IF v_clean_type = 'SAVED_MESSAGES' OR p_recipient_id = 'self' OR p_recipient_id = v_user_id::text THEN
        v_conv_id := 'self_' || v_user_id::text;

        INSERT INTO public.conversations (id, type, title, created_by, current_sequence, created_at, updated_at)
        VALUES (v_conv_id, 'SAVED_MESSAGES', coalesce(p_title, 'Saved Messages'), v_user_id, 0, now(), now())
        ON CONFLICT (id) DO UPDATE SET updated_at = now()
        RETURNING current_sequence, created_at, updated_at INTO v_current_seq, v_created_at, v_updated_at;

        INSERT INTO public.conversation_members (conversation_id, account_id, role, is_pinned)
        VALUES (v_conv_id, v_user_id, 'owner', true)
        ON CONFLICT (conversation_id, account_id) DO NOTHING;

        RETURN jsonb_build_object(
            'id', v_conv_id,
            'type', 'SAVED_MESSAGES',
            'title', coalesce(p_title, 'Saved Messages'),
            'recipient_id', 'self',
            'current_sequence', v_current_seq,
            'created_at', v_created_at,
            'updated_at', v_updated_at
        );
    END IF;

    -- 2. AI ASSISTANT
    IF v_clean_type = 'AI' OR p_recipient_id LIKE 'ai_%' OR p_recipient_id = 'hexagon' OR p_recipient_id = 'ventaxis' THEN
        v_conv_id := 'ai_' || v_user_id::text;

        INSERT INTO public.conversations (id, type, title, created_by, current_sequence, created_at, updated_at)
        VALUES (v_conv_id, 'AI', coalesce(p_title, 'HexShard AI'), v_user_id, 0, now(), now())
        ON CONFLICT (id) DO UPDATE SET updated_at = now()
        RETURNING current_sequence, created_at, updated_at INTO v_current_seq, v_created_at, v_updated_at;

        INSERT INTO public.conversation_members (conversation_id, account_id, role, is_pinned)
        VALUES (v_conv_id, v_user_id, 'owner', true)
        ON CONFLICT (conversation_id, account_id) DO NOTHING;

        RETURN jsonb_build_object(
            'id', v_conv_id,
            'type', 'AI',
            'title', coalesce(p_title, 'HexShard AI'),
            'recipient_id', 'ai_assistant',
            'current_sequence', v_current_seq,
            'created_at', v_created_at,
            'updated_at', v_updated_at
        );
    END IF;

    -- 3. DIRECT CONVERSATION
    BEGIN
        v_recipient_uuid := p_recipient_id::uuid;
    EXCEPTION WHEN OTHERS THEN
        SELECT id INTO v_recipient_uuid FROM public.profiles
        WHERE lower(username) = lower(p_recipient_id)
           OR hex_number = p_recipient_id
           OR normalized_username = lower(p_recipient_id)
        LIMIT 1;
    END;

    IF v_recipient_uuid IS NULL THEN
        RAISE EXCEPTION 'Recipient user not found: %', p_recipient_id;
    END IF;

    -- Block enforcement (both directions) for the DIRECT branch.
    IF public.is_blocked_between(v_user_id, v_recipient_uuid) THEN
        RAISE EXCEPTION 'blocked_by_recipient' USING ERRCODE = '42501';
    END IF;

    IF v_user_id < v_recipient_uuid THEN
        v_conv_id := 'direct_' || v_user_id::text || '_' || v_recipient_uuid::text;
    ELSE
        v_conv_id := 'direct_' || v_recipient_uuid::text || '_' || v_user_id::text;
    END IF;

    INSERT INTO public.conversations (id, type, title, created_by, current_sequence, created_at, updated_at)
    VALUES (v_conv_id, 'DIRECT', coalesce(p_title, ''), v_user_id, 0, now(), now())
    ON CONFLICT (id) DO UPDATE SET updated_at = now()
    RETURNING current_sequence, created_at, updated_at INTO v_current_seq, v_created_at, v_updated_at;

    INSERT INTO public.conversation_members (conversation_id, account_id, role)
    VALUES (v_conv_id, v_user_id, 'member')
    ON CONFLICT (conversation_id, account_id) DO NOTHING;

    INSERT INTO public.conversation_members (conversation_id, account_id, role)
    VALUES (v_conv_id, v_recipient_uuid, 'member')
    ON CONFLICT (conversation_id, account_id) DO NOTHING;

    RETURN jsonb_build_object(
        'id', v_conv_id,
        'type', 'DIRECT',
        'title', coalesce(p_title, ''),
        'recipient_id', v_recipient_uuid::text,
        'current_sequence', v_current_seq,
        'created_at', v_created_at,
        'updated_at', v_updated_at
    );
END;
$$;

REVOKE ALL ON FUNCTION public.create_or_get_conversation(TEXT, TEXT, TEXT) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.create_or_get_conversation(TEXT, TEXT, TEXT) TO authenticated;

-- ====================================================================
-- 8. send_message_idempotent (same contract + block guard)
-- ====================================================================
CREATE OR REPLACE FUNCTION public.send_message_idempotent(
    p_conversation_id TEXT,
    p_client_message_id TEXT,
    p_payload TEXT,
    p_signature TEXT DEFAULT '',
    p_type TEXT DEFAULT 'text',
    p_time_str TEXT DEFAULT '',
    p_recipient_id TEXT DEFAULT NULL,
    p_persona_id TEXT DEFAULT NULL,
    p_encryption_version INT DEFAULT 2
)
RETURNS JSONB
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
    v_sender_id UUID := auth.uid();
    v_existing_msg RECORD;
    v_new_sequence BIGINT;
    v_recipient_uuid UUID := NULL;
    v_now TIMESTAMPTZ := now();
BEGIN
    IF v_sender_id IS NULL THEN
        RAISE EXCEPTION 'Authentication required';
    END IF;

    IF p_conversation_id IS NULL OR p_client_message_id IS NULL OR p_payload IS NULL THEN
        RAISE EXCEPTION 'Invalid parameters: conversation_id, client_message_id and payload are required';
    END IF;

    -- Verify membership
    IF NOT public.is_conversation_member(p_conversation_id, v_sender_id) THEN
        RAISE EXCEPTION 'Access denied: Not a member of this conversation' USING ERRCODE = '42501';
    END IF;

    -- Block enforcement (both directions) for DIRECT conversations. Checked
    -- before locking the conversation so blocked senders cannot contend on it.
    -- AI, Saved Messages and GROUP conversations are not DIRECT and stay unaffected.
    IF EXISTS (
        SELECT 1
        FROM public.conversations c
        WHERE c.id = p_conversation_id AND c.type = 'DIRECT'
    ) AND EXISTS (
        SELECT 1
        FROM public.conversation_members cm
        WHERE cm.conversation_id = p_conversation_id
          AND cm.account_id <> v_sender_id
          AND public.is_blocked_between(v_sender_id, cm.account_id)
    ) THEN
        RAISE EXCEPTION 'blocked_by_recipient' USING ERRCODE = '42501';
    END IF;

    -- Lock conversation row to serialize sequence allocation and avoid race conditions
    SELECT current_sequence INTO v_new_sequence
    FROM public.conversations
    WHERE id = p_conversation_id
    FOR UPDATE;

    IF v_new_sequence IS NULL THEN
        RAISE EXCEPTION 'Conversation % not found', p_conversation_id;
    END IF;

    -- Check if client_message_id has already been inserted under lock
    SELECT id, sequence, status, created_at, client_message_id, sender_id, payload INTO v_existing_msg
    FROM public.messages
    WHERE conversation_id = p_conversation_id AND client_message_id = p_client_message_id;

    IF v_existing_msg.id IS NOT NULL THEN
        -- Verify that the existing message belongs to the same sender
        IF v_existing_msg.sender_id != v_sender_id THEN
            RAISE EXCEPTION 'Idempotency conflict: client_message_id was submitted by another sender' USING ERRCODE = '23505';
        END IF;

        RETURN jsonb_build_object(
            'success', true,
            'id', v_existing_msg.id,
            'message_id', v_existing_msg.id,
            'client_message_id', v_existing_msg.client_message_id,
            'sequence', v_existing_msg.sequence,
            'server_sequence', coalesce(v_existing_msg.sequence, 0),
            'conversation_id', p_conversation_id,
            'status', v_existing_msg.status,
            'idempotent', true,
            'is_duplicate', true,
            'created_at', v_existing_msg.created_at
        );
    END IF;

    v_new_sequence := coalesce(v_new_sequence, 0) + 1;

    UPDATE public.conversations
    SET current_sequence = v_new_sequence,
        updated_at = v_now
    WHERE id = p_conversation_id;

    IF p_recipient_id IS NOT NULL AND p_recipient_id != '' AND p_recipient_id != 'self' AND NOT p_recipient_id LIKE 'ai_%' THEN
        BEGIN
            v_recipient_uuid := p_recipient_id::UUID;
        EXCEPTION WHEN OTHERS THEN
            v_recipient_uuid := NULL;
        END;
    END IF;

    INSERT INTO public.messages (
        id,
        conversation_id,
        client_message_id,
        sender_id,
        recipient_id,
        payload,
        signature,
        type,
        time_str,
        encryption_version,
        persona_id,
        sequence,
        status,
        created_at
    )
    VALUES (
        p_client_message_id,
        p_conversation_id,
        p_client_message_id,
        v_sender_id,
        coalesce(v_recipient_uuid::text, p_recipient_id),
        p_payload,
        coalesce(p_signature, ''),
        coalesce(p_type, 'text'),
        coalesce(p_time_str, ''),
        coalesce(p_encryption_version, 2),
        p_persona_id,
        v_new_sequence,
        'sent',
        v_now
    )
    RETURNING id, sequence, status, created_at, client_message_id INTO v_existing_msg;

    RETURN jsonb_build_object(
        'success', true,
        'id', v_existing_msg.id,
        'message_id', v_existing_msg.id,
        'client_message_id', p_client_message_id,
        'sequence', v_new_sequence,
        'server_sequence', v_new_sequence,
        'conversation_id', p_conversation_id,
        'status', 'sent',
        'idempotent', false,
        'is_duplicate', false,
        'created_at', v_now
    );
END;
$$;

REVOKE ALL ON FUNCTION public.send_message_idempotent(TEXT, TEXT, TEXT, TEXT, TEXT, TEXT, TEXT, TEXT, INT) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.send_message_idempotent(TEXT, TEXT, TEXT, TEXT, TEXT, TEXT, TEXT, TEXT, INT) TO authenticated;

-- ====================================================================
-- 9. send-push block enforcement (same contract as 20261226000000)
-- ====================================================================
-- The edge function calls this RPC as service_role before sending a content-free
-- FCM ping. Returning FALSE for a blocked pair stops the notification (and does
-- not consume rate-limit quota); all other behavior is unchanged.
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

    IF public.is_blocked_between(p_caller, p_recipient) THEN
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

NOTIFY pgrst, 'reload schema';
