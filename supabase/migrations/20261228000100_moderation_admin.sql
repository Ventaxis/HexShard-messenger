-- ====================================================================
-- Moderation administration backend (Play UGC compliance, step 2).
-- Adds:
--   1. public.moderation_actions — append-only audit of moderator actions
--      on content_reports. Service role only: no client grants, RLS enabled
--      with no policies, so anon/authenticated cannot read or write it.
--   2. public.moderation_set_report_status(UUID, UUID, TEXT, TEXT) —
--      atomic status change + audit insert, callable only by service_role.
--
-- The moderation-admin edge function authenticates the moderator against the
-- MODERATION_ADMIN_IDS edge secret and calls this RPC with the service role
-- key. Existing content_reports RLS policies and RPCs are untouched.
-- ====================================================================

-- ====================================================================
-- 1. MODERATION AUDIT LOG
-- ====================================================================
CREATE TABLE IF NOT EXISTS public.moderation_actions (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    -- Intentionally NOT a foreign key: the audit must keep the acting admin's
    -- id even if that account is later deleted.
    admin_id UUID NOT NULL,
    report_id UUID REFERENCES public.content_reports(id) ON DELETE SET NULL,
    action TEXT NOT NULL,
    note TEXT NOT NULL DEFAULT '',
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT moderation_actions_action_check CHECK (
        action IN ('status_open', 'status_reviewed', 'status_actioned', 'status_dismissed')
    ),
    CONSTRAINT moderation_actions_note_length CHECK (char_length(note) <= 2000)
);

CREATE INDEX IF NOT EXISTS idx_moderation_actions_report_created
    ON public.moderation_actions (report_id, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_moderation_actions_admin_created
    ON public.moderation_actions (admin_id, created_at DESC);

ALTER TABLE public.moderation_actions ENABLE ROW LEVEL SECURITY;

-- service_role bypasses RLS; clients get no grants and there are no policies.
REVOKE ALL ON public.moderation_actions FROM PUBLIC, anon, authenticated;
GRANT ALL ON public.moderation_actions TO service_role;

-- ====================================================================
-- 2. ATOMIC STATUS CHANGE + AUDIT INSERT
-- ====================================================================
CREATE OR REPLACE FUNCTION public.moderation_set_report_status(
    p_report_id UUID,
    p_admin_id UUID,
    p_status TEXT,
    p_note TEXT DEFAULT ''
)
RETURNS JSONB
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
    v_status TEXT := lower(btrim(coalesce(p_status, '')));
    v_note TEXT := btrim(coalesce(p_note, ''));
    v_report public.content_reports%ROWTYPE;
    v_action_id UUID;
BEGIN
    -- Only the moderation-admin edge function (service role) may moderate.
    -- auth.role() reads both the legacy request.jwt.claim.role GUC and the
    -- newer request.jwt.claims JSON, so the guard holds across PostgREST
    -- versions.
    IF auth.role() IS DISTINCT FROM 'service_role' THEN
        RAISE EXCEPTION 'service role only' USING ERRCODE = '42501';
    END IF;

    IF p_report_id IS NULL THEN
        RAISE EXCEPTION 'invalid report id' USING ERRCODE = '22023';
    END IF;
    IF p_admin_id IS NULL THEN
        RAISE EXCEPTION 'invalid admin id' USING ERRCODE = '22023';
    END IF;
    IF v_status NOT IN ('open', 'reviewed', 'actioned', 'dismissed') THEN
        RAISE EXCEPTION 'invalid status' USING ERRCODE = '22023';
    END IF;
    IF char_length(v_note) > 2000 THEN
        RAISE EXCEPTION 'note is too long' USING ERRCODE = '22023';
    END IF;

    -- Row lock serialises concurrent moderators editing the same report so the
    -- audit trail records a deterministic order of transitions.
    SELECT * INTO v_report
    FROM public.content_reports
    WHERE id = p_report_id
    FOR UPDATE;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'report not found' USING ERRCODE = 'P0002';
    END IF;

    UPDATE public.content_reports
    SET status = v_status
    WHERE id = p_report_id;

    INSERT INTO public.moderation_actions (admin_id, report_id, action, note)
    VALUES (p_admin_id, p_report_id, 'status_' || v_status, v_note)
    RETURNING id INTO v_action_id;

    RETURN jsonb_build_object(
        'report', jsonb_build_object(
            'id', v_report.id,
            'reporter_id', v_report.reporter_id,
            'target_user_id', v_report.target_user_id,
            'message_id', v_report.message_id,
            'reason', v_report.reason,
            'details', v_report.details,
            'status', v_status,
            'created_at', v_report.created_at
        ),
        'previous_status', v_report.status,
        'action_id', v_action_id
    );
END;
$$;

REVOKE ALL ON FUNCTION public.moderation_set_report_status(UUID, UUID, TEXT, TEXT) FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.moderation_set_report_status(UUID, UUID, TEXT, TEXT) TO service_role;

NOTIFY pgrst, 'reload schema';
