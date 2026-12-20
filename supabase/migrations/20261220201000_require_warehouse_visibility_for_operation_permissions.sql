
DO $migration$
DECLARE
  v_definition text;
  v_old text;
  v_new text;
BEGIN
  v_definition := pg_get_functiondef(
    'public.check_cloud_warehouse_access(uuid,uuid,text,uuid[])'::regprocedure
  );
  v_old := $old$          AND coalesce((wm.permissions ->> v_permission_key)::boolean, false)$old$;
  v_new := $new$          AND coalesce((wm.permissions ->> 'canView')::boolean, false)
          AND coalesce((wm.permissions ->> v_permission_key)::boolean, false)$new$;

  IF position(v_old IN v_definition) > 0 THEN
    v_definition := replace(v_definition, v_old, v_new);
  ELSIF position('wm.permissions ->> ''canView''' IN v_definition) = 0 THEN
    RAISE EXCEPTION 'Could not locate warehouse visibility permission check';
  END IF;
  EXECUTE v_definition;
END;
$migration$;
