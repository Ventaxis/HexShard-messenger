-- ====================================================================
-- GROUP chat block enforcement (minimal, server-authoritative).
--
-- Semantics for GROUP conversations (type = 'GROUP'):
--   A sender who has been blocked by ANY current member of the group
--   cannot add a message to that group. The check is directional:
--   blocked_users.blocker_id is a member of the group and
--   blocked_users.blocked_id is the sender. The blocker keeps writing in the
--   group normally; the blocked user is stopped.
--
-- Why deny-send instead of hiding rows with a SELECT RLS policy:
--   RLS on messages_member_select would hide rows per viewer and create gaps
--   in per-conversation sequence catch-up (SyncManager fetch loops / wrong
--   maxSeq), unread counters and last_message previews. It would also need
--   changes in SECURITY DEFINER conversation RPCs and would risk regressing
--   DIRECT chats. Deny-send keeps the message log, sequences and cursors
--   intact for every viewer and leaves DIRECT semantics untouched.
--
-- Existing DIRECT behavior from 20261227000000_block_report.sql is preserved:
--   enforce_message_block() and send_message_idempotent() now also check GROUP,
--   while is_blocked_between() (symmetric) stays DIRECT-only.
--
-- No table or RLS policy changes: messages_member_select/insert/update remain
-- untouched. The BEFORE INSERT OR UPDATE trigger closes the direct PostgREST
-- INSERT bypass, and the RPC check fails before locking the conversation.
-- ====================================================================

-- ====================================================================
-- 1. GROUP block helper (directional, GROUP only)
-- ====================================================================
-- True when p_conversation_id is a GROUP and at least one current member of
-- that conversation has a blocked_users row blocking p_sender_id.
-- SECURITY DEFINER so the trigger/RPC can read blocked_users (whose RLS only
-- exposes a caller's own blocks) and conversation_members consistently.
CREATE OR REPLACE FUNCTION public.is_blocked_in_group(
    p_conversation_id TEXT,
    p_sender_id UUID
)
RETURNS BOOLEAN
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
    SELECT p_conversation_id IS NOT NULL
       AND p_sender_id IS NOT NULL
       AND EXISTS (
           SELECT 1
           FROM public.conversations c
           JOIN public.conversation_members cm
             ON cm.conversation_id = c.id
           JOIN public.blocked_users b
             ON b.blocker_id = cm.account_id
           WHERE c.id = p_conversation_id
             AND c.type = 'GROUP'
             AND cm.account_id <> p_sender_id
             AND b.blocked_id = p_sender_id
       );
$$;

-- Internal helper only: both callers are SECURITY DEFINER functions owned by
-- the migration role, so authenticated does not need direct EXECUTE.
REVOKE ALL ON FUNCTION public.is_blocked_in_group(TEXT, UUID) FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.is_blocked_in_group(TEXT, UUID) TO service_role;

COMMENT ON FUNCTION public.is_blocked_in_group(TEXT, UUID) IS
    'TRUE when a GROUP conversation has a current member who blocked the sender (directional deny-send).';

-- ====================================================================
-- 2. Message trigger: DIRECT (unchanged) + GROUP (new)
-- ====================================================================
-- Closes the direct-PostgREST bypass for both DM and GROUP inserts, and keeps
-- guarding content-changing UPDATEs (read receipts/status updates still pass
-- because they do not touch payload/signature/type/is_deleted/recipient/
-- conversation/sender).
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

    -- DIRECT: symmetric block, unchanged from 20261227000000_block_report.sql.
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

    -- GROUP: a sender blocked by any current group member cannot post.
    IF public.is_blocked_in_group(NEW.conversation_id, NEW.sender_id) THEN
        RAISE EXCEPTION 'blocked_in_group' USING ERRCODE = '42501';
    END IF;

    RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS trg_enforce_message_block ON public.messages;
CREATE TRIGGER trg_enforce_message_block
    BEFORE INSERT OR UPDATE ON public.messages
    FOR EACH ROW EXECUTE FUNCTION public.enforce_message_block();

-- ====================================================================
-- 3. send_message_idempotent (same signature/contract + GROUP guard)
-- ====================================================================
-- Signature is identical to production (TEXT x 8, INT). The GROUP check runs
-- before the conversation row lock so a blocked sender cannot contend on the
-- sequence allocator; the trigger remains the second line of defense for
-- direct PostgREST writes.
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

    -- GROUP enforcement: if any current group member blocked the sender, the
    -- sender cannot write in this group. Directional: the blocker is not
    -- silenced. Checked before the lock for the same reason as DIRECT.
    IF public.is_blocked_in_group(p_conversation_id, v_sender_id) THEN
        RAISE EXCEPTION 'blocked_in_group' USING ERRCODE = '42501';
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

NOTIFY pgrst, 'reload schema';
