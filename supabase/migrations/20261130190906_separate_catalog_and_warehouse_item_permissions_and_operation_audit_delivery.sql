do $$
declare
  v_def text;
  v_pattern text;
  v_replacement text;
begin
  v_def := pg_get_functiondef('public.check_cloud_warehouse_access(uuid,uuid,text,uuid[])'::regprocedure);
  v_pattern := $re$when upper\(trim\(p_operation_type\)\) in \('ADD_ITEM_TO_WAREHOUSE','ADD_OR_MANAGE_CATALOG'\) then 'canAddItems'[[:space:]]+when upper\(trim\(p_operation_type\)\) in \('REMOVE_ITEM_FROM_WAREHOUSE','DELETE_ITEM','ITEM_DELETE'\) then 'canDeleteItem'$re$;
  v_replacement := $new$WHEN upper(trim(p_operation_type)) = 'ADD_ITEM_TO_WAREHOUSE' THEN 'canAddItem'
    WHEN upper(trim(p_operation_type)) = 'ADD_OR_MANAGE_CATALOG' THEN 'canAddItems'
    WHEN upper(trim(p_operation_type)) = 'REMOVE_ITEM_FROM_WAREHOUSE' THEN 'canDeleteItem'
    WHEN upper(trim(p_operation_type)) IN ('DELETE_ITEM','ITEM_DELETE') THEN 'canDeleteCatalogItem'$new$;
  v_def := regexp_replace(v_def, v_pattern, v_replacement, 'i');
  if position('canDeleteCatalogItem' in v_def) = 0 or position('canAddItem' in v_def) = 0 then
    raise exception 'Unable to patch check_cloud_warehouse_access permission map';
  end if;
  v_def := regexp_replace(
    v_def,
    $dup$when upper\(trim\(p_operation_type\)\) in \('ITEM_DELETE','DELETE_ITEM'\) then 'canDeleteItem'$dup$,
    $dupnew$WHEN upper(trim(p_operation_type)) IN ('ITEM_DELETE','DELETE_ITEM') THEN 'canDeleteCatalogItem'$dupnew$,
    'ig'
  );
  execute v_def;
end $$;

do $$
declare
  v_def text;
  v_pattern text;
  v_replacement text;
begin
  v_def := pg_get_functiondef('public.submit_stock_operation(uuid,uuid,uuid,text,uuid[],jsonb,text,text)'::regprocedure);
  v_pattern := $re$WHEN upper\(trim\(p_operation_type\)\) IN \('ITEM_DELETE', 'DELETE_ITEM'\) THEN 'canDeleteItem'[[:space:]]+ELSE 'canEdit'$re$;
  v_replacement := $new$WHEN upper(trim(p_operation_type)) = 'ADD_ITEM_TO_WAREHOUSE' THEN 'canAddItem'
    WHEN upper(trim(p_operation_type)) = 'ADD_OR_MANAGE_CATALOG' THEN 'canAddItems'
    WHEN upper(trim(p_operation_type)) = 'REMOVE_ITEM_FROM_WAREHOUSE' THEN 'canDeleteItem'
    WHEN upper(trim(p_operation_type)) IN ('ITEM_DELETE', 'DELETE_ITEM') THEN 'canDeleteCatalogItem'
    WHEN upper(trim(p_operation_type)) = 'EDIT_CATALOG_ITEMS' THEN 'canEditCatalogItems'
    ELSE 'canEdit'$new$;
  v_def := regexp_replace(v_def, v_pattern, v_replacement, 'i');
  if position('canDeleteCatalogItem' in v_def) = 0 or position('canAddItem' in v_def) = 0 then
    raise exception 'Unable to patch submit_stock_operation permission map';
  end if;
  execute v_def;
end $$;
