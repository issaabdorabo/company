-- Ensure linked devices receive warehouse deletion events before the
-- warehouse cascade removes the memberships used to target those devices.
CREATE OR REPLACE FUNCTION private.enqueue_deleted_warehouse_receipts_before_cascade()
RETURNS trigger
LANGUAGE plpgsql
SECURITY INVOKER
SET search_path = ''
AS $function$
BEGIN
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
