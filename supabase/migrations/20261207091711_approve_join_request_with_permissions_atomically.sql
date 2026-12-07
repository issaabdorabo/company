-- Approve a secondary account and persist its warehouse grants in a single transaction.
-- The wrapper is idempotent for an already-approved, still-active request so a client retry
-- can repair a previous interrupted approval instead of failing with JOIN_REQUEST_ALREADY_REVIEWED.

create or replace function public.approve_device_join_request_with_permissions(
    p_request_id uuid,
    p_grants jsonb
) returns jsonb
language plpgsql
security definer
set search_path = ''
as $function$
declare
    v_request public.device_join_requests%rowtype;
    v_result jsonb;
    v_grant_count integer := 0;
begin
    if (select auth.uid()) is null then
        raise exception 'AUTH_REQUIRED';
    end if;

    select *
      into v_request
      from public.device_join_requests
     where id = p_request_id
     for update;

    if not found then
        raise exception 'JOIN_REQUEST_NOT_FOUND';
    end if;

    if not exists (
        select 1
          from public.workspaces w
         where w.id = v_request.workspace_id
           and w.owner_user_id = (select auth.uid())
    ) then
        raise exception 'OWNER_REQUIRED';
    end if;

    if v_request.status = 'PENDING' then
        -- Existing approval checks owner, activates the membership and registers/revives the device.
        v_result := public.approve_device_join_request(p_request_id);
    elsif v_request.status = 'APPROVED'
       and v_request.reviewed_by = (select auth.uid())
       and v_request.device_id is not null
       and exists (
            select 1
              from public.devices d
              join public.workspace_members m
                on m.workspace_id = d.workspace_id
               and m.user_id = d.user_id
             where d.id = v_request.device_id
               and d.workspace_id = v_request.workspace_id
               and d.user_id = v_request.requester_user_id
               and not d.is_revoked
               and m.is_active
       ) then
        -- Safe retry for the same approved, active device only.
        select pg_catalog.jsonb_build_object(
            'request_id', v_request.id,
            'workspace_id', v_request.workspace_id,
            'device_id', v_request.device_id,
            'requester_user_id', v_request.requester_user_id,
            'status', 'APPROVED'
        ) into v_result;
    else
        raise exception 'JOIN_REQUEST_NOT_PENDING_OR_ACTIVE';
    end if;

    -- Any validation or insert failure here rolls back the approval above as well.
    v_grant_count := public.save_warehouse_permissions(
        v_request.workspace_id,
        v_request.requester_user_id,
        p_grants
    );

    return coalesce(v_result, '{}'::jsonb) || pg_catalog.jsonb_build_object(
        'permissions_saved', true,
        'grant_count', v_grant_count
    );
end;
$function$;

revoke all on function public.approve_device_join_request_with_permissions(uuid, jsonb) from public;
revoke execute on function public.approve_device_join_request_with_permissions(uuid, jsonb) from anon;
grant execute on function public.approve_device_join_request_with_permissions(uuid, jsonb) to authenticated;
