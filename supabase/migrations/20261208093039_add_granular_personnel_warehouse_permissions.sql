CREATE OR REPLACE FUNCTION public.check_cloud_warehouse_access(
  p_workspace uuid,
  p_device uuid,
  p_operation_type text,
  p_warehouse_ids uuid[]
)
RETURNS boolean
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path TO ''
AS $function$
declare
  v_role text;
  v_permission_key text;
  v_secondary_permission_key text;
  v_operation_type text := upper(trim(coalesce(p_operation_type, '')));
  v_warehouse uuid;
  v_dedicated_user uuid;
  v_online boolean;
begin
  if auth.uid() is null then raise exception 'AUTH_REQUIRED'; end if;
  if not private.is_workspace_member(p_workspace) then raise exception 'NOT_WORKSPACE_MEMBER'; end if;

  if not exists (
    select 1 from public.devices d
    where d.id = p_device and d.workspace_id = p_workspace
      and d.user_id = auth.uid() and not d.is_revoked
  ) then raise exception 'DEVICE_NOT_AUTHORIZED'; end if;

  select role into v_role
  from public.workspace_members
  where workspace_id = p_workspace and user_id = auth.uid() and is_active;

  if coalesce(cardinality(p_warehouse_ids), 0) = 0 then
    if v_role = 'OWNER' then return true; end if;
    raise exception 'WAREHOUSE_REQUIRED';
  end if;

  v_permission_key := case
    when v_operation_type in ('INWARD','SUPPLY','RECEIVE') then 'canInward'
    when v_operation_type in ('DISBURSEMENT','ISSUE','DISBURSE_OR_TRANSFER') then 'canDisburse'
    when v_operation_type = 'ADD_ITEM_TO_WAREHOUSE' then 'canAddItem'
    when v_operation_type = 'ADD_OR_MANAGE_CATALOG' then 'canAddCatalogItem'
    when v_operation_type = 'REMOVE_ITEM_FROM_WAREHOUSE' then 'canDeleteItem'
    when v_operation_type in ('DELETE_ITEM','ITEM_DELETE') then 'canDeleteCatalogItem'
    when v_operation_type = 'EDIT_OR_DELETE' then 'canEdit'
    when v_operation_type = 'BACKUP_RESTORE' then 'canBackup'
    when v_operation_type = 'TRANSFER' then 'canTransfer'
    when v_operation_type = 'DELETE_WAREHOUSE' then 'canDeleteWarehouse'
    when v_operation_type in ('ADJUSTMENT','STOCK_ADJUSTMENT','ADJUST_STOCK') then 'canAdjust'
    when v_operation_type in ('ITEM_EDIT','INVENTORY_EDIT','EDIT_INVENTORY','EDIT_SERIALS') then 'canEditInventory'
    when v_operation_type = 'EDIT_ISSUE_VOUCHER' then 'canEditIssueVoucher'
    when v_operation_type = 'DELETE_ISSUE_VOUCHER' then 'canDeleteIssueVoucher'
    when v_operation_type = 'EDIT_SUPPLY_VOUCHER' then 'canEditSupplyVoucher'
    when v_operation_type = 'DELETE_SUPPLY_VOUCHER' then 'canDeleteSupplyVoucher'
    when v_operation_type = 'EDIT_CATALOG_ITEMS' then 'canEditCatalogItems'
    when v_operation_type = 'MANAGE_UNITS_AND_CATEGORIES' then 'canManageUnitsAndCategories'
    when v_operation_type in ('ADD_PERSONNEL','EDIT_PERSONNEL','DELETE_PERSONNEL') then 'canAddPersonnel'
    when v_operation_type = 'EDIT_PERSONNEL_WITH_ARMING' then 'canAddPersonnel'
    when v_operation_type = 'EDIT_PERSONNEL_ARMING_ONLY' then 'canEditPersonnelArming'
    when v_operation_type = 'CORRECT_PERSONNEL_EXCEL' then 'canCorrectPersonnelExcel'
    when v_operation_type = 'CORRECT_PERSONNEL_ARMING_EXCEL' then 'canCorrectPersonnelArmingExcel'
    when v_operation_type = 'CORRECT_PERSONNEL_EXCEL_WITH_ARMING' then 'canCorrectPersonnelExcel'
    when v_operation_type = 'SAVE_PERSONNEL_REPORT' then 'canSavePersonnelReports'
    when v_operation_type = 'SAVE_PERSONNEL_ARMING_REPORT' then 'canSavePersonnelArmingReports'
    when v_operation_type = 'VIEW_REPORTS' then 'canReports'
    else 'canEdit'
  end;

  v_secondary_permission_key := case
    when v_operation_type = 'EDIT_PERSONNEL_WITH_ARMING' then 'canEditPersonnelArming'
    when v_operation_type = 'CORRECT_PERSONNEL_EXCEL_WITH_ARMING' then 'canCorrectPersonnelArmingExcel'
    else null
  end;

  foreach v_warehouse in array p_warehouse_ids loop
    if not exists (
      select 1 from public.warehouses w
      where w.id = v_warehouse and w.workspace_id = p_workspace
    ) then raise exception 'WAREHOUSE_NOT_IN_WORKSPACE'; end if;

    select dedicated_user_id into v_dedicated_user
    from public.warehouse_control where warehouse_id = v_warehouse;

    if v_dedicated_user is not null and v_dedicated_user <> auth.uid() then
      select exists (
        select 1
        from public.device_presence dp
        join public.devices d on d.id = dp.device_id
        where dp.workspace_id = p_workspace
          and dp.user_id = v_dedicated_user
          and dp.last_seen_at > now() - interval '30 seconds'
          and not d.is_revoked
      ) into v_online;

      if v_online and v_role is distinct from 'OWNER' then
        raise exception 'WAREHOUSE_LOCKED_BY_ASSIGNED_USER';
      end if;
    end if;

    if v_role is distinct from 'OWNER' and not exists (
      select 1
      from public.warehouse_memberships wm
      where wm.warehouse_id = v_warehouse
        and wm.user_id = auth.uid()
        and coalesce(
          (wm.permissions ->> v_permission_key)::boolean,
          case v_permission_key
            when 'canDeleteCatalogItem' then (wm.permissions ->> 'canDeleteItem')::boolean
            when 'canAddCatalogItem' then (wm.permissions ->> 'canAddItems')::boolean
            else false
          end,
          false
        )
        and (
          v_secondary_permission_key is null
          or coalesce((wm.permissions ->> v_secondary_permission_key)::boolean, false)
        )
    ) then
      raise exception 'WAREHOUSE_ACCESS_DENIED';
    end if;
  end loop;

  return true;
end;
$function$;
