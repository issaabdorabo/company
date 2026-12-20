-- Keep voucher history permissions warehouse-scoped and restore the Humanity archive guard.
-- This is an additive migration: earlier applied migrations are intentionally left unchanged.

DO $migration$
DECLARE
  v_def text;
  v_old_mapping text;
  v_new_mapping text;
  v_old_loop text;
  v_new_loop text;
BEGIN
  v_def := pg_get_functiondef(
    'public.check_cloud_warehouse_access(uuid,uuid,text,uuid[])'::regprocedure
  );

  -- Map the four history actions to dedicated keys in the selected warehouse grant.
  v_old_mapping := $old$    when v_operation_type = 'DELETE_EXCLUDED_ITEMS' then 'canDeleteExcludedItems'$old$;
  v_new_mapping := $new$    when v_operation_type = 'DELETE_EXCLUDED_ITEMS' then 'canDeleteExcludedItems'
    when v_operation_type = 'EDIT_ISSUE_VOUCHER' then 'canEditIssueVoucher'
    when v_operation_type = 'DELETE_ISSUE_VOUCHER' then 'canDeleteIssueVoucher'
    when v_operation_type = 'EDIT_SUPPLY_VOUCHER' then 'canEditSupplyVoucher'
    when v_operation_type = 'DELETE_SUPPLY_VOUCHER' then 'canDeleteSupplyVoucher'$new$;

  IF position(v_old_mapping IN v_def) > 0 THEN
    v_def := replace(v_def, v_old_mapping, v_new_mapping);
  ELSIF position('canEditIssueVoucher' IN v_def) = 0
     OR position('canDeleteIssueVoucher' IN v_def) = 0
     OR position('canEditSupplyVoucher' IN v_def) = 0
     OR position('canDeleteSupplyVoucher' IN v_def) = 0 THEN
    RAISE EXCEPTION 'Could not locate warehouse-scoped voucher permission mapping in check_cloud_warehouse_access';
  END IF;

  -- Humanity must never expose any archive restore or permanent-delete operation,
  -- even when an older client still carries stale grants in local preferences.
  v_old_loop := $old$  foreach v_warehouse in array p_warehouse_ids loop$old$;
  v_new_loop := $new$  foreach v_warehouse in array p_warehouse_ids loop
    if v_operation_type in (
      'RESTORE_EXCLUDED_ITEMS',
      'DELETE_EXCLUDED_ITEMS',
      'RESTORE_DELETED_ROWS',
      'DELETE_DELETED_ROWS',
      'RESTORE_DELETED_EXCLUDED_ROWS',
      'DELETE_DELETED_EXCLUDED_ROWS'
    ) and not exists (
      select 1
      from public.workspaces workspace
      where workspace.id = p_workspace
        and workspace.owner_user_id = (select auth.uid())
    ) and exists (
      select 1
      from public.warehouses w
      where w.id = v_warehouse
        and w.workspace_id = p_workspace
        and lower(trim(w.name)) = lower('البشرية')
    ) then
      raise exception 'PERSONNEL_ARCHIVE_ACTION_DISABLED';
    end if;$new$;

  IF position(v_old_loop IN v_def) > 0 THEN
    v_def := replace(v_def, v_old_loop, v_new_loop);
  ELSIF position('PERSONNEL_ARCHIVE_ACTION_DISABLED' IN v_def) = 0 THEN
    RAISE EXCEPTION 'Could not locate warehouse permission loop in check_cloud_warehouse_access';
  END IF;

  EXECUTE v_def;
END;
$migration$;
