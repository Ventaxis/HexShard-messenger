-- Fix profile QR share-token RPCs: pgcrypto lives in the `extensions` schema on
-- Supabase, but these SECURITY DEFINER functions pin `search_path = public, pg_temp`,
-- so gen_random_bytes()/digest() resolved to nothing and the QR dialog failed with
-- "could not create QR code". Add extensions to the search_path and qualify calls.
CREATE OR REPLACE FUNCTION public.create_profile_share_token(
    p_expires_in_days INT DEFAULT 7
)
RETURNS JSONB
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, extensions, pg_temp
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

    v_days := LEAST(GREATEST(COALESCE(p_expires_in_days, 7), 1), 30);

    UPDATE public.profile_share_tokens
    SET revoked_at = now()
    WHERE account_id = v_user_id AND revoked_at IS NULL;

    v_raw_token := encode(extensions.gen_random_bytes(32), 'hex');
    v_token_hash := encode(extensions.digest(v_raw_token, 'sha256'), 'hex');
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

CREATE OR REPLACE FUNCTION public.resolve_profile_share_token(
    p_token TEXT
)
RETURNS JSONB
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, extensions, pg_temp
AS $$
DECLARE
    v_caller_id UUID := auth.uid();
    v_clean_token TEXT := trim(COALESCE(p_token, ''));
    v_token_hash TEXT;
    v_account_id UUID;
    v_expires_at TIMESTAMPTZ;
    v_revoked_at TIMESTAMPTZ;
    v_username TEXT;
    v_avatar_url TEXT;
    v_bg_path TEXT;
    v_bg_type TEXT;
    v_hex_number TEXT;
    v_public_key TEXT;
    v_key_version INT;
BEGIN
    IF v_caller_id IS NULL THEN
        RAISE EXCEPTION 'Unauthorized: User authentication required' USING ERRCODE = '42501';
    END IF;

    IF v_clean_token = '' OR char_length(v_clean_token) < 32 OR char_length(v_clean_token) > 128 THEN
        RETURN jsonb_build_object('found', false, 'reason', 'invalid_token_format');
    END IF;

    v_token_hash := encode(extensions.digest(v_clean_token, 'sha256'), 'hex');

    SELECT account_id, expires_at, revoked_at INTO v_account_id, v_expires_at, v_revoked_at
    FROM public.profile_share_tokens
    WHERE token_hash = v_token_hash
    LIMIT 1;

    IF v_account_id IS NULL OR v_revoked_at IS NOT NULL OR v_expires_at <= now() THEN
        RETURN jsonb_build_object('found', false, 'reason', 'token_not_found_or_expired');
    END IF;

    UPDATE public.profile_share_tokens
    SET last_used_at = now()
    WHERE token_hash = v_token_hash;

    SELECT
        p.username,
        COALESCE(p.avatar_url, ''),
        COALESCE(p.profile_background_path, ''),
        COALESCE(p.profile_background_type, '')
    INTO v_username, v_avatar_url, v_bg_path, v_bg_type
    FROM public.profiles p
    WHERE p.id = v_account_id;

    IF v_username IS NULL THEN
        RETURN jsonb_build_object('found', false, 'reason', 'user_not_found');
    END IF;

    SELECT COALESCE(hn.formatted, hn.number, '')
    INTO v_hex_number
    FROM public.hex_numbers hn
    WHERE hn.owner_id = v_account_id AND hn.status = 'active'
    LIMIT 1;

    SELECT COALESCE(adk.public_key, ''), COALESCE(adk.key_version, 1)
    INTO v_public_key, v_key_version
    FROM public.active_device_keys adk
    WHERE adk.account_id = v_account_id
    ORDER BY adk.key_version DESC
    LIMIT 1;

    IF v_public_key IS NULL OR v_public_key = '' THEN
        SELECT COALESCE(p.public_key, '') INTO v_public_key
        FROM public.profiles p
        WHERE p.id = v_account_id;
        v_key_version := 1;
    END IF;

    RETURN jsonb_build_object(
        'found', true,
        'user_id', v_account_id,
        'username', v_username,
        'avatar_url', COALESCE(v_avatar_url, ''),
        'profile_background_path', COALESCE(v_bg_path, ''),
        'profile_background_type', COALESCE(v_bg_type, ''),
        'hex_number', COALESCE(v_hex_number, ''),
        'public_key', COALESCE(v_public_key, ''),
        'key_version', COALESCE(v_key_version, 1)
    );
END;
$$;
GRANT EXECUTE ON FUNCTION public.resolve_profile_share_token(TEXT) TO authenticated;
