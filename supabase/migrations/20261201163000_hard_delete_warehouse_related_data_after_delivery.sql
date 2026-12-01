-- Permanently remove a deleted warehouse's chat and its warehouse-scoped operation archive.
-- Inventory/permission rows were already hard-deleted by the preceding warehouse migration.
-- The deletion envelope remains only until every active target device has acknowledged it.

CREATE OR REPLACE FUNCTION private.delete_warehouse_conversations_before_delete()
RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path TO ''
AS $function$
BEGIN
  DELETE FROM public.conversations c
  WHERE c.workspace_id = OLD.workspace_id
    AND c.warehouse_id = OLD.id;

  RETURN OLD;
END;
$function$;

REVOKE ALL ON FUNCTION private.delete_warehouse_conversations_before_delete() FROM PUBLIC, anon, authenticated;

DROP TRIGGER IF EXISTS hard_delete_warehouse_conversations ON public.warehouses;
CREATE TRIGGER hard_delete_warehouse_conversations
BEFORE DELETE ON public.warehouses
FOR EACH ROW
EXECUTE FUNCTION private.delete_warehouse_conversations_before_delete();


CREATE OR REPLACE FUNCTION public.acknowledge_cloud_operation_received(
  p_operation_id uuid,
  p_device uuid
)
RETURNS boolean
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path TO ''
AS $function$
DECLARE
  v_workspace uuid;
  v_updated integer := 0;
  v_deleted_warehouse_ids uuid[] := '{}'::uuid[];
  v_has_warehouse_deletion boolean := false;
BEGIN
  IF auth.uid() IS NULL THEN
    RAISE EXCEPTION 'AUTH_REQUIRED';
  END IF;

  SELECT d.workspace_id
    INTO v_workspace
  FROM public.devices d
  WHERE d.id = p_device
    AND d.user_id = auth.uid()
    AND NOT d.is_revoked;

  IF v_workspace IS NULL THEN
    RAISE EXCEPTION 'DEVICE_NOT_AUTHORIZED';
  END IF;

  UPDATE public.operation_device_receipts r
     SET status = 'RECEIVED',
         received_at = COALESCE(r.received_at, now())
   WHERE r.operation_id = p_operation_id
     AND r.target_device_id = p_device
     AND r.target_user_id = auth.uid()
     AND r.status = 'PENDING';

  GET DIAGNOSTICS v_updated = ROW_COUNT;

  IF v_updated = 0 AND NOT EXISTS (
      SELECT 1
      FROM public.operation_device_receipts r
      WHERE r.operation_id = p_operation_id
        AND r.target_device_id = p_device
        AND r.target_user_id = auth.uid()
        AND r.status = 'RECEIVED'
  ) THEN
      RAISE EXCEPTION 'DELIVERY_RECEIPT_NOT_FOUND';
  END IF;

  SELECT
    so.warehouse_ids,
    (
      so.payload ->> 'kind' = 'ENTITY_DELETIONS'
      AND EXISTS (
        SELECT 1
        FROM jsonb_array_elements(
          COALESCE(so.payload -> 'deleted_records', '[]'::jsonb)
        ) AS deleted(value)
        WHERE deleted.value ->> 'entity_type' = 'warehouse'
      )
    )
  INTO v_deleted_warehouse_ids, v_has_warehouse_deletion
  FROM public.stock_operations so
  WHERE so.id = p_operation_id
    AND so.workspace_id = v_workspace;

  IF NOT FOUND THEN
    -- Safe repeat after a prior ACK already completed and removed the deletion envelope.
    RETURN true;
  END IF;

  IF v_has_warehouse_deletion
     AND COALESCE(cardinality(v_deleted_warehouse_ids), 0) > 0
     AND NOT EXISTS (
       SELECT 1
       FROM public.operation_device_receipts r
       WHERE r.operation_id = p_operation_id
         AND r.status = 'PENDING'
     )
  THEN
    -- Remove linked audit history before deleting operations (the FK otherwise sets NULL).
    DELETE FROM public.operation_audit_logs a
    WHERE a.workspace_id = v_workspace
      AND a.operation_id IN (
        SELECT so.id
        FROM public.stock_operations so
        WHERE so.workspace_id = v_workspace
          AND (
            so.id = p_operation_id
            OR so.warehouse_ids && v_deleted_warehouse_ids
          )
      );

    -- Receipts and notifications are removed by ON DELETE CASCADE.
    -- Other warehouse/user permissions and operations remain untouched.
    DELETE FROM public.stock_operations so
    WHERE so.workspace_id = v_workspace
      AND (
        so.id = p_operation_id
        OR so.warehouse_ids && v_deleted_warehouse_ids
      );
  ELSE
    UPDATE public.stock_operations so
       SET status = 'DELIVERED'
     WHERE so.id = p_operation_id
       AND so.workspace_id = v_workspace
       AND NOT EXISTS (
           SELECT 1
           FROM public.operation_device_receipts r
           WHERE r.operation_id = so.id
             AND r.status = 'PENDING'
       );
  END IF;

  RETURN true;
END;
$function$;

REVOKE ALL ON FUNCTION public.acknowledge_cloud_operation_received(uuid, uuid) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.acknowledge_cloud_operation_received(uuid, uuid) TO authenticated;
