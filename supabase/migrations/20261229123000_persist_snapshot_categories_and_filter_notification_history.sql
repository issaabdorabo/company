-- Preserve minimal category scope metadata for cloud entity snapshots so that
-- pending sync receipts and the notification inbox can re-check current grants.
-- No full entity payload is duplicated into stock_operations.

DO $migration$
DECLARE
  v_def text;
  v_declaration_marker text := $marker$  v_actor_name text;
BEGIN$marker$;
  v_declaration_replacement text := $replacement$  v_actor_name text;
  v_scope_item_ids bigint[];
  v_scope_item_categories text[];
  v_personnel_main_units text[];
  v_has_item_records boolean := false;
BEGIN$replacement$;
  v_metadata_marker text := $marker$  IF upper(trim(COALESCE(p_operation_type, ''))) <> 'SERIAL_RECONCILIATION'$marker$;
  v_metadata_block text := $block$
  -- Persist only identifiers and category names required to revalidate visibility.
  SELECT COALESCE(array_agg(DISTINCT parsed.raw_id::bigint), '{}'::bigint[])
    INTO v_scope_item_ids
    FROM (
      SELECT record.value ->> 'local_id' AS raw_id
        FROM jsonb_array_elements(COALESCE(p_records, '[]'::jsonb)) AS record(value)
       WHERE record.value ->> 'entity_type' = 'item'
      UNION ALL
      SELECT COALESCE(
               record.value -> 'payload' ->> 'itemId',
               record.value -> 'payload' ->> 'item_id'
             ) AS raw_id
        FROM jsonb_array_elements(COALESCE(p_records, '[]'::jsonb)) AS record(value)
    ) AS parsed
   WHERE parsed.raw_id ~ '^[0-9]{1,19}$'
     AND parsed.raw_id::numeric > 0
     AND parsed.raw_id::numeric <= 9223372036854775807;

  v_has_item_records := COALESCE(cardinality(v_scope_item_ids), 0) > 0
    OR EXISTS (
      SELECT 1
        FROM jsonb_array_elements(COALESCE(p_records, '[]'::jsonb)) AS record(value)
       WHERE record.value ->> 'entity_type' = 'item'
    );

  SELECT array_agg(DISTINCT normalised.category)
    INTO v_scope_item_categories
    FROM (
      SELECT regexp_replace(
               lower(trim(replace(record.value -> 'payload' ->> 'category', 'ـ', ''))),
               '^الذخائر$', 'ذخائر'
             ) AS category
        FROM jsonb_array_elements(COALESCE(p_records, '[]'::jsonb)) AS record(value)
       WHERE record.value ->> 'entity_type' = 'item'
         AND NULLIF(trim(record.value -> 'payload' ->> 'category'), '') IS NOT NULL
      UNION
      SELECT regexp_replace(
               lower(trim(replace(item_row.payload ->> 'category', 'ـ', ''))),
               '^الذخائر$', 'ذخائر'
             ) AS category
        FROM public.cloud_entity_records item_row
       WHERE item_row.workspace_id = p_workspace
         AND item_row.entity_type = 'item'
         AND NOT item_row.is_deleted
         AND v_scope_item_ids IS NOT NULL
         AND item_row.local_id = ANY(v_scope_item_ids)
         AND NULLIF(trim(item_row.payload ->> 'category'), '') IS NOT NULL
    ) AS normalised
   WHERE normalised.category IS NOT NULL
     AND normalised.category <> '';

  SELECT array_agg(DISTINCT NULLIF(trim(unit_value), ''))
    INTO v_personnel_main_units
    FROM (
      SELECT COALESCE(
               record.value -> 'payload' ->> 'mainUnit',
               record.value -> 'payload' ->> 'main_unit'
             ) AS unit_value
        FROM jsonb_array_elements(COALESCE(p_records, '[]'::jsonb)) AS record(value)
       WHERE record.value ->> 'entity_type' = 'personnel'
    ) AS personnel_units
   WHERE NULLIF(trim(unit_value), '') IS NOT NULL;

  v_operation_payload := COALESCE(v_operation_payload, '{}'::jsonb)
    || jsonb_build_object(
      'itemIds', to_jsonb(COALESCE(v_scope_item_ids, '{}'::bigint[])),
      'itemCategories', to_jsonb(COALESCE(v_scope_item_categories, '{}'::text[])),
      'hasItemRecords', v_has_item_records,
      'personnelMainUnits', to_jsonb(COALESCE(v_personnel_main_units, '{}'::text[]))
    );

  UPDATE public.stock_operations
     SET payload = v_operation_payload
   WHERE id = v_operation_id;

$block$;
BEGIN
  v_def := pg_get_functiondef(
    'public.push_cloud_entity_snapshot(uuid,uuid,uuid,text,uuid[],text,text,jsonb)'::regprocedure
  );
  IF position('personnelMainUnits' IN v_def) = 0 THEN
    IF position(v_declaration_marker IN v_def) = 0
       OR position(v_metadata_marker IN v_def) = 0 THEN
      RAISE EXCEPTION 'Could not locate cloud snapshot metadata insertion points';
    END IF;
    v_def := replace(v_def, v_declaration_marker, v_declaration_replacement);
    v_def := replace(v_def, v_metadata_marker, v_metadata_block || v_metadata_marker);
    EXECUTE v_def;
  END IF;
END;
$migration$;

-- Personnel-only events still pass category checks when they have no item
-- records; the delegated main-unit filter remains authoritative for them.
DO $migration$
DECLARE
  v_def text;
  v_old text := $old$
    IF COALESCE(cardinality(v_categories), 0) = 0 THEN
      RETURN NOT EXISTS (
        SELECT 1 FROM public.warehouse_memberships wm
         WHERE wm.user_id = p_recipient
           AND wm.warehouse_id = ANY(v_scope_warehouse_ids)
           AND COALESCE((wm.permissions ->> 'restrictItemCategories')::boolean, false)
      );
    END IF;
$old$;
  v_new text := $new$
    IF COALESCE(cardinality(v_categories), 0) = 0 THEN
      IF NOT COALESCE((p_payload ->> 'hasItemRecords')::boolean, false)
         AND (
           COALESCE(jsonb_array_length(
             CASE
               WHEN jsonb_typeof(COALESCE(p_payload, '{}'::jsonb) -> 'personnelMainUnits') = 'array'
               THEN p_payload -> 'personnelMainUnits'
               ELSE '[]'::jsonb
             END
           ), 0) > 0
           OR EXISTS (
             SELECT 1
               FROM jsonb_array_elements(
                 CASE
                   WHEN jsonb_typeof(COALESCE(p_records, '[]'::jsonb)) = 'array'
                   THEN p_records
                   ELSE '[]'::jsonb
                 END
               ) AS record(value)
              WHERE record.value ->> 'entity_type' = 'personnel'
           )
         ) THEN
        RETURN true;
      END IF;

      RETURN NOT EXISTS (
        SELECT 1 FROM public.warehouse_memberships wm
         WHERE wm.user_id = p_recipient
           AND wm.warehouse_id = ANY(v_scope_warehouse_ids)
           AND COALESCE((wm.permissions ->> 'restrictItemCategories')::boolean, false)
      );
    END IF;
$new$;
BEGIN
  v_def := pg_get_functiondef(
    'private.operation_notification_recipient_category_allowed(uuid,uuid,uuid[],jsonb,jsonb)'::regprocedure
  );
  IF position('personnel-only events still pass category checks' IN v_def) = 0 THEN
    IF position(v_old IN v_def) = 0 THEN
      RAISE EXCEPTION 'Could not locate unknown-category decision point';
    END IF;
    v_def := replace(v_def, v_old, v_new);
    EXECUTE v_def;
  END IF;
END;
$migration$;

-- Recheck old inbox entries whenever the member opens the notification screen.
-- Notifications without an operation relation remain available as before.
DROP POLICY IF EXISTS notifications_read ON public.user_notifications;
CREATE POLICY notifications_read
ON public.user_notifications
FOR SELECT
TO authenticated
USING (
  recipient_user_id = (SELECT auth.uid())
  AND (
    related_operation_id IS NULL
    OR EXISTS (
      SELECT 1
        FROM public.stock_operations so
       WHERE so.id = user_notifications.related_operation_id
         AND private.operation_notification_recipient_allowed(
           so.workspace_id,
           auth.uid(),
           so.warehouse_ids,
           so.payload,
           '[]'::jsonb
         )
    )
  )
);

-- Preserve warehouse deletion tombstones, which are cleanup metadata rather
-- than item-category content, while applying the category filter to other rows.
DO $migration$
DECLARE
  v_def text;
  v_old text := $old$
    AND private.operation_notification_recipient_allowed(
      so.workspace_id,
      auth.uid(),
      so.warehouse_ids,
      so.payload,
      '[]'::jsonb
    )
$old$;
  v_new text := $new$
    AND (
      (
        so.payload ->> 'kind' = 'ENTITY_DELETIONS'
        AND EXISTS (
          SELECT 1
            FROM jsonb_array_elements(COALESCE(so.payload -> 'deleted_records', '[]'::jsonb)) AS deleted(value)
           WHERE deleted.value ->> 'entity_type' = 'warehouse'
        )
      )
      OR private.operation_notification_recipient_allowed(
        so.workspace_id,
        auth.uid(),
        so.warehouse_ids,
        so.payload,
        '[]'::jsonb
      )
    )
$new$;
BEGIN
  v_def := pg_get_functiondef(
    'public.list_pending_stock_operations(uuid,timestamptz,integer)'::regprocedure
  );
  IF position('warehouse deletion tombstones' IN v_def) = 0 THEN
    IF position(v_old IN v_def) = 0 THEN
      RAISE EXCEPTION 'Could not locate pending category delivery predicate';
    END IF;
    v_def := replace(v_def, v_old, v_new);
    EXECUTE v_def;
  END IF;
END;
$migration$;
