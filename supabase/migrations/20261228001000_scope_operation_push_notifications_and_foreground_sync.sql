-- Scope operation push recipients by the exact warehouse/category permissions.
CREATE OR REPLACE FUNCTION private.operation_notification_recipient_allowed(
    p_workspace uuid,
    p_recipient uuid,
    p_warehouse_ids uuid[],
    p_payload jsonb DEFAULT '{}'::jsonb,
    p_records jsonb DEFAULT '[]'::jsonb
)
RETURNS boolean
LANGUAGE plpgsql
STABLE
SECURITY DEFINER
SET search_path = ''
AS $function$
DECLARE
    v_owner uuid;
    v_scope_warehouse_ids uuid[];
    v_item_ids bigint[];
    v_categories text[];
BEGIN
    IF p_workspace IS NULL OR p_recipient IS NULL THEN
        RETURN false;
    END IF;

    SELECT w.owner_user_id INTO v_owner
      FROM public.workspaces w
     WHERE w.id = p_workspace;
    IF v_owner = p_recipient THEN
        RETURN true;
    END IF;

    IF COALESCE(cardinality(p_warehouse_ids), 0) > 0 THEN
        v_scope_warehouse_ids := p_warehouse_ids;
    ELSE
        -- Global catalogue events are checked against the recipient's viewable stores.
        SELECT array_agg(DISTINCT wm.warehouse_id)
          INTO v_scope_warehouse_ids
          FROM public.warehouse_memberships wm
         WHERE wm.user_id = p_recipient
           AND COALESCE((wm.permissions ->> 'canView')::boolean, false);
    END IF;

    IF COALESCE(cardinality(v_scope_warehouse_ids), 0) = 0 THEN
        RETURN false;
    END IF;

    -- Transfers affect both source and destination. Require canView for every
    -- involved warehouse rather than treating one matching grant as sufficient.
    IF EXISTS (
        SELECT 1
          FROM unnest(v_scope_warehouse_ids) AS affected(warehouse_id)
         WHERE NOT EXISTS (
            SELECT 1
              FROM public.warehouse_memberships wm
             WHERE wm.warehouse_id = affected.warehouse_id
               AND wm.user_id = p_recipient
               AND COALESCE((wm.permissions ->> 'canView')::boolean, false)
         )
    ) THEN
        RETURN false;
    END IF;

    SELECT array_agg(DISTINCT parsed.raw_id::bigint)
      INTO v_item_ids
      FROM (
        SELECT COALESCE(line ->> 'itemId', line ->> 'item_id') AS raw_id
          FROM jsonb_array_elements(
              CASE WHEN jsonb_typeof(COALESCE(p_payload, '{}'::jsonb) -> 'items') = 'array'
                   THEN COALESCE(p_payload, '{}'::jsonb) -> 'items'
                   ELSE '[]'::jsonb END
          ) AS line
        UNION ALL
        SELECT value #>> '{}' AS raw_id
          FROM jsonb_array_elements(
              CASE WHEN jsonb_typeof(COALESCE(p_payload, '{}'::jsonb) -> 'scopeItemIds') = 'array'
                   THEN COALESCE(p_payload, '{}'::jsonb) -> 'scopeItemIds'
                   ELSE '[]'::jsonb END
          ) AS value
        UNION ALL
        SELECT value #>> '{}' AS raw_id
          FROM jsonb_array_elements(
              CASE WHEN jsonb_typeof(COALESCE(p_payload, '{}'::jsonb) -> 'itemIds') = 'array'
                   THEN COALESCE(p_payload, '{}'::jsonb) -> 'itemIds'
                   ELSE '[]'::jsonb END
          ) AS value
        UNION ALL
        SELECT baseline ->> 'itemId' AS raw_id
          FROM jsonb_array_elements(
              CASE WHEN jsonb_typeof(COALESCE(p_payload, '{}'::jsonb) -> 'stockBaselines') = 'array'
                   THEN COALESCE(p_payload, '{}'::jsonb) -> 'stockBaselines'
                   ELSE '[]'::jsonb END
          ) AS baseline
        UNION ALL
        SELECT record -> 'payload' ->> 'itemId' AS raw_id
          FROM jsonb_array_elements(COALESCE(p_records, '[]'::jsonb)) AS record
        UNION ALL
        SELECT record -> 'payload' ->> 'item_id' AS raw_id
          FROM jsonb_array_elements(COALESCE(p_records, '[]'::jsonb)) AS record
      ) AS parsed
     WHERE parsed.raw_id ~ '^[0-9]{1,18}$';

    SELECT array_agg(DISTINCT normalised.category)
      INTO v_categories
      FROM (
        SELECT regexp_replace(lower(trim(replace(value #>> '{}', 'ـ', ''))), '^الذخائر$', 'ذخائر') AS category
          FROM jsonb_array_elements(
              CASE WHEN jsonb_typeof(COALESCE(p_payload, '{}'::jsonb) -> 'itemCategories') = 'array'
                   THEN COALESCE(p_payload, '{}'::jsonb) -> 'itemCategories'
                   ELSE '[]'::jsonb END
          ) AS value
        UNION
        SELECT regexp_replace(lower(trim(replace(record -> 'payload' ->> 'category', 'ـ', ''))), '^الذخائر$', 'ذخائر')
          FROM jsonb_array_elements(COALESCE(p_records, '[]'::jsonb)) AS record
         WHERE record ->> 'entity_type' = 'item'
           AND NULLIF(trim(record -> 'payload' ->> 'category'), '') IS NOT NULL
        UNION
        SELECT regexp_replace(lower(trim(replace(item_row.payload ->> 'category', 'ـ', ''))), '^الذخائر$', 'ذخائر')
          FROM public.cloud_entity_records item_row
         WHERE item_row.workspace_id = p_workspace
           AND item_row.entity_type = 'item'
           AND NOT item_row.is_deleted
           AND v_item_ids IS NOT NULL
           AND item_row.local_id = ANY(v_item_ids)
           AND NULLIF(trim(item_row.payload ->> 'category'), '') IS NOT NULL
      ) AS normalised
     WHERE normalised.category IS NOT NULL
       AND normalised.category <> '';

    -- If category restriction is active and the event has no resolvable item
    -- categories, fail closed rather than leaking a general/unclassified event.
    IF EXISTS (
        SELECT 1
          FROM public.warehouse_memberships wm
         WHERE wm.user_id = p_recipient
           AND wm.warehouse_id = ANY(v_scope_warehouse_ids)
           AND COALESCE((wm.permissions ->> 'restrictItemCategories')::boolean, false)
           AND COALESCE(cardinality(v_categories), 0) = 0
    ) THEN
        RETURN false;
    END IF;

    IF EXISTS (
        SELECT 1
          FROM public.warehouse_memberships wm
         WHERE wm.user_id = p_recipient
           AND wm.warehouse_id = ANY(v_scope_warehouse_ids)
           AND COALESCE((wm.permissions ->> 'restrictItemCategories')::boolean, false)
           AND EXISTS (
               SELECT 1
                 FROM unnest(COALESCE(v_categories, ARRAY[]::text[])) AS affected_category(category)
                WHERE NOT EXISTS (
                    SELECT 1
                      FROM jsonb_array_elements_text(
                          CASE WHEN jsonb_typeof(wm.permissions -> 'visibleItemCategories') = 'array'
                               THEN wm.permissions -> 'visibleItemCategories'
                               ELSE '[]'::jsonb END
                      ) AS allowed(category)
                     WHERE regexp_replace(lower(trim(replace(allowed.category, 'ـ', ''))), '^الذخائر$', 'ذخائر')
                           = affected_category.category
                )
           )
    ) THEN
        RETURN false;
    END IF;

    RETURN true;
END;
$function$;

REVOKE ALL ON FUNCTION private.operation_notification_recipient_allowed(uuid, uuid, uuid[], jsonb, jsonb)
    FROM PUBLIC, anon, authenticated;

-- Restrict notifications produced by voucher/audit operation submissions.
DO $migration$
DECLARE
    v_def text;
    v_old text := $old$
  INSERT INTO public.user_notifications(
    workspace_id,
    recipient_user_id,
    notification_type,
    title,
    body,
    related_operation_id
  )
  SELECT DISTINCT p_workspace, wm.user_id, 'STOCK_OPERATION',
         coalesce(p_title, ''), coalesce(p_details, ''), v_op.id
  FROM public.warehouse_memberships wm
  WHERE wm.warehouse_id = ANY(p_warehouse_ids)
    AND wm.user_id <> auth.uid()
    AND coalesce((wm.permissions ->> 'canView')::boolean, false);
$old$;
    v_new text := $new$
  INSERT INTO public.user_notifications(
    workspace_id,recipient_user_id,notification_type,title,body,related_operation_id
  )
  SELECT DISTINCT p_workspace,recipients.user_id,'STOCK_OPERATION',
         coalesce(p_title,''),coalesce(p_details,''),v_op.id
  FROM (
    SELECT wm.user_id
      FROM public.warehouse_memberships wm
     WHERE wm.warehouse_id = ANY(p_warehouse_ids)
    UNION
    SELECT w.owner_user_id
      FROM public.workspaces w
     WHERE w.id = p_workspace
  ) recipients
  WHERE recipients.user_id <> auth.uid()
    AND private.operation_notification_recipient_allowed(
        p_workspace, recipients.user_id, p_warehouse_ids,
        COALESCE(p_payload, '{}'::jsonb), '[]'::jsonb
    );
$new$;
BEGIN
    v_def := pg_get_functiondef('public.submit_stock_operation(uuid,uuid,uuid,text,uuid[],jsonb,text,text)'::regprocedure);
    IF position(v_old IN v_def) > 0 THEN
        EXECUTE replace(v_def, v_old, v_new);
    ELSIF position('private.operation_notification_recipient_allowed' IN v_def) = 0 THEN
        RAISE EXCEPTION 'Could not patch submit_stock_operation notification recipient filter';
    END IF;
END;
$migration$;

-- Restrict push notifications generated by entity-snapshot operations too.
DO $migration$
DECLARE
    v_def text;
    v_old text := $old$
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
$old$;
    v_new text := $new$
    INSERT INTO public.user_notifications(
      workspace_id,recipient_user_id,notification_type,title,body,related_operation_id
    )
    SELECT DISTINCT p_workspace, recipients.user_id, 'CLOUD_STOCK_OPERATION',
           COALESCE(p_title, 'تحديث مخزني'),
           COALESCE(p_details, ''), v_operation_id
    FROM (
      SELECT wm.user_id
      FROM public.warehouse_memberships wm
      WHERE wm.warehouse_id = ANY(COALESCE(p_warehouse_ids, '{}'::uuid[]))
      UNION
      SELECT w.owner_user_id
      FROM public.workspaces w
      WHERE w.id = p_workspace
    ) recipients
    WHERE recipients.user_id <> auth.uid()
      AND private.operation_notification_recipient_allowed(
          p_workspace, recipients.user_id,
          COALESCE(p_warehouse_ids, '{}'::uuid[]),
          '{}'::jsonb, COALESCE(p_records, '[]'::jsonb)
      );
$new$;
BEGIN
    v_def := pg_get_functiondef('public.push_cloud_entity_snapshot(uuid,uuid,uuid,text,uuid[],text,text,jsonb)'::regprocedure);
    IF position(v_old IN v_def) > 0 THEN
        EXECUTE replace(v_def, v_old, v_new);
    ELSIF position('private.operation_notification_recipient_allowed' IN v_def) = 0 THEN
        RAISE EXCEPTION 'Could not patch push_cloud_entity_snapshot notification recipient filter';
    END IF;
END;
$migration$;

-- Workspace-wide catalogue updates must follow category grants too.
DO $migration$
DECLARE
    v_def text;
    v_old text := $old$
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
$old$;
    v_new text := $new$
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
        AND private.operation_notification_recipient_allowed(
            p_workspace, m.user_id, '{}'::uuid[], '{}'::jsonb,
            COALESCE(p_records, '[]'::jsonb)
        );
$new$;
BEGIN
    v_def := pg_get_functiondef('public.push_cloud_entity_snapshot(uuid,uuid,uuid,text,uuid[],text,text,jsonb)'::regprocedure);
    IF position(v_old IN v_def) > 0 THEN
        EXECUTE replace(v_def, v_old, v_new);
    ELSIF position('private.operation_notification_recipient_allowed' IN v_def) = 0 THEN
        RAISE EXCEPTION 'Could not patch workspace-wide catalogue notification recipients';
    END IF;
END;
$migration$;

-- Realtime notifications are delivered from these INSERT events. Add the table
-- to the publication in a repeatable way so foreground devices can subscribe.
DO $publication$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_publication WHERE pubname = 'supabase_realtime')
       AND NOT EXISTS (
           SELECT 1 FROM pg_publication_tables
            WHERE pubname = 'supabase_realtime'
              AND schemaname = 'public'
              AND tablename = 'stock_operations'
       ) THEN
        ALTER PUBLICATION supabase_realtime ADD TABLE public.stock_operations;
    END IF;
END;
$publication$;
