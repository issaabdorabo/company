-- Fix the bootstrap snapshot RPC to use a stock_operations status
-- accepted by the existing status check constraint.
DO $$
DECLARE
  v_def text;
  v_old text := $old$'PENDING_DELIVERY'$old$;
  v_new text := $new$'ACCEPTED'$new$;
BEGIN
  v_def := pg_get_functiondef(
    'public.push_cloud_entity_snapshot(uuid,uuid,uuid,text,uuid[],text,text,jsonb)'::regprocedure
  );
  IF position(v_old in v_def) = 0 THEN
    IF position(v_new in v_def) = 0 THEN
      RAISE EXCEPTION 'push_cloud_entity_snapshot status mapping changed; refusing unsafe rewrite';
    END IF;
  ELSE
    v_def := replace(v_def, v_old, v_new);
    EXECUTE v_def;
  END IF;
END $$;
