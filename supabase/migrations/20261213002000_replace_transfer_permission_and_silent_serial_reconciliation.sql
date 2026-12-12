-- Retire the warehouse-transfer grant, add an explicit excluded-unit grant,
-- and keep automatic serial reconciliation as a silent, sync-only snapshot.

DO $migration$
DECLARE
  v_def text;
  v_old text;
  v_new text;
BEGIN
  v_def := pg_get_functiondef(
    'public.check_cloud_warehouse_access(uuid,uuid,text,uuid[])'::regprocedure
  );

  v_old := $old$    when v_operation_type = 'TRANSFER' then 'canTransfer'$old$;
  v_new := $new$    when v_operation_type = 'TRANSFER' then 'canTransferDisabled'
    when v_operation_type in ('EXCLUDE_SERIALS', 'EXCLUDE_SERIAL_UNITS') then 'canExcludeSerialUnits'
    when v_operation_type = 'SERIAL_RECONCILIATION' then 'canEditInventory'$new$;

  IF position(v_old IN v_def) > 0 THEN
    v_def := replace(v_def, v_old, v_new);
  ELSIF position('canTransferDisabled' IN v_def) = 0
     OR position('canExcludeSerialUnits' IN v_def) = 0
     OR position('SERIAL_RECONCILIATION' IN v_def) = 0 THEN
    RAISE EXCEPTION 'Could not locate transfer permission mapping in check_cloud_warehouse_access';
  END IF;

  EXECUTE v_def;

  -- Revoke old transfer grants already stored on linked warehouse memberships.
  UPDATE public.warehouse_memberships
  SET permissions = jsonb_set(
    COALESCE(permissions, '{}'::jsonb),
    '{canTransfer}',
    'false'::jsonb,
    true
  )
  WHERE COALESCE((permissions ->> 'canTransfer')::boolean, false);

  -- Reconciliation snapshots still create a stock-operation envelope and delivery
  -- receipts so the current serial rows/tombstones reach linked devices. They must
  -- not create audit-history rows or user-facing notifications.
  v_def := pg_get_functiondef(
    'public.push_cloud_entity_snapshot(uuid,uuid,uuid,text,uuid[],text,text,jsonb)'::regprocedure
  );

  v_old := $old$
  INSERT INTO public.operation_audit_logs(
    workspace_id, operation_id, actor_user_id, device_name,
    operation_type, title, details
  )
  SELECT p_workspace, v_operation_id, auth.uid(), d.device_name,
         upper(trim(COALESCE(p_operation_type, 'GENERAL'))),
         COALESCE(p_title, ''), COALESCE(p_details, '')
  FROM public.devices d
  WHERE d.id = p_device AND d.workspace_id = p_workspace;

  INSERT INTO public.user_notifications(
    workspace_id, recipient_user_id, notification_type, title, body, related_operation_id
  )
  SELECT DISTINCT p_workspace, recipients.user_id, 'CLOUD_STOCK_OPERATION',
         COALESCE(p_title, 'تحديث مخزني'),
         COALESCE(p_details, ''), v_operation_id
  FROM (
    SELECT wm.user_id
    FROM public.warehouse_memberships wm
    WHERE wm.warehouse_id = ANY(COALESCE(p_warehouse_ids, '{}'::uuid[]))
      AND COALESCE((wm.permissions ->> 'canView')::boolean, false)
    UNION
    SELECT w.owner_user_id
    FROM public.workspaces w
    WHERE w.id = p_workspace
  ) recipients
  WHERE recipients.user_id <> auth.uid();

  IF COALESCE(cardinality(p_warehouse_ids), 0) = 0 THEN
    INSERT INTO public.user_notifications(
      workspace_id, recipient_user_id, notification_type, title, body, related_operation_id
    )
    SELECT p_workspace, m.user_id, 'CLOUD_DATA_UPDATED',
           COALESCE(p_title, 'تحديث بيانات سحابية'),
           COALESCE(p_details, ''), v_operation_id
    FROM public.workspace_members m
    WHERE m.workspace_id = p_workspace
      AND m.is_active
      AND m.user_id <> auth.uid()
      AND (
        m.role = 'OWNER'
        OR EXISTS (
          SELECT 1
          FROM public.warehouse_memberships wm
          JOIN public.warehouses w ON w.id = wm.warehouse_id
          WHERE w.workspace_id = p_workspace
            AND wm.user_id = m.user_id
            AND COALESCE((wm.permissions ->> 'canView')::boolean, false)
        )
      );
  END IF;
$old$;

  v_new := $new$
  IF upper(trim(COALESCE(p_operation_type, ''))) <> 'SERIAL_RECONCILIATION' THEN
    INSERT INTO public.operation_audit_logs(
      workspace_id, operation_id, actor_user_id, device_name,
      operation_type, title, details
    )
    SELECT p_workspace, v_operation_id, auth.uid(), d.device_name,
           upper(trim(COALESCE(p_operation_type, 'GENERAL'))),
           COALESCE(p_title, ''), COALESCE(p_details, '')
    FROM public.devices d
    WHERE d.id = p_device AND d.workspace_id = p_workspace;

    INSERT INTO public.user_notifications(
      workspace_id, recipient_user_id, notification_type, title, body, related_operation_id
    )
    SELECT DISTINCT p_workspace, recipients.user_id, 'CLOUD_STOCK_OPERATION',
           COALESCE(p_title, 'تحديث مخزني'),
           COALESCE(p_details, ''), v_operation_id
    FROM (
      SELECT wm.user_id
      FROM public.warehouse_memberships wm
      WHERE wm.warehouse_id = ANY(COALESCE(p_warehouse_ids, '{}'::uuid[]))
        AND COALESCE((wm.permissions ->> 'canView')::boolean, false)
      UNION
      SELECT w.owner_user_id
      FROM public.workspaces w
      WHERE w.id = p_workspace
    ) recipients
    WHERE recipients.user_id <> auth.uid();

    IF COALESCE(cardinality(p_warehouse_ids), 0) = 0 THEN
      INSERT INTO public.user_notifications(
        workspace_id, recipient_user_id, notification_type, title, body, related_operation_id
      )
      SELECT p_workspace, m.user_id, 'CLOUD_DATA_UPDATED',
             COALESCE(p_title, 'تحديث بيانات سحابية'),
             COALESCE(p_details, ''), v_operation_id
      FROM public.workspace_members m
      WHERE m.workspace_id = p_workspace
        AND m.is_active
        AND m.user_id <> auth.uid()
        AND (
          m.role = 'OWNER'
          OR EXISTS (
            SELECT 1
            FROM public.warehouse_memberships wm
            JOIN public.warehouses w ON w.id = wm.warehouse_id
            WHERE w.workspace_id = p_workspace
              AND wm.user_id = m.user_id
              AND COALESCE((wm.permissions ->> 'canView')::boolean, false)
          )
        );
    END IF;
  END IF;
$new$;

  IF position(v_old IN v_def) > 0 THEN
    v_def := replace(v_def, v_old, v_new);
  ELSIF position('p_operation_type' IN v_def) = 0
     OR position('SERIAL_RECONCILIATION' IN v_def) = 0 THEN
    RAISE EXCEPTION 'Could not locate snapshot audit/notification block';
  END IF;

  EXECUTE v_def;
END;
$migration$;
