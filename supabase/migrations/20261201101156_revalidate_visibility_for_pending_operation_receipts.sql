-- Recheck workspace membership and warehouse visibility each time a device
-- pulls a pending receipt. This prevents stale receipts from being delivered
-- after the owner's warehouse permissions have been revoked.
CREATE OR REPLACE FUNCTION public.list_pending_stock_operations(
  p_device uuid,
  p_after timestamptz DEFAULT 'epoch'::timestamptz,
  p_limit integer DEFAULT 200
)
RETURNS TABLE(
  operation_id uuid,
  workspace_id uuid,
  client_operation_id uuid,
  actor_user_id uuid,
  device_id uuid,
  operation_type text,
  warehouse_ids uuid[],
  payload jsonb,
  status text,
  created_at timestamptz,
  receipt_id uuid
)
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = ''
AS $$
BEGIN
  IF auth.uid() IS NULL THEN
    RAISE EXCEPTION 'AUTH_REQUIRED';
  END IF;

  IF NOT EXISTS (
    SELECT 1
    FROM public.devices d
    JOIN public.workspace_members m
      ON m.workspace_id = d.workspace_id
     AND m.user_id = d.user_id
     AND m.is_active
    WHERE d.id = p_device
      AND d.user_id = auth.uid()
      AND NOT d.is_revoked
  ) THEN
    RAISE EXCEPTION 'DEVICE_NOT_AUTHORIZED';
  END IF;

  RETURN QUERY
  SELECT
    so.id,
    so.workspace_id,
    so.client_operation_id,
    so.actor_user_id,
    so.device_id,
    so.operation_type,
    so.warehouse_ids,
    so.payload,
    so.status,
    so.created_at,
    r.id
  FROM public.operation_device_receipts r
  JOIN public.stock_operations so
    ON so.id = r.operation_id
  JOIN public.workspaces w
    ON w.id = so.workspace_id
  WHERE r.target_device_id = p_device
    AND r.status = 'PENDING'
    AND so.created_at >= COALESCE(p_after, 'epoch'::timestamptz)
    AND (
      w.owner_user_id = auth.uid()
      OR EXISTS (
        SELECT 1
        FROM public.warehouse_memberships wm
        JOIN public.warehouses wh
          ON wh.id = wm.warehouse_id
        WHERE wm.user_id = auth.uid()
          AND wh.workspace_id = so.workspace_id
          AND COALESCE((wm.permissions ->> 'canView')::boolean, false)
          AND (
            COALESCE(cardinality(so.warehouse_ids), 0) = 0
            OR wm.warehouse_id = ANY(COALESCE(so.warehouse_ids, '{}'::uuid[]))
            OR so.operation_type IN (
              'ADD_OR_MANAGE_CATALOG',
              'EDIT_CATALOG_ITEMS',
              'DELETE_ITEM',
              'ITEM_DELETE'
            )
          )
      )
    )
  ORDER BY so.created_at, so.id
  LIMIT GREATEST(1, LEAST(COALESCE(p_limit, 200), 500));
END;
$$;

REVOKE ALL ON FUNCTION public.list_pending_stock_operations(uuid,timestamptz,integer) FROM public, anon;
GRANT EXECUTE ON FUNCTION public.list_pending_stock_operations(uuid,timestamptz,integer) TO authenticated;
