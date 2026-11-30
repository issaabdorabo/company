-- Supabase operation delivery and warehouse-scoped authorization.
-- This migration mirrors SQL already applied to project qwnflmkpmomacznvzodx.
-- Room remains the inventory database; only event envelopes and permission metadata are stored here.

do $$
declare
  v_def text;
  v_old text := $old$WHEN upper(trim(p_operation_type)) IN ('INWARD', 'SUPPLY', 'RECEIVE') THEN 'canInward'
    WHEN upper(trim(p_operation_type)) IN ('DISBURSEMENT', 'ISSUE') THEN 'canDisburse'$old$;
  v_new text := $new$WHEN upper(trim(p_operation_type)) IN ('INWARD', 'SUPPLY', 'RECEIVE') THEN 'canInward'
    WHEN upper(trim(p_operation_type)) IN ('EDIT_SUPPLY_VOUCHER') THEN 'canEditSupplyVoucher'
    WHEN upper(trim(p_operation_type)) IN ('DELETE_SUPPLY_VOUCHER') THEN 'canDeleteSupplyVoucher'
    WHEN upper(trim(p_operation_type)) IN ('EDIT_ISSUE_VOUCHER') THEN 'canEditIssueVoucher'
    WHEN upper(trim(p_operation_type)) IN ('DELETE_ISSUE_VOUCHER') THEN 'canDeleteIssueVoucher'
    WHEN upper(trim(p_operation_type)) IN ('DISBURSEMENT', 'ISSUE') THEN 'canDisburse'$new$;
begin
  v_def := pg_get_functiondef('public.submit_stock_operation(uuid,uuid,uuid,text,uuid[],jsonb,text,text)'::regprocedure);
  if position(v_old in v_def) > 0 then
    v_def := replace(v_def, v_old, v_new);
    execute v_def;
  elsif position('EDIT_SUPPLY_VOUCHER' in v_def) = 0 then
    raise exception 'submit_stock_operation permission mapping changed; inspect before applying';
  end if;
end $$;

do $$
declare
  v_def text;
  v_old text := $old$when upper(trim(p_operation_type)) in ('INWARD','SUPPLY','RECEIVE') then 'canInward'
    when upper(trim(p_operation_type)) in ('DISBURSEMENT','ISSUE','DISBURSE_OR_TRANSFER') then 'canDisburse'$old$;
  v_new text := $new$when upper(trim(p_operation_type)) in ('INWARD','SUPPLY','RECEIVE') then 'canInward'
    when upper(trim(p_operation_type)) in ('DISBURSEMENT','ISSUE','DISBURSE_OR_TRANSFER') then 'canDisburse'
    when upper(trim(p_operation_type)) in ('ADD_ITEM_TO_WAREHOUSE','ADD_OR_MANAGE_CATALOG') then 'canAddItems'
    when upper(trim(p_operation_type)) in ('REMOVE_ITEM_FROM_WAREHOUSE','DELETE_ITEM','ITEM_DELETE') then 'canDeleteItem'
    when upper(trim(p_operation_type)) in ('EDIT_OR_DELETE') then 'canEdit'
    when upper(trim(p_operation_type)) in ('BACKUP_RESTORE') then 'canBackup'$new$;
begin
  v_def := pg_get_functiondef('public.check_cloud_warehouse_access(uuid,uuid,text,uuid[])'::regprocedure);
  if position(v_old in v_def) > 0 then
    v_def := replace(v_def, v_old, v_new);
    execute v_def;
  elsif position('ADD_ITEM_TO_WAREHOUSE' in v_def) = 0 then
    raise exception 'check_cloud_warehouse_access permission mapping changed; inspect before applying';
  end if;
end $$;

create or replace function public.save_warehouse_permissions(
  p_workspace uuid,
  p_user uuid,
  p_grants jsonb
) returns integer
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_entry jsonb;
  v_warehouse uuid;
  v_count integer := 0;
begin
  if auth.uid() is null then raise exception 'AUTH_REQUIRED'; end if;
  if not private.is_workspace_owner(p_workspace) then raise exception 'OWNER_REQUIRED'; end if;
  if not exists (
    select 1 from public.workspace_members
    where workspace_id = p_workspace and user_id = p_user and is_active
  ) then raise exception 'MEMBER_NOT_ACTIVE'; end if;
  if jsonb_typeof(coalesce(p_grants, '[]'::jsonb)) <> 'array' then
    raise exception 'GRANTS_MUST_BE_ARRAY';
  end if;

  delete from public.warehouse_memberships wm
  using public.warehouses w
  where wm.warehouse_id = w.id
    and w.workspace_id = p_workspace
    and wm.user_id = p_user;

  for v_entry in select value from jsonb_array_elements(coalesce(p_grants, '[]'::jsonb))
  loop
    v_warehouse := nullif(v_entry ->> 'warehouse_id', '')::uuid;
    if v_warehouse is null or jsonb_typeof(v_entry -> 'permissions') <> 'object' then
      raise exception 'INVALID_WAREHOUSE_GRANT';
    end if;
    if not exists (
      select 1 from public.warehouses
      where id = v_warehouse and workspace_id = p_workspace
    ) then raise exception 'WAREHOUSE_NOT_IN_WORKSPACE'; end if;

    insert into public.warehouse_memberships(warehouse_id, user_id, permissions, granted_by)
    values (v_warehouse, p_user, v_entry -> 'permissions', auth.uid());
    v_count := v_count + 1;
  end loop;
  return v_count;
end;
$$;

create or replace function public.get_my_warehouse_permissions(p_workspace uuid)
returns table(
  warehouse_id uuid,
  local_id bigint,
  warehouse_name text,
  permissions jsonb
)
language plpgsql
security definer
set search_path = ''
as $$
begin
  if auth.uid() is null then raise exception 'AUTH_REQUIRED'; end if;
  if not private.is_workspace_member(p_workspace) then raise exception 'NOT_WORKSPACE_MEMBER'; end if;
  return query
  select w.id, w.local_id, w.name, wm.permissions
  from public.warehouse_memberships wm
  join public.warehouses w on w.id = wm.warehouse_id
  where w.workspace_id = p_workspace and wm.user_id = auth.uid()
  order by w.local_id;
end;
$$;

create or replace function public.get_my_workspace_warehouse_map(p_workspace uuid)
returns table(warehouse_id uuid, local_id bigint, warehouse_name text)
language plpgsql
security definer
set search_path = ''
as $$
begin
  if auth.uid() is null then raise exception 'AUTH_REQUIRED'; end if;
  if not private.is_workspace_member(p_workspace) then raise exception 'NOT_WORKSPACE_MEMBER'; end if;
  return query
  select w.id, w.local_id, w.name
  from public.warehouses w
  where w.workspace_id = p_workspace
    and (
      exists (
        select 1 from public.workspace_members m
        where m.workspace_id=p_workspace and m.user_id=auth.uid()
          and m.role='OWNER' and m.is_active
      )
      or exists (
        select 1 from public.warehouse_memberships wm
        where wm.warehouse_id=w.id and wm.user_id=auth.uid()
      )
    )
  order by w.local_id;
end;
$$;

create or replace function public.enqueue_stock_operation_receipts(p_operation_id uuid)
returns integer
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_op public.stock_operations;
  v_owner uuid;
  v_inserted integer := 0;
begin
  if auth.uid() is null then raise exception 'AUTH_REQUIRED'; end if;
  select * into v_op from public.stock_operations where id = p_operation_id;
  if not found then raise exception 'OPERATION_NOT_FOUND'; end if;
  if v_op.actor_user_id <> auth.uid() then raise exception 'OPERATION_ACTOR_REQUIRED'; end if;
  if not private.is_workspace_member(v_op.workspace_id) then raise exception 'NOT_WORKSPACE_MEMBER'; end if;
  select owner_user_id into v_owner from public.workspaces where id = v_op.workspace_id;

  insert into public.operation_device_receipts(
    workspace_id, operation_id, target_device_id, target_user_id, status
  )
  select distinct v_op.workspace_id, v_op.id, d.id, d.user_id, 'PENDING'
  from public.devices d
  where d.workspace_id = v_op.workspace_id
    and d.user_id <> auth.uid()
    and not d.is_revoked
    and (
      d.user_id = v_owner
      or exists (
        select 1 from public.warehouse_memberships wm
        where wm.user_id = d.user_id
          and wm.warehouse_id = any(v_op.warehouse_ids)
      )
    )
  on conflict do nothing;

  get diagnostics v_inserted = row_count;
  return v_inserted;
end;
$$;

create or replace function public.list_pending_stock_operations(
  p_device uuid,
  p_after timestamptz default 'epoch'::timestamptz,
  p_limit integer default 200
)
returns table(
  operation_id uuid,
  workspace_id uuid,
  client_operation_id uuid,
  actor_user_id uuid,
  device_id uuid,
  operation_type text,
  warehouse_ids uuid[],
  payload jsonb,
  status text,
  created_at timestamptz,
  receipt_id uuid
)
language plpgsql
security definer
set search_path = ''
as $$
begin
  if auth.uid() is null then raise exception 'AUTH_REQUIRED'; end if;
  if not exists (
    select 1 from public.devices d
    where d.id = p_device and d.user_id = auth.uid()
      and not d.is_revoked
  ) then raise exception 'DEVICE_NOT_AUTHORIZED'; end if;
  return query
  select so.id, so.workspace_id, so.client_operation_id, so.actor_user_id,
         so.device_id, so.operation_type, so.warehouse_ids, so.payload,
         so.status, so.created_at, r.id
  from public.operation_device_receipts r
  join public.stock_operations so on so.id = r.operation_id
  where r.target_device_id = p_device
    and r.status = 'PENDING'
    and so.created_at >= coalesce(p_after, 'epoch'::timestamptz)
  order by so.created_at, so.id
  limit greatest(1, least(coalesce(p_limit, 200), 500));
end;
$$;

revoke all on function public.save_warehouse_permissions(uuid,uuid,jsonb) from public, anon;
revoke all on function public.get_my_warehouse_permissions(uuid) from public, anon;
revoke all on function public.get_my_workspace_warehouse_map(uuid) from public, anon;
revoke all on function public.enqueue_stock_operation_receipts(uuid) from public, anon;
revoke all on function public.list_pending_stock_operations(uuid,timestamptz,integer) from public, anon;
grant execute on function public.save_warehouse_permissions(uuid,uuid,jsonb) to authenticated;
grant execute on function public.get_my_warehouse_permissions(uuid) to authenticated;
grant execute on function public.get_my_workspace_warehouse_map(uuid) to authenticated;
grant execute on function public.enqueue_stock_operation_receipts(uuid) to authenticated;
grant execute on function public.list_pending_stock_operations(uuid,timestamptz,integer) to authenticated;

-- These two RPCs are the write/acknowledgement boundary for authenticated devices.
-- Their bodies validate auth.uid(), workspace membership, device ownership and event identity.
revoke all on function public.submit_stock_operation(uuid,uuid,uuid,text,uuid[],jsonb,text,text) from public, anon;
grant execute on function public.submit_stock_operation(uuid,uuid,uuid,text,uuid[],jsonb,text,text) to authenticated;
revoke all on function public.acknowledge_cloud_operation_received(uuid,uuid) from public, anon;
grant execute on function public.acknowledge_cloud_operation_received(uuid,uuid) to authenticated;
