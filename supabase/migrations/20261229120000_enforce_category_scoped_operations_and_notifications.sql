-- Enforce category grants consistently for operation notifications, operation history,
-- and audit history. A mixed-category operation is hidden when any affected category
-- is outside the recipient's allowed category list.

DO $migration$
DECLARE
  v_def text;
  v_old text := $old$
    -- Mixed-category operations are relevant when at least one affected category
    -- is granted in an affected warehouse.
    RETURN EXISTS (
      SELECT 1
        FROM public.warehouse_memberships wm
       WHERE wm.user_id = p_recipient
         AND wm.warehouse_id = ANY(v_scope_warehouse_ids)
         AND COALESCE((wm.permissions ->> 'canView')::boolean, false)
         AND (
           NOT COALESCE((wm.permissions ->> 'restrictItemCategories')::boolean, false)
           OR EXISTS (
             SELECT 1
               FROM unnest(v_categories) AS affected_category(category)
               CROSS JOIN LATERAL jsonb_array_elements_text(
                 CASE
                   WHEN jsonb_typeof(wm.permissions -> 'visibleItemCategories') = 'array'
                   THEN wm.permissions -> 'visibleItemCategories'
                   ELSE '[]'::jsonb
                 END
               ) AS allowed(category)
              WHERE regexp_replace(
                        lower(trim(replace(allowed.category, 'ـ', ''))),
                        '^الذخائر$', 'ذخائر'
                    ) = affected_category.category
           )
         )
    );
$old$;
  v_new text := $new$
    -- Fail closed for mixed-category operations: every affected category must
    -- be explicitly granted in every affected warehouse where category limits apply.
    IF EXISTS (
      SELECT 1
        FROM public.warehouse_memberships wm
        CROSS JOIN LATERAL unnest(COALESCE(v_categories, ARRAY[]::text[]))
          AS affected_category(category)
       WHERE wm.user_id = p_recipient
         AND wm.warehouse_id = ANY(v_scope_warehouse_ids)
         AND COALESCE((wm.permissions ->> 'canView')::boolean, false)
         AND COALESCE((wm.permissions ->> 'restrictItemCategories')::boolean, false)
         AND NOT EXISTS (
           SELECT 1
             FROM jsonb_array_elements_text(
               CASE
                 WHEN jsonb_typeof(wm.permissions -> 'visibleItemCategories') = 'array'
                 THEN wm.permissions -> 'visibleItemCategories'
                 ELSE '[]'::jsonb
               END
             ) AS allowed(category)
            WHERE regexp_replace(
                    lower(trim(replace(allowed.category, 'ـ', ''))),
                    '^الذخائر$', 'ذخائر'
                  ) = affected_category.category
         )
    ) THEN
      RETURN false;
    END IF;
    RETURN true;
$new$;
BEGIN
  v_def := pg_get_functiondef(
    'private.operation_notification_recipient_category_allowed(uuid,uuid,uuid[],jsonb,jsonb)'::regprocedure
  );
  IF position(v_old IN v_def) > 0 THEN
    EXECUTE replace(v_def, v_old, v_new);
  ELSIF position('every affected category must' IN lower(v_def)) = 0 THEN
    RAISE EXCEPTION 'Could not harden category matching for operation recipients';
  END IF;
END;
$migration$;

-- The same authoritative filter is used by row-level security, so older movements
-- and audit entries are subject to the current category grants as well.
CREATE OR REPLACE FUNCTION private.can_read_stock_operation_categories(
  p_workspace uuid,
  p_warehouse_ids uuid[],
  p_payload jsonb
)
RETURNS boolean
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = ''
AS $function$
  SELECT auth.uid() IS NOT NULL
     AND private.operation_notification_recipient_allowed(
       p_workspace,
       auth.uid(),
       COALESCE(p_warehouse_ids, '{}'::uuid[]),
       COALESCE(p_payload, '{}'::jsonb),
       '[]'::jsonb
     );
$function$;

REVOKE ALL ON FUNCTION private.can_read_stock_operation_categories(uuid, uuid[], jsonb)
  FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION private.can_read_stock_operation_categories(uuid, uuid[], jsonb)
  TO authenticated;
GRANT USAGE ON SCHEMA private TO authenticated;

DROP POLICY IF EXISTS operations_read ON public.stock_operations;
CREATE POLICY operations_read
ON public.stock_operations
FOR SELECT
TO authenticated
USING (
  private.can_read_stock_operation_categories(
    workspace_id,
    warehouse_ids,
    payload
  )
);

DROP POLICY IF EXISTS audit_read ON public.operation_audit_logs;
CREATE POLICY audit_read
ON public.operation_audit_logs
FOR SELECT
TO authenticated
USING (
  private.is_workspace_owner(workspace_id)
  OR EXISTS (
    SELECT 1
      FROM public.stock_operations so
     WHERE so.id = operation_audit_logs.operation_id
       AND private.can_read_stock_operation_categories(
         so.workspace_id,
         so.warehouse_ids,
         so.payload
       )
  )
);
