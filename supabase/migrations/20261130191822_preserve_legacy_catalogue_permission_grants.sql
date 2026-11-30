do $$
declare v_def text; v_old text; v_new text;
begin
  v_def := pg_get_functiondef('public.check_cloud_warehouse_access(uuid,uuid,text,uuid[])'::regprocedure);
  v_old := $old$coalesce((wm.permissions ->> v_permission_key)::boolean, false)$old$;
  v_new := $new$coalesce(
          (wm.permissions ->> v_permission_key)::boolean,
          case v_permission_key
            when 'canDeleteCatalogItem' then (wm.permissions ->> 'canDeleteItem')::boolean
            when 'canAddCatalogItem' then (wm.permissions ->> 'canAddItems')::boolean
            else false
          end,
          false
        )$new$;
  if position(v_old in v_def) = 0 then
    if position('when ''canDeleteCatalogItem'' then (wm.permissions ->> ''canDeleteItem'')::boolean' in v_def) > 0 then
      return;
    end if;
    raise exception 'Legacy grant compatibility point not found in check_cloud_warehouse_access';
  end if;
  v_def := replace(v_def, v_old, v_new);
  execute v_def;
end $$;

do $$
declare v_def text; v_old text; v_new text;
begin
  v_def := pg_get_functiondef('public.submit_stock_operation(uuid,uuid,uuid,text,uuid[],jsonb,text,text)'::regprocedure);
  v_old := $old$COALESCE((wm.permissions ->> v_perm_key)::boolean, false)$old$;
  v_new := $new$COALESCE(
          (wm.permissions ->> v_perm_key)::boolean,
          CASE v_perm_key
            WHEN 'canDeleteCatalogItem' THEN (wm.permissions ->> 'canDeleteItem')::boolean
            WHEN 'canAddCatalogItem' THEN (wm.permissions ->> 'canAddItems')::boolean
            ELSE false
          END,
          false
        )$new$;
  if position(v_old in v_def) = 0 then
    if position('WHEN ''canDeleteCatalogItem'' THEN (wm.permissions ->> ''canDeleteItem'')::boolean' in v_def) > 0 then
      return;
    end if;
    raise exception 'Legacy grant compatibility point not found in submit_stock_operation';
  end if;
  v_def := replace(v_def, v_old, v_new);
  execute v_def;
end $$;
