-- Allow a delegated manager to preserve existing self-only delegation and
-- ownership capabilities when saving their own permission card. The same
-- capabilities cannot be granted to a different account.
CREATE OR REPLACE FUNCTION public.save_warehouse_permissions(
  p_workspace uuid,
  p_user uuid,
  p_grants jsonb
)
RETURNS integer
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path TO ''
AS $function$
DECLARE
  v_entry jsonb;
  v_warehouse uuid;
  v_permissions jsonb;
  v_actor_permissions jsonb;
  v_actor_grants jsonb;
  v_manageable_warehouse_ids uuid[];
  v_is_owner boolean;
  v_count integer := 0;
  v_key text;
  v_capability_keys text[] := ARRAY[
    'canView','canInward','canDisburse','canExcludeSerialUnits',
    'canRestoreExcludedItems','canDeleteExcludedItems','canRestoreDeletedItems',
    'canDeleteDeletedItems','canRestoreDeletedExcludedItems','canDeleteDeletedExcludedItems',
    'canAdjust','canReports','canEdit','canEditInventory','canDeleteItem',
    'canEditIssueVoucher','canDeleteIssueVoucher','canEditSupplyVoucher','canDeleteSupplyVoucher',
    'canAddItem','canDeleteWarehouse','canAddPersonnel','canEditPersonnelArming',
    'canCorrectPersonnelExcel','canCorrectPersonnelArmingExcel','canSavePersonnelReports',
    'canSavePersonnelArmingReports','canBackup','canEditCatalogItems',
    'canManageUnitsAndCategories','canAddCatalogItem','canDeleteCatalogItem'
  ];
BEGIN
  IF auth.uid() IS NULL THEN
    RAISE EXCEPTION 'AUTH_REQUIRED';
  END IF;

  v_is_owner := private.is_workspace_owner(p_workspace);
  IF NOT v_is_owner THEN
    SELECT array_agg(wm.warehouse_id)
      INTO v_manageable_warehouse_ids
      FROM public.warehouse_memberships wm
      JOIN public.warehouses w ON w.id = wm.warehouse_id
     WHERE w.workspace_id = p_workspace
       AND wm.user_id = auth.uid()
       AND COALESCE((wm.permissions ->> 'canView')::boolean, false)
       AND COALESCE((wm.permissions ->> 'canManageSubDevicePermissions')::boolean, false);

    IF COALESCE(cardinality(v_manageable_warehouse_ids), 0) = 0 THEN
      RAISE EXCEPTION 'PERMISSION_MANAGEMENT_NOT_GRANTED';
    END IF;
  END IF;

  IF NOT EXISTS (
    SELECT 1
      FROM public.workspace_members m
     WHERE m.workspace_id = p_workspace
       AND m.user_id = p_user
       AND m.is_active
       AND (COALESCE(m.role, '') <> 'OWNER' OR v_is_owner)
  ) THEN
    RAISE EXCEPTION 'MEMBER_NOT_ACTIVE_OR_OWNER';
  END IF;

  IF jsonb_typeof(COALESCE(p_grants, '[]'::jsonb)) <> 'array' THEN
    RAISE EXCEPTION 'GRANTS_MUST_BE_ARRAY';
  END IF;

  -- When a delegated manager edits their own grants, preserve a server-side
  -- snapshot of their current authority before the replacement deletes any rows.
  IF NOT v_is_owner AND p_user = auth.uid() THEN
    SELECT COALESCE(jsonb_object_agg(wm.warehouse_id::text, wm.permissions), '{}'::jsonb)
      INTO v_actor_grants
      FROM public.warehouse_memberships wm
     WHERE wm.user_id = auth.uid()
       AND wm.warehouse_id = ANY(v_manageable_warehouse_ids);
  END IF;

  -- Owners replace every grant. A delegated manager replaces only the grants
  -- in their delegated warehouse scope, preserving all other memberships.
  IF v_is_owner THEN
    DELETE FROM public.warehouse_memberships wm
    USING public.warehouses w
    WHERE wm.warehouse_id = w.id
      AND w.workspace_id = p_workspace
      AND wm.user_id = p_user;
  ELSE
    DELETE FROM public.warehouse_memberships wm
     WHERE wm.user_id = p_user
       AND wm.warehouse_id = ANY(v_manageable_warehouse_ids);
  END IF;

  FOR v_entry IN
    SELECT value FROM jsonb_array_elements(COALESCE(p_grants, '[]'::jsonb))
  LOOP
    v_warehouse := NULLIF(v_entry ->> 'warehouse_id', '')::uuid;
    v_permissions := v_entry -> 'permissions';

    IF v_warehouse IS NULL OR jsonb_typeof(v_permissions) <> 'object' THEN
      RAISE EXCEPTION 'INVALID_WAREHOUSE_GRANT';
    END IF;

    IF NOT EXISTS (
      SELECT 1 FROM public.warehouses
       WHERE id = v_warehouse AND workspace_id = p_workspace
    ) THEN
      RAISE EXCEPTION 'WAREHOUSE_NOT_IN_WORKSPACE';
    END IF;

    IF NOT v_is_owner THEN
      IF NOT (v_warehouse = ANY(v_manageable_warehouse_ids)) THEN
        RAISE EXCEPTION 'WAREHOUSE_PERMISSION_MANAGEMENT_SCOPE_DENIED';
      END IF;

      IF p_user = auth.uid() THEN
        v_actor_permissions := v_actor_grants -> v_warehouse::text;
      ELSE
        SELECT wm.permissions
          INTO v_actor_permissions
          FROM public.warehouse_memberships wm
         WHERE wm.warehouse_id = v_warehouse
           AND wm.user_id = auth.uid()
           AND COALESCE((wm.permissions ->> 'canView')::boolean, false)
           AND COALESCE((wm.permissions ->> 'canManageSubDevicePermissions')::boolean, false);
      END IF;

      IF v_actor_permissions IS NULL THEN
        RAISE EXCEPTION 'PERMISSION_MANAGEMENT_NOT_GRANTED_FOR_WAREHOUSE';
      END IF;

      FOREACH v_key IN ARRAY v_capability_keys
      LOOP
        IF COALESCE((v_permissions ->> v_key)::boolean, false)
           AND NOT COALESCE((v_actor_permissions ->> v_key)::boolean, false) THEN
          RAISE EXCEPTION 'PERMISSION_DELEGATION_EXCEEDS_MANAGER_GRANT: %', v_key;
        END IF;
      END LOOP;

      IF COALESCE((v_permissions ->> 'canManageSubDevicePermissions')::boolean, false)
         AND (
           p_user <> auth.uid()
           OR NOT COALESCE((v_actor_permissions ->> 'canManageSubDevicePermissions')::boolean, false)
         ) THEN
        RAISE EXCEPTION 'ONLY_OWNER_CAN_DELEGATE_PERMISSION_MANAGEMENT';
      END IF;
      IF COALESCE((v_permissions ->> 'canTransferMainOwnership')::boolean, false)
         AND (
           p_user <> auth.uid()
           OR NOT COALESCE((v_actor_permissions ->> 'canTransferMainOwnership')::boolean, false)
         ) THEN
        RAISE EXCEPTION 'ONLY_OWNER_CAN_DELEGATE_OWNERSHIP_TRANSFER';
      END IF;

      IF COALESCE((v_actor_permissions ->> 'restrictItemCategories')::boolean, false) THEN
        IF NOT COALESCE((v_permissions ->> 'restrictItemCategories')::boolean, false)
           OR EXISTS (
             SELECT 1
               FROM jsonb_array_elements_text(
                 CASE WHEN jsonb_typeof(v_permissions -> 'visibleItemCategories') = 'array'
                      THEN v_permissions -> 'visibleItemCategories'
                      ELSE '[]'::jsonb END
               ) AS target_category(category)
              WHERE NOT EXISTS (
                SELECT 1
                  FROM jsonb_array_elements_text(
                    CASE WHEN jsonb_typeof(v_actor_permissions -> 'visibleItemCategories') = 'array'
                         THEN v_actor_permissions -> 'visibleItemCategories'
                         ELSE '[]'::jsonb END
                  ) AS actor_category(category)
                 WHERE lower(trim(replace(actor_category.category, 'ـ', ''))) =
                       lower(trim(replace(target_category.category, 'ـ', '')))
              )
           ) THEN
          RAISE EXCEPTION 'CATEGORY_DELEGATION_EXCEEDS_MANAGER_VISIBILITY';
        END IF;
      END IF;

      IF COALESCE((v_actor_permissions ->> 'restrictPersonnelMainUnits')::boolean, false) THEN
        IF NOT COALESCE((v_permissions ->> 'restrictPersonnelMainUnits')::boolean, false)
           OR EXISTS (
             SELECT 1
               FROM jsonb_array_elements_text(
                 CASE WHEN jsonb_typeof(v_permissions -> 'visiblePersonnelMainUnits') = 'array'
                      THEN v_permissions -> 'visiblePersonnelMainUnits'
                      ELSE '[]'::jsonb END
               ) AS target_unit(unit_name)
              WHERE NOT EXISTS (
                SELECT 1
                  FROM jsonb_array_elements_text(
                    CASE WHEN jsonb_typeof(v_actor_permissions -> 'visiblePersonnelMainUnits') = 'array'
                         THEN v_actor_permissions -> 'visiblePersonnelMainUnits'
                         ELSE '[]'::jsonb END
                  ) AS actor_unit(unit_name)
                 WHERE lower(trim(replace(actor_unit.unit_name, 'ـ', ''))) =
                       lower(trim(replace(target_unit.unit_name, 'ـ', '')))
              )
           ) THEN
          RAISE EXCEPTION 'PERSONNEL_UNIT_DELEGATION_EXCEEDS_MANAGER_VISIBILITY';
        END IF;
      END IF;
    END IF;

    INSERT INTO public.warehouse_memberships(warehouse_id, user_id, permissions, granted_by)
    VALUES (v_warehouse, p_user, v_permissions, auth.uid());
    v_count := v_count + 1;
  END LOOP;

  RETURN v_count;
END;
$function$;

-- HR-only operation notifications use main-unit grants, not item-category grants.
-- Other operation notifications retain the existing warehouse/category filter.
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
  -- Human Resources alerts use main-unit grants instead of item-category grants.
  -- All non-HR operation notifications continue through the category filter.
  IF NOT EXISTS (
    SELECT 1
      FROM jsonb_array_elements(
        CASE WHEN jsonb_typeof(COALESCE(p_records, '[]'::jsonb)) = 'array'
             THEN COALESCE(p_records, '[]'::jsonb)
             ELSE '[]'::jsonb END
      ) AS row_entry(value)
     WHERE row_entry.value ->> 'entity_type' = 'personnel'
  ) THEN
    RETURN private.operation_notification_recipient_category_allowed(
      p_workspace, p_recipient, p_warehouse_ids, p_payload, p_records
    );
  END IF;

  -- The owner sees all workspace events. Other users must have canView on
  -- every warehouse touched by the personnel operation.
  IF EXISTS (
    SELECT 1 FROM public.workspaces w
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
