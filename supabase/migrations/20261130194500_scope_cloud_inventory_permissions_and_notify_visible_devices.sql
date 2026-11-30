do $$
declare
  v_def text;
  v_old text;
  v_new text;
begin
  v_def := pg_get_functiondef('public.push_cloud_entity_snapshot(uuid,uuid,uuid,text,uuid[],text,text,jsonb)'::regprocedure);

  v_old := $old$
  v_catalog_permission := CASE
    WHEN upper(trim(COALESCE(p_operation_type, ''))) = 'EDIT_CATALOG_ITEMS'
      THEN 'canEditCatalogItems'
    ELSE 'canAddItems'
  END;
$old$;
  v_new := $new$
  v_catalog_permission := CASE
    WHEN upper(trim(COALESCE(p_operation_type, ''))) = 'EDIT_CATALOG_ITEMS'
      THEN 'canEditCatalogItems'
    WHEN upper(trim(COALESCE(p_operation_type, ''))) IN ('DELETE_ITEM', 'ITEM_DELETE')
      THEN 'canDeleteCatalogItem'
    WHEN upper(trim(COALESCE(p_operation_type, ''))) = 'REMOVE_ITEM_FROM_WAREHOUSE'
      THEN 'canDeleteItem'
    WHEN upper(trim(COALESCE(p_operation_type, ''))) = 'ADD_ITEM_TO_WAREHOUSE'
      THEN 'canAddItem'
    ELSE 'canAddCatalogItem'
  END;
$new$;
  if position(v_old in v_def) > 0 then
    v_def := replace(v_def, v_old, v_new);
  elsif position('canDeleteCatalogItem' in v_def) = 0
     or position('canAddCatalogItem' in v_def) = 0 then
    raise exception 'push_cloud_entity_snapshot permission mapping not found';
  end if;

  v_old := $old$AND COALESCE((wm.permissions ->> v_catalog_permission)::boolean, false)$old$;
  v_new := $new$AND COALESCE(
          (wm.permissions ->> v_catalog_permission)::boolean,
          CASE v_catalog_permission
            WHEN 'canDeleteCatalogItem' THEN (wm.permissions ->> 'canDeleteItem')::boolean
            WHEN 'canAddCatalogItem' THEN (wm.permissions ->> 'canAddItems')::boolean
            ELSE false
          END,
          false
        )$new$;
  if position(v_old in v_def) > 0 then
    v_def := replace(v_def, v_old, v_new);
  elsif position('WHEN ''canDeleteCatalogItem'' THEN (wm.permissions ->> ''canDeleteItem'')::boolean' in v_def) = 0 then
    raise exception 'push_cloud_entity_snapshot legacy permission fallback point not found';
  end if;

  v_old := $old$
    SELECT DISTINCT p_workspace, wm.user_id, 'CLOUD_STOCK_OPERATION',
           COALESCE(p_title, 'تحديث مخزني'),
           COALESCE(p_details, ''), v_operation_id
    FROM public.warehouse_memberships wm
    WHERE wm.warehouse_id = ANY(COALESCE(p_warehouse_ids, '{}'::uuid[]))
      AND wm.user_id <> auth.uid();
$old$;
  v_new := $new$
    SELECT DISTINCT p_workspace, recipients.user_id, 'CLOUD_STOCK_OPERATION',
           COALESCE(p_title, 'تحديث مخزني'),
           COALESCE(p_details, ''), v_operation_id
    FROM (
      SELECT wm.user_id
      FROM public.warehouse_memberships wm
      WHERE wm.warehouse_id = ANY(COALESCE(p_warehouse_ids, '{}'::uuid[]))
        AND COALESCE((wm.permissions ->> 'canView')::boolean, false)
      UNION
      SELECT w.owner_user_id
      FROM public.workspaces w
      WHERE w.id = p_workspace
    ) recipients
    WHERE recipients.user_id <> auth.uid();
$new$;
  if position(v_old in v_def) > 0 then
    v_def := replace(v_def, v_old, v_new);
  elsif position('SELECT w.owner_user_id' in v_def) = 0 then
    raise exception 'push_cloud_entity_snapshot scoped notification block not found';
  end if;

  v_old := $old$
      FROM public.workspace_members m
      WHERE m.workspace_id = p_workspace
        AND m.is_active
        AND m.user_id <> auth.uid();
$old$;
  v_new := $new$
      FROM public.workspace_members m
      WHERE m.workspace_id = p_workspace
        AND m.is_active
        AND m.user_id <> auth.uid()
        AND (
          m.role = 'OWNER'
          OR EXISTS (
            SELECT 1
            FROM public.warehouse_memberships wm
            JOIN public.warehouses w ON w.id = wm.warehouse_id
            WHERE w.workspace_id = p_workspace
              AND wm.user_id = m.user_id
              AND COALESCE((wm.permissions ->> 'canView')::boolean, false)
          )
        );
$new$;
  if position(v_old in v_def) > 0 then
    v_def := replace(v_def, v_old, v_new);
  elsif position('m.role = ''OWNER''' in v_def) = 0 then
    raise exception 'push_cloud_entity_snapshot global notification block not found';
  end if;

  execute v_def;
end $$;
