-- Keep the existing warehouse and item-category recipient checks, then add
-- main-unit visibility for Human Resources operations.
ALTER FUNCTION private.operation_notification_recipient_allowed(uuid, uuid, uuid[], jsonb, jsonb)
  RENAME TO operation_notification_recipient_category_allowed;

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
  v_has_personnel boolean := false;
  v_has_unit_restriction boolean := false;
BEGIN
  IF NOT private.operation_notification_recipient_category_allowed(
    p_workspace, p_recipient, p_warehouse_ids, p_payload, p_records
  ) THEN
    RETURN false;
  END IF;

  v_has_personnel :=
    COALESCE(jsonb_typeof(COALESCE(p_payload, '{}'::jsonb) -> 'personnelMainUnits') = 'array', false)
    OR NULLIF(trim(COALESCE(p_payload, '{}'::jsonb) ->> 'mainUnit', '')) IS NOT NULL
    OR EXISTS (
      SELECT 1
        FROM jsonb_array_elements(
          CASE WHEN jsonb_typeof(COALESCE(p_records, '[]'::jsonb)) = 'array'
               THEN COALESCE(p_records, '[]'::jsonb)
               ELSE '[]'::jsonb END
        ) AS personnel_record
       WHERE personnel_record ->> 'entity_type' = 'personnel'
    );
  IF NOT v_has_personnel THEN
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

  IF COALESCE(cardinality(v_scope_warehouse_ids), 0) = 0 THEN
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
           '\s+', ' ', 'g'
         ))
    INTO v_personnel_units
    FROM (
      SELECT value #>> '{}' AS unit_value
        FROM jsonb_array_elements(
          CASE WHEN jsonb_typeof(COALESCE(p_payload, '{}'::jsonb) -> 'personnelMainUnits') = 'array'
               THEN COALESCE(p_payload, '{}'::jsonb) -> 'personnelMainUnits'
               ELSE '[]'::jsonb END
        ) AS value
      UNION ALL
      SELECT COALESCE(personnel_record -> 'payload' ->> 'mainUnit', personnel_record -> 'payload' ->> 'main_unit')
        FROM jsonb_array_elements(
          CASE WHEN jsonb_typeof(COALESCE(p_records, '[]'::jsonb)) = 'array'
               THEN COALESCE(p_records, '[]'::jsonb)
               ELSE '[]'::jsonb END
        ) AS personnel_record
       WHERE personnel_record ->> 'entity_type' = 'personnel'
      UNION ALL
      SELECT COALESCE(
        COALESCE(p_payload, '{}'::jsonb) ->> 'mainUnit',
        COALESCE(p_payload, '{}'::jsonb) ->> 'main_unit'
      )
    ) AS unit_values
   WHERE NULLIF(trim(unit_value), '') IS NOT NULL;

  -- An event with no identifiable main unit must not leak to a unit-restricted user.
  IF COALESCE(cardinality(v_personnel_units), 0) = 0 THEN
    RETURN false;
  END IF;

  -- At least one affected personnel unit must be among the units granted in
  -- an affected warehouse. Text sent to restricted recipients is redacted below.
  RETURN EXISTS (
    SELECT 1
      FROM public.warehouse_memberships wm
     WHERE wm.user_id = p_recipient
       AND wm.warehouse_id = ANY(v_scope_warehouse_ids)
       AND COALESCE((wm.permissions ->> 'canView')::boolean, false)
       AND COALESCE((wm.permissions ->> 'restrictPersonnelMainUnits')::boolean, false)
       AND EXISTS (
         SELECT 1
           FROM unnest(v_personnel_units) AS affected(unit_name)
           CROSS JOIN LATERAL jsonb_array_elements_text(
             CASE
               WHEN jsonb_typeof(wm.permissions -> 'visiblePersonnelMainUnits') = 'array'
               THEN wm.permissions -> 'visiblePersonnelMainUnits'
               ELSE '[]'::jsonb
             END
           ) AS allowed(unit_name)
          WHERE regexp_replace(
                  lower(trim(replace(allowed.unit_name, 'ـ', ''))),
                  '\s+', ' ', 'g'
                ) = affected.unit_name
       )
  );
END;
$function$;

CREATE OR REPLACE FUNCTION private.operation_notification_recipient_needs_redacted_text(
  p_workspace uuid,
  p_recipient uuid,
  p_warehouse_ids uuid[] DEFAULT '{}'::uuid[]
)
RETURNS boolean
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path TO ''
AS $function$
  SELECT CASE
    WHEN p_workspace IS NULL OR p_recipient IS NULL THEN false
    WHEN EXISTS (
      SELECT 1 FROM public.workspaces w
       WHERE w.id = p_workspace AND w.owner_user_id = p_recipient
    ) THEN false
    WHEN COALESCE(cardinality(p_warehouse_ids), 0) > 0 THEN EXISTS (
      SELECT 1 FROM public.warehouse_memberships wm
       WHERE wm.user_id = p_recipient
         AND wm.warehouse_id = ANY(p_warehouse_ids)
         AND COALESCE((wm.permissions ->> 'canView')::boolean, false)
         AND (
           COALESCE((wm.permissions ->> 'restrictItemCategories')::boolean, false)
           OR COALESCE((wm.permissions ->> 'restrictPersonnelMainUnits')::boolean, false)
         )
    )
    ELSE EXISTS (
      SELECT 1
        FROM public.warehouse_memberships wm
        JOIN public.warehouses w ON w.id = wm.warehouse_id
       WHERE w.workspace_id = p_workspace
         AND wm.user_id = p_recipient
         AND COALESCE((wm.permissions ->> 'canView')::boolean, false)
         AND (
           COALESCE((wm.permissions ->> 'restrictItemCategories')::boolean, false)
           OR COALESCE((wm.permissions ->> 'restrictPersonnelMainUnits')::boolean, false)
         )
    )
  END;
$function$;

REVOKE ALL ON FUNCTION private.operation_notification_recipient_allowed(uuid, uuid, uuid[], jsonb, jsonb) FROM PUBLIC, anon, authenticated;
REVOKE ALL ON FUNCTION private.operation_notification_recipient_needs_redacted_text(uuid, uuid, uuid[]) FROM PUBLIC, anon, authenticated;
