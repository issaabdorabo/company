-- Restrict delegated permission management to sub-users explicitly selected by the workspace owner.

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
  v_manageable_warehouse_ids uuid[];
  v_manageable_sub_user_ids text[];
  v_is_owner boolean;
  v_count integer := 0;
  v_key text;
BEGIN
  IF auth.uid() IS NULL THEN RAISE EXCEPTION 'AUTH_REQUIRED'; END IF;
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
  END IF;

  IF NOT EXISTS (
    SELECT 1 FROM public.workspace_members m
     WHERE m.workspace_id = p_workspace AND m.user_id = p_user AND m.is_active
       AND (COALESCE(m.role, '') <> 'OWNER' OR v_is_owner)
  ) THEN RAISE EXCEPTION 'MEMBER_NOT_ACTIVE_OR_OWNER'; END IF;

  IF jsonb_typeof(COALESCE(p_grants, '[]'::jsonb)) <> 'array' THEN
    RAISE EXCEPTION 'GRANTS_MUST_BE_ARRAY';
  END IF;

  IF v_is_owner THEN
    DELETE FROM public.warehouse_memberships wm
    USING public.warehouses w
    WHERE wm.warehouse_id = w.id AND w.workspace_id = p_workspace AND wm.user_id = p_user;
  ELSE
    DELETE FROM public.warehouse_memberships wm
     WHERE wm.user_id = p_user AND wm.warehouse_id = ANY(v_manageable_warehouse_ids);
  END IF;

  FOR v_entry IN SELECT value FROM jsonb_array_elements(COALESCE(p_grants, '[]'::jsonb))
  LOOP
    v_warehouse := NULLIF(v_entry ->> 'warehouse_id', '')::uuid;
    v_permissions := v_entry -> 'permissions';
    IF v_warehouse IS NULL OR jsonb_typeof(v_permissions) <> 'object' THEN
      RAISE EXCEPTION 'INVALID_WAREHOUSE_GRANT';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM public.warehouses WHERE id = v_warehouse AND workspace_id = p_workspace) THEN
      RAISE EXCEPTION 'WAREHOUSE_NOT_IN_WORKSPACE';
    END IF;

    IF v_is_owner THEN
      IF jsonb_typeof(COALESCE(v_permissions -> 'manageableSubUserIds', '[]'::jsonb)) <> 'array' THEN
        RAISE EXCEPTION 'MANAGEABLE_SUB_USERS_MUST_BE_ARRAY';
      END IF;
      IF NOT COALESCE((v_permissions ->> 'canManageSubDevicePermissions')::boolean, false)
         AND jsonb_array_length(COALESCE(v_permissions -> 'manageableSubUserIds', '[]'::jsonb)) > 0 THEN
        RAISE EXCEPTION 'SUB_USER_SCOPE_REQUIRES_PERMISSION_MANAGEMENT';
      END IF;
      IF EXISTS (
        SELECT 1 FROM jsonb_array_elements_text(COALESCE(v_permissions -> 'manageableSubUserIds', '[]'::jsonb)) AS selected(user_id)
         WHERE NOT EXISTS (
           SELECT 1 FROM public.workspace_members m
            WHERE m.workspace_id = p_workspace AND m.user_id::text = selected.user_id
              AND m.is_active AND COALESCE(m.role, '') <> 'OWNER' AND m.user_id <> p_user
         )
      ) THEN RAISE EXCEPTION 'MANAGEABLE_SUB_USER_NOT_ACTIVE_OR_INVALID'; END IF;
    ELSE
      IF NOT (v_warehouse = ANY(v_manageable_warehouse_ids)) THEN
        RAISE EXCEPTION 'WAREHOUSE_PERMISSION_MANAGEMENT_SCOPE_DENIED';
      END IF;

      SELECT wm.permissions INTO v_actor_permissions
        FROM public.warehouse_memberships wm
       WHERE wm.warehouse_id = v_warehouse AND wm.user_id = auth.uid()
         AND COALESCE((wm.permissions ->> 'canView')::boolean, false)
         AND COALESCE((wm.permissions ->> 'canManageSubDevicePermissions')::boolean, false);
      IF v_actor_permissions IS NULL THEN
        RAISE EXCEPTION 'PERMISSION_MANAGEMENT_NOT_GRANTED_FOR_WAREHOUSE';
      END IF;

      IF COALESCE((v_permissions ->> 'canManageSubDevicePermissions')::boolean, false)
         OR jsonb_array_length(COALESCE(v_permissions -> 'manageableSubUserIds', '[]'::jsonb)) > 0 THEN
        RAISE EXCEPTION 'ONLY_OWNER_CAN_DELEGATE_PERMISSION_MANAGEMENT';
      END IF;
      IF COALESCE((v_permissions ->> 'canTransferMainOwnership')::boolean, false) THEN
        RAISE EXCEPTION 'ONLY_OWNER_CAN_DELEGATE_OWNERSHIP_TRANSFER';
      END IF;

      FOREACH v_key IN ARRAY ARRAY[
        'canView','canInward','canDisburse','canExcludeSerialUnits',
        'canRestoreExcludedItems','canDeleteExcludedItems','canRestoreDeletedItems',
        'canDeleteDeletedItems','canRestoreDeletedExcludedItems','canDeleteDeletedExcludedItems',
        'canAdjust','canReports','canEdit','canEditInventory','canDeleteItem',
        'canEditIssueVoucher','canDeleteIssueVoucher','canEditSupplyVoucher','canDeleteSupplyVoucher',
        'canAddItem','canDeleteWarehouse','canAddPersonnel','canEditPersonnelArming',
        'canCorrectPersonnelExcel','canCorrectPersonnelArmingExcel','canSavePersonnelReports',
        'canSavePersonnelArmingReports','canBackup','canEditCatalogItems',
        'canManageUnitsAndCategories','canAddCatalogItem','canDeleteCatalogItem'
      ]
      LOOP
        IF COALESCE((v_permissions ->> v_key)::boolean, false)
           AND NOT COALESCE((v_actor_permissions ->> v_key)::boolean, false) THEN
          RAISE EXCEPTION 'PERMISSION_DELEGATION_EXCEEDS_MANAGER_GRANT: %', v_key;
        END IF;
      END LOOP;

      IF COALESCE((v_actor_permissions ->> 'restrictItemCategories')::boolean, false) THEN
        IF NOT COALESCE((v_permissions ->> 'restrictItemCategories')::boolean, false)
           OR EXISTS (
             SELECT 1 FROM jsonb_array_elements_text(
               CASE WHEN jsonb_typeof(v_permissions -> 'visibleItemCategories') = 'array'
                    THEN v_permissions -> 'visibleItemCategories' ELSE '[]'::jsonb END
             ) AS target_category(category)
             WHERE NOT EXISTS (
               SELECT 1 FROM jsonb_array_elements_text(
                 CASE WHEN jsonb_typeof(v_actor_permissions -> 'visibleItemCategories') = 'array'
                      THEN v_actor_permissions -> 'visibleItemCategories' ELSE '[]'::jsonb END
               ) AS actor_category(category)
               WHERE lower(trim(replace(actor_category.category, 'ـ', ''))) =
                     lower(trim(replace(target_category.category, 'ـ', '')))
             )
           ) THEN RAISE EXCEPTION 'CATEGORY_DELEGATION_EXCEEDS_MANAGER_VISIBILITY'; END IF;
      END IF;

      IF COALESCE((v_actor_permissions ->> 'restrictPersonnelMainUnits')::boolean, false) THEN
        IF NOT COALESCE((v_permissions ->> 'restrictPersonnelMainUnits')::boolean, false)
           OR EXISTS (
             SELECT 1 FROM jsonb_array_elements_text(
               CASE WHEN jsonb_typeof(v_permissions -> 'visiblePersonnelMainUnits') = 'array'
                    THEN v_permissions -> 'visiblePersonnelMainUnits' ELSE '[]'::jsonb END
             ) AS target_unit(unit_name)
             WHERE NOT EXISTS (
               SELECT 1 FROM jsonb_array_elements_text(
                 CASE WHEN jsonb_typeof(v_actor_permissions -> 'visiblePersonnelMainUnits') = 'array'
                      THEN v_actor_permissions -> 'visiblePersonnelMainUnits' ELSE '[]'::jsonb END
               ) AS actor_unit(unit_name)
               WHERE lower(trim(replace(actor_unit.unit_name, 'ـ', ''))) =
                     lower(trim(replace(target_unit.unit_name, 'ـ', '')))
             )
           ) THEN RAISE EXCEPTION 'PERSONNEL_UNIT_DELEGATION_EXCEEDS_MANAGER_VISIBILITY'; END IF;
      END IF;
    END IF;

    INSERT INTO public.warehouse_memberships(warehouse_id, user_id, permissions, granted_by)
    VALUES (v_warehouse, p_user, v_permissions, auth.uid());
    v_count := v_count + 1;
  END LOOP;
  RETURN v_count;
END;
$function$;

CREATE OR REPLACE FUNCTION public.list_manageable_workspace_members(p_workspace uuid)
RETURNS TABLE(user_id uuid, display_name text, email text, grants jsonb)
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path TO ''
AS $function$
DECLARE
  v_is_owner boolean;
  v_manageable_warehouse_ids uuid[];
  v_manageable_sub_user_ids text[];
BEGIN
  IF auth.uid() IS NULL THEN RAISE EXCEPTION 'AUTH_REQUIRED'; END IF;
  IF NOT private.is_workspace_member(p_workspace) THEN RAISE EXCEPTION 'NOT_WORKSPACE_MEMBER'; END IF;
  v_is_owner := private.is_workspace_owner(p_workspace);

  IF NOT v_is_owner THEN
    SELECT array_agg(wm.warehouse_id)
      INTO v_manageable_warehouse_ids
      FROM public.warehouse_memberships wm
      JOIN public.warehouses w ON w.id = wm.warehouse_id
     WHERE w.workspace_id = p_workspace AND wm.user_id = auth.uid()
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
     WHERE wm.user_id = auth.uid() AND wm.warehouse_id = ANY(v_manageable_warehouse_ids);
  END IF;

  RETURN QUERY
  SELECT member.user_id,
         COALESCE(NULLIF(member.display_name, ''), NULLIF(member.email, ''), 'مستخدم فرعي'),
         COALESCE(member.email, ''),
         COALESCE((
           SELECT jsonb_agg(jsonb_build_object(
             'warehouse_id', warehouse.id,
             'local_id', warehouse.local_id,
             'warehouse_name', warehouse.name,
             'permissions', COALESCE(target_grant.permissions, '{}'::jsonb)
           ) ORDER BY warehouse.local_id)
           FROM public.warehouses warehouse
           LEFT JOIN public.warehouse_memberships target_grant
             ON target_grant.warehouse_id = warehouse.id AND target_grant.user_id = member.user_id
           WHERE warehouse.workspace_id = p_workspace
             AND (v_is_owner OR warehouse.id = ANY(v_manageable_warehouse_ids))
         ), '[]'::jsonb)
    FROM public.workspace_members member
   WHERE member.workspace_id = p_workspace AND member.is_active
     AND (
       (v_is_owner AND COALESCE(member.role, '') <> 'OWNER')
       OR (
         NOT v_is_owner AND member.user_id <> auth.uid()
         AND COALESCE(member.role, '') <> 'OWNER'
         AND member.user_id::text = ANY(COALESCE(v_manageable_sub_user_ids, ARRAY[]::text[]))
       )
     )
   ORDER BY member.user_id;
END;
$function$;

REVOKE ALL ON FUNCTION public.save_warehouse_permissions(uuid, uuid, jsonb) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.list_manageable_workspace_members(uuid) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.save_warehouse_permissions(uuid, uuid, jsonb) TO authenticated;
GRANT EXECUTE ON FUNCTION public.list_manageable_workspace_members(uuid) TO authenticated;
