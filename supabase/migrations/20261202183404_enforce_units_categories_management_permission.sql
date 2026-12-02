-- Add an explicit server-enforced permission for unit/category management.
-- Preserve the existing procedure bodies and change only their permission mapping.

do $migration$
declare
  v_def text;
  v_old text;
  v_new text;
begin
  select pg_get_functiondef(
    'public.check_cloud_warehouse_access(uuid,uuid,text,uuid[])'::regprocedure
  ) into v_def;

  v_old := 'when upper(trim(p_operation_type)) = ''EDIT_CATALOG_ITEMS'' then ''canEditCatalogItems''';
  v_new := v_old || E'\n    when upper(trim(p_operation_type)) = ''MANAGE_UNITS_AND_CATEGORIES'' then ''canManageUnitsAndCategories''';
  if position(v_old in v_def) = 0 then
    raise exception 'Could not locate check_cloud_warehouse_access permission mapping';
  end if;
  execute replace(v_def, v_old, v_new);

  select pg_get_functiondef(
    'public.push_cloud_entity_snapshot(uuid,uuid,uuid,text,uuid[],text,text,jsonb)'::regprocedure
  ) into v_def;

  v_old := 'WHEN upper(trim(COALESCE(p_operation_type, ''''))) = ''EDIT_CATALOG_ITEMS''' || E'\n      THEN ''canEditCatalogItems''';
  v_new := v_old || E'\n    WHEN upper(trim(COALESCE(p_operation_type, ''''))) = ''MANAGE_UNITS_AND_CATEGORIES''\n      THEN ''canManageUnitsAndCategories''';
  if position(v_old in v_def) = 0 then
    raise exception 'Could not locate push_cloud_entity_snapshot catalog permission mapping';
  end if;
  execute replace(v_def, v_old, v_new);
end
$migration$;
