-- Keep the workspace owner out of the delegated sub-user administration list.
CREATE OR REPLACE FUNCTION public.list_manageable_workspace_members(p_workspace uuid)
RETURNS TABLE(
  user_id uuid,
  display_name text,
  email text,
  grants jsonb
)
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path TO ''
AS $function$
DECLARE
  v_is_owner boolean;
  v_manageable_warehouse_ids uuid[];
BEGIN
  IF auth.uid() IS NULL THEN
    RAISE EXCEPTION 'AUTH_REQUIRED';
  END IF;
  IF NOT private.is_workspace_member(p_workspace) THEN
    RAISE EXCEPTION 'NOT_WORKSPACE_MEMBER';
  END IF;

  v_is_owner := private.is_workspace_owner(p_workspace);
  IF NOT v_is_owner THEN
    SELECT array_agg(wm.warehouse_id)
      INTO v_manageable_warehouse_ids
      FROM public.warehouse_memberships wm
      JOIN public.warehouses w ON w.id = wm.warehouse_id
     WHERE w.workspace_id = p_workspace
       AND wm.user_id = auth.uid()
       AND COALESCE((wm.permissions ->> 'canView')::boolean, false)
       AND COALESCE((wm.permissions ->> 'canManageSubDevicePermissions')::boolean, false);
    IF COALESCE(cardinality(v_manageable_warehouse_ids), 0) = 0 THEN
      RAISE EXCEPTION 'PERMISSION_MANAGEMENT_NOT_GRANTED';
    END IF;
  END IF;

  RETURN QUERY
  SELECT
    member.user_id,
    CASE
      WHEN member.user_id = auth.uid() THEN COALESCE(NULLIF(member.display_name, ''), 'حسابي')
      ELSE COALESCE(NULLIF(member.display_name, ''), NULLIF(member.email, ''), 'مستخدم فرعي')
    END AS display_name,
    COALESCE(member.email, '') AS email,
    COALESCE((
      SELECT jsonb_agg(
        jsonb_build_object(
          'warehouse_id', warehouse.id,
          'local_id', warehouse.local_id,
          'warehouse_name', warehouse.name,
          'permissions', COALESCE(target_grant.permissions, '{}'::jsonb)
        )
        ORDER BY warehouse.local_id
      )
      FROM public.warehouses warehouse
      LEFT JOIN public.warehouse_memberships target_grant
        ON target_grant.warehouse_id = warehouse.id
       AND target_grant.user_id = member.user_id
      WHERE warehouse.workspace_id = p_workspace
        AND (v_is_owner OR warehouse.id = ANY(v_manageable_warehouse_ids))
    ), '[]'::jsonb) AS grants
  FROM public.workspace_members member
  WHERE member.workspace_id = p_workspace
    AND member.is_active
    AND COALESCE(member.role, '') <> 'OWNER'
  ORDER BY member.user_id;

END;
$function$;

REVOKE ALL ON FUNCTION public.save_warehouse_permissions(uuid, uuid, jsonb) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.list_manageable_workspace_members(uuid) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.save_warehouse_permissions(uuid, uuid, jsonb) TO authenticated;
GRANT EXECUTE ON FUNCTION public.list_manageable_workspace_members(uuid) TO authenticated;