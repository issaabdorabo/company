-- A delegated permission manager may grant only the item categories explicitly
-- selected by the workspace owner for that manager and warehouse.

DO $migration$
DECLARE
  v_def text;
  v_marker text := $marker$      IF COALESCE((v_actor_permissions ->> 'restrictItemCategories')::boolean, false) THEN$marker$;
  v_insert text := $insert$
      -- The category grant ceiling belongs to the owner. Delegates cannot edit
      -- their own ceiling or pass this capability on to another account.
      IF NOT v_is_owner THEN
        IF p_user = auth.uid() THEN
          v_permissions := jsonb_set(
            v_permissions,
            '{manageableItemCategories}',
            COALESCE(v_actor_permissions -> 'manageableItemCategories', '[]'::jsonb),
            true
          );
        ELSE
          v_permissions := v_permissions - 'manageableItemCategories';
        END IF;
      END IF;

      IF NOT v_is_owner
         AND p_user <> auth.uid()
         AND COALESCE((v_actor_permissions ->> 'canManageSubDevicePermissions')::boolean, false) THEN
        IF NOT COALESCE((v_permissions ->> 'restrictItemCategories')::boolean, false) THEN
          RAISE EXCEPTION 'DELEGATED_MANAGER_MUST_RESTRICT_ITEM_CATEGORIES';
        END IF;

        IF EXISTS (
          SELECT 1
            FROM jsonb_array_elements_text(
              CASE
                WHEN jsonb_typeof(v_permissions -> 'visibleItemCategories') = 'array'
                THEN v_permissions -> 'visibleItemCategories'
                ELSE '[]'::jsonb
              END
            ) AS target_category(category)
           WHERE NOT EXISTS (
             SELECT 1
               FROM jsonb_array_elements_text(
                 CASE
                   WHEN jsonb_typeof(v_actor_permissions -> 'manageableItemCategories') = 'array'
                   THEN v_actor_permissions -> 'manageableItemCategories'
                   ELSE '[]'::jsonb
                 END
               ) AS manager_category(category)
              WHERE lower(trim(replace(manager_category.category, 'ـ', ''))) =
                    lower(trim(replace(target_category.category, 'ـ', '')))
           )
        ) THEN
          RAISE EXCEPTION 'DELEGATED_CATEGORY_GRANT_EXCEEDS_OWNER_SCOPE';
        END IF;
      END IF;

$insert$;
BEGIN
  v_def := pg_get_functiondef(
    'public.save_warehouse_permissions(uuid,uuid,jsonb)'::regprocedure
  );
  IF position(v_insert IN v_def) = 0 THEN
    IF position(v_marker IN v_def) = 0 THEN
      RAISE EXCEPTION 'Unable to locate delegated category validation point';
    END IF;
    v_def := replace(v_def, v_marker, v_insert || v_marker);
    EXECUTE v_def;
  END IF;
END;
$migration$;
