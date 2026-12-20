DO $migration$
DECLARE
  v_def text;
  v_old_mapping text;
  v_new_mapping text;
  v_personnel_block text;
  v_old_adjust text;
  v_new_adjust text;
  v_old_general text;
  v_new_general text;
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

  v_old_adjust := $old$    when v_operation_type in ('ADJUSTMENT','STOCK_ADJUSTMENT','ADJUST_STOCK') then 'canAdjust'$old$;
  v_new_adjust := $new$    when v_operation_type in ('ADJUSTMENT','STOCK_ADJUSTMENT','ADJUST_STOCK') then 'canEditInventory'$new$;
  IF position(v_old_adjust IN v_def) > 0 THEN
    v_def := replace(v_def, v_old_adjust, v_new_adjust);
  ELSIF position(v_new_adjust IN v_def) = 0 THEN
    RAISE EXCEPTION 'Could not replace the legacy stock adjustment permission mapping';
  END IF;

  v_old_general := $old$    when v_operation_type = 'EDIT_OR_DELETE' then 'canEdit'$old$;
  v_new_general := $new$    when v_operation_type = 'EDIT_OR_DELETE' then 'canEditInventory'$new$;
  IF position(v_old_general IN v_def) > 0 THEN
    v_def := replace(v_def, v_old_general, v_new_general);
  ELSIF position(v_new_general IN v_def) = 0 THEN
    RAISE EXCEPTION 'Could not replace the legacy general warehouse edit permission mapping';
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
