-- Add a distinct per-warehouse delete permission, support ADJUST_STOCK in the
-- operation RPC, and let the workspace owner adjust a dedicated warehouse
-- even when the assigned secondary device is currently online.

DO $migration$
DECLARE
  v_def text;
  v_old text;
  v_new text;
BEGIN
  v_def := pg_get_functiondef(
    'public.check_cloud_warehouse_access(uuid,uuid,text,uuid[])'::regprocedure
  );
  IF position('DELETE_WAREHOUSE' IN v_def) = 0 THEN
    v_old := $old$when upper(trim(p_operation_type)) = 'TRANSFER' then 'canTransfer'$old$;
    v_new := $new$when upper(trim(p_operation_type)) = 'TRANSFER' then 'canTransfer'
    when upper(trim(p_operation_type)) = 'DELETE_WAREHOUSE' then 'canDeleteWarehouse'$new$;
    IF position(v_old IN v_def) = 0 THEN
      RAISE EXCEPTION 'Could not locate permission mapping in check_cloud_warehouse_access';
    END IF;
    v_def := replace(v_def, v_old, v_new);
    EXECUTE v_def;
  END IF;

  v_def := pg_get_functiondef(
    'public.submit_stock_operation(uuid,uuid,uuid,text,uuid[],jsonb,text,text)'::regprocedure
  );

  IF position('ADJUST_STOCK' IN v_def) = 0 THEN
    v_old := $old$WHEN upper(trim(p_operation_type)) IN ('ADJUSTMENT', 'STOCK_ADJUSTMENT') THEN 'canAdjust'$old$;
    v_new := $new$WHEN upper(trim(p_operation_type)) IN ('ADJUST_STOCK', 'ADJUSTMENT', 'STOCK_ADJUSTMENT') THEN 'canAdjust'$new$;
    IF position(v_old IN v_def) = 0 THEN
      RAISE EXCEPTION 'Could not locate adjustment mapping in submit_stock_operation';
    END IF;
    v_def := replace(v_def, v_old, v_new);
  END IF;

  IF position('DELETE_WAREHOUSE' IN v_def) = 0 THEN
    v_old := $old$    ELSE 'canEdit'
  END;$old$;
    v_new := $new$    WHEN upper(trim(p_operation_type)) = 'DELETE_WAREHOUSE' THEN 'canDeleteWarehouse'
    ELSE 'canEdit'
  END;$new$;
    IF position(v_old IN v_def) = 0 THEN
      RAISE EXCEPTION 'Could not locate fallback permission mapping in submit_stock_operation';
    END IF;
    v_def := replace(v_def, v_old, v_new);
  END IF;

  IF position('v_assigned_user_online AND v_role IS DISTINCT FROM ''OWNER''' IN v_def) = 0 THEN
    v_old := $old$      IF v_assigned_user_online THEN
        RAISE EXCEPTION 'WAREHOUSE_LOCKED_BY_ASSIGNED_USER';
      END IF;$old$;
    v_new := $new$      IF v_assigned_user_online AND v_role IS DISTINCT FROM 'OWNER' THEN
        RAISE EXCEPTION 'WAREHOUSE_LOCKED_BY_ASSIGNED_USER';
      END IF;$new$;
    IF position(v_old IN v_def) = 0 THEN
      RAISE EXCEPTION 'Could not locate assigned-user lock in submit_stock_operation';
    END IF;
    v_def := replace(v_def, v_old, v_new);
  END IF;

  IF position('wm.permissions ->> ''canView''' IN v_def) = 0 THEN
    v_old := $old$  WHERE wm.warehouse_id = ANY(p_warehouse_ids)
    AND wm.user_id <> auth.uid();$old$;
    v_new := $new$  WHERE wm.warehouse_id = ANY(p_warehouse_ids)
    AND wm.user_id <> auth.uid()
    AND COALESCE((wm.permissions ->> 'canView')::boolean, false);$new$;
    IF position(v_old IN v_def) = 0 THEN
      RAISE EXCEPTION 'Could not locate notification recipient predicate in submit_stock_operation';
    END IF;
    v_def := replace(v_def, v_old, v_new);
  END IF;

  EXECUTE v_def;
END;
$migration$;
