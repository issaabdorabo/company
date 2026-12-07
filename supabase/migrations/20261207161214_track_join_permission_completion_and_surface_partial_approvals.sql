-- Track whether a join approval actually completed its warehouse permission save.
-- Older deployments could approve a member and then fail while saving grants, hiding
-- the partially-approved account because the owner UI listed only PENDING requests.

alter table public.device_join_requests
    add column if not exists permissions_saved_at timestamptz;

-- Mark already-complete active approvals. Active accounts with no warehouse grants stay
-- NULL and are returned to the owner as requests that need permission setup.
update public.device_join_requests r
   set permissions_saved_at = coalesce(r.reviewed_at, r.created_at)
 where r.status = 'APPROVED'
   and r.permissions_saved_at is null
   and exists (
       select 1
         from public.devices d
         join public.workspace_members m
           on m.workspace_id = d.workspace_id
          and m.user_id = d.user_id
        where d.id = r.device_id
          and d.workspace_id = r.workspace_id
          and d.user_id = r.requester_user_id
          and not d.is_revoked
          and m.is_active
   )
   and exists (
       select 1
         from public.warehouse_memberships wm
         join public.warehouses w on w.id = wm.warehouse_id
        where wm.user_id = r.requester_user_id
          and w.workspace_id = r.workspace_id
   );

create or replace function public.submit_device_join_request(
  p_owner_email text,
  p_device_name text,
  p_device_fingerprint text
)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $function$
declare
  v_workspace uuid;
  v_owner uuid;
  v_owner_email text;
  v_request_id uuid;
  v_requester_email text;
  v_display_name text;
begin
  if auth.uid() is null then raise exception 'AUTH_REQUIRED'; end if;
  if nullif(pg_catalog.btrim(coalesce(p_owner_email,'')), '') is null then raise exception 'OWNER_EMAIL_REQUIRED'; end if;
  if nullif(pg_catalog.btrim(coalesce(p_device_name,'')), '') is null then raise exception 'DEVICE_NAME_REQUIRED'; end if;
  if nullif(pg_catalog.btrim(coalesce(p_device_fingerprint,'')), '') is null then raise exception 'DEVICE_FINGERPRINT_REQUIRED'; end if;
  if pg_catalog.length(p_device_fingerprint) > 200 then raise exception 'DEVICE_FINGERPRINT_TOO_LONG'; end if;

  select w.id, w.owner_user_id, lower(u.email)
    into v_workspace, v_owner, v_owner_email
  from public.workspaces w
  join auth.users u on u.id = w.owner_user_id
  where lower(u.email) = lower(pg_catalog.btrim(p_owner_email))
  order by w.created_at
  limit 1;

  if v_workspace is null then raise exception 'OWNER_WORKSPACE_NOT_FOUND'; end if;
  if v_owner = auth.uid() then raise exception 'CANNOT_JOIN_OWN_WORKSPACE'; end if;

  select lower(coalesce(u.email,'')),
         coalesce(
           nullif(m.display_name,''),
           u.raw_user_meta_data->>'full_name',
           u.raw_user_meta_data->>'name',
           ''
         )
    into v_requester_email, v_display_name
  from auth.users u
  left join public.workspace_members m
    on m.workspace_id = v_workspace
   and m.user_id = u.id
  where u.id = auth.uid();

  insert into public.device_join_requests(
    workspace_id, requester_user_id, requester_email, requester_display_name,
    device_name, device_fingerprint, status, created_at, reviewed_at,
    reviewed_by, device_id, permissions_saved_at
  )
  values(
    v_workspace, auth.uid(), coalesce(v_requester_email,''), coalesce(v_display_name,''),
    pg_catalog.btrim(p_device_name), pg_catalog.btrim(p_device_fingerprint),
    'PENDING', now(), null, null, null, null
  )
  on conflict(workspace_id, requester_user_id, device_fingerprint)
  do update set requester_email=excluded.requester_email,
                requester_display_name=excluded.requester_display_name,
                device_name=excluded.device_name,
                status='PENDING',
                created_at=now(),
                reviewed_at=null,
                reviewed_by=null,
                device_id=null,
                permissions_saved_at=null
  returning id into v_request_id;

  return pg_catalog.jsonb_build_object(
    'request_id', v_request_id,
    'workspace_id', v_workspace,
    'owner_email', v_owner_email,
    'status', 'PENDING'
  );
end;
$function$;

-- Preserve the existing return shape. The Android client detects an incomplete local
-- permission profile and opens the editor rather than auto-reusing an empty permission set.
create or replace function public.list_pending_device_join_requests(p_workspace uuid)
returns table(
  id uuid,
  requester_user_id uuid,
  requester_email text,
  requester_display_name text,
  device_name text,
  device_fingerprint text,
  created_at timestamptz
)
language plpgsql
security definer
set search_path = ''
as $function$
begin
  if auth.uid() is null then raise exception 'AUTH_REQUIRED'; end if;
  if not exists(
    select 1 from public.workspaces w
    where w.id=p_workspace and w.owner_user_id=(select auth.uid())
  ) then
    raise exception 'OWNER_REQUIRED';
  end if;

  return query
    select r.id, r.requester_user_id, r.requester_email,
           r.requester_display_name, r.device_name, r.device_fingerprint,
           r.created_at
    from public.device_join_requests r
    where r.workspace_id=p_workspace
      and (
        r.status='PENDING'
        or (
          r.status='APPROVED'
          and r.permissions_saved_at is null
          and r.reviewed_by=(select auth.uid())
          and r.device_id is not null
          and exists (
            select 1
            from public.devices d
            join public.workspace_members m
              on m.workspace_id=d.workspace_id
             and m.user_id=d.user_id
            where d.id=r.device_id
              and d.workspace_id=r.workspace_id
              and d.user_id=r.requester_user_id
              and not d.is_revoked
              and m.is_active
          )
        )
      )
    order by r.created_at asc;
end;
$function$;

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

    v_grant_count := public.save_warehouse_permissions(
        v_request.workspace_id,
        v_request.requester_user_id,
        p_grants
    );

    update public.device_join_requests
       set permissions_saved_at = now()
     where id = p_request_id;

    return coalesce(v_result, '{}'::jsonb) || pg_catalog.jsonb_build_object(
        'permissions_saved', true,
        'grant_count', v_grant_count
    );
end;
$function$;

revoke all on function public.submit_device_join_request(text,text,text) from public;
revoke execute on function public.submit_device_join_request(text,text,text) from anon;
grant execute on function public.submit_device_join_request(text,text,text) to authenticated;

revoke all on function public.list_pending_device_join_requests(uuid) from public;
revoke execute on function public.list_pending_device_join_requests(uuid) from anon;
grant execute on function public.list_pending_device_join_requests(uuid) to authenticated;

revoke all on function public.approve_device_join_request_with_permissions(uuid,jsonb) from public;
revoke execute on function public.approve_device_join_request_with_permissions(uuid,jsonb) from anon;
grant execute on function public.approve_device_join_request_with_permissions(uuid,jsonb) to authenticated;
