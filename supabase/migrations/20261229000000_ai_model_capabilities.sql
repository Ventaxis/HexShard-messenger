-- AI model reasoning capabilities.
--
-- The ai-models edge function probes the configured LLM provider (one baseline
-- request plus one request per reasoning_effort level: low / medium / high for
-- every model in the configured chains) at most once per 5 hours and upserts
-- the result here. The app reads this map through the ai-models endpoint and
-- only offers levels the selected persona's model actually accepts; the
-- ai-assistant function uses the same rows to apply user overrides strictly.
--
-- Access:
--   * authenticated: SELECT only (model names + reasoning levels are public
--     configuration, not PII);
--   * service_role: full access (probe writes rows, claims the probe slot);
--   * anon / PUBLIC: nothing.
-- ====================================================================

CREATE TABLE IF NOT EXISTS public.ai_model_capabilities (
    model TEXT PRIMARY KEY,
    -- Empty array = the model accepts no reasoning_effort (auto only).
    reasoning_levels TEXT[] NOT NULL DEFAULT '{}',
    available BOOLEAN NOT NULL DEFAULT TRUE,
    provider_url TEXT NOT NULL DEFAULT '',
    probed_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    probe_error TEXT NULL,
    CONSTRAINT ai_model_capabilities_model_length CHECK (char_length(btrim(model)) BETWEEN 1 AND 200),
    CONSTRAINT ai_model_capabilities_levels_check CHECK (
        reasoning_levels <@ ARRAY['low', 'medium', 'high']::TEXT[]
    )
);

ALTER TABLE public.ai_model_capabilities ENABLE ROW LEVEL SECURITY;

REVOKE ALL ON public.ai_model_capabilities FROM PUBLIC, anon, authenticated;
GRANT SELECT ON public.ai_model_capabilities TO authenticated;
GRANT ALL ON public.ai_model_capabilities TO service_role;

DROP POLICY IF EXISTS "ai_model_capabilities_read_all" ON public.ai_model_capabilities;
CREATE POLICY "ai_model_capabilities_read_all"
    ON public.ai_model_capabilities FOR SELECT
    TO authenticated
    USING (TRUE);

COMMENT ON TABLE public.ai_model_capabilities IS
    'Per-model supported reasoning_effort levels; refreshed at most every 5 hours by the ai-models edge function probe.';

-- Single-row probe state: atomically claims the 5-hour probe slot.
CREATE TABLE IF NOT EXISTS public.ai_model_probe_state (
    id SMALLINT PRIMARY KEY DEFAULT 1 CHECK (id = 1),
    last_started_at TIMESTAMPTZ NULL,
    last_finished_at TIMESTAMPTZ NULL
);

ALTER TABLE public.ai_model_probe_state ENABLE ROW LEVEL SECURITY;

REVOKE ALL ON public.ai_model_probe_state FROM PUBLIC, anon, authenticated;
GRANT ALL ON public.ai_model_probe_state TO service_role;

INSERT INTO public.ai_model_probe_state (id)
VALUES (1)
ON CONFLICT (id) DO NOTHING;

-- Returns TRUE only to the caller that may start a probe (at most once per
-- p_ttl_seconds, default 5 hours). service_role only.
CREATE OR REPLACE FUNCTION public.ai_model_probe_claim(p_ttl_seconds INTEGER DEFAULT 18000)
RETURNS BOOLEAN
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
    v_now TIMESTAMPTZ := now();
    v_ttl INTEGER := COALESCE(NULLIF(p_ttl_seconds, 0), 18000);
BEGIN
    IF auth.role() IS DISTINCT FROM 'service_role' THEN
        RAISE EXCEPTION 'service role only' USING ERRCODE = '42501';
    END IF;
    IF v_ttl < 60 THEN
        v_ttl := 60;
    END IF;

    UPDATE public.ai_model_probe_state
       SET last_started_at = v_now
     WHERE id = 1
       AND (last_started_at IS NULL OR last_started_at < v_now - make_interval(secs => v_ttl));

    RETURN FOUND;
END;
$$;

REVOKE ALL ON FUNCTION public.ai_model_probe_claim(INTEGER) FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.ai_model_probe_claim(INTEGER) TO service_role;

COMMENT ON FUNCTION public.ai_model_probe_claim(INTEGER) IS
    'Atomically claims the AI capability probe slot (service_role only); TRUE when a probe may start.';

NOTIFY pgrst, 'reload schema';
