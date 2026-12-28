-- Harden HR notification unit parsing and main-unit option changes.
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
SET search_path TO ''
AS $function$
DECLARE
  v_scope_warehouse_ids uuid[];
  v_personnel_units text[];
  v_has_personnel_rows boolean := false;
  v_has_unit_payload boolean := false;
  v_has_non_personnel_rows boolean := false;
  v_has_unit_restriction boolean := false;
BEGIN
  v_has_personnel_rows := EXISTS (
    SELECT 1
      FROM jsonb_array_elements(
        CASE WHEN jsonb_typeof(COALESCE(p_records, '[]'::jsonb)) = 'array'
             THEN COALESCE(p_records, '[]'::jsonb)
             ELSE '[]'::jsonb END
      ) AS row_entry(value)
     WHERE row_entry.value ->> 'entity_type' = 'personnel'
        OR (
          row_entry.value ->> 'entity_type' = 'personnel_option'
          AND row_entry.value -> 'payload' ->> 'optionType' = 'MAIN_UNIT'
        )
  );
  v_has_unit_payload := CASE
    WHEN jsonb_typeof(COALESCE(p_payload, '{}'::jsonb) -> 'personnelMainUnits') = 'array'
    THEN jsonb_array_length(COALESCE(p_payload, '{}'::jsonb) -> 'personnelMainUnits') > 0
    ELSE false
  END;
  v_has_non_personnel_rows := EXISTS (
    SELECT 1
      FROM jsonb_array_elements(
        CASE WHEN jsonb_typeof(COALESCE(p_records, '[]'::jsonb)) = 'array'
             THEN COALESCE(p_records, '[]'::jsonb)
             ELSE '[]'::jsonb END
      ) AS row_entry(value)
     WHERE COALESCE(row_entry.value ->> 'entity_type', '') NOT IN ('personnel', 'personnel_option')
  );

  -- Non-HR events retain the established warehouse + item-category filter.
  -- Pure personnel events use main-unit grants, including audit-only payloads.
  IF (NOT v_has_personnel_rows AND NOT v_has_unit_payload) OR v_has_non_personnel_rows THEN
    RETURN private.operation_notification_recipient_category_allowed(
      p_workspace, p_recipient, p_warehouse_ids, p_payload, p_records
    );
  END IF;

  IF p_workspace IS NULL OR p_recipient IS NULL THEN
    RETURN false;
  END IF;

  IF EXISTS (
    SELECT 1
      FROM public.workspaces w
     WHERE w.id = p_workspace AND w.owner_user_id = p_recipient
  ) THEN
    RETURN true;
  END IF;

  IF COALESCE(cardinality(p_warehouse_ids), 0) > 0 THEN
    v_scope_warehouse_ids := p_warehouse_ids;
  ELSE
    SELECT array_agg(DISTINCT wm.warehouse_id)
      INTO v_scope_warehouse_ids
      FROM public.warehouse_memberships wm
      JOIN public.warehouses w ON w.id = wm.warehouse_id
     WHERE w.workspace_id = p_workspace
       AND wm.user_id = p_recipient
       AND COALESCE((wm.permissions ->> 'canView')::boolean, false);
  END IF;

  IF COALESCE(cardinality(v_scope_warehouse_ids), 0) = 0 OR EXISTS (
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

  SELECT EXISTS (
    SELECT 1
      FROM public.warehouse_memberships wm
     WHERE wm.user_id = p_recipient
       AND wm.warehouse_id = ANY(v_scope_warehouse_ids)
       AND COALESCE((wm.permissions ->> 'canView')::boolean, false)
       AND COALESCE((wm.permissions ->> 'restrictPersonnelMainUnits')::boolean, false)
  )
  INTO v_has_unit_restriction;

  IF NOT v_has_unit_restriction THEN
    RETURN true;
  END IF;

  SELECT array_agg(DISTINCT regexp_replace(
           lower(trim(replace(unit_value, 'ـ', ''))),
           '[[:space:]]+', ' ', 'g'
         ))
    INTO v_personnel_units
    FROM (
      SELECT value AS unit_value
        FROM jsonb_array_elements_text(
          CASE
            WHEN jsonb_typeof(COALESCE(p_payload, '{}'::jsonb) -> 'personnelMainUnits') = 'array'
            THEN COALESCE(p_payload, '{}'::jsonb) -> 'personnelMainUnits'
            ELSE '[]'::jsonb
          END
        ) AS payload_unit(value)
      UNION ALL
      SELECT COALESCE(
        row_entry.value -> 'payload' ->> 'mainUnit',
        row_entry.value -> 'payload' ->> 'main_unit'
      )
        FROM jsonb_array_elements(
          CASE WHEN jsonb_typeof(COALESCE(p_records, '[]'::jsonb)) = 'array'
               THEN COALESCE(p_records, '[]'::jsonb)
               ELSE '[]'::jsonb END
        ) AS row_entry(value)
       WHERE row_entry.value ->> 'entity_type' = 'personnel'
      UNION ALL
      SELECT row_entry.value -> 'payload' ->> 'name'
        FROM jsonb_array_elements(
          CASE WHEN jsonb_typeof(COALESCE(p_records, '[]'::jsonb)) = 'array'
               THEN COALESCE(p_records, '[]'::jsonb)
               ELSE '[]'::jsonb END
        ) AS row_entry(value)
       WHERE row_entry.value ->> 'entity_type' = 'personnel_option'
         AND row_entry.value -> 'payload' ->> 'optionType' = 'MAIN_UNIT'
      UNION ALL
      SELECT COALESCE(
        COALESCE(p_payload, '{}'::jsonb) ->> 'mainUnit',
        COALESCE(p_payload, '{}'::jsonb) ->> 'main_unit'
      )
    ) AS affected_units
   WHERE NULLIF(trim(unit_value), '') IS NOT NULL;

  -- Unknown-unit HR events are hidden from unit-restricted users.
  IF COALESCE(cardinality(v_personnel_units), 0) = 0 THEN
    RETURN false;
  END IF;

  RETURN EXISTS (
    SELECT 1
      FROM public.warehouse_memberships wm
      CROSS JOIN LATERAL unnest(v_personnel_units) AS affected(unit_name)
      CROSS JOIN LATERAL jsonb_array_elements_text(
        CASE
          WHEN jsonb_typeof(wm.permissions -> 'visiblePersonnelMainUnits') = 'array'
          THEN wm.permissions -> 'visiblePersonnelMainUnits'
          ELSE '[]'::jsonb
        END
      ) AS allowed(unit_name)
     WHERE wm.user_id = p_recipient
       AND wm.warehouse_id = ANY(v_scope_warehouse_ids)
       AND COALESCE((wm.permissions ->> 'canView')::boolean, false)
       AND COALESCE((wm.permissions ->> 'restrictPersonnelMainUnits')::boolean, false)
       AND regexp_replace(
             lower(trim(replace(allowed.unit_name, 'ـ', ''))),
             '[[:space:]]+', ' ', 'g'
           ) = affected.unit_name
  );
END;
$function$;

REVOKE ALL ON FUNCTION private.operation_notification_recipient_allowed(uuid, uuid, uuid[], jsonb, jsonb) FROM PUBLIC, anon, authenticated;
