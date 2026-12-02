-- Revoke a secondary account without deleting its history. The owner can approve
-- a fresh join request later; the same device fingerprint is reactivated by the
-- existing approve_device_join_request() function.

create or replace function public.is_my_workspace_device_active(
  p_workspace uuid,
  p_device uuid
) returns boolean
language sql
stable
security definer
set search_path = ''
as $function$
  select exists (
    select 1
    from public.devices d
    join public.workspace_members m
      on m.workspace_id = d.workspace_id
     and m.user_id = d.user_id
    where d.id = p_device
      and d.workspace_id = p_workspace
      and d.user_id = (select auth.uid())
      and not d.is_revoked
      and m.is_active
  );
$function$;

revoke all on function public.is_my_workspace_device_active(uuid, uuid) from public;
revoke execute on function public.is_my_workspace_device_active(uuid, uuid) from anon;
grant execute on function public.is_my_workspace_device_active(uuid, uuid) to authenticated;

create or replace function public.revoke_workspace_member(
  p_workspace uuid,
  p_user uuid
) returns jsonb
language plpgsql
security definer
set search_path = ''
as $function$
declare
  v_owner uuid;
  v_revoked_devices integer := 0;
begin
  if auth.uid() is null then raise exception 'AUTH_REQUIRED'; end if;
  if not private.is_workspace_owner(p_workspace) then raise exception 'OWNER_REQUIRED'; end if;

  select owner_user_id into v_owner
  from public.workspaces
  where id = p_workspace
  for update;
  if v_owner is null then raise exception 'WORKSPACE_NOT_FOUND'; end if;
  if p_user = v_owner then raise exception 'CANNOT_REVOKE_WORKSPACE_OWNER'; end if;

  update public.workspace_members
     set is_active = false
   where workspace_id = p_workspace
     and user_id = p_user
     and role <> 'OWNER';

  if not found then raise exception 'MEMBER_NOT_FOUND'; end if;

  update public.devices
     set is_revoked = true
   where workspace_id = p_workspace
     and user_id = p_user
     and not is_revoked;
  get diagnostics v_revoked_devices = row_count;

  -- Remove presence only. Keep device rows, stock operations, audit history,
  -- join requests and warehouse grants so an approved re-link can restore them.
  delete from public.device_presence
   where workspace_id = p_workspace
     and user_id = p_user;

  return pg_catalog.jsonb_build_object(
    'workspace_id', p_workspace,
    'user_id', p_user,
    'revoked_devices', v_revoked_devices,
    'status', 'REVOKED'
  );
end;
$function$;

revoke all on function public.revoke_workspace_member(uuid, uuid) from public;
revoke execute on function public.revoke_workspace_member(uuid, uuid) from anon;
grant execute on function public.revoke_workspace_member(uuid, uuid) to authenticated;

-- Needed for immediate foreground revocation notification. The devices SELECT
-- policy deliberately continues to allow a user to read their own device row
-- after membership revocation, but all workspace data RLS is denied.
do $publication$
begin
  if not exists (
    select 1
    from pg_publication_tables
    where pubname = 'supabase_realtime'
      and schemaname = 'public'
      and tablename = 'devices'
  ) then
    alter publication supabase_realtime add table public.devices;
  end if;
end;
$publication$;
