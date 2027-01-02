-- Give public supplier/party edits their dedicated per-workspace permission.
-- Do not reuse EDIT_OR_DELETE: that operation remains bound to inventory editing.

DO $migration$
DECLARE
  v_def text;
  v_old text;
  v_new text;
BEGIN
  v_def := pg_get_functiondef(
    'public.check_cloud_warehouse_access(uuid,uuid,text,uuid[])'::regprocedure
  );

  v_old := $old$    WHEN v_operation_type IN ('EDIT_OR_DELETE','ITEM_EDIT','INVENTORY_EDIT','EDIT_INVENTORY','EDIT_SERIALS','SERIAL_RECONCILIATION','ADJUSTMENT','STOCK_ADJUSTMENT','ADJUST_STOCK') THEN 'canEditInventory'$old$;
  v_new := $new$    WHEN v_operation_type = 'EDIT_GENERAL_PUBLIC_DATA' THEN 'canEdit'
    WHEN v_operation_type IN ('EDIT_OR_DELETE','ITEM_EDIT','INVENTORY_EDIT','EDIT_INVENTORY','EDIT_SERIALS','SERIAL_RECONCILIATION','ADJUSTMENT','STOCK_ADJUSTMENT','ADJUST_STOCK') THEN 'canEditInventory'$new$;

  IF position(v_old IN v_def) > 0 THEN
    v_def := replace(v_def, v_old, v_new);
  ELSIF position('WHEN v_operation_type = ''EDIT_GENERAL_PUBLIC_DATA'' THEN ''canEdit''' IN v_def) = 0 THEN
    RAISE EXCEPTION 'Could not add EDIT_GENERAL_PUBLIC_DATA to check_cloud_warehouse_access';
  END IF;
  EXECUTE v_def;
END;
$migration$;

DO $migration$
DECLARE
  v_def text;
  v_old text;
  v_new text;
BEGIN
  v_def := pg_get_functiondef(
    'public.push_cloud_entity_snapshot(uuid,uuid,uuid,text,uuid[],text,text,jsonb)'::regprocedure
  );

  v_old := $old$    ELSE 'canAddCatalogItem'
  END;$old$;
  v_new := $new$    WHEN upper(trim(COALESCE(p_operation_type, ''))) = 'EDIT_GENERAL_PUBLIC_DATA'
      THEN 'canEdit'
    ELSE 'canAddCatalogItem'
  END;$new$;

  IF position(v_old IN v_def) > 0 THEN
    v_def := replace(v_def, v_old, v_new);
  ELSIF position('EDIT_GENERAL_PUBLIC_DATA' IN v_def) = 0 THEN
    RAISE EXCEPTION 'Could not add EDIT_GENERAL_PUBLIC_DATA catalog permission';
  END IF;

  v_old := $old$('ADD_OR_MANAGE_CATALOG','EDIT_CATALOG_ITEMS','DELETE_ITEM','ITEM_DELETE')$old$;
  v_new := $new$('ADD_OR_MANAGE_CATALOG','EDIT_CATALOG_ITEMS','EDIT_GENERAL_PUBLIC_DATA','DELETE_ITEM','ITEM_DELETE')$new$;
  IF position(v_old IN v_def) > 0 THEN
    v_def := replace(v_def, v_old, v_new);
  ELSIF position('EDIT_GENERAL_PUBLIC_DATA' IN v_def) = 0 THEN
    RAISE EXCEPTION 'Could not add EDIT_GENERAL_PUBLIC_DATA snapshot recipients';
  END IF;

  EXECUTE v_def;
END;
$migration$;

DO $migration$
DECLARE
  v_def text;
  v_old text;
  v_new text;
BEGIN
  v_def := pg_get_functiondef(
    'public.enqueue_stock_operation_receipts(uuid)'::regprocedure
  );

  v_old := $old$v_op.operation_type in ('ADD_OR_MANAGE_CATALOG','EDIT_CATALOG_ITEMS','DELETE_ITEM','ITEM_DELETE')$old$;
  v_new := $new$v_op.operation_type in ('ADD_OR_MANAGE_CATALOG','EDIT_CATALOG_ITEMS','EDIT_GENERAL_PUBLIC_DATA','DELETE_ITEM','ITEM_DELETE')$new$;

  IF position(v_old IN v_def) > 0 THEN
    v_def := replace(v_def, v_old, v_new);
  ELSIF position('EDIT_GENERAL_PUBLIC_DATA' IN v_def) = 0 THEN
    RAISE EXCEPTION 'Could not add EDIT_GENERAL_PUBLIC_DATA operation receipts';
  END IF;

  EXECUTE v_def;
END;
$migration$;
