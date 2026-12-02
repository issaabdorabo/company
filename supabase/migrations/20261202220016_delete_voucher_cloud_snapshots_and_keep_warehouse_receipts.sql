-- Delete old voucher snapshots from the cloud entity table while keeping the
-- stock_operations VOUCHER_DELETE event as the durable tombstone used by offline
-- and re-linked devices. Also preserve delivery receipts before warehouse cascades.
CREATE OR REPLACE FUNCTION private.enqueue_deleted_warehouse_receipts_before_cascade()
RETURNS trigger
LANGUAGE plpgsql
SECURITY INVOKER
SET search_path = ''
AS $function$
DECLARE
  v_voucher_id bigint;
BEGIN
  IF NEW.payload ->> 'kind' = 'VOUCHER_DELETE' THEN
    v_voucher_id := NULLIF(NEW.payload ->> 'voucherId', '')::bigint;
    IF v_voucher_id IS NOT NULL THEN
      DELETE FROM public.cloud_entity_records c
      WHERE c.workspace_id = NEW.workspace_id
        AND (
          (c.entity_type = 'voucher' AND c.local_id = v_voucher_id)
          OR (
            c.entity_type = 'voucher_item'
            AND c.payload ->> 'voucherId' = v_voucher_id::text
          )
        );
    END IF;
    RETURN NEW;
  END IF;

  IF NEW.payload ->> 'kind' IS DISTINCT FROM 'ENTITY_DELETIONS' THEN
    RETURN NEW;
  END IF;

  IF NOT EXISTS (
    SELECT 1
    FROM jsonb_array_elements(
      COALESCE(NEW.payload -> 'deleted_records', '[]'::jsonb)
    ) AS deleted(value)
    WHERE deleted.value ->> 'entity_type' = 'warehouse'
  ) THEN
    RETURN NEW;
  END IF;

  INSERT INTO public.operation_device_receipts(
    workspace_id,
    operation_id,
    target_device_id,
    target_user_id,
    status
  )
  SELECT DISTINCT
    NEW.workspace_id,
    NEW.id,
    d.id,
    d.user_id,
    'PENDING'
  FROM public.devices d
  JOIN public.workspace_members m
    ON m.workspace_id = NEW.workspace_id
   AND m.user_id = d.user_id
   AND m.is_active
  JOIN public.warehouse_memberships wm
    ON wm.user_id = d.user_id
   AND wm.warehouse_id = ANY(COALESCE(NEW.warehouse_ids, '{}'::uuid[]))
  JOIN public.warehouses w
    ON w.id = wm.warehouse_id
   AND w.workspace_id = NEW.workspace_id
  WHERE d.workspace_id = NEW.workspace_id
    AND d.user_id <> NEW.actor_user_id
    AND NOT d.is_revoked
    AND COALESCE((wm.permissions ->> 'canView')::boolean, false)
  ON CONFLICT DO NOTHING;

  RETURN NEW;
END;
$function$;

REVOKE ALL
ON FUNCTION private.enqueue_deleted_warehouse_receipts_before_cascade()
FROM PUBLIC, anon, authenticated;

DROP TRIGGER IF EXISTS enqueue_deleted_warehouse_receipts_before_cascade
ON public.stock_operations;

CREATE TRIGGER enqueue_deleted_warehouse_receipts_before_cascade
AFTER INSERT ON public.stock_operations
FOR EACH ROW
EXECUTE FUNCTION private.enqueue_deleted_warehouse_receipts_before_cascade();
