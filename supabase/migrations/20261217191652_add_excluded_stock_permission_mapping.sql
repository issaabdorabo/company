DO $migration$
DECLARE
  v_def text;
  v_old text;
  v_new text;
BEGIN
  v_def := pg_get_functiondef(
    'public.check_cloud_warehouse_access(uuid,uuid,text,uuid[])'::regprocedure
  );

  v_old := $old$    when v_operation_type = 'DELETE_WAREHOUSE' then 'canDeleteWarehouse'$old$;
  v_new := $new$    when v_operation_type = 'DELETE_WAREHOUSE' then 'canDeleteWarehouse'
    when v_operation_type = 'RESTORE_EXCLUDED_ITEMS' then 'canRestoreExcludedItems'
    when v_operation_type = 'DELETE_EXCLUDED_ITEMS' then 'canDeleteExcludedItems'$new$;

  IF position(v_old IN v_def) > 0 THEN
    v_def := replace(v_def, v_old, v_new);
  ELSIF position('canRestoreExcludedItems' IN v_def) = 0
     OR position('canDeleteExcludedItems' IN v_def) = 0 THEN
    RAISE EXCEPTION 'Could not locate warehouse deletion permission mapping in check_cloud_warehouse_access';
  END IF;

  EXECUTE v_def;
END;
$migration$;
