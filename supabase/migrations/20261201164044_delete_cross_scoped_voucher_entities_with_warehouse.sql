-- Remove all warehouse-scoped voucher snapshots (including copies stored under
-- another warehouse in a multi-warehouse transfer) before deleting the warehouse.
-- Delete the warehouse conversation and its child messages/participants as well.
CREATE OR REPLACE FUNCTION private.delete_warehouse_conversations_before_delete()
RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path TO ''
AS $function$
BEGIN
  WITH affected_vouchers AS (
    SELECT c.local_id AS voucher_id
    FROM public.cloud_entity_records c
    WHERE c.workspace_id = OLD.workspace_id
      AND c.warehouse_id = OLD.id
      AND c.entity_type = 'voucher'
    UNION
    SELECT
      CASE
        WHEN COALESCE(c.payload ->> 'voucherId', '') ~ '^[0-9]+$'
        THEN (c.payload ->> 'voucherId')::bigint
        ELSE NULL
      END AS voucher_id
    FROM public.cloud_entity_records c
    WHERE c.workspace_id = OLD.workspace_id
      AND c.warehouse_id = OLD.id
      AND c.entity_type = 'voucher_item'
  )
  DELETE FROM public.cloud_entity_records c
  WHERE c.workspace_id = OLD.workspace_id
    AND (
      (
        c.entity_type = 'voucher'
        AND c.local_id IN (SELECT voucher_id FROM affected_vouchers WHERE voucher_id IS NOT NULL)
      )
      OR
      (
        c.entity_type = 'voucher_item'
        AND CASE
          WHEN COALESCE(c.payload ->> 'voucherId', '') ~ '^[0-9]+$'
          THEN (c.payload ->> 'voucherId')::bigint
          ELSE NULL
        END IN (SELECT voucher_id FROM affected_vouchers WHERE voucher_id IS NOT NULL)
      )
    );

  DELETE FROM public.conversations c
  WHERE c.workspace_id = OLD.workspace_id
    AND c.warehouse_id = OLD.id;

  RETURN OLD;
END;
$function$;

REVOKE ALL ON FUNCTION private.delete_warehouse_conversations_before_delete() FROM PUBLIC, anon, authenticated;
