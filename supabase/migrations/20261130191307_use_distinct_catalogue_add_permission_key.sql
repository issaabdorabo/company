do $$
declare
  v_def text;
  v_pattern text;
  v_replacement text;
begin
  v_def := pg_get_functiondef('public.check_cloud_warehouse_access(uuid,uuid,text,uuid[])'::regprocedure);
  v_pattern := $re$WHEN upper\(trim\(p_operation_type\)\) = 'ADD_OR_MANAGE_CATALOG' THEN 'canAddItems'$re$;
  v_replacement := $new$WHEN upper(trim(p_operation_type)) = 'ADD_OR_MANAGE_CATALOG' THEN 'canAddCatalogItem'$new$;
  v_def := regexp_replace(v_def, v_pattern, v_replacement, 'i');
  if position('ADD_OR_MANAGE_CATALOG'' THEN ''canAddCatalogItem' in v_def) = 0 then
    raise exception 'Unable to patch check_cloud_warehouse_access catalogue-add permission';
  end if;
  execute v_def;
end $$;

do $$
declare
  v_def text;
  v_pattern text;
  v_replacement text;
begin
  v_def := pg_get_functiondef('public.submit_stock_operation(uuid,uuid,uuid,text,uuid[],jsonb,text,text)'::regprocedure);
  v_pattern := $re$WHEN upper\(trim\(p_operation_type\)\) = 'ADD_OR_MANAGE_CATALOG' THEN 'canAddItems'$re$;
  v_replacement := $new$WHEN upper(trim(p_operation_type)) = 'ADD_OR_MANAGE_CATALOG' THEN 'canAddCatalogItem'$new$;
  v_def := regexp_replace(v_def, v_pattern, v_replacement, 'i');
  if position('ADD_OR_MANAGE_CATALOG'' THEN ''canAddCatalogItem' in v_def) = 0 then
    raise exception 'Unable to patch submit_stock_operation catalogue-add permission';
  end if;
  execute v_def;
end $$;
