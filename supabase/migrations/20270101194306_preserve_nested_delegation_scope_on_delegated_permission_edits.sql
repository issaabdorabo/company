CREATE OR REPLACE FUNCTION public.save_delegated_warehouse_permissions(p_workspace uuid, p_user uuid, p_grants jsonb)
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
  v_existing_permissions jsonb;
  v_existing_grants jsonb := '{}'::jsonb;
  v_manageable_warehouse_ids uuid[];
  v_manageable_sub_user_ids text[];
  v_is_active_target boolean;
  v_key text;
  v_actor_allows boolean;
  v_existing_allows boolean;
  v_requested boolean;
  v_actor_restrict_categories boolean;
  v_existing_restrict_categories boolean;
  v_new_restrict_categories boolean;
  v_actor_restrict_units boolean;
  v_existing_restrict_units boolean;
  v_new_restrict_units boolean;
  v_requested_categories jsonb;
  v_merged_categories jsonb;
  v_requested_units jsonb;
  v_merged_units jsonb;
  v_require_internet boolean;
  v_count integer := 0;
BEGIN
  IF auth.uid() IS NULL THEN
    RAISE EXCEPTION 'AUTH_REQUIRED';
  END IF;
  IF NOT private.is_workspace_member(p_workspace) THEN
    RAISE EXCEPTION 'NOT_WORKSPACE_MEMBER';
  END IF;
  IF private.is_workspace_owner(p_workspace) THEN
    RAISE EXCEPTION 'OWNER_MUST_USE_OWNER_PERMISSION_RPC';
  END IF;

  SELECT array_agg(DISTINCT wm.warehouse_id)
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

  SELECT array_agg(DISTINCT selected.user_id)
    INTO v_manageable_sub_user_ids
    FROM public.warehouse_memberships wm
    CROSS JOIN LATERAL jsonb_array_elements_text(
      CASE WHEN jsonb_typeof(wm.permissions -> 'manageableSubUserIds') = 'array'
           THEN wm.permissions -> 'manageableSubUserIds' ELSE '[]'::jsonb END
    ) AS selected(user_id)
   WHERE wm.user_id = auth.uid()
     AND wm.warehouse_id = ANY(v_manageable_warehouse_ids);

  IF p_user = auth.uid()
     OR NOT (p_user::text = ANY(COALESCE(v_manageable_sub_user_ids, ARRAY[]::text[]))) THEN
    RAISE EXCEPTION 'TARGET_USER_NOT_SELECTED_BY_WORKSPACE_OWNER';
  END IF;

  SELECT EXISTS (
    SELECT 1
      FROM public.workspace_members m
     WHERE m.workspace_id = p_workspace
       AND m.user_id = p_user
       AND m.is_active
       AND COALESCE(m.role, '') <> 'OWNER'
  ) INTO v_is_active_target;

  IF NOT v_is_active_target THEN
    RAISE EXCEPTION 'MEMBER_NOT_ACTIVE_OR_OWNER';
  END IF;

  IF jsonb_typeof(COALESCE(p_grants, '[]'::jsonb)) <> 'array' THEN
    RAISE EXCEPTION 'GRANTS_MUST_BE_ARRAY';
  END IF;

  -- Keep the target's previous grants before updating. A delegate may change
  -- only capabilities within their own grant; existing owner-granted rights
  -- outside that scope must remain intact instead of making the whole save fail.
  SELECT COALESCE(
           jsonb_object_agg(wm.warehouse_id::text, wm.permissions),
           '{}'::jsonb
         )
    INTO v_existing_grants
    FROM public.warehouse_memberships wm
   WHERE wm.user_id = p_user
     AND wm.warehouse_id = ANY(v_manageable_warehouse_ids);

  FOR v_entry IN
    SELECT value FROM jsonb_array_elements(COALESCE(p_grants, '[]'::jsonb))
  LOOP
    v_warehouse := NULLIF(v_entry ->> 'warehouse_id', '')::uuid;
    v_permissions := v_entry -> 'permissions';

    IF v_warehouse IS NULL OR jsonb_typeof(v_permissions) <> 'object' THEN
      RAISE EXCEPTION 'INVALID_WAREHOUSE_GRANT';
    END IF;
    IF NOT (v_warehouse = ANY(v_manageable_warehouse_ids)) THEN
      RAISE EXCEPTION 'WAREHOUSE_PERMISSION_MANAGEMENT_SCOPE_DENIED';
    END IF;
    IF NOT EXISTS (
      SELECT 1
        FROM public.warehouses
       WHERE id = v_warehouse
         AND workspace_id = p_workspace
    ) THEN
      RAISE EXCEPTION 'WAREHOUSE_NOT_IN_WORKSPACE';
    END IF;

    SELECT wm.permissions
      INTO v_actor_permissions
      FROM public.warehouse_memberships wm
     WHERE wm.warehouse_id = v_warehouse
       AND wm.user_id = auth.uid()
       AND COALESCE((wm.permissions ->> 'canView')::boolean, false)
       AND COALESCE((wm.permissions ->> 'canManageSubDevicePermissions')::boolean, false);

    IF v_actor_permissions IS NULL THEN
      RAISE EXCEPTION 'PERMISSION_MANAGEMENT_NOT_GRANTED_FOR_WAREHOUSE';
    END IF;

    v_existing_permissions := COALESCE(v_existing_grants -> v_warehouse::text, '{}'::jsonb);

    -- A delegate cannot assign new permission-management or ownership-transfer
    -- powers. Existing owner-assigned values are preserved but cannot be edited.
    v_permissions := jsonb_set(
      v_permissions,
      '{canManageSubDevicePermissions}',
      COALESCE(v_existing_permissions -> 'canManageSubDevicePermissions', 'false'::jsonb),
      true
    );
    v_permissions := jsonb_set(
      v_permissions,
      '{manageableSubUserIds}',
      CASE
        WHEN COALESCE((v_existing_permissions ->> 'canManageSubDevicePermissions')::boolean, false)
          THEN COALESCE(v_existing_permissions -> 'manageableSubUserIds', '[]'::jsonb)
        ELSE '[]'::jsonb
      END,
      true
    );
    v_permissions := jsonb_set(
      v_permissions,
      '{manageableItemCategories}',
      CASE
        WHEN jsonb_typeof(v_existing_permissions -> 'manageableItemCategories') = 'array'
          THEN v_existing_permissions -> 'manageableItemCategories'
        ELSE '[]'::jsonb
      END,
      true
    );
    v_permissions := jsonb_set(
      v_permissions,
      '{canTransferMainOwnership}',
      COALESCE(v_existing_permissions -> 'canTransferMainOwnership', 'false'::jsonb),
      true
    );

    -- If the delegate does not hold a capability, they cannot newly grant it.
    -- If the target already had it from the owner, retain it unchanged so that
    -- an unrelated edit does not revoke it or cause the complete save to fail.
    FOREACH v_key IN ARRAY ARRAY[
      'canView','canInward','canDisburse','canExcludeSerialUnits',
      'canRestoreExcludedItems','canDeleteExcludedItems','canRestoreDeletedItems',
      'canDeleteDeletedItems','canRestoreDeletedExcludedItems','canDeleteDeletedExcludedItems',
      'canAdjust','canReports','canEdit','canEditInventory','canDeleteItem',
      'canEditIssueVoucher','canDeleteIssueVoucher','canEditSupplyVoucher','canDeleteSupplyVoucher',
      'canAddItem','canDeleteWarehouse','canAddPersonnel','canEditPersonnelArming',
      'canCorrectPersonnelExcel','canCorrectPersonnelArmingExcel','canSavePersonnelReports',
      'canSavePersonnelArmingReports','canBackup','canEditCatalogItems',
      'canManageUnitsAndCategories','canAddCatalogItem','canDeleteCatalogItem',
      'showPersonnelStatusInCards','showPersonnelNotesInCards',
      'showPersonnelStatusInReports','showPersonnelNotesInReports',
      'showPersonnelArmedStatusInCards','showPersonnelWeaponNumberInCards',
      'showPersonnelWeaponNoteInCards','showPersonnelArmedStatusInEditor',
      'showPersonnelWeaponNumberInEditor','showPersonnelWeaponNoteInEditor',
      'showPersonnelArmedStatusInReports','showPersonnelWeaponNumberInReports',
      'showPersonnelWeaponNoteInReports','showPersonnelOutsideRateOnDashboard',
      'showPersonnelHomeOnlyToggle','canViewPrivateReportTemplates',
      'canViewPersonnelDetailedModel'
    ]
    LOOP
      v_actor_allows := CASE
        WHEN v_key LIKE 'showPersonnel%' THEN
          COALESCE((v_actor_permissions ->> v_key)::boolean, true)
        ELSE
          COALESCE((v_actor_permissions ->> v_key)::boolean, false)
      END;
      v_existing_allows := CASE
        WHEN v_key LIKE 'showPersonnel%' THEN
          COALESCE((v_existing_permissions ->> v_key)::boolean, true)
        ELSE
          COALESCE((v_existing_permissions ->> v_key)::boolean, false)
      END;
      v_requested := COALESCE((v_permissions ->> v_key)::boolean, false);

      IF NOT v_actor_allows THEN
        -- Capabilities outside the delegate's own grant are immutable for this
        -- caller: preserve the target's existing value whether the submitted
        -- payload tries to enable it or disable it.
        v_permissions := jsonb_set(v_permissions, ARRAY[v_key], to_jsonb(v_existing_allows), true);
      END IF;
    END LOOP;

    -- Internet-required is a restrictive safeguard: a delegate may turn it on,
    -- but cannot remove a restriction already imposed by the owner or manager.
    v_require_internet :=
      COALESCE((v_permissions ->> 'requireInternetForModifications')::boolean, false)
      OR COALESCE((v_existing_permissions ->> 'requireInternetForModifications')::boolean, false)
      OR COALESCE((v_actor_permissions ->> 'requireInternetForModifications')::boolean, false);
    v_permissions := jsonb_set(
      v_permissions,
      '{requireInternetForModifications}',
      to_jsonb(v_require_internet),
      true
    );

    -- Category visibility: preserve old categories outside the delegate's
    -- permitted category scope, while allowing edits to categories inside it.
    v_actor_restrict_categories :=
      COALESCE((v_actor_permissions ->> 'restrictItemCategories')::boolean, false);
    v_existing_restrict_categories :=
      COALESCE((v_existing_permissions ->> 'restrictItemCategories')::boolean, false);
    v_new_restrict_categories :=
      COALESCE((v_permissions ->> 'restrictItemCategories')::boolean, false);

    IF v_actor_restrict_categories THEN
      IF NOT v_new_restrict_categories THEN
        v_permissions := jsonb_set(
          v_permissions,
          '{restrictItemCategories}',
          to_jsonb(v_existing_restrict_categories),
          true
        );
        v_permissions := jsonb_set(
          v_permissions,
          '{visibleItemCategories}',
          CASE
            WHEN jsonb_typeof(v_existing_permissions -> 'visibleItemCategories') = 'array'
              THEN v_existing_permissions -> 'visibleItemCategories'
            ELSE '[]'::jsonb
          END,
          true
        );
      ELSIF v_existing_restrict_categories THEN
        v_requested_categories := CASE
          WHEN jsonb_typeof(v_permissions -> 'visibleItemCategories') = 'array'
            THEN v_permissions -> 'visibleItemCategories'
          ELSE '[]'::jsonb
        END;
        SELECT COALESCE(jsonb_agg(to_jsonb(category)), '[]'::jsonb)
          INTO v_merged_categories
          FROM (
            SELECT DISTINCT candidate.category
              FROM (
                SELECT jsonb_array_elements_text(v_requested_categories) AS category
                UNION ALL
                SELECT jsonb_array_elements_text(
                  CASE WHEN jsonb_typeof(v_existing_permissions -> 'visibleItemCategories') = 'array'
                       THEN v_existing_permissions -> 'visibleItemCategories' ELSE '[]'::jsonb END
                ) AS category
              ) candidate
             WHERE EXISTS (
               SELECT 1
                 FROM jsonb_array_elements_text(
                   CASE WHEN jsonb_typeof(v_actor_permissions -> 'visibleItemCategories') = 'array'
                        THEN v_actor_permissions -> 'visibleItemCategories' ELSE '[]'::jsonb END
                 ) allowed(category)
                WHERE lower(trim(replace(allowed.category, 'ـ', ''))) =
                      lower(trim(replace(candidate.category, 'ـ', '')))
             )
             OR (
               EXISTS (
                 SELECT 1
                   FROM jsonb_array_elements_text(
                     CASE WHEN jsonb_typeof(v_existing_permissions -> 'visibleItemCategories') = 'array'
                          THEN v_existing_permissions -> 'visibleItemCategories' ELSE '[]'::jsonb END
                   ) old_category(category)
                  WHERE lower(trim(replace(old_category.category, 'ـ', ''))) =
                        lower(trim(replace(candidate.category, 'ـ', '')))
               )
               AND NOT EXISTS (
                 SELECT 1
                   FROM jsonb_array_elements_text(
                     CASE WHEN jsonb_typeof(v_actor_permissions -> 'visibleItemCategories') = 'array'
                          THEN v_actor_permissions -> 'visibleItemCategories' ELSE '[]'::jsonb END
                   ) allowed(category)
                  WHERE lower(trim(replace(allowed.category, 'ـ', ''))) =
                        lower(trim(replace(candidate.category, 'ـ', '')))
               )
             )
          ) retained;
        v_permissions := jsonb_set(v_permissions, '{visibleItemCategories}', v_merged_categories, true);
      ELSE
        v_requested_categories := CASE
          WHEN jsonb_typeof(v_permissions -> 'visibleItemCategories') = 'array'
            THEN v_permissions -> 'visibleItemCategories'
          ELSE '[]'::jsonb
        END;
        SELECT COALESCE(jsonb_agg(to_jsonb(category)), '[]'::jsonb)
          INTO v_merged_categories
          FROM (
            SELECT DISTINCT candidate.category
              FROM jsonb_array_elements_text(v_requested_categories) candidate(category)
             WHERE EXISTS (
               SELECT 1
                 FROM jsonb_array_elements_text(
                   CASE WHEN jsonb_typeof(v_actor_permissions -> 'visibleItemCategories') = 'array'
                        THEN v_actor_permissions -> 'visibleItemCategories' ELSE '[]'::jsonb END
                 ) allowed(category)
                WHERE lower(trim(replace(allowed.category, 'ـ', ''))) =
                      lower(trim(replace(candidate.category, 'ـ', '')))
             )
          ) retained;
        v_permissions := jsonb_set(v_permissions, '{visibleItemCategories}', v_merged_categories, true);
      END IF;
    END IF;

    -- Apply the same scoped-preservation rule to personnel main units.
    v_actor_restrict_units :=
      COALESCE((v_actor_permissions ->> 'restrictPersonnelMainUnits')::boolean, false);
    v_existing_restrict_units :=
      COALESCE((v_existing_permissions ->> 'restrictPersonnelMainUnits')::boolean, false);
    v_new_restrict_units :=
      COALESCE((v_permissions ->> 'restrictPersonnelMainUnits')::boolean, false);

    IF v_actor_restrict_units THEN
      IF NOT v_new_restrict_units THEN
        v_permissions := jsonb_set(
          v_permissions,
          '{restrictPersonnelMainUnits}',
          to_jsonb(v_existing_restrict_units),
          true
        );
        v_permissions := jsonb_set(
          v_permissions,
          '{visiblePersonnelMainUnits}',
          CASE
            WHEN jsonb_typeof(v_existing_permissions -> 'visiblePersonnelMainUnits') = 'array'
              THEN v_existing_permissions -> 'visiblePersonnelMainUnits'
            ELSE '[]'::jsonb
          END,
          true
        );
      ELSIF v_existing_restrict_units THEN
        v_requested_units := CASE
          WHEN jsonb_typeof(v_permissions -> 'visiblePersonnelMainUnits') = 'array'
            THEN v_permissions -> 'visiblePersonnelMainUnits'
          ELSE '[]'::jsonb
        END;
        SELECT COALESCE(jsonb_agg(to_jsonb(unit_name)), '[]'::jsonb)
          INTO v_merged_units
          FROM (
            SELECT DISTINCT candidate.unit_name
              FROM (
                SELECT jsonb_array_elements_text(v_requested_units) AS unit_name
                UNION ALL
                SELECT jsonb_array_elements_text(
                  CASE WHEN jsonb_typeof(v_existing_permissions -> 'visiblePersonnelMainUnits') = 'array'
                       THEN v_existing_permissions -> 'visiblePersonnelMainUnits' ELSE '[]'::jsonb END
                ) AS unit_name
              ) candidate
             WHERE EXISTS (
               SELECT 1
                 FROM jsonb_array_elements_text(
                   CASE WHEN jsonb_typeof(v_actor_permissions -> 'visiblePersonnelMainUnits') = 'array'
                        THEN v_actor_permissions -> 'visiblePersonnelMainUnits' ELSE '[]'::jsonb END
                 ) allowed(unit_name)
                WHERE lower(trim(replace(allowed.unit_name, 'ـ', ''))) =
                      lower(trim(replace(candidate.unit_name, 'ـ', '')))
             )
             OR (
               EXISTS (
                 SELECT 1
                   FROM jsonb_array_elements_text(
                     CASE WHEN jsonb_typeof(v_existing_permissions -> 'visiblePersonnelMainUnits') = 'array'
                          THEN v_existing_permissions -> 'visiblePersonnelMainUnits' ELSE '[]'::jsonb END
                   ) old_unit(unit_name)
                  WHERE lower(trim(replace(old_unit.unit_name, 'ـ', ''))) =
                        lower(trim(replace(candidate.unit_name, 'ـ', '')))
               )
               AND NOT EXISTS (
                 SELECT 1
                   FROM jsonb_array_elements_text(
                     CASE WHEN jsonb_typeof(v_actor_permissions -> 'visiblePersonnelMainUnits') = 'array'
                          THEN v_actor_permissions -> 'visiblePersonnelMainUnits' ELSE '[]'::jsonb END
                   ) allowed(unit_name)
                  WHERE lower(trim(replace(allowed.unit_name, 'ـ', ''))) =
                        lower(trim(replace(candidate.unit_name, 'ـ', '')))
               )
             )
          ) retained;
        v_permissions := jsonb_set(v_permissions, '{visiblePersonnelMainUnits}', v_merged_units, true);
      ELSE
        v_requested_units := CASE
          WHEN jsonb_typeof(v_permissions -> 'visiblePersonnelMainUnits') = 'array'
            THEN v_permissions -> 'visiblePersonnelMainUnits'
          ELSE '[]'::jsonb
        END;
        SELECT COALESCE(jsonb_agg(to_jsonb(unit_name)), '[]'::jsonb)
          INTO v_merged_units
          FROM (
            SELECT DISTINCT candidate.unit_name
              FROM jsonb_array_elements_text(v_requested_units) candidate(unit_name)
             WHERE EXISTS (
               SELECT 1
                 FROM jsonb_array_elements_text(
                   CASE WHEN jsonb_typeof(v_actor_permissions -> 'visiblePersonnelMainUnits') = 'array'
                        THEN v_actor_permissions -> 'visiblePersonnelMainUnits' ELSE '[]'::jsonb END
                 ) allowed(unit_name)
                WHERE lower(trim(replace(allowed.unit_name, 'ـ', ''))) =
                      lower(trim(replace(candidate.unit_name, 'ـ', '')))
             )
          ) retained;
        v_permissions := jsonb_set(v_permissions, '{visiblePersonnelMainUnits}', v_merged_units, true);
      END IF;
    END IF;

    DELETE FROM public.warehouse_memberships wm
     WHERE wm.warehouse_id = v_warehouse
       AND wm.user_id = p_user;

    INSERT INTO public.warehouse_memberships(warehouse_id, user_id, permissions, granted_by)
    VALUES (v_warehouse, p_user, v_permissions, auth.uid());
    v_count := v_count + 1;
  END LOOP;

  RETURN v_count;
END;
$function$
;

REVOKE ALL ON FUNCTION public.save_delegated_warehouse_permissions(uuid, uuid, jsonb) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.save_delegated_warehouse_permissions(uuid, uuid, jsonb) TO authenticated;
