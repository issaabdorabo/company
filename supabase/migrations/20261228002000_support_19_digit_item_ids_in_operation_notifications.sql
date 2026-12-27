-- Android local item IDs are stored in signed 64-bit Long values and may
-- contain 19 decimal digits. Preserve those IDs when resolving categories
-- for operation notification permission checks.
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
     WHERE parsed.raw_id ~ '^[0-9]{1,19}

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
       AND parsed.raw_id::numeric > 0
       AND parsed.raw_id::numeric <= 9223372036854775807;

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
