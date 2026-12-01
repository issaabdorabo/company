-- Allow a previously approved member to request reapproval after app reinstall.
-- Approval remains owner-only. Old devices are revoked, but their operation history is retained.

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

  -- Existing membership may survive uninstall. It must not bypass a new device approval.
  select lower(coalesce(u.email,'')),
         coalesce(nullif(m.display_name,''), u.raw_user_meta_data->>'full_name', u.raw_user_meta_data->>'name', '')
    into v_requester_email, v_display_name
  from auth.users u
  left join public.workspace_members m
    on m.workspace_id = v_workspace and m.user_id = u.id
  where u.id = auth.uid();

  insert into public.device_join_requests(
    workspace_id, requester_user_id, requester_email, requester_display_name,
    device_name, device_fingerprint, status, created_at, reviewed_at, reviewed_by, device_id
  )
  values(
    v_workspace, auth.uid(), coalesce(v_requester_email,''), coalesce(v_display_name,''),
    pg_catalog.btrim(p_device_name), pg_catalog.btrim(p_device_fingerprint),
    'PENDING', now(), null, null, null
  )
  on conflict(workspace_id, requester_user_id, device_fingerprint)
  do update set requester_email=excluded.requester_email,
                requester_display_name=excluded.requester_display_name,
                device_name=excluded.device_name,
                status='PENDING', created_at=now(),
                reviewed_at=null, reviewed_by=null, device_id=null
  returning id into v_request_id;

  return pg_catalog.jsonb_build_object(
    'request_id', v_request_id,
    'workspace_id', v_workspace,
    'owner_email', v_owner_email,
    'status', 'PENDING'
  );
end;
$function$;

create or replace function public.approve_device_join_request(p_request_id uuid)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $function$
declare
  v_request public.device_join_requests%rowtype;
  v_workspace_name text;
  v_device_id uuid;
  v_previous_device_name text;
begin
  if auth.uid() is null then raise exception 'AUTH_REQUIRED'; end if;
  select * into v_request from public.device_join_requests where id=p_request_id for update;
  if not found then raise exception 'JOIN_REQUEST_NOT_FOUND'; end if;
  if not exists(select 1 from public.workspaces w where w.id=v_request.workspace_id and w.owner_user_id=auth.uid()) then
    raise exception 'OWNER_REQUIRED';
  end if;
  if v_request.status <> 'PENDING' then raise exception 'JOIN_REQUEST_ALREADY_REVIEWED'; end if;

  select nullif(d.device_name,'')
    into v_previous_device_name
  from public.devices d
  where d.workspace_id=v_request.workspace_id and d.user_id=v_request.requester_user_id
  order by d.last_seen_at desc nulls last, d.created_at desc
  limit 1;

  insert into public.workspace_members(workspace_id,user_id,role,display_name,email,is_active)
  values(v_request.workspace_id,v_request.requester_user_id,'SUBUSER',
         v_request.requester_display_name,v_request.requester_email,true)
  on conflict(workspace_id,user_id) do update
    set role='SUBUSER',
        display_name=coalesce(nullif(public.workspace_members.display_name,''), excluded.display_name),
        email=excluded.email,
        is_active=true;

  select id into v_device_id
  from public.devices
  where workspace_id=v_request.workspace_id
    and device_fingerprint=v_request.device_fingerprint
    and user_id=v_request.requester_user_id
  for update;

  if v_device_id is null then
    if exists(select 1 from public.devices where workspace_id=v_request.workspace_id and device_fingerprint=v_request.device_fingerprint) then
      raise exception 'DEVICE_FINGERPRINT_ALREADY_REGISTERED';
    end if;
    insert into public.devices(workspace_id,user_id,device_name,device_fingerprint,last_seen_at)
    values(v_request.workspace_id,v_request.requester_user_id,
           coalesce(v_previous_device_name,v_request.device_name),
           v_request.device_fingerprint,now())
    returning id into v_device_id;
  else
    update public.devices
       set device_name=coalesce(v_previous_device_name,v_request.device_name),
           is_revoked=false,last_seen_at=now()
     where id=v_device_id;
  end if;

  -- Keep historical device rows and their operation references; revoke replaced installs only.
  update public.devices
     set is_revoked=true
   where workspace_id=v_request.workspace_id
     and user_id=v_request.requester_user_id
     and id<>v_device_id
     and is_revoked=false;

  update public.device_join_requests
     set status='APPROVED',reviewed_at=now(),reviewed_by=auth.uid(),device_id=v_device_id
   where id=p_request_id;

  select name into v_workspace_name from public.workspaces where id=v_request.workspace_id;
  return pg_catalog.jsonb_build_object(
    'request_id',p_request_id,'workspace_id',v_request.workspace_id,
    'workspace_name',v_workspace_name,'device_id',v_device_id,
    'requester_user_id',v_request.requester_user_id,'status','APPROVED'
  );
end;
$function$;

revoke all on function public.submit_device_join_request(text,text,text) from public;
revoke execute on function public.submit_device_join_request(text,text,text) from anon;
grant execute on function public.submit_device_join_request(text,text,text) to authenticated;

revoke all on function public.approve_device_join_request(uuid) from public;
revoke execute on function public.approve_device_join_request(uuid) from anon;
grant execute on function public.approve_device_join_request(uuid) to authenticated;
