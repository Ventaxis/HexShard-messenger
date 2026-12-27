-- ====================================================================
-- Report a specific message (p_message_id validation).
--
-- 20261227000000_block_report.sql added content_reports.message_id and the
-- report_user(p_target, p_reason, p_details, p_message_id) RPC, but the RPC
-- accepted any message id (and the client always sent NULL). This migration
-- makes p_message_id server-validated:
--
--   1. public.is_reportable_message(message_id, reporter, target) helper
--      (SECURITY DEFINER, internal: not callable by PUBLIC/anon/authenticated).
--      A message is reportable when ALL of the following hold:
--        - the row exists in public.messages (messages.id is opaque TEXT; new
--          sends use the client 43-char base64url idempotency key, legacy
--          rows may have other text ids — no UUID assumption is made);
--        - messages.sender_id = target (no reporting your own message and no
--          attaching a third party's message to a report about someone else);
--        - conversations.type = 'DIRECT';
--        - both reporter and target are rows in conversation_members for that
--          conversation (reporter must actually see the message via RLS and
--          share the chat with the target).
--      GROUP/AI/SAVED_MESSAGES conversations are rejected for now: block/report
--      scope is direct chats, and AI/Saved Messages have no other member.
--      If GROUP message reporting is added later, relax the type/member check
--      in this single helper.
--
--   2. public.report_user keeps the exact same signature, defaults, rate
--      limit (10/rolling hour, advisory lock on reporter), normalization and
--      return shape ({reported:true,id}). It calls the helper only when
--      p_message_id is non-empty after trim and rejects every failure with
--      the same 'invalid message' / ERRCODE '22023' (no existence/membership
--      oracle; message ids are unguessable anyway). Invalid input is rejected
--      before the rate-limit lock/count, so it never consumes quota.
--
--   3. public.guard_content_report_insert (BEFORE INSERT trigger) re-checks
--      the same rule for direct PostgREST inserts into content_reports.
--      That table grants INSERT to authenticated with an owner-only policy,
--      so without this a client could bypass report_user and attach an
--      arbitrary message_id. All previous trigger behavior (server-side
--      reporter_id/status/created_at normalization and the hourly quota) is
--      preserved. Validation is skipped when auth.uid() IS NULL (service_role
--      / admin tooling), matching the existing trigger guard.
--
-- ACL: the RPC keeps EXECUTE for authenticated only; the internal helper is
-- executable by the owner (used by the SECURITY DEFINER RPC/trigger) and
-- service_role only.
-- ====================================================================

-- ====================================================================
-- 1. REPORTABLE MESSAGE HELPER
-- ====================================================================
CREATE OR REPLACE FUNCTION public.is_reportable_message(
    p_message_id TEXT,
    p_reporter UUID,
    p_target UUID
)
RETURNS BOOLEAN
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
    SELECT p_message_id IS NOT NULL
       AND p_reporter IS NOT NULL
       AND p_target IS NOT NULL
       AND p_reporter <> p_target
       AND EXISTS (
           SELECT 1
           FROM public.messages m
           JOIN public.conversations c
             ON c.id = m.conversation_id
           WHERE m.id = p_message_id
             AND m.sender_id = p_target
             AND c.type = 'DIRECT'
             AND EXISTS (
                 SELECT 1
                 FROM public.conversation_members cm
                 WHERE cm.conversation_id = m.conversation_id
                   AND cm.account_id = p_reporter
             )
             AND EXISTS (
                 SELECT 1
                 FROM public.conversation_members cm
                 WHERE cm.conversation_id = m.conversation_id
                   AND cm.account_id = p_target
             )
       );
$$;

REVOKE ALL ON FUNCTION public.is_reportable_message(TEXT, UUID, UUID) FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.is_reportable_message(TEXT, UUID, UUID) TO service_role;

-- ====================================================================
-- 2. report_user (same signature/contract + p_message_id validation)
-- ====================================================================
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
    IF v_message_id IS NOT NULL THEN
        IF char_length(v_message_id) > 128 THEN
            RAISE EXCEPTION 'message id is too long' USING ERRCODE = '22023';
        END IF;

        -- Message must exist, be sent by the reported target in a DIRECT
        -- conversation shared with the reporter. One uniform error for every
        -- failure so the RPC reveals nothing about other users' messages.
        IF NOT public.is_reportable_message(v_message_id, v_uid, p_target) THEN
            RAISE EXCEPTION 'invalid message' USING ERRCODE = '22023';
        END IF;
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
-- 3. guard_content_report_insert (same logic + message validation for
--    direct PostgREST inserts)
-- ====================================================================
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

        -- Mirror report_user's validation: a direct insert must not be able to
        -- attach an arbitrary/foreign message_id to a report.
        IF NEW.message_id IS NOT NULL THEN
            IF NEW.target_user_id IS NULL
               OR NOT public.is_reportable_message(NEW.message_id, auth.uid(), NEW.target_user_id) THEN
                RAISE EXCEPTION 'invalid message' USING ERRCODE = '22023';
            END IF;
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

NOTIFY pgrst, 'reload schema';
