-- Automatically created operation receipts must target only owners or
-- devices whose account can view at least one warehouse in the operation.
CREATE OR REPLACE FUNCTION private.create_operation_device_receipts()
RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = ''
AS $$
DECLARE
    v_pending_count integer := 0;
BEGIN
    INSERT INTO public.operation_device_receipts(
        workspace_id, operation_id, target_device_id, target_user_id
    )
    SELECT DISTINCT
        NEW.workspace_id,
        NEW.id,
        d.id,
        d.user_id
    FROM public.devices d
    JOIN public.workspace_members wm
      ON wm.workspace_id = NEW.workspace_id
     AND wm.user_id = d.user_id
     AND wm.is_active
    WHERE d.workspace_id = NEW.workspace_id
      AND d.id <> NEW.device_id
      AND NOT d.is_revoked
      AND (
        wm.role = 'OWNER'
        OR EXISTS (
            SELECT 1
            FROM public.warehouse_memberships grant_row
            JOIN public.warehouses w
              ON w.id = grant_row.warehouse_id
            WHERE grant_row.user_id = d.user_id
              AND w.workspace_id = NEW.workspace_id
              AND COALESCE((grant_row.permissions ->> 'canView')::boolean, false)
              AND (
                COALESCE(cardinality(NEW.warehouse_ids), 0) = 0
                OR grant_row.warehouse_id = ANY(COALESCE(NEW.warehouse_ids, '{}'::uuid[]))
              )
        )
      )
    ON CONFLICT (operation_id, target_device_id) DO NOTHING;

    SELECT count(*)::integer
      INTO v_pending_count
    FROM public.operation_device_receipts r
    WHERE r.operation_id = NEW.id
      AND r.status = 'PENDING';

    UPDATE public.stock_operations
       SET status = CASE WHEN v_pending_count > 0 THEN 'PENDING_DELIVERY' ELSE 'DELIVERED' END
     WHERE id = NEW.id;

    RETURN NEW;
END;
$$;
