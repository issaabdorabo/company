-- Keep one cloud row per serial-unit identity as a unit moves between warehouses.
-- Preserve a deletion tombstone so an older offline snapshot cannot resurrect a removed unit.

-- Older builds could leave the same serial document in more than one warehouse scope.
-- Keep the most recently written copy before installing the move/delete guards.
WITH ranked_serial_rows AS (
    SELECT
        id,
        row_number() OVER (
            PARTITION BY workspace_id, document_id
            ORDER BY updated_at DESC, id DESC
        ) AS row_number
    FROM public.cloud_entity_records
    WHERE entity_type = 'serial'
      AND NOT is_deleted
)
DELETE FROM public.cloud_entity_records c
USING ranked_serial_rows r
WHERE c.id = r.id
  AND r.row_number > 1;

CREATE OR REPLACE FUNCTION private.guard_cloud_serial_identity()
RETURNS trigger
LANGUAGE plpgsql
SET search_path = ''
AS $function$
BEGIN
    IF NEW.entity_type <> 'serial' OR NEW.is_deleted THEN
        RETURN NEW;
    END IF;

    -- A deleted serial ID is never reused. A legitimate new physical unit receives
    -- a new local ID; an old queued snapshot must not turn this tombstone live again.
    IF TG_OP = 'UPDATE'
       AND OLD.entity_type = 'serial'
       AND OLD.is_deleted THEN
        RETURN NULL;
    END IF;

    IF EXISTS (
        SELECT 1
        FROM public.cloud_entity_records t
        WHERE t.workspace_id = NEW.workspace_id
          AND t.entity_type = 'serial'
          AND t.document_id = NEW.document_id
          AND t.is_deleted
    ) THEN
        RETURN NULL;
    END IF;

    RETURN NEW;
END;
$function$;

CREATE OR REPLACE FUNCTION private.move_cloud_serial_to_current_warehouse()
RETURNS trigger
LANGUAGE plpgsql
SET search_path = ''
AS $function$
BEGIN
    IF NEW.entity_type <> 'serial' OR NEW.is_deleted THEN
        RETURN NEW;
    END IF;

    -- document_id is serial_<immutable local ID>. A transfer changes its warehouse
    -- scope, not its identity. Delete any previous-scope copy after the new copy exists.
    DELETE FROM public.cloud_entity_records old_row
    WHERE old_row.workspace_id = NEW.workspace_id
      AND old_row.entity_type = 'serial'
      AND old_row.document_id = NEW.document_id
      AND old_row.id <> NEW.id;

    RETURN NEW;
END;
$function$;

CREATE OR REPLACE FUNCTION private.keep_cloud_serial_delete_tombstone()
RETURNS trigger
LANGUAGE plpgsql
SET search_path = ''
AS $function$
BEGIN
    IF OLD.entity_type <> 'serial' OR OLD.is_deleted THEN
        RETURN OLD;
    END IF;

    -- The move trigger deletes the previous warehouse-scope row from inside an
    -- INSERT/UPDATE trigger. That is a move, not a user deletion, so do not tombstone it.
    IF pg_catalog.pg_trigger_depth() > 1 THEN
        RETURN OLD;
    END IF;

    -- Warehouse deletion cascades its scoped rows. Do not recreate a child row whose
    -- warehouse parent has already been removed.
    IF OLD.warehouse_id IS NOT NULL
       AND NOT EXISTS (
           SELECT 1
           FROM public.warehouses w
           WHERE w.id = OLD.warehouse_id
       ) THEN
        RETURN OLD;
    END IF;

    INSERT INTO public.cloud_entity_records(
        workspace_id,
        warehouse_id,
        document_id,
        entity_type,
        local_id,
        payload,
        is_deleted,
        updated_at
    )
    VALUES (
        OLD.workspace_id,
        OLD.warehouse_id,
        OLD.document_id,
        'serial',
        OLD.local_id,
        OLD.payload,
        true,
        now()
    )
    ON CONFLICT (workspace_id, scope_key, document_id)
    DO UPDATE SET
        entity_type = 'serial',
        local_id = EXCLUDED.local_id,
        payload = EXCLUDED.payload,
        is_deleted = true,
        updated_at = now();

    RETURN OLD;
END;
$function$;

REVOKE ALL ON FUNCTION private.guard_cloud_serial_identity() FROM public, anon, authenticated;
REVOKE ALL ON FUNCTION private.move_cloud_serial_to_current_warehouse() FROM public, anon, authenticated;
REVOKE ALL ON FUNCTION private.keep_cloud_serial_delete_tombstone() FROM public, anon, authenticated;

DROP TRIGGER IF EXISTS cloud_serial_identity_guard ON public.cloud_entity_records;
CREATE TRIGGER cloud_serial_identity_guard
BEFORE INSERT OR UPDATE ON public.cloud_entity_records
FOR EACH ROW
EXECUTE FUNCTION private.guard_cloud_serial_identity();

DROP TRIGGER IF EXISTS cloud_serial_single_warehouse_scope ON public.cloud_entity_records;
CREATE TRIGGER cloud_serial_single_warehouse_scope
AFTER INSERT OR UPDATE OF entity_type, document_id, warehouse_id, is_deleted
ON public.cloud_entity_records
FOR EACH ROW
EXECUTE FUNCTION private.move_cloud_serial_to_current_warehouse();

DROP TRIGGER IF EXISTS cloud_serial_delete_tombstone ON public.cloud_entity_records;
CREATE TRIGGER cloud_serial_delete_tombstone
AFTER DELETE ON public.cloud_entity_records
FOR EACH ROW
EXECUTE FUNCTION private.keep_cloud_serial_delete_tombstone();
