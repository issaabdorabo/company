-- Keep active serial uniqueness by workspace + item + serial while
-- returning the existing conflicting item's warehouse and unit number.
CREATE OR REPLACE FUNCTION private.reject_duplicate_active_serial_number()
 RETURNS trigger
 LANGUAGE plpgsql
 SECURITY DEFINER
 SET search_path TO ''
AS $function$
declare
    v_workspace uuid;
    v_entity_type text;
    v_is_deleted boolean;
    v_payload jsonb;
    v_serial text;
    v_item_id bigint;
    v_warehouse_id bigint;
    v_existing uuid;
    v_existing_payload jsonb;
    v_existing_warehouse_name text;
    v_item_name text;
begin
    -- Constraint triggers are deferred: always inspect the final row state at commit.
    select r.workspace_id, r.entity_type, r.is_deleted, r.payload
      into v_workspace, v_entity_type, v_is_deleted, v_payload
      from public.cloud_entity_records r
     where r.id = new.id;

    if not found then
        return new;
    end if;

    if v_entity_type <> 'serial' or v_is_deleted then
        return new;
    end if;

    v_serial := pg_catalog.lower(pg_catalog.btrim(coalesce(v_payload ->> 'serialNumber', '')));
    if v_serial = '' then
        return new;
    end if;

    v_item_id := nullif(pg_catalog.btrim(coalesce(v_payload ->> 'itemId', '')), '')::bigint;
    v_warehouse_id := nullif(pg_catalog.btrim(coalesce(v_payload ->> 'warehouseId', '')), '')::bigint;

    if v_item_id is null or v_warehouse_id is null then
        return new;
    end if;

    if nullif(pg_catalog.btrim(v_payload ->> 'disbursedVoucherId'), '') is not null then
        return new;
    end if;

    if not exists (
        select 1
          from public.cloud_entity_records i
         where i.workspace_id = v_workspace
           and i.entity_type = 'item'
           and i.local_id = v_item_id
           and not i.is_deleted
    ) then
        return new;
    end if;

    if not exists (
        select 1
          from public.cloud_entity_records w
         where w.workspace_id = v_workspace
           and w.entity_type = 'warehouse'
           and w.local_id = v_warehouse_id
           and not w.is_deleted
    ) then
        return new;
    end if;

    if exists (
        select 1
          from public.cloud_entity_records a
         where a.workspace_id = v_workspace
           and a.entity_type = 'association'
           and a.payload ->> 'warehouseId' = v_warehouse_id::text
           and a.payload ->> 'itemId' = v_item_id::text
           and lower(coalesce(a.payload ->> 'isRemoved', 'false')) = 'true'
           and not a.is_deleted
    ) then
        return new;
    end if;

    if tg_op = 'UPDATE'
       and old.entity_type = 'serial'
       and not old.is_deleted
       and pg_catalog.lower(pg_catalog.btrim(coalesce(old.payload ->> 'serialNumber', ''))) = v_serial
       and nullif(pg_catalog.btrim(old.payload ->> 'itemId'), '') = v_item_id::text
       and nullif(pg_catalog.btrim(old.payload ->> 'disbursedVoucherId'), '') is null then
        return new;
    end if;

    perform pg_catalog.pg_advisory_xact_lock(
        pg_catalog.hashtextextended(
            v_workspace::text || ':serial:' || v_item_id::text || ':' || v_serial,
            0
        )
    );

    select r.id, r.payload
      into v_existing, v_existing_payload
      from public.cloud_entity_records r
     where r.workspace_id = v_workspace
       and r.entity_type = 'serial'
       and not r.is_deleted
       and r.id <> new.id
       and nullif(pg_catalog.btrim(r.payload ->> 'itemId'), '') = v_item_id::text
       and pg_catalog.lower(pg_catalog.btrim(coalesce(r.payload ->> 'serialNumber', ''))) = v_serial
       and nullif(pg_catalog.btrim(r.payload ->> 'disbursedVoucherId'), '') is null
       and exists (
            select 1
              from public.cloud_entity_records i
             where i.workspace_id = r.workspace_id
               and i.entity_type = 'item'
               and i.local_id = v_item_id
               and not i.is_deleted
       )
       and exists (
            select 1
              from public.cloud_entity_records w
             where w.workspace_id = r.workspace_id
               and w.entity_type = 'warehouse'
               and w.local_id = nullif(pg_catalog.btrim(r.payload ->> 'warehouseId'), '')::bigint
               and not w.is_deleted
       )
       and not exists (
            select 1
              from public.cloud_entity_records a
             where a.workspace_id = r.workspace_id
               and a.entity_type = 'association'
               and a.payload ->> 'warehouseId' = r.payload ->> 'warehouseId'
               and a.payload ->> 'itemId' = v_item_id::text
               and lower(coalesce(a.payload ->> 'isRemoved', 'false')) = 'true'
               and not a.is_deleted
       )
     order by r.updated_at desc
     limit 1;

    if v_existing is not null then
        select coalesce(i.payload ->> 'name', 'غير معروف')
          into v_item_name
          from public.cloud_entity_records i
         where i.workspace_id = v_workspace
           and i.entity_type = 'item'
           and i.local_id = v_item_id
           and not i.is_deleted
         limit 1;

        select coalesce(w.payload ->> 'name', 'مخزن غير معروف')
          into v_existing_warehouse_name
          from public.cloud_entity_records w
         where w.workspace_id = v_workspace
           and w.entity_type = 'warehouse'
           and w.local_id = nullif(pg_catalog.btrim(v_existing_payload ->> 'warehouseId'), '')::bigint
           and not w.is_deleted
         limit 1;

        raise exception using
            errcode = '23505',
            message = 'الرقم المميز (' || pg_catalog.btrim(v_payload ->> 'serialNumber') ||
                ') مكرر للصنف (' || coalesce(v_item_name, 'غير معروف') ||
                ')؛ يوجد بالفعل في مخزن (' || coalesce(v_existing_warehouse_name, 'مخزن غير معروف') ||
                ') بالوحدة رقم ' || coalesce(v_existing_payload ->> 'unitIndex', 'غير محدد') ||
                '. غيّر الرقم في إحدى الوحدتين ثم أعد المزامنة. راجع شاشة فحص الأرقام المميزة المكررة.';
    end if;

    return new;
end;
$function$;
