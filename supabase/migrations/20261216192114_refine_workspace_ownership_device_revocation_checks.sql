-- Allow a currently authorized workspace sub-user to become the new owner.
-- The entire transfer is one transaction. Existing workspace/device/inventory records
-- are retained; the former owner remains an active, least-privilege sub-user.

create or replace function public.get_my_workspace_role(
    p_workspace uuid,
    p_device uuid
) returns text
language plpgsql
stable
security definer
set search_path = ''
as $function$
declare
    v_role text;
begin
    if (select auth.uid()) is null then
        raise exception 'AUTH_REQUIRED';
    end if;

    if not exists (
        select 1
          from public.devices d
         where d.id = p_device
           and d.workspace_id = p_workspace
           and d.user_id = (select auth.uid())
    ) then
        raise exception 'DEVICE_NOT_AUTHORIZED';
    end if;

    if exists (
        select 1
          from public.devices d
         where d.id = p_device
           and d.workspace_id = p_workspace
           and d.user_id = (select auth.uid())
           and d.is_revoked
    ) then
        raise exception 'DEVICE_REVOKED';
    end if;

    select m.role
      into v_role
      from public.workspace_members m
     where m.workspace_id = p_workspace
       and m.user_id = (select auth.uid())
       and m.is_active;

    if v_role is null then
        raise exception 'NOT_WORKSPACE_MEMBER';
    end if;

    return v_role;
end;
$function$;

create or replace function public.transfer_workspace_ownership(
    p_workspace uuid,
    p_device uuid
) returns jsonb
language plpgsql
volatile
security definer
set search_path = ''
as $function$
declare
    v_old_owner uuid;
    v_new_owner uuid := (select auth.uid());
    v_current_role text;
begin
    if v_new_owner is null then
        raise exception 'AUTH_REQUIRED';
    end if;

    -- Serialize ownership changes for this workspace.
    select w.owner_user_id
      into v_old_owner
      from public.workspaces w
     where w.id = p_workspace
     for update;

    if v_old_owner is null then
        raise exception 'WORKSPACE_NOT_FOUND';
    end if;

    if v_old_owner = v_new_owner then
        raise exception 'ALREADY_WORKSPACE_OWNER';
    end if;

    -- The caller must use an active device registered to their own account.
    if not exists (
        select 1
          from public.devices d
         where d.id = p_device
           and d.workspace_id = p_workspace
           and d.user_id = v_new_owner
    ) then
        raise exception 'DEVICE_NOT_AUTHORIZED';
    end if;

    if exists (
        select 1
          from public.devices d
         where d.id = p_device
           and d.workspace_id = p_workspace
           and d.user_id = v_new_owner
           and d.is_revoked
    ) then
        raise exception 'DEVICE_REVOKED';
    end if;

    -- Both account memberships are locked and validated before any role is changed.
    select m.role
      into v_current_role
      from public.workspace_members m
     where m.workspace_id = p_workspace
       and m.user_id = v_new_owner
       and m.is_active
     for update;

    if v_current_role is null then
        raise exception 'NOT_WORKSPACE_MEMBER';
    end if;

    if v_current_role not in ('SUBUSER', 'MULTI_WAREHOUSE') then
        raise exception 'OWNERSHIP_TRANSFER_REQUIRES_SUBUSER';
    end if;

    perform 1
      from public.workspace_members m
     where m.workspace_id = p_workspace
       and m.user_id = v_old_owner
       and m.role = 'OWNER'
       and m.is_active
     for update;

    if not found then
        raise exception 'CURRENT_OWNER_MEMBERSHIP_INVALID';
    end if;

    -- This explicit grant is stored per warehouse and is checked on the server;
    -- hiding/disabling the button in the Android UI is not treated as authorization.
    perform 1
      from public.warehouse_memberships wm
      join public.warehouses w on w.id = wm.warehouse_id
     where w.workspace_id = p_workspace
       and wm.user_id = v_new_owner
       and lower(coalesce(wm.permissions ->> 'canView', 'false')) = 'true'
       and lower(coalesce(wm.permissions ->> 'canTransferMainOwnership', 'false')) = 'true'
     for update of wm;

    if not found then
        raise exception 'OWNERSHIP_TRANSFER_PERMISSION_REQUIRED';
    end if;

    -- Change the workspace owner and both account roles atomically.
    update public.workspaces
       set owner_user_id = v_new_owner
     where id = p_workspace;

    update public.workspace_members
       set role = 'SUBUSER'
     where workspace_id = p_workspace
       and user_id = v_old_owner
       and role = 'OWNER';

    update public.workspace_members
       set role = 'OWNER'
     where workspace_id = p_workspace
       and user_id = v_new_owner
       and is_active;

    -- The transfer grant is consumed; neither account inherits it automatically.
    update public.warehouse_memberships
       set permissions = permissions - 'canTransferMainOwnership'
     where user_id in (v_old_owner, v_new_owner)
       and warehouse_id in (
           select w.id from public.warehouses w where w.workspace_id = p_workspace
       )
       and permissions ? 'canTransferMainOwnership';

    -- An account that was previously the owner must remain a usable sub-user.
    -- Preserve existing grants, and add view/report-only access where it had none.
    insert into public.warehouse_memberships (
        warehouse_id, user_id, permissions, granted_by
    )
    select w.id,
           v_old_owner,
           jsonb_build_object('canView', true, 'canReports', true),
           v_new_owner
      from public.warehouses w
     where w.workspace_id = p_workspace
    on conflict (warehouse_id, user_id) do update
       set permissions = public.warehouse_memberships.permissions ||
                         jsonb_build_object('canView', true, 'canReports', true),
           granted_by = v_new_owner;

    return jsonb_build_object(
        'workspace_id', p_workspace,
        'previous_owner_user_id', v_old_owner,
        'new_owner_user_id', v_new_owner,
        'previous_owner_role', 'SUBUSER',
        'new_owner_role', 'OWNER'
    );
end;
$function$;

revoke all on function public.get_my_workspace_role(uuid, uuid) from public, anon;
revoke all on function public.transfer_workspace_ownership(uuid, uuid) from public, anon;
grant execute on function public.get_my_workspace_role(uuid, uuid) to authenticated;
grant execute on function public.transfer_workspace_ownership(uuid, uuid) to authenticated;
