-- A delegated manager's owner-defined category ceiling is independent from
-- the categories visible on the manager's own device. Keep the older self-edit
-- anti-escalation check, but use manageableItemCategories when editing others.

DO $migration$
DECLARE
  v_def text;
  v_old text := $old$IF COALESCE((v_actor_permissions ->> 'restrictItemCategories')::boolean, false) THEN$old$;
  v_new text := $new$IF COALESCE((v_actor_permissions ->> 'restrictItemCategories')::boolean, false)
         AND (
           p_user = auth.uid()
           OR NOT COALESCE((v_actor_permissions ->> 'canManageSubDevicePermissions')::boolean, false)
         ) THEN$new$;
BEGIN
  v_def := pg_get_functiondef(
    'public.save_warehouse_permissions(uuid,uuid,jsonb)'::regprocedure
  );
  IF position(v_new IN v_def) = 0 THEN
    IF position(v_old IN v_def) = 0 THEN
      RAISE EXCEPTION 'Unable to locate delegated category anti-escalation check';
    END IF;
    v_def := replace(v_def, v_old, v_new);
    EXECUTE v_def;
  END IF;
END;
$migration$;
