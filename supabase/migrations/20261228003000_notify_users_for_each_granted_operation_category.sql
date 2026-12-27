-- Notify recipients who can see at least one category affected by an operation.
-- Use neutral text for category-limited users to avoid disclosing other categories.

DO $migration$
DECLARE
  v_def text;
  v_start integer;
  v_end integer;
  v_new text := $new$
    -- Unknown-category events stay hidden from category-restricted members.
    IF COALESCE(cardinality(v_categories), 0) = 0 THEN
      RETURN NOT EXISTS (
        SELECT 1 FROM public.warehouse_memberships wm
         WHERE wm.user_id = p_recipient
           AND wm.warehouse_id = ANY(v_scope_warehouse_ids)
           AND COALESCE((wm.permissions ->> 'restrictItemCategories')::boolean, false)
      );
    END IF;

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
$new$;
BEGIN
  v_def := pg_get_functiondef(
    'private.operation_notification_recipient_allowed(uuid,uuid,uuid[],jsonb,jsonb)'::regprocedure
  );
  v_start := strpos(v_def, '    -- If category restriction is active and the event has no resolvable item');
  v_end := v_start + strpos(substr(v_def, v_start), '    RETURN true;') - 1;
  IF v_start > 0 AND v_end > v_start THEN
    v_end := v_end + length('    RETURN true;');
    v_def := substr(v_def, 1, v_start - 1) || v_new || substr(v_def, v_end);
    EXECUTE v_def;
  ELSIF strpos(v_def, 'Mixed-category operations are relevant') = 0 THEN
    RAISE EXCEPTION 'Unable to update category matching in operation notification filter';
  END IF;
END;
$migration$;

-- Scope workspace-wide lookups to the current workspace, not every workspace.
DO $migration$
DECLARE
  v_def text;
  v_old text := $old$
        SELECT array_agg(DISTINCT wm.warehouse_id)
          INTO v_scope_warehouse_ids
          FROM public.warehouse_memberships wm
         WHERE wm.user_id = p_recipient
           AND COALESCE((wm.permissions ->> 'canView')::boolean, false);
$old$;
  v_new text := $new$
        SELECT array_agg(DISTINCT wm.warehouse_id)
          INTO v_scope_warehouse_ids
          FROM public.warehouse_memberships wm
          JOIN public.warehouses w ON w.id = wm.warehouse_id
         WHERE w.workspace_id = p_workspace
           AND wm.user_id = p_recipient
           AND COALESCE((wm.permissions ->> 'canView')::boolean, false);
$new$;
BEGIN
  v_def := pg_get_functiondef(
    'private.operation_notification_recipient_allowed(uuid,uuid,uuid[],jsonb,jsonb)'::regprocedure
  );
  IF position(v_old IN v_def) > 0 THEN
    EXECUTE replace(v_def, v_old, v_new);
  ELSIF position('JOIN public.warehouses w ON w.id = wm.warehouse_id' IN v_def) = 0 THEN
    RAISE EXCEPTION 'Unable to scope global category permissions to the workspace';
  END IF;
END;
$migration$;

CREATE OR REPLACE FUNCTION private.operation_notification_recipient_needs_redacted_text(
  p_workspace uuid,
  p_recipient uuid,
  p_warehouse_ids uuid[] DEFAULT '{}'::uuid[]
)
RETURNS boolean
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = ''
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
         AND COALESCE((wm.permissions ->> 'restrictItemCategories')::boolean, false)
    )
    ELSE EXISTS (
      SELECT 1
        FROM public.warehouse_memberships wm
        JOIN public.warehouses w ON w.id = wm.warehouse_id
       WHERE w.workspace_id = p_workspace
         AND wm.user_id = p_recipient
         AND COALESCE((wm.permissions ->> 'canView')::boolean, false)
         AND COALESCE((wm.permissions ->> 'restrictItemCategories')::boolean, false)
    )
  END;
$function$;

REVOKE ALL ON FUNCTION private.operation_notification_recipient_needs_redacted_text(uuid, uuid, uuid[])
  FROM PUBLIC, anon, authenticated;

-- Stock vouchers and stock operations.
DO $migration$
DECLARE
  v_def text;
  v_old text := $old$
  INSERT INTO public.user_notifications(
    workspace_id,recipient_user_id,notification_type,title,body,related_operation_id
  )
  SELECT DISTINCT p_workspace,recipients.user_id,'STOCK_OPERATION',
         coalesce(p_title,''),coalesce(p_details,''),v_op.id
  FROM (
    SELECT wm.user_id
      FROM public.warehouse_memberships wm
     WHERE wm.warehouse_id = ANY(p_warehouse_ids)
    UNION
    SELECT w.owner_user_id
      FROM public.workspaces w
     WHERE w.id = p_workspace
  ) recipients
  WHERE recipients.user_id <> auth.uid()
    AND private.operation_notification_recipient_allowed(
        p_workspace, recipients.user_id, p_warehouse_ids,
        COALESCE(p_payload, '{}'::jsonb), '[]'::jsonb
    );
$old$;
  v_new text := $new$
  INSERT INTO public.user_notifications(
    workspace_id,recipient_user_id,notification_type,title,body,related_operation_id
  )
  SELECT DISTINCT p_workspace,recipients.user_id,'STOCK_OPERATION',
         CASE
           WHEN private.operation_notification_recipient_needs_redacted_text(
             p_workspace, recipients.user_id, p_warehouse_ids
           ) THEN 'عملية مخزنية ضمن فئة مسموح لك بعرضها'
           ELSE coalesce(p_title,'')
         END,
         CASE
           WHEN private.operation_notification_recipient_needs_redacted_text(
             p_workspace, recipients.user_id, p_warehouse_ids
           ) THEN 'تم تنفيذ عملية على فئة تملك صلاحية عرضها.'
           ELSE coalesce(p_details,'')
         END,
         v_op.id
  FROM (
    SELECT wm.user_id
      FROM public.warehouse_memberships wm
     WHERE wm.warehouse_id = ANY(p_warehouse_ids)
    UNION
    SELECT w.owner_user_id
      FROM public.workspaces w
     WHERE w.id = p_workspace
  ) recipients
  WHERE recipients.user_id <> auth.uid()
    AND private.operation_notification_recipient_allowed(
        p_workspace, recipients.user_id, p_warehouse_ids,
        COALESCE(p_payload, '{}'::jsonb), '[]'::jsonb
    );
$new$;
BEGIN
  v_def := pg_get_functiondef(
    'public.submit_stock_operation(uuid,uuid,uuid,text,uuid[],jsonb,text,text)'::regprocedure
  );
  IF position(v_old IN v_def) > 0 THEN
    EXECUTE replace(v_def, v_old, v_new);
  ELSIF position('operation_notification_recipient_needs_redacted_text' IN v_def) = 0 THEN
    RAISE EXCEPTION 'Unable to update stock-operation notification content';
  END IF;
END;
$migration$;

-- Entity snapshots and warehouse/catalogue changes.
DO $migration$
DECLARE
  v_def text;
  v_old text := $old$
    INSERT INTO public.user_notifications(
      workspace_id,recipient_user_id,notification_type,title,body,related_operation_id
    )
    SELECT DISTINCT p_workspace, recipients.user_id, 'CLOUD_STOCK_OPERATION',
           COALESCE(p_title, 'تحديث مخزني'),
           COALESCE(p_details, ''), v_operation_id
    FROM (
      SELECT wm.user_id
      FROM public.warehouse_memberships wm
      WHERE wm.warehouse_id = ANY(COALESCE(p_warehouse_ids, '{}'::uuid[]))
      UNION
      SELECT w.owner_user_id
      FROM public.workspaces w
      WHERE w.id = p_workspace
    ) recipients
    WHERE recipients.user_id <> auth.uid()
      AND private.operation_notification_recipient_allowed(
          p_workspace, recipients.user_id,
          COALESCE(p_warehouse_ids, '{}'::uuid[]),
          '{}'::jsonb, COALESCE(p_records, '[]'::jsonb)
      );
$old$;
  v_new text := $new$
    INSERT INTO public.user_notifications(
      workspace_id,recipient_user_id,notification_type,title,body,related_operation_id
    )
    SELECT DISTINCT p_workspace, recipients.user_id, 'CLOUD_STOCK_OPERATION',
           CASE
             WHEN private.operation_notification_recipient_needs_redacted_text(
               p_workspace, recipients.user_id, COALESCE(p_warehouse_ids, '{}'::uuid[])
             ) THEN 'عملية مخزنية ضمن فئة مسموح لك بعرضها'
             ELSE COALESCE(p_title, 'تحديث مخزني')
           END,
           CASE
             WHEN private.operation_notification_recipient_needs_redacted_text(
               p_workspace, recipients.user_id, COALESCE(p_warehouse_ids, '{}'::uuid[])
             ) THEN 'تم تنفيذ عملية على فئة تملك صلاحية عرضها.'
             ELSE COALESCE(p_details, '')
           END,
           v_operation_id
    FROM (
      SELECT wm.user_id
      FROM public.warehouse_memberships wm
      WHERE wm.warehouse_id = ANY(COALESCE(p_warehouse_ids, '{}'::uuid[]))
      UNION
      SELECT w.owner_user_id
      FROM public.workspaces w
      WHERE w.id = p_workspace
    ) recipients
    WHERE recipients.user_id <> auth.uid()
      AND private.operation_notification_recipient_allowed(
          p_workspace, recipients.user_id,
          COALESCE(p_warehouse_ids, '{}'::uuid[]),
          '{}'::jsonb, COALESCE(p_records, '[]'::jsonb)
      );
$new$;
BEGIN
  v_def := pg_get_functiondef(
    'public.push_cloud_entity_snapshot(uuid,uuid,uuid,text,uuid[],text,text,jsonb)'::regprocedure
  );
  IF position(v_old IN v_def) > 0 THEN
    EXECUTE replace(v_def, v_old, v_new);
  ELSIF position('operation_notification_recipient_needs_redacted_text' IN v_def) = 0 THEN
    RAISE EXCEPTION 'Unable to update entity-snapshot notification content';
  END IF;
END;
$migration$;

-- Workspace-wide catalogue changes use the same category-aware routing.
DO $migration$
DECLARE
  v_def text;
  v_old text := $old$
      INSERT INTO public.user_notifications(
        workspace_id, recipient_user_id, notification_type, title, body, related_operation_id
      )
      SELECT p_workspace, m.user_id, 'CLOUD_DATA_UPDATED',
             COALESCE(p_title, 'تحديث بيانات سحابية'),
             COALESCE(p_details, ''), v_operation_id
      FROM public.workspace_members m
      WHERE m.workspace_id = p_workspace
        AND m.is_active
        AND m.user_id <> auth.uid()
        AND private.operation_notification_recipient_allowed(
            p_workspace, m.user_id, '{}'::uuid[], '{}'::jsonb,
            COALESCE(p_records, '[]'::jsonb)
        );
$old$;
  v_new text := $new$
      INSERT INTO public.user_notifications(
        workspace_id, recipient_user_id, notification_type, title, body, related_operation_id
      )
      SELECT p_workspace, m.user_id, 'CLOUD_DATA_UPDATED',
             CASE
               WHEN private.operation_notification_recipient_needs_redacted_text(
                 p_workspace, m.user_id, '{}'::uuid[]
               ) THEN 'تحديث مخزني ضمن الفئات الممنوحة لك'
               ELSE COALESCE(p_title, 'تحديث بيانات سحابية')
             END,
             CASE
               WHEN private.operation_notification_recipient_needs_redacted_text(
                 p_workspace, m.user_id, '{}'::uuid[]
               ) THEN 'تم تحديث بيانات ضمن فئة تملك صلاحية عرضها.'
               ELSE COALESCE(p_details, '')
             END,
             v_operation_id
      FROM public.workspace_members m
      WHERE m.workspace_id = p_workspace
        AND m.is_active
        AND m.user_id <> auth.uid()
        AND private.operation_notification_recipient_allowed(
            p_workspace, m.user_id, '{}'::uuid[], '{}'::jsonb,
            COALESCE(p_records, '[]'::jsonb)
        );
$new$;
BEGIN
  v_def := pg_get_functiondef(
    'public.push_cloud_entity_snapshot(uuid,uuid,uuid,text,uuid[],text,text,jsonb)'::regprocedure
  );
  IF position(v_old IN v_def) > 0 THEN
    EXECUTE replace(v_def, v_old, v_new);
  ELSIF position('operation_notification_recipient_needs_redacted_text' IN v_def) = 0 THEN
    RAISE EXCEPTION 'Unable to update workspace-wide notification content';
  END IF;
END;
$migration$;
