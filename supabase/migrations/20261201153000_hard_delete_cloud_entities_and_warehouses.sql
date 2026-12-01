-- Hard-delete cloud data for entities explicitly deleted by an app user.
-- Keep workspaces, users, devices, active permissions, and every non-deleted record.
-- Deleting a warehouse cascades only its warehouse memberships/control and scoped cloud rows.

CREATE OR REPLACE FUNCTION public.push_cloud_entity_snapshot(
  p_workspace uuid,
  p_device uuid,
  p_client_operation_id uuid,
  p_operation_type text,
  p_warehouse_ids uuid[],
  p_title text,
  p_details text,
  p_records jsonb
)
RETURNS uuid
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path TO ''
AS $function$
DECLARE
  v_record jsonb;
  v_record_warehouse uuid;
  v_operation_id uuid;
  v_existing_payload jsonb;
  v_role text;
  v_document_id text;
  v_entity_type text;
  v_local_id bigint;
  v_records_hash text;
  v_catalog_permission text;
  v_deleted_records jsonb := '[]'::jsonb;
  v_operation_payload jsonb;
  v_device_name text;
  v_actor_name text;
BEGIN
  IF auth.uid() IS NULL THEN RAISE EXCEPTION 'AUTH_REQUIRED'; END IF;
  IF p_client_operation_id IS NULL THEN RAISE EXCEPTION 'OPERATION_ID_REQUIRED'; END IF;
  IF NOT private.is_workspace_member(p_workspace) THEN RAISE EXCEPTION 'NOT_WORKSPACE_MEMBER'; END IF;
  IF jsonb_typeof(COALESCE(p_records, '[]'::jsonb)) <> 'array' THEN
    RAISE EXCEPTION 'INVALID_RECORD_LIST';
  END IF;

  SELECT m.role, COALESCE(m.display_name, m.email, auth.uid()::text)
    INTO v_role, v_actor_name
  FROM public.workspace_members m
  WHERE m.workspace_id = p_workspace
    AND m.user_id = auth.uid()
    AND m.is_active;

  IF NOT EXISTS (
    SELECT 1 FROM public.devices d
    WHERE d.id = p_device
      AND d.workspace_id = p_workspace
      AND d.user_id = auth.uid()
      AND NOT d.is_revoked
  ) THEN
    RAISE EXCEPTION 'DEVICE_NOT_AUTHORIZED';
  END IF;

  SELECT d.device_name INTO v_device_name
  FROM public.devices d
  WHERE d.id = p_device AND d.workspace_id = p_workspace;

  v_records_hash := md5(COALESCE(p_records, '[]'::jsonb)::text);

  SELECT so.id, so.payload INTO v_operation_id, v_existing_payload
  FROM public.stock_operations so
  WHERE so.workspace_id = p_workspace
    AND so.client_operation_id = p_client_operation_id
  FOR UPDATE;

  -- Idempotent retry is checked before warehouse permission lookup: the first successful call
  -- may already have physically removed the warehouse mapping.
  IF v_operation_id IS NOT NULL THEN
    IF NOT EXISTS (
      SELECT 1
      FROM public.stock_operations so
      WHERE so.id = v_operation_id
        AND so.actor_user_id = auth.uid()
        AND so.device_id = p_device
        AND so.operation_type = upper(trim(COALESCE(p_operation_type, 'GENERAL')))
        AND so.warehouse_ids = COALESCE(p_warehouse_ids, '{}'::uuid[])
        AND so.payload ->> 'records_hash' = v_records_hash
    ) THEN
      RAISE EXCEPTION 'IDEMPOTENCY_KEY_REUSED';
    END IF;
    RETURN v_operation_id;
  END IF;

  IF COALESCE(cardinality(p_warehouse_ids), 0) > 0 THEN
    PERFORM public.check_cloud_warehouse_access(
      p_workspace, p_device, p_operation_type, p_warehouse_ids
    );
  ELSIF v_role IS DISTINCT FROM 'OWNER' THEN
    RAISE EXCEPTION 'WAREHOUSE_REQUIRED';
  END IF;

  v_catalog_permission := CASE
    WHEN upper(trim(COALESCE(p_operation_type, ''))) = 'EDIT_CATALOG_ITEMS'
      THEN 'canEditCatalogItems'
    WHEN upper(trim(COALESCE(p_operation_type, ''))) IN ('DELETE_ITEM', 'ITEM_DELETE')
      THEN 'canDeleteCatalogItem'
    WHEN upper(trim(COALESCE(p_operation_type, ''))) = 'REMOVE_ITEM_FROM_WAREHOUSE'
      THEN 'canDeleteItem'
    WHEN upper(trim(COALESCE(p_operation_type, ''))) = 'ADD_ITEM_TO_WAREHOUSE'
      THEN 'canAddItem'
    ELSE 'canAddCatalogItem'
  END;

  SELECT COALESCE(
    jsonb_agg(
      jsonb_build_object(
        'document_id', r.value ->> 'document_id',
        'entity_type', r.value ->> 'entity_type',
        'local_id', NULLIF(r.value ->> 'local_id', '')::bigint
      )
    ),
    '[]'::jsonb
  )
  INTO v_deleted_records
  FROM jsonb_array_elements(COALESCE(p_records, '[]'::jsonb)) AS r(value)
  WHERE COALESCE((r.value ->> 'is_deleted')::boolean, false);

  v_operation_payload := jsonb_build_object(
    'records_hash', v_records_hash,
    'entity_record_count', jsonb_array_length(COALESCE(p_records, '[]'::jsonb))
  );

  IF jsonb_array_length(v_deleted_records) > 0 THEN
    v_operation_payload := v_operation_payload || jsonb_build_object(
      'kind', 'ENTITY_DELETIONS',
      'deleted_records', v_deleted_records,
      'auditTitle', COALESCE(p_title, ''),
      'auditDetails', COALESCE(p_details, ''),
      'actorName', COALESCE(v_actor_name, auth.uid()::text),
      'deviceName', COALESCE(v_device_name, 'جهاز مرتبط'),
      'timestamp', floor(extract(epoch FROM now()) * 1000)::bigint
    );
  END IF;

  INSERT INTO public.stock_operations(
    workspace_id, client_operation_id, actor_user_id, device_id,
    operation_type, warehouse_ids, payload, status
  )
  VALUES (
    p_workspace, p_client_operation_id, auth.uid(), p_device,
    upper(trim(COALESCE(p_operation_type, 'GENERAL'))),
    COALESCE(p_warehouse_ids, '{}'::uuid[]),
    v_operation_payload,
    'ACCEPTED'
  )
  RETURNING id INTO v_operation_id;

  FOR v_record IN
    SELECT value FROM jsonb_array_elements(COALESCE(p_records, '[]'::jsonb))
  LOOP
    v_document_id := NULLIF(TRIM(COALESCE(v_record ->> 'document_id', '')), '');
    v_entity_type := NULLIF(TRIM(COALESCE(v_record ->> 'entity_type', '')), '');
    v_local_id := NULLIF(v_record ->> 'local_id', '')::bigint;
    v_record_warehouse := NULLIF(v_record ->> 'warehouse_id', '')::uuid;

    IF v_document_id IS NULL OR v_entity_type IS NULL OR v_local_id IS NULL THEN
      RAISE EXCEPTION 'INVALID_ENTITY_RECORD';
    END IF;

    IF v_entity_type = 'item_status' AND v_role IS DISTINCT FROM 'OWNER' THEN
      RAISE EXCEPTION 'OWNER_ONLY_ITEM_STATUS';
    END IF;

    IF v_entity_type NOT IN (
      'warehouse','item','beneficiary','supplier','party','category','unit',
      'smaller_unit','item_status','association','adjustment','voucher',
      'voucher_item','serial','serial_sub_unit'
    ) THEN
      RAISE EXCEPTION 'UNSUPPORTED_ENTITY_TYPE';
    END IF;

    IF v_record_warehouse IS NOT NULL THEN
      IF NOT (v_record_warehouse = ANY(COALESCE(p_warehouse_ids, '{}'::uuid[]))) THEN
        RAISE EXCEPTION 'ENTITY_WAREHOUSE_NOT_IN_OPERATION';
      END IF;
      IF NOT EXISTS (
        SELECT 1 FROM public.warehouses w
        WHERE w.id = v_record_warehouse AND w.workspace_id = p_workspace
      ) THEN
        RAISE EXCEPTION 'WAREHOUSE_NOT_IN_WORKSPACE';
      END IF;
    ELSIF v_role IS DISTINCT FROM 'OWNER' AND NOT EXISTS (
      SELECT 1 FROM public.warehouse_memberships wm
      WHERE wm.user_id = auth.uid()
        AND wm.warehouse_id = ANY(COALESCE(p_warehouse_ids, '{}'::uuid[]))
        AND COALESCE(
          (wm.permissions ->> v_catalog_permission)::boolean,
          CASE v_catalog_permission
            WHEN 'canDeleteCatalogItem' THEN (wm.permissions ->> 'canDeleteItem')::boolean
            WHEN 'canAddCatalogItem' THEN (wm.permissions ->> 'canAddItems')::boolean
            ELSE false
          END,
          false
        )
    ) THEN
      RAISE EXCEPTION 'GLOBAL_CATALOG_WRITE_DENIED';
    END IF;

    IF COALESCE((v_record ->> 'is_deleted')::boolean, false) THEN
      IF v_entity_type = 'warehouse' THEN
        IF upper(trim(COALESCE(p_operation_type, ''))) NOT IN ('DELETE_WAREHOUSE', 'EDIT_OR_DELETE')
           OR v_record_warehouse IS NULL THEN
          RAISE EXCEPTION 'WAREHOUSE_DELETE_REQUIRES_DELETE_OPERATION';
        END IF;

        -- FK CASCADE removes this warehouse's permissions, control row,
        -- and every cloud entity record scoped to this warehouse.
        DELETE FROM public.warehouses w
        WHERE w.id = v_record_warehouse
          AND w.workspace_id = p_workspace
          AND w.local_id = v_local_id;

        IF NOT FOUND THEN
          RAISE EXCEPTION 'WAREHOUSE_NOT_FOUND_FOR_DELETE';
        END IF;

      ELSIF v_entity_type = 'item' THEN
        -- Delete the catalog item and its associations, adjustments and serials.
        -- Voucher history is deliberately preserved.
        DELETE FROM public.cloud_entity_records c
        WHERE c.workspace_id = p_workspace
          AND (
            (c.entity_type = 'item' AND c.local_id = v_local_id)
            OR (
              c.entity_type IN ('association','adjustment','serial')
              AND c.payload ->> 'itemId' = v_local_id::text
            )
          );

      ELSIF v_entity_type = 'voucher' THEN
        DELETE FROM public.cloud_entity_records c
        WHERE c.workspace_id = p_workspace
          AND (
            (c.entity_type = 'voucher' AND c.local_id = v_local_id)
            OR (
              c.entity_type = 'voucher_item'
              AND c.payload ->> 'voucherId' = v_local_id::text
            )
          );

      ELSE
        DELETE FROM public.cloud_entity_records c
        WHERE c.workspace_id = p_workspace
          AND c.document_id = v_document_id
          AND c.warehouse_id IS NOT DISTINCT FROM v_record_warehouse;
      END IF;
    ELSE
      INSERT INTO public.cloud_entity_records(
        workspace_id, warehouse_id, document_id, entity_type, local_id,
        payload, is_deleted, updated_at
      )
      VALUES (
        p_workspace, v_record_warehouse, v_document_id, v_entity_type, v_local_id,
        COALESCE(v_record -> 'payload', '{}'::jsonb),
        false,
        now()
      )
      ON CONFLICT (workspace_id, scope_key, document_id)
      DO UPDATE SET
        entity_type = EXCLUDED.entity_type,
        local_id = EXCLUDED.local_id,
        payload = EXCLUDED.payload,
        is_deleted = false,
        updated_at = now();
    END IF;
  END LOOP;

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

  RETURN v_operation_id;
END;
$function$;

CREATE OR REPLACE FUNCTION public.list_pending_stock_operations(
  p_device uuid,
  p_after timestamp with time zone DEFAULT '1970-01-01 00:00:00+00'::timestamptz,
  p_limit integer DEFAULT 200
)
RETURNS TABLE(
  operation_id uuid,
  workspace_id uuid,
  client_operation_id uuid,
  actor_user_id uuid,
  device_id uuid,
  operation_type text,
  warehouse_ids uuid[],
  payload jsonb,
  status text,
  created_at timestamp with time zone,
  receipt_id uuid
)
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path TO ''
AS $function$
BEGIN
  IF auth.uid() IS NULL THEN
    RAISE EXCEPTION 'AUTH_REQUIRED';
  END IF;

  IF NOT EXISTS (
    SELECT 1
    FROM public.devices d
    JOIN public.workspace_members m
      ON m.workspace_id = d.workspace_id
     AND m.user_id = d.user_id
     AND m.is_active
    WHERE d.id = p_device
      AND d.user_id = auth.uid()
      AND NOT d.is_revoked
  ) THEN
    RAISE EXCEPTION 'DEVICE_NOT_AUTHORIZED';
  END IF;

  RETURN QUERY
  SELECT
    so.id,
    so.workspace_id,
    so.client_operation_id,
    so.actor_user_id,
    so.device_id,
    so.operation_type,
    so.warehouse_ids,
    so.payload,
    so.status,
    so.created_at,
    r.id
  FROM public.operation_device_receipts r
  JOIN public.stock_operations so
    ON so.id = r.operation_id
  JOIN public.workspaces w
    ON w.id = so.workspace_id
  WHERE r.target_device_id = p_device
    AND r.target_user_id = auth.uid()
    AND r.status = 'PENDING'
    AND so.created_at >= COALESCE(p_after, 'epoch'::timestamptz)
    AND (
      w.owner_user_id = auth.uid()
      OR (
        so.payload ->> 'kind' = 'ENTITY_DELETIONS'
        AND EXISTS (
          SELECT 1
          FROM jsonb_array_elements(COALESCE(so.payload -> 'deleted_records', '[]'::jsonb)) AS deleted(value)
          WHERE deleted.value ->> 'entity_type' = 'warehouse'
        )
      )
      OR EXISTS (
        SELECT 1
        FROM public.warehouse_memberships wm
        JOIN public.warehouses wh
          ON wh.id = wm.warehouse_id
        WHERE wm.user_id = auth.uid()
          AND wh.workspace_id = so.workspace_id
          AND COALESCE((wm.permissions ->> 'canView')::boolean, false)
          AND (
            COALESCE(cardinality(so.warehouse_ids), 0) = 0
            OR wm.warehouse_id = ANY(COALESCE(so.warehouse_ids, '{}'::uuid[]))
            OR so.operation_type IN (
              'ADD_OR_MANAGE_CATALOG',
              'EDIT_CATALOG_ITEMS',
              'DELETE_ITEM',
              'ITEM_DELETE'
            )
          )
      )
    )
  ORDER BY so.created_at, so.id
  LIMIT GREATEST(1, LEAST(COALESCE(p_limit, 200), 500));
END;
$function$;

-- Backfill physical deletion only for rows already explicitly marked deleted.
-- Voucher and voucher_item history remains intact.
WITH deleted_items AS MATERIALIZED (
  SELECT workspace_id, local_id
  FROM public.cloud_entity_records
  WHERE entity_type = 'item' AND is_deleted = true
)
DELETE FROM public.cloud_entity_records c
USING deleted_items d
WHERE c.workspace_id = d.workspace_id
  AND (
    (c.entity_type = 'item' AND c.local_id = d.local_id)
    OR (
      c.entity_type IN ('association','adjustment','serial')
      AND c.payload ->> 'itemId' = d.local_id::text
    )
  );

DELETE FROM public.warehouses w
USING public.cloud_entity_records d
WHERE d.workspace_id = w.workspace_id
  AND d.entity_type = 'warehouse'
  AND d.local_id = w.local_id
  AND d.is_deleted = true;

DELETE FROM public.cloud_entity_records
WHERE is_deleted = true;
