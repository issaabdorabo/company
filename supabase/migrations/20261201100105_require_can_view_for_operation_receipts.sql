-- Manual receipt creation must not deliver an operation to a member
-- who has a warehouse membership but no permission to view that warehouse.
DO $$
DECLARE
  v_def text;
  v_old text := $old$wm.warehouse_id = any(v_op.warehouse_ids)$old$;
  v_new text := $new$(wm.warehouse_id = any(v_op.warehouse_ids)
           and coalesce((wm.permissions ->> 'canView')::boolean, false))$new$;
  v_guard text := $guard$wm.warehouse_id = any(v_op.warehouse_ids)
           and coalesce((wm.permissions ->> 'canView')::boolean, false)$guard$;
BEGIN
  v_def := pg_get_functiondef(
    'public.enqueue_stock_operation_receipts(uuid)'::regprocedure
  );

  IF position(v_guard IN v_def) = 0 THEN
    IF length(v_def) - length(replace(v_def, v_old, '')) <> length(v_old) THEN
      RAISE EXCEPTION 'Expected one recipient warehouse predicate in enqueue_stock_operation_receipts';
    END IF;
    v_def := replace(v_def, v_old, v_new);
    EXECUTE v_def;
  END IF;
END $$;
