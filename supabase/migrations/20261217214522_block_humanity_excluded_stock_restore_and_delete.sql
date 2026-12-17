DO $migration$
DECLARE
  v_def text;
  v_old text;
  v_new text;
BEGIN
  v_def := pg_get_functiondef(
    'public.check_cloud_warehouse_access(uuid,uuid,text,uuid[])'::regprocedure
  );

  v_old := $old$  foreach v_warehouse in array p_warehouse_ids loop$old$;
  v_new := $new$  foreach v_warehouse in array p_warehouse_ids loop
    if v_operation_type in ('RESTORE_EXCLUDED_ITEMS', 'DELETE_EXCLUDED_ITEMS')
       and exists (
         select 1
         from public.warehouses w
         where w.id = v_warehouse
           and w.workspace_id = p_workspace
           and lower(trim(w.name)) = lower('البشرية')
       ) then
      raise exception 'PERSONNEL_EXCLUDED_STOCK_ACTION_DISABLED';
    end if;$new$;

  IF position(v_old IN v_def) > 0 THEN
    v_def := replace(v_def, v_old, v_new);
  ELSIF position('PERSONNEL_EXCLUDED_STOCK_ACTION_DISABLED' IN v_def) = 0 THEN
    RAISE EXCEPTION 'Could not locate warehouse permission loop in check_cloud_warehouse_access';
  END IF;

  EXECUTE v_def;
END;
$migration$;
