-- Ensure entity snapshot events are addressed to the same active devices as voucher events.
-- This delivers warehouse/item deletion tombstones and the matching audit/notification events
-- to the owner and every active member with canView on at least one affected warehouse.
DO $migration$
DECLARE
  v_def text;
  v_pos integer;
  v_injection text := $receipts$
  INSERT INTO public.operation_device_receipts(
    workspace_id, operation_id, target_device_id, target_user_id, status
  )
  SELECT DISTINCT p_workspace, v_operation_id, d.id, d.user_id, 'PENDING'
  FROM public.devices d
  WHERE d.workspace_id = p_workspace
    AND d.user_id <> auth.uid()
    AND NOT d.is_revoked
    AND (
      d.user_id = (
        SELECT w.owner_user_id FROM public.workspaces w WHERE w.id = p_workspace
      )
      OR EXISTS (
        SELECT 1
        FROM public.warehouse_memberships wm
        JOIN public.warehouses w ON w.id = wm.warehouse_id
        WHERE wm.user_id = d.user_id
          AND (
            (
              wm.warehouse_id = ANY(COALESCE(p_warehouse_ids, '{}'::uuid[]))
              AND COALESCE((wm.permissions ->> 'canView')::boolean, false)
            )
            OR (
              upper(trim(COALESCE(p_operation_type, ''))) IN
                ('ADD_OR_MANAGE_CATALOG','EDIT_CATALOG_ITEMS','DELETE_ITEM','ITEM_DELETE')
              AND w.workspace_id = p_workspace
              AND COALESCE((wm.permissions ->> 'canView')::boolean, false)
            )
          )
      )
    )
  ON CONFLICT DO NOTHING;

$receipts$;
BEGIN
  v_def := pg_get_functiondef(
    'public.push_cloud_entity_snapshot(uuid,uuid,uuid,text,uuid[],text,text,jsonb)'::regprocedure
  );
  IF position('INSERT INTO public.operation_device_receipts' IN v_def) = 0 THEN
    v_pos := length(v_def) - strpos(reverse(v_def), reverse('  RETURN v_operation_id;')) + 1;
    IF v_pos < 1 OR strpos(reverse(v_def), reverse('  RETURN v_operation_id;')) = 0 THEN
      RAISE EXCEPTION 'Could not locate final return in push_cloud_entity_snapshot';
    END IF;
    v_def := overlay(v_def placing v_injection from v_pos);
    EXECUTE v_def;
  END IF;
END;
$migration$;