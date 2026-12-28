-- Keep the existing warehouse and item-category recipient checks, then add
-- main-unit visibility for Human Resources operation records.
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
BEGIN
  IF NOT private.operation_notification_recipient_category_allowed(
    p_workspace, p_recipient, p_warehouse_ids, p_payload, p_records
  ) THEN
    RETURN false;
  END IF;

  -- Ordinary stock/catalogue events are already fully checked by the original helper.
  IF NOT EXISTS (
    SELECT 1
      FROM jsonb_array_elements(
        CASE WHEN jsonb_typeof(COALESCE(p_records, '[]'::jsonb)) = 'array'
             THEN COALESCE(p_records, '[]'::jsonb)
             ELSE '[]'::jsonb END
      ) AS row_entry(value)
     WHERE row_entry.value ->> 'entity_type' = 'personnel'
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

  IF COALESCE(cardinality(v_scope_warehouse_ids), 0) = 0 THEN
    RETURN false;
  END IF;

  -- Unrestricted Human Resources viewers pass. Restricted viewers must have
  -- at least one affected personnel row in one of their permitted main units.
  IF NOT EXISTS (
    SELECT 1
      FROM public.warehouse_memberships wm
     WHERE wm.user_id = p_recipient
       AND wm.warehouse_id = ANY(v_scope_warehouse_ids)
       AND COALESCE((wm.permissions ->> 'canView')::boolean, false)
       AND COALESCE((wm.permissions ->> 'restrictPersonnelMainUnits')::boolean, false)
  ) THEN
    RETURN true;
  END IF;

  RETURN EXISTS (
    SELECT 1
      FROM public.warehouse_memberships wm
      CROSS JOIN LATERAL jsonb_array_elements(
        CASE WHEN jsonb_typeof(COALESCE(p_records, '[]'::jsonb)) = 'array'
             THEN COALESCE(p_records, '[]'::jsonb)
             ELSE '[]'::jsonb END
      ) AS row_entry(value)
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
       AND row_entry.value ->> 'entity_type' = 'personnel'
       AND NULLIF(trim(row_entry.value -> 'payload' ->> 'mainUnit'), '') IS NOT NULL
       AND regexp_replace(
             lower(trim(replace(row_entry.value -> 'payload' ->> 'mainUnit', 'ـ', ''))),
             '[[:space:]]+', ' ', 'g'
           ) = regexp_replace(
             lower(trim(replace(allowed.unit_name, 'ـ', ''))),
             '[[:space:]]+', ' ', 'g'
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
