-- ====================================================================
-- Blocked users list (Settings → Blocked).
-- Adds public.list_blocked_users(): returns only the caller's own blocks
-- joined with the public profile fields needed to render the list.
--
-- Why SECURITY DEFINER: the join reads public.profiles, whose RLS is not
-- guaranteed to expose arbitrary rows; the function never widens what a
-- caller can see because the WHERE clause is pinned to auth.uid().
-- No new table/policy is needed — public.blocked_users already has
-- owner-only RLS (blocked_users_select_own) for direct PostgREST reads,
-- which is what the client uses for the single-pair isBlockedByMe check.
-- ====================================================================

CREATE OR REPLACE FUNCTION public.list_blocked_users()
RETURNS TABLE (
    blocked_id UUID,
    display_name TEXT,
    username TEXT,
    blocked_at TIMESTAMPTZ
)
LANGUAGE plpgsql
STABLE
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
    v_uid UUID := auth.uid();
BEGIN
    IF v_uid IS NULL THEN
        RAISE EXCEPTION 'authentication required' USING ERRCODE = '42501';
    END IF;

    -- Table-qualified columns avoid any ambiguity with the RETURNS TABLE
    -- output variables of the same name.
    RETURN QUERY
    SELECT b.blocked_id,
           p.display_name,
           p.username,
           b.created_at
    FROM public.blocked_users b
    LEFT JOIN public.profiles p ON p.id = b.blocked_id
    WHERE b.blocker_id = v_uid
    ORDER BY b.created_at DESC;
END;
$$;

REVOKE ALL ON FUNCTION public.list_blocked_users() FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.list_blocked_users() TO authenticated;

COMMENT ON FUNCTION public.list_blocked_users() IS
    'Lists users blocked by auth.uid() with public profile labels (blocked_users_select_own scope).';

NOTIFY pgrst, 'reload schema';
