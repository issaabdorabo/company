-- Prevent disallowed-category operations from being delivered to a linked device.
-- Filter both newly-created receipts and older pending receipts at read time.

DO $migration$
DECLARE
  v_def text;
  v_marker text := $marker$  on conflict do nothing;$marker$;
  v_replacement text := $replacement$    AND private.operation_notification_recipient_allowed(
      v_op.workspace_id,
      d.user_id,
      v_op.warehouse_ids,
      v_op.payload,
      '[]'::jsonb
    )
  on conflict do nothing;$replacement$;
BEGIN
  v_def := pg_get_functiondef(
    'public.enqueue_stock_operation_receipts(uuid)'::regprocedure
  );
  IF position('private.operation_notification_recipient_allowed(' IN v_def) = 0 THEN
    IF position(v_marker IN v_def) = 0 THEN
      RAISE EXCEPTION 'Could not locate operation receipt conflict clause';
    END IF;
    v_def := replace(v_def, v_marker, v_replacement);
    EXECUTE v_def;
  END IF;
END;
$migration$;

DO $migration$
DECLARE
  v_def text;
  v_marker text := $marker$  ORDER BY so.created_at, so.id$marker$;
  v_replacement text := $replacement$    AND private.operation_notification_recipient_allowed(
      so.workspace_id,
      auth.uid(),
      so.warehouse_ids,
      so.payload,
      '[]'::jsonb
    )
  ORDER BY so.created_at, so.id$replacement$;
BEGIN
  v_def := pg_get_functiondef(
    'public.list_pending_stock_operations(uuid,timestamptz,integer)'::regprocedure
  );
  IF position('private.operation_notification_recipient_allowed(' IN v_def) = 0 THEN
    IF position(v_marker IN v_def) = 0 THEN
      RAISE EXCEPTION 'Could not locate pending operation ordering clause';
    END IF;
    v_def := replace(v_def, v_marker, v_replacement);
    EXECUTE v_def;
  END IF;
END;
$migration$;
