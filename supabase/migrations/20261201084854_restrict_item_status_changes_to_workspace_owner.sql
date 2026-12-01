DO $$
DECLARE
  v_def text;
  v_anchor text := $anchor$IF v_entity_type NOT IN ($anchor$;
  v_guard text := $new$
    IF v_entity_type = 'item_status' AND v_role IS DISTINCT FROM 'OWNER' THEN
      RAISE EXCEPTION 'OWNER_ONLY_ITEM_STATUS';
    END IF;
$new$;
BEGIN
  v_def := pg_get_functiondef(
    'public.push_cloud_entity_snapshot(uuid,uuid,uuid,text,uuid[],text,text,jsonb)'::regprocedure
  );

  IF position('OWNER_ONLY_ITEM_STATUS' IN v_def) = 0 THEN
    IF position(v_anchor IN v_def) = 0 THEN
      RAISE EXCEPTION 'push_cloud_entity_snapshot record validation anchor not found';
    END IF;
    v_def := replace(v_def, v_anchor, v_guard || E'\n    ' || v_anchor);
    EXECUTE v_def;
  END IF;
END $$;
