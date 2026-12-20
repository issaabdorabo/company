DO $migration$
DECLARE
  v_def text;
  v_old_mapping text;
  v_new_mapping text;
  v_personnel_block text;
BEGIN
  v_def := pg_get_functiondef(
    'public.check_cloud_warehouse_access(uuid,uuid,text,uuid[])'::regprocedure
  );

  v_old_mapping := $old$    when v_operation_type = 'DELETE_EXCLUDED_ITEMS' then 'canDeleteExcludedItems'$old$;
  v_new_mapping := $new$    when v_operation_type = 'DELETE_EXCLUDED_ITEMS' then 'canDeleteExcludedItems'
    when v_operation_type = 'RESTORE_DELETED_ROWS' then 'canRestoreDeletedItems'
    when v_operation_type = 'DELETE_DELETED_ROWS' then 'canDeleteDeletedItems'
    when v_operation_type = 'RESTORE_DELETED_EXCLUDED_ROWS' then 'canRestoreDeletedExcludedItems'
    when v_operation_type = 'DELETE_DELETED_EXCLUDED_ROWS' then 'canDeleteDeletedExcludedItems'$new$;

  IF position(v_old_mapping IN v_def) > 0 THEN
    v_def := replace(v_def, v_old_mapping, v_new_mapping);
  ELSIF position('canRestoreDeletedItems' IN v_def) = 0
     OR position('canDeleteDeletedItems' IN v_def) = 0
     OR position('canRestoreDeletedExcludedItems' IN v_def) = 0
     OR position('canDeleteDeletedExcludedItems' IN v_def) = 0 THEN
    RAISE EXCEPTION 'Could not locate excluded-stock permission mapping in check_cloud_warehouse_access';
  END IF;

  v_personnel_block := $block$    if v_operation_type in ('RESTORE_EXCLUDED_ITEMS', 'DELETE_EXCLUDED_ITEMS')
       and exists (
         select 1
         from public.warehouses w
         where w.id = v_warehouse
           and w.workspace_id = p_workspace
           and lower(trim(w.name)) = lower('البشرية')
       ) then
      raise exception 'PERSONNEL_EXCLUDED_STOCK_ACTION_DISABLED';
    end if;$block$;

  IF position(v_personnel_block IN v_def) > 0 THEN
    v_def := replace(v_def, v_personnel_block, '');
  ELSIF position('PERSONNEL_EXCLUDED_STOCK_ACTION_DISABLED' IN v_def) > 0 THEN
    RAISE EXCEPTION 'Could not remove the legacy personnel excluded-stock restriction';
  END IF;

  EXECUTE v_def;
END;
$migration$;
