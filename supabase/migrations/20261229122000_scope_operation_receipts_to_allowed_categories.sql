-- Prevent disallowed-category operations from being delivered to a linked device.
-- Filter both newly-created receipts and older pending receipts at read time.

DO $migration$
DECLARE
  v_def text;
  v_old text := $old$
    )
  on conflict do nothing;
$old$;
  v_new text := $new$
    )
    AND private.operation_notification_recipient_allowed(
      v_op.workspace_id,
      d.user_id,
      v_op.warehouse_ids,
      v_op.payload,
      '[]'::jsonb
    )
  on conflict do nothing;
$new$;
BEGIN
  v_def := pg_get_functiondef(
    'public.enqueue_stock_operation_receipts(uuid)'::regprocedure
  );
  IF position(v_new IN v_def) = 0 THEN
    IF position(v_old IN v_def) = 0 THEN
      RAISE EXCEPTION 'Could not locate operation receipt recipient filter';
    END IF;
    v_def := replace(v_def, v_old, v_new);
    EXECUTE v_def;
  END IF;
END;
$migration$;

DO $migration$
DECLARE
  v_def text;
  v_old text := $old$
    and so.created_at >= coalesce(p_after, 'epoch'::timestamptz)
  order by so.created_at, so.id
$old$;
  v_new text := $new$
    and so.created_at >= coalesce(p_after, 'epoch'::timestamptz)
    and private.operation_notification_recipient_allowed(
      so.workspace_id,
      auth.uid(),
      so.warehouse_ids,
      so.payload,
      '[]'::jsonb
    )
  order by so.created_at, so.id
$new$;
BEGIN
  v_def := pg_get_functiondef(
    'public.list_pending_stock_operations(uuid,timestamptz,integer)'::regprocedure
  );
  IF position(v_new IN v_def) = 0 THEN
    IF position(v_old IN v_def) = 0 THEN
      RAISE EXCEPTION 'Could not locate pending operation delivery filter';
    END IF;
    v_def := replace(v_def, v_old, v_new);
    EXECUTE v_def;
  END IF;
END;
$migration$;
