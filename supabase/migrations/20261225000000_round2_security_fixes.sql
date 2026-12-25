-- Round-2 security fixes (2026-12-25): forward migration converging production
-- with repository invariants that were still missing there.

-- ---------------------------------------------------------------------------
-- 1. Reserved usernames registry was absent in production (migration 20261108
--    had never been applied): brand/system names could be claimed through the
--    public profiles API and update-username failed with lookup_failed for
--    every rename because the table did not exist.
-- ---------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS public.reserved_usernames (
    username     TEXT PRIMARY KEY,
    reserved_for UUID REFERENCES auth.users(id) ON DELETE CASCADE,
    reason       TEXT NOT NULL DEFAULT 'brand',
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now()
);

ALTER TABLE public.reserved_usernames ENABLE ROW LEVEL SECURITY;
REVOKE ALL ON public.reserved_usernames FROM PUBLIC, anon, authenticated;
GRANT ALL ON public.reserved_usernames TO service_role;

INSERT INTO public.reserved_usernames (username, reason) VALUES
    ('ventaxis', 'brand'), ('ventaxisai', 'brand'), ('ventaxis_ai', 'brand'),
    ('hexagon', 'brand'), ('hexagonai', 'brand'), ('hexagon_ai', 'brand'),
    ('hexshard', 'brand'), ('hexshardai', 'brand'), ('hexshard_ai', 'brand'),
    ('ventaxiscorp', 'brand'), ('ventaxis_corp', 'brand'),
    ('support', 'system'), ('help', 'system'), ('security', 'system'),
    ('admin', 'system'), ('administrator', 'system'), ('moderator', 'system'),
    ('root', 'system'), ('system', 'system'), ('official', 'system'),
    ('staff', 'system'), ('team', 'system'), ('corp', 'system'),
    ('ai', 'system'), ('ai_assistant', 'system'), ('bot', 'system'),
    ('noreply', 'system'), ('admin_hexshard', 'system')
ON CONFLICT (username) DO NOTHING;

CREATE OR REPLACE FUNCTION public.admin_assign_reserved_username(
    p_username TEXT,
    p_account_id UUID
) RETURNS TEXT
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
BEGIN
    IF current_setting('request.jwt.claim.role', true) IS DISTINCT FROM 'service_role' THEN
        RAISE EXCEPTION 'service role only';
    END IF;
    IF p_username IS NULL OR p_username !~ '^[a-z0-9_]{3,30}$' THEN
        RAISE EXCEPTION 'invalid username format';
    END IF;
    INSERT INTO public.reserved_usernames (username, reserved_for, reason)
    VALUES (lower(p_username), p_account_id, 'owner-grant')
    ON CONFLICT (username) DO UPDATE SET reserved_for = EXCLUDED.reserved_for;
    RETURN lower(p_username) || ' reserved for ' || p_account_id::text;
END;
$$;
REVOKE ALL ON FUNCTION public.admin_assign_reserved_username(TEXT, UUID) FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.admin_assign_reserved_username(TEXT, UUID) TO service_role;

CREATE OR REPLACE FUNCTION public.enforce_reserved_usernames()
RETURNS TRIGGER
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
    v_reserved_for UUID;
    v_found BOOLEAN := false;
BEGIN
    -- Edge functions / operator SQL run as service_role/postgres and perform
    -- their own validation (update-username checks the grant table itself).
    IF current_user NOT IN ('authenticated', 'anon') THEN
        RETURN NEW;
    END IF;

    SELECT reserved_for INTO v_reserved_for
    FROM public.reserved_usernames
    WHERE username = lower(COALESCE(NEW.username, ''))
       OR username = lower(COALESCE(NEW.normalized_username, ''))
    LIMIT 1;
    v_found := FOUND;

    -- NULL reserved_for means brand/system seed (reserved for nobody).
    IF v_found AND (v_reserved_for IS NULL OR v_reserved_for IS DISTINCT FROM auth.uid()) THEN
        RAISE EXCEPTION 'username is reserved by the operator' USING ERRCODE = '23505';
    END IF;
    RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS trg_enforce_reserved_usernames ON public.profiles;
CREATE TRIGGER trg_enforce_reserved_usernames
    BEFORE INSERT OR UPDATE OF username, normalized_username ON public.profiles
    FOR EACH ROW EXECUTE FUNCTION public.enforce_reserved_usernames();

-- ---------------------------------------------------------------------------
-- 2. Conversation identity/sequence immutability for direct client updates.
--    Any member could PATCH /conversations and flip type='DIRECT' (bypassing
--    the group owner/admin delete check) or reset current_sequence.
--    SECURITY DEFINER RPCs run as their owner and are not restricted here.
-- ---------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION public.protect_conversation_immutability()
RETURNS TRIGGER
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
BEGIN
    IF current_user IN ('authenticated', 'anon') THEN
        IF NEW.id IS DISTINCT FROM OLD.id
           OR NEW.type IS DISTINCT FROM OLD.type
           OR NEW.created_by IS DISTINCT FROM OLD.created_by
           OR NEW.created_at IS DISTINCT FROM OLD.created_at
           OR NEW.current_sequence IS DISTINCT FROM OLD.current_sequence
           OR NEW.participant1 IS DISTINCT FROM OLD.participant1
           OR NEW.participant2 IS DISTINCT FROM OLD.participant2 THEN
            RAISE EXCEPTION 'Conversation identity/sequence columns cannot be modified directly'
                USING ERRCODE = '42501';
        END IF;
    END IF;
    RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS trg_protect_conversation_immutability ON public.conversations;
CREATE TRIGGER trg_protect_conversation_immutability
    BEFORE UPDATE ON public.conversations
    FOR EACH ROW EXECUTE FUNCTION public.protect_conversation_immutability();

-- ---------------------------------------------------------------------------
-- 3. Attachments: a conversation member could insert a row pointing at another
--    user's Storage object in the same conversation; delete-account then removed
--    objects by storage_path and destroyed the other user's file. Paths must stay
--    inside their own conversation folder and be unique.
-- ---------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION public.validate_attachment_storage_path()
RETURNS TRIGGER
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
BEGIN
    IF NEW.storage_path IS NULL
       OR NEW.conversation_id IS NULL
       OR left(NEW.storage_path, length(NEW.conversation_id) + 1) <> (NEW.conversation_id || '/')
       OR position('..' IN NEW.storage_path) > 0 THEN
        RAISE EXCEPTION 'Invalid attachment storage_path' USING ERRCODE = '22023';
    END IF;
    RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS trg_validate_attachment_storage_path ON public.attachments;
CREATE TRIGGER trg_validate_attachment_storage_path
    BEFORE INSERT OR UPDATE OF storage_path, conversation_id ON public.attachments
    FOR EACH ROW EXECUTE FUNCTION public.validate_attachment_storage_path();

CREATE UNIQUE INDEX IF NOT EXISTS uq_attachments_storage_path
    ON public.attachments (storage_path);

-- ---------------------------------------------------------------------------
-- 4. Server-side normalization: client-supplied encryption_version=0 must not
--    mark a normal DM/group message as plaintext. AI transcripts (ai_*) and the
--    server-seeded Saved Messages welcome (self_* + init_*) stay as seeded.
-- ---------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION public.normalize_message_encryption_version()
RETURNS TRIGGER
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
BEGIN
    IF NEW.encryption_version IS NOT NULL AND NEW.encryption_version <= 0 THEN
        IF COALESCE(NEW.conversation_id, '') NOT LIKE 'ai\_%' ESCAPE '\'
           AND NOT (COALESCE(NEW.conversation_id, '') LIKE 'self\_%' ESCAPE '\'
                    AND COALESCE(NEW.client_message_id, '') LIKE 'init\_%' ESCAPE '\') THEN
            NEW.encryption_version := 3;
        END IF;
    END IF;
    RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS trg_normalize_message_encryption_version ON public.messages;
CREATE TRIGGER trg_normalize_message_encryption_version
    BEFORE INSERT ON public.messages
    FOR EACH ROW EXECUTE FUNCTION public.normalize_message_encryption_version();

NOTIFY pgrst, 'reload schema';
