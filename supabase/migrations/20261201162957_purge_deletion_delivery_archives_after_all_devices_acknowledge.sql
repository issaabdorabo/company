CREATE OR REPLACE FUNCTION public.acknowledge_cloud_operation_received(
    p_operation_id uuid,
    p_device uuid
)
RETURNS boolean
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path TO ''
AS $function$
DECLARE
    v_workspace uuid;
    v_updated integer := 0;
    v_operation_type text;
    v_payload jsonb;
BEGIN
    IF auth.uid() IS NULL THEN RAISE EXCEPTION 'AUTH_REQUIRED'; END IF;

    SELECT d.workspace_id
      INTO v_workspace
    FROM public.devices d
    WHERE d.id = p_device
      AND d.user_id = auth.uid()
      AND NOT d.is_revoked;

    IF v_workspace IS NULL THEN RAISE EXCEPTION 'DEVICE_NOT_AUTHORIZED'; END IF;

    UPDATE public.operation_device_receipts r
       SET status = 'RECEIVED',
           received_at = COALESCE(r.received_at, now())
     WHERE r.operation_id = p_operation_id
       AND r.target_device_id = p_device
       AND r.target_user_id = auth.uid()
       AND r.status = 'PENDING';

    GET DIAGNOSTICS v_updated = ROW_COUNT;

    IF v_updated = 0 AND NOT EXISTS (
        SELECT 1
        FROM public.operation_device_receipts r
        WHERE r.operation_id = p_operation_id
          AND r.target_device_id = p_device
          AND r.target_user_id = auth.uid()
          AND r.status = 'RECEIVED'
    ) THEN
        RAISE EXCEPTION 'DELIVERY_RECEIPT_NOT_FOUND';
    END IF;

    UPDATE public.operation_device_receipts r
       SET status = 'RECEIVED',
           received_at = COALESCE(r.received_at, now())
      FROM public.devices d
     WHERE r.operation_id = p_operation_id
       AND r.target_device_id = d.id
       AND d.is_revoked
       AND r.status = 'PENDING';

    SELECT so.operation_type, so.payload
      INTO v_operation_type, v_payload
    FROM public.stock_operations so
    WHERE so.id = p_operation_id
      AND so.workspace_id = v_workspace
    FOR UPDATE;

    IF NOT FOUND THEN
        RETURN true;
    END IF;

    IF NOT EXISTS (
        SELECT 1
        FROM public.operation_device_receipts r
        WHERE r.operation_id = p_operation_id
          AND r.status = 'PENDING'
    ) THEN
        UPDATE public.stock_operations so
           SET status = 'DELIVERED'
         WHERE so.id = p_operation_id
           AND so.workspace_id = v_workspace;

        IF COALESCE(v_payload ->> 'kind', '') IN ('ENTITY_DELETIONS', 'VOUCHER_DELETE')
           OR upper(COALESCE(v_operation_type, '')) LIKE 'DELETE\_%' ESCAPE '\' THEN
            DELETE FROM public.operation_audit_logs
             WHERE operation_id = p_operation_id;
            DELETE FROM public.user_notifications
             WHERE related_operation_id = p_operation_id;
            DELETE FROM public.stock_operations
             WHERE id = p_operation_id
               AND workspace_id = v_workspace;
        END IF;
    END IF;

    RETURN true;
END;
$function$;