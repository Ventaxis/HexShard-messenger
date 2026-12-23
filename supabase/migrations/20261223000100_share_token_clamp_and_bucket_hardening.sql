-- Round-1 review follow-ups that need no client change:
-- 1. Clamp profile share-token expiry server-side (client clamp is not authoritative).
-- 2. Remove image/svg+xml from the avatars bucket mime allowlist (no in-app SVG renderer).
-- 3. Lock down hex_numbers_quarantine (was created without RLS/REVOKE in migrations).

CREATE OR REPLACE FUNCTION public.create_profile_share_token(
    p_expires_in_days INT DEFAULT 7
)
RETURNS JSONB
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
    v_user_id UUID := auth.uid();
    v_raw_token TEXT;
    v_token_hash TEXT;
    v_expires_at TIMESTAMPTZ;
    v_days INT;
BEGIN
    IF v_user_id IS NULL THEN
        RAISE EXCEPTION 'Unauthorized: User authentication required' USING ERRCODE = '42501';
    END IF;

    -- NV-09: keep share-token lifetime within 1..30 days regardless of caller input.
    v_days := LEAST(GREATEST(COALESCE(p_expires_in_days, 7), 1), 30);

    UPDATE public.profile_share_tokens
    SET revoked_at = now()
    WHERE account_id = v_user_id AND revoked_at IS NULL;

    v_raw_token := encode(gen_random_bytes(32), 'hex');
    v_token_hash := encode(digest(v_raw_token, 'sha256'), 'hex');
    v_expires_at := now() + (v_days || ' days')::interval;

    INSERT INTO public.profile_share_tokens (
        account_id,
        token_hash,
        expires_at
    ) VALUES (
        v_user_id,
        v_token_hash,
        v_expires_at
    );

    RETURN jsonb_build_object(
        'success', true,
        'token', v_raw_token,
        'expires_at', v_expires_at
    );
END;
$$;
GRANT EXECUTE ON FUNCTION public.create_profile_share_token(INT) TO authenticated;

UPDATE storage.buckets
SET allowed_mime_types = ARRAY[
    'image/jpeg', 'image/png', 'image/webp', 'image/gif',
    'image/bmp', 'image/heic', 'image/heif', 'image/avif'
]
WHERE id = 'avatars';

DO $$
BEGIN
    IF to_regclass('public.hex_numbers_quarantine') IS NOT NULL THEN
        EXECUTE 'ALTER TABLE public.hex_numbers_quarantine ENABLE ROW LEVEL SECURITY';
        EXECUTE 'REVOKE ALL ON public.hex_numbers_quarantine FROM PUBLIC, anon, authenticated';
        EXECUTE 'GRANT ALL ON public.hex_numbers_quarantine TO service_role';
    END IF;
END $$;
