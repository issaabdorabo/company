
DO $migration$
DECLARE
  v_definition text;
  v_old_warehouse text;
  v_new_warehouse text;
  v_old_control text;
  v_new_control text;
BEGIN
  v_definition := pg_get_functiondef(
    'public.check_cloud_warehouse_access(uuid,uuid,text,uuid[])'::regprocedure
  );

  v_old_warehouse := $old$    IF NOT EXISTS (
      SELECT 1
      FROM public.warehouses w
      WHERE w.id = v_warehouse
        AND w.workspace_id = p_workspace
    ) THEN
      RAISE EXCEPTION 'WAREHOUSE_NOT_IN_WORKSPACE';
    END IF;$old$;
  v_new_warehouse := $new$    IF NOT EXISTS (
      SELECT 1
      FROM public.warehouses w
      WHERE w.id = v_warehouse
        AND w.workspace_id = p_workspace
    ) THEN
      RAISE EXCEPTION 'WAREHOUSE_NOT_IN_WORKSPACE';
    END IF;

    PERFORM 1
    FROM public.warehouses w
    WHERE w.id = v_warehouse
      AND w.workspace_id = p_workspace
    FOR UPDATE;$new$;

  v_old_control := $old$    WHERE wc.warehouse_id = v_warehouse;$old$;
  v_new_control := $new$    WHERE wc.warehouse_id = v_warehouse
    FOR UPDATE;$new$;

  IF position(v_old_warehouse IN v_definition) = 0
     OR position(v_old_control IN v_definition) = 0 THEN
    RAISE EXCEPTION 'Could not locate warehouse authorization checks to lock';
  END IF;
  v_definition := replace(v_definition, v_old_warehouse, v_new_warehouse);
  v_definition := replace(v_definition, v_old_control, v_new_control);
  EXECUTE v_definition;
END;
$migration$;
