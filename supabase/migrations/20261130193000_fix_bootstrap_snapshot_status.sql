-- Align snapshot RPC and its receipt trigger with the allowed delivery states.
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

ALTER TABLE public.stock_operations
  DROP CONSTRAINT IF EXISTS stock_operations_status_check;
ALTER TABLE public.stock_operations
  ADD CONSTRAINT stock_operations_status_check
  CHECK (status = ANY (ARRAY[
    'PENDING'::text, 'ACCEPTED'::text, 'REJECTED'::text, 'CONFLICT'::text,
    'PENDING_DELIVERY'::text, 'DELIVERED'::text
  ]));

REVOKE ALL ON FUNCTION public.get_my_workspace_warehouse_map(uuid) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.get_my_workspace_warehouse_map(uuid) TO authenticated;
REVOKE ALL ON FUNCTION public.get_my_warehouse_permissions(uuid) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.get_my_warehouse_permissions(uuid) TO authenticated;
REVOKE ALL ON FUNCTION public.list_pending_stock_operations(uuid,timestamptz,integer) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.list_pending_stock_operations(uuid,timestamptz,integer) TO authenticated;
GRANT SELECT ON TABLE public.cloud_entity_records TO authenticated;
REVOKE ALL ON FUNCTION public.push_cloud_entity_snapshot(uuid,uuid,uuid,text,uuid[],text,text,jsonb) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.push_cloud_entity_snapshot(uuid,uuid,uuid,text,uuid[],text,text,jsonb) TO authenticated;
