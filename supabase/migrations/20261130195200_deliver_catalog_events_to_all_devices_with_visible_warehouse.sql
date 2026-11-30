do $$
declare v_def text; v_old text; v_new text;
begin
  v_def := pg_get_functiondef('public.enqueue_stock_operation_receipts(uuid)'::regprocedure);
  v_old := $old$
      or exists (
        select 1
        from public.warehouse_memberships wm
        where wm.user_id = d.user_id
          and wm.warehouse_id = any(v_op.warehouse_ids)
      )
$old$;
  v_new := $new$
      or exists (
        select 1
        from public.warehouse_memberships wm
        join public.warehouses w on w.id = wm.warehouse_id
        where wm.user_id = d.user_id
          and (
            wm.warehouse_id = any(v_op.warehouse_ids)
            or (
              v_op.operation_type in ('ADD_OR_MANAGE_CATALOG','EDIT_CATALOG_ITEMS','DELETE_ITEM','ITEM_DELETE')
              and w.workspace_id = v_op.workspace_id
              and coalesce((wm.permissions ->> 'canView')::boolean, false)
            )
          )
      )
$new$;
  if position(v_old in v_def) > 0 then
    v_def := replace(v_def, v_old, v_new);
  elsif position('v_op.operation_type in (''ADD_OR_MANAGE_CATALOG'',''EDIT_CATALOG_ITEMS'',''DELETE_ITEM'',''ITEM_DELETE'')' in v_def) = 0 then
    raise exception 'enqueue_stock_operation_receipts device recipient predicate not found';
  end if;
  execute v_def;
end $$;
