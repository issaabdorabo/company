-- Permit the personnel module to use the same scoped entity snapshot pipeline.
-- Warehouse access remains enforced by check_cloud_warehouse_access using EDIT_INVENTORY.
DO $migration$
DECLARE
  v_definition text;
  v_old text := '''voucher_item'',''serial'',''serial_sub_unit''';
  v_new text := '''voucher_item'',''serial'',''serial_sub_unit'',''personnel'',''personnel_option''';
BEGIN
  SELECT pg_get_functiondef(
    'public.push_cloud_entity_snapshot(uuid,uuid,uuid,text,uuid[],text,text,jsonb)'::regprocedure
  )
  INTO v_definition;

  IF position(v_new in v_definition) > 0 THEN
    RETURN;
  END IF;

  IF position(v_old in v_definition) = 0 THEN
    RAISE EXCEPTION 'Expected entity allowlist was not found; refusing to change push_cloud_entity_snapshot';
  END IF;

  v_definition := replace(v_definition, v_old, v_new);
  EXECUTE v_definition;
END
$migration$;
