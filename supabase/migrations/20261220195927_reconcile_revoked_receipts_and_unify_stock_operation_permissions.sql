
CREATE OR REPLACE FUNCTION private.reconcile_revoked_device_receipts(
  p_workspace uuid,
  p_device uuid
) RETURNS integer
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path TO ''
AS $function$
DECLARE
  v_operation_id uuid;
  v_closed integer := 0;
  v_total integer := 0;
BEGIN
  IF p_workspace IS NULL OR p_device IS NULL THEN
    RAISE EXCEPTION 'WORKSPACE_AND_DEVICE_REQUIRED';
  END IF;
  IF NOT EXISTS (
    SELECT 1 FROM public.devices d
    WHERE d.id = p_device AND d.workspace_id = p_workspace AND d.is_revoked
  ) THEN
    RAISE EXCEPTION 'DEVICE_NOT_REVOKED';
  END IF;
  FOR v_operation_id IN
    SELECT DISTINCT r.operation_id
    FROM public.operation_device_receipts r
    WHERE r.workspace_id = p_workspace
      AND r.target_device_id = p_device
      AND r.status = 'PENDING'
    ORDER BY r.operation_id
  LOOP
    UPDATE public.operation_device_receipts r
       SET status = 'RECEIVED', received_at = COALESCE(r.received_at, now())
     WHERE r.workspace_id = p_workspace
       AND r.operation_id = v_operation_id
       AND r.target_device_id = p_device
       AND r.status = 'PENDING';
    GET DIAGNOSTICS v_closed = ROW_COUNT;
    v_total := v_total + v_closed;
    IF NOT EXISTS (
      SELECT 1 FROM public.operation_device_receipts r
      WHERE r.operation_id = v_operation_id AND r.status = 'PENDING'
    ) THEN
      UPDATE public.stock_operations so
         SET status = 'DELIVERED'
       WHERE so.id = v_operation_id
         AND so.workspace_id = p_workspace
         AND so.status <> 'DELIVERED';
    END IF;
  END LOOP;
  RETURN v_total;
END;
$function$;

REVOKE ALL ON FUNCTION private.reconcile_revoked_device_receipts(uuid, uuid) FROM PUBLIC;
REVOKE ALL ON FUNCTION private.reconcile_revoked_device_receipts(uuid, uuid) FROM anon, authenticated;

CREATE OR REPLACE FUNCTION private.on_device_revoked_reconcile_operation_receipts()
RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path TO ''
AS $function$
BEGIN
  IF OLD.is_revoked IS DISTINCT FROM TRUE AND NEW.is_revoked IS TRUE THEN
    PERFORM private.reconcile_revoked_device_receipts(NEW.workspace_id, NEW.id);
  END IF;
  RETURN NEW;
END;
$function$;

DROP TRIGGER IF EXISTS trg_reconcile_revoked_device_operation_receipts ON public.devices;
CREATE TRIGGER trg_reconcile_revoked_device_operation_receipts
AFTER UPDATE OF is_revoked ON public.devices
FOR EACH ROW
EXECUTE FUNCTION private.on_device_revoked_reconcile_operation_receipts();

DO $migration$
DECLARE v_device record;
BEGIN
  FOR v_device IN
    SELECT d.workspace_id, d.id
    FROM public.devices d
    WHERE d.is_revoked
    ORDER BY d.workspace_id, d.id
  LOOP
    PERFORM private.reconcile_revoked_device_receipts(v_device.workspace_id, v_device.id);
  END LOOP;
END;
$migration$;

CREATE OR REPLACE FUNCTION public.check_cloud_warehouse_access(
  p_workspace uuid, p_device uuid, p_operation_type text, p_warehouse_ids uuid[]
) RETURNS boolean
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path TO ''
AS $function$
DECLARE
  v_role text;
  v_permission_key text;
  v_secondary_permission_key text;
  v_operation_type text := upper(trim(coalesce(p_operation_type, '')));
  v_warehouse uuid;
  v_dedicated_user uuid;
  v_online boolean;
BEGIN
  IF auth.uid() IS NULL THEN RAISE EXCEPTION 'AUTH_REQUIRED'; END IF;
  IF NOT private.is_workspace_member(p_workspace) THEN RAISE EXCEPTION 'NOT_WORKSPACE_MEMBER'; END IF;
  IF NOT EXISTS (
    SELECT 1 FROM public.devices d
    WHERE d.id = p_device AND d.workspace_id = p_workspace
      AND d.user_id = auth.uid() AND NOT d.is_revoked
  ) THEN RAISE EXCEPTION 'DEVICE_NOT_AUTHORIZED'; END IF;
  SELECT m.role INTO v_role
  FROM public.workspace_members m
  WHERE m.workspace_id = p_workspace AND m.user_id = auth.uid() AND m.is_active;
  IF coalesce(cardinality(p_warehouse_ids), 0) = 0 THEN
    IF v_role = 'OWNER' THEN RETURN true; END IF;
    RAISE EXCEPTION 'WAREHOUSE_REQUIRED';
  END IF;

  v_permission_key := CASE
    WHEN v_operation_type IN ('INWARD','SUPPLY','RECEIVE') THEN 'canInward'
    WHEN v_operation_type IN ('DISBURSEMENT','ISSUE','DISBURSE_OR_TRANSFER') THEN 'canDisburse'
    WHEN v_operation_type = 'ADD_ITEM_TO_WAREHOUSE' THEN 'canAddItem'
    WHEN v_operation_type = 'ADD_OR_MANAGE_CATALOG' THEN 'canAddCatalogItem'
    WHEN v_operation_type = 'REMOVE_ITEM_FROM_WAREHOUSE' THEN 'canDeleteItem'
    WHEN v_operation_type IN ('DELETE_ITEM','ITEM_DELETE') THEN 'canDeleteCatalogItem'
    WHEN v_operation_type IN ('EDIT_OR_DELETE','ITEM_EDIT','INVENTORY_EDIT','EDIT_INVENTORY','EDIT_SERIALS','SERIAL_RECONCILIATION','ADJUSTMENT','STOCK_ADJUSTMENT','ADJUST_STOCK') THEN 'canEditInventory'
    WHEN v_operation_type = 'BACKUP_RESTORE' THEN 'canBackup'
    WHEN v_operation_type = 'TRANSFER' THEN 'canTransferDisabled'
    WHEN v_operation_type IN ('EXCLUDE_SERIALS','EXCLUDE_SERIAL_UNITS') THEN 'canExcludeSerialUnits'
    WHEN v_operation_type IN ('RESTORE_EXCLUDED_ITEMS','RESTORE_EXCLUDED_SERIALS') THEN 'canRestoreExcludedItems'
    WHEN v_operation_type IN ('DELETE_EXCLUDED_ITEMS','DELETED_EXCLUDED_SERIAL_ROWS') THEN 'canDeleteExcludedItems'
    WHEN v_operation_type IN ('DELETED_WAREHOUSE_ITEM_ROW','DELETED_WAREHOUSE_SERIAL_ROWS') THEN 'canDeleteItem'
    WHEN v_operation_type = 'DELETE_WAREHOUSE' THEN 'canDeleteWarehouse'
    WHEN v_operation_type = 'EDIT_ISSUE_VOUCHER' THEN 'canEditIssueVoucher'
    WHEN v_operation_type = 'DELETE_ISSUE_VOUCHER' THEN 'canDeleteIssueVoucher'
    WHEN v_operation_type = 'EDIT_SUPPLY_VOUCHER' THEN 'canEditSupplyVoucher'
    WHEN v_operation_type = 'DELETE_SUPPLY_VOUCHER' THEN 'canDeleteSupplyVoucher'
    WHEN v_operation_type = 'RESTORE_DELETED_ROWS' THEN 'canRestoreDeletedItems'
    WHEN v_operation_type = 'DELETE_DELETED_ROWS' THEN 'canDeleteDeletedItems'
    WHEN v_operation_type = 'RESTORE_DELETED_EXCLUDED_ROWS' THEN 'canRestoreDeletedExcludedItems'
    WHEN v_operation_type = 'DELETE_DELETED_EXCLUDED_ROWS' THEN 'canDeleteDeletedExcludedItems'
    WHEN v_operation_type = 'EDIT_CATALOG_ITEMS' THEN 'canEditCatalogItems'
    WHEN v_operation_type = 'MANAGE_UNITS_AND_CATEGORIES' THEN 'canManageUnitsAndCategories'
    WHEN v_operation_type IN ('ADD_PERSONNEL','EDIT_PERSONNEL','DELETE_PERSONNEL','EDIT_PERSONNEL_WITH_ARMING') THEN 'canAddPersonnel'
    WHEN v_operation_type = 'EDIT_PERSONNEL_ARMING_ONLY' THEN 'canEditPersonnelArming'
    WHEN v_operation_type = 'CORRECT_PERSONNEL_EXCEL' THEN 'canCorrectPersonnelExcel'
    WHEN v_operation_type = 'CORRECT_PERSONNEL_ARMING_EXCEL' THEN 'canCorrectPersonnelArmingExcel'
    WHEN v_operation_type = 'CORRECT_PERSONNEL_EXCEL_WITH_ARMING' THEN 'canCorrectPersonnelExcel'
    WHEN v_operation_type = 'SAVE_PERSONNEL_REPORT' THEN 'canSavePersonnelReports'
    WHEN v_operation_type = 'SAVE_PERSONNEL_ARMING_REPORT' THEN 'canSavePersonnelArmingReports'
    WHEN v_operation_type = 'VIEW_REPORTS' THEN 'canReports'
    WHEN v_operation_type = 'DELETE_OPERATION_LOGS' THEN 'canView'
    ELSE NULL
  END;
  v_secondary_permission_key := CASE
    WHEN v_operation_type = 'EDIT_PERSONNEL_WITH_ARMING' THEN 'canEditPersonnelArming'
    WHEN v_operation_type = 'CORRECT_PERSONNEL_EXCEL_WITH_ARMING' THEN 'canCorrectPersonnelArmingExcel'
    ELSE NULL
  END;

  FOREACH v_warehouse IN ARRAY p_warehouse_ids LOOP
    IF v_operation_type IN (
      'RESTORE_EXCLUDED_ITEMS','RESTORE_EXCLUDED_SERIALS','DELETE_EXCLUDED_ITEMS',
      'DELETED_EXCLUDED_SERIAL_ROWS','RESTORE_DELETED_ROWS','DELETE_DELETED_ROWS',
      'RESTORE_DELETED_EXCLUDED_ROWS','DELETE_DELETED_EXCLUDED_ROWS'
    ) AND NOT EXISTS (
      SELECT 1 FROM public.workspaces w
      WHERE w.id = p_workspace AND w.owner_user_id = auth.uid()
    ) AND EXISTS (
      SELECT 1 FROM public.warehouses w
      WHERE w.id = v_warehouse AND w.workspace_id = p_workspace
        AND lower(trim(w.name)) = lower('البشرية')
    ) THEN RAISE EXCEPTION 'PERSONNEL_ARCHIVE_ACTION_DISABLED'; END IF;

    IF NOT EXISTS (
      SELECT 1 FROM public.warehouses w
      WHERE w.id = v_warehouse AND w.workspace_id = p_workspace
    ) THEN RAISE EXCEPTION 'WAREHOUSE_NOT_IN_WORKSPACE'; END IF;

    SELECT wc.dedicated_user_id INTO v_dedicated_user
    FROM public.warehouse_control wc WHERE wc.warehouse_id = v_warehouse;
    IF v_dedicated_user IS NOT NULL AND v_dedicated_user <> auth.uid() THEN
      SELECT EXISTS (
        SELECT 1 FROM public.device_presence dp
        JOIN public.devices d ON d.id = dp.device_id
        WHERE dp.workspace_id = p_workspace AND dp.user_id = v_dedicated_user
          AND dp.last_seen_at > now() - interval '30 seconds' AND NOT d.is_revoked
      ) INTO v_online;
      IF v_online AND v_role IS DISTINCT FROM 'OWNER' THEN
        RAISE EXCEPTION 'WAREHOUSE_LOCKED_BY_ASSIGNED_USER';
      END IF;
    END IF;

    IF v_role IS DISTINCT FROM 'OWNER' AND (
      v_permission_key IS NULL OR NOT EXISTS (
        SELECT 1 FROM public.warehouse_memberships wm
        WHERE wm.warehouse_id = v_warehouse AND wm.user_id = auth.uid()
          AND coalesce((wm.permissions ->> v_permission_key)::boolean, false)
          AND (v_secondary_permission_key IS NULL OR
               coalesce((wm.permissions ->> v_secondary_permission_key)::boolean, false))
      )
    ) THEN RAISE EXCEPTION 'WAREHOUSE_ACCESS_DENIED'; END IF;
  END LOOP;
  RETURN true;
END;
$function$;

CREATE OR REPLACE FUNCTION public.submit_stock_operation(
  p_workspace uuid,
  p_client_operation_id uuid,
  p_device uuid,
  p_operation_type text,
  p_warehouse_ids uuid[],
  p_payload jsonb,
  p_title text,
  p_details text DEFAULT ''
) RETURNS public.stock_operations
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path TO ''
AS $function$
DECLARE v_op public.stock_operations;
BEGIN
  IF auth.uid() IS NULL THEN RAISE EXCEPTION 'AUTH_REQUIRED'; END IF;
  IF p_client_operation_id IS NULL THEN RAISE EXCEPTION 'OPERATION_ID_REQUIRED'; END IF;
  IF nullif(trim(coalesce(p_operation_type, '')), '') IS NULL THEN RAISE EXCEPTION 'OPERATION_TYPE_REQUIRED'; END IF;
  IF coalesce(cardinality(p_warehouse_ids), 0) = 0 THEN RAISE EXCEPTION 'WAREHOUSE_REQUIRED'; END IF;
  IF NOT private.is_workspace_member(p_workspace) THEN RAISE EXCEPTION 'NOT_WORKSPACE_MEMBER'; END IF;
  IF NOT EXISTS (
    SELECT 1 FROM public.devices d
    WHERE d.id = p_device AND d.workspace_id = p_workspace
      AND d.user_id = auth.uid() AND NOT d.is_revoked
  ) THEN RAISE EXCEPTION 'DEVICE_NOT_AUTHORIZED'; END IF;

  SELECT * INTO v_op FROM public.stock_operations so
  WHERE so.workspace_id = p_workspace AND so.client_operation_id = p_client_operation_id
  FOR UPDATE;
  IF FOUND THEN
    IF v_op.actor_user_id IS DISTINCT FROM auth.uid()
       OR v_op.device_id IS DISTINCT FROM p_device
       OR v_op.operation_type IS DISTINCT FROM upper(trim(p_operation_type))
       OR v_op.warehouse_ids IS DISTINCT FROM p_warehouse_ids
       OR v_op.payload IS DISTINCT FROM coalesce(p_payload, '{}'::jsonb) THEN
      RAISE EXCEPTION 'IDEMPOTENCY_KEY_REUSED';
    END IF;
    RETURN v_op;
  END IF;

  PERFORM public.check_cloud_warehouse_access(p_workspace,p_device,p_operation_type,p_warehouse_ids);
  INSERT INTO public.stock_operations(
    workspace_id,client_operation_id,actor_user_id,device_id,operation_type,warehouse_ids,payload,status
  ) VALUES (
    p_workspace,p_client_operation_id,auth.uid(),p_device,upper(trim(p_operation_type)),
    p_warehouse_ids,coalesce(p_payload,'{}'::jsonb),'ACCEPTED'
  )
  ON CONFLICT (workspace_id,client_operation_id) DO NOTHING
  RETURNING * INTO v_op;

  IF NOT FOUND THEN
    SELECT * INTO v_op FROM public.stock_operations so
    WHERE so.workspace_id=p_workspace AND so.client_operation_id=p_client_operation_id;
    IF v_op.actor_user_id IS DISTINCT FROM auth.uid()
       OR v_op.device_id IS DISTINCT FROM p_device
       OR v_op.operation_type IS DISTINCT FROM upper(trim(p_operation_type))
       OR v_op.warehouse_ids IS DISTINCT FROM p_warehouse_ids
       OR v_op.payload IS DISTINCT FROM coalesce(p_payload, '{}'::jsonb) THEN
      RAISE EXCEPTION 'IDEMPOTENCY_KEY_REUSED';
    END IF;
    RETURN v_op;
  END IF;

  INSERT INTO public.operation_audit_logs(
    workspace_id,operation_id,actor_user_id,device_name,operation_type,title,details
  )
  SELECT p_workspace,v_op.id,auth.uid(),d.device_name,upper(trim(p_operation_type)),
         coalesce(p_title,''),coalesce(p_details,'')
  FROM public.devices d
  WHERE d.id=p_device AND d.workspace_id=p_workspace;

  INSERT INTO public.user_notifications(
    workspace_id,recipient_user_id,notification_type,title,body,related_operation_id
  )
  SELECT DISTINCT p_workspace,wm.user_id,'STOCK_OPERATION',
         coalesce(p_title,''),coalesce(p_details,''),v_op.id
  FROM public.warehouse_memberships wm
  WHERE wm.warehouse_id=ANY(p_warehouse_ids)
    AND wm.user_id<>auth.uid()
    AND coalesce((wm.permissions ->> 'canView')::boolean,false);

  RETURN v_op;
END;
$function$;
