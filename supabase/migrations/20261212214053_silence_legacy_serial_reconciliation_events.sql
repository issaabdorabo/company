-- Suppress legacy reconciliation events created by earlier clients.
-- Delivery and entity synchronization remain enabled; only audit/notification UI
-- side effects are suppressed for the known automatic reconciliation title.

DO $migration$
DECLARE
  v_def text;
  v_old text;
  v_new text;
BEGIN
  v_def := pg_get_functiondef(
    'public.push_cloud_entity_snapshot(uuid,uuid,uuid,text,uuid[],text,text,jsonb)'::regprocedure
  );

  v_old := $old$IF upper(trim(COALESCE(p_operation_type, ''))) <> 'SERIAL_RECONCILIATION' THEN$old$;
  v_new := $new$IF upper(trim(COALESCE(p_operation_type, ''))) <> 'SERIAL_RECONCILIATION'
     AND NOT (
       upper(trim(COALESCE(p_operation_type, ''))) = 'EDIT_SERIALS'
       AND COALESCE(p_title, '') ILIKE '%مراجعة تسوية ترقيم الصنف%'
     ) THEN$new$;

  IF position(v_old IN v_def) > 0 THEN
    v_def := replace(v_def, v_old, v_new);
  ELSIF position('مراجعة تسوية ترقيم الصنف' IN v_def) = 0 THEN
    RAISE EXCEPTION 'Could not locate serial reconciliation audit/notification guard';
  END IF;

  EXECUTE v_def;

  -- Remove only the generated review-only notifications and audit rows from older
  -- versions; retain stock-operation envelopes so serial snapshots can still sync.
  DELETE FROM public.user_notifications
  WHERE title ILIKE '%مراجعة تسوية ترقيم الصنف%';

  DELETE FROM public.operation_audit_logs
  WHERE operation_type = 'SERIAL_RECONCILIATION'
     OR (
       operation_type = 'EDIT_SERIALS'
       AND title ILIKE '%مراجعة تسوية ترقيم الصنف%'
     );
END;
$migration$;
