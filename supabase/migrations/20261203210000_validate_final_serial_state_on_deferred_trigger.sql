-- Deferred constraint events must validate the final row state at commit.
-- This is important for an inventory transfer: the source serial row is inserted/updated
-- as disbursed in the same transaction where a destination active row with the same serial
-- is created. Looking only at NEW from the original INSERT event would see stale active state.

create or replace function private.reject_duplicate_active_serial_number()
returns trigger
language plpgsql
security definer
set search_path = ''
as $function$
declare
    v_workspace uuid;
    v_entity_type text;
    v_is_deleted boolean;
    v_payload jsonb;
    v_serial text;
    v_existing uuid;
begin
    select r.workspace_id, r.entity_type, r.is_deleted, r.payload
      into v_workspace, v_entity_type, v_is_deleted, v_payload
      from public.cloud_entity_records r
     where r.id = new.id;

    -- The row may have been deleted or cascaded before deferred triggers are evaluated.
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

    -- Disbursed historical rows no longer represent active stock.
    if nullif(pg_catalog.btrim(v_payload ->> 'disbursedVoucherId'), '') is not null then
        return new;
    end if;

    -- Editing notes/status/sub-unit without changing an existing active number
    -- is not a new claim and should not block repair of other metadata.
    if tg_op = 'UPDATE'
       and old.entity_type = 'serial'
       and not old.is_deleted
       and pg_catalog.lower(pg_catalog.btrim(coalesce(old.payload ->> 'serialNumber', ''))) = v_serial
       and nullif(pg_catalog.btrim(old.payload ->> 'disbursedVoucherId'), '') is null then
        return new;
    end if;

    perform pg_catalog.pg_advisory_xact_lock(
        pg_catalog.hashtextextended(v_workspace::text || ':serial:' || v_serial, 0)
    );

    select r.id
      into v_existing
      from public.cloud_entity_records r
     where r.workspace_id = v_workspace
       and r.entity_type = 'serial'
       and not r.is_deleted
       and r.id <> new.id
       and pg_catalog.lower(pg_catalog.btrim(coalesce(r.payload ->> 'serialNumber', ''))) = v_serial
       and nullif(pg_catalog.btrim(r.payload ->> 'disbursedVoucherId'), '') is null
     order by r.updated_at desc
     limit 1;

    if v_existing is not null then
        raise exception using
            errcode = '23505',
            message = 'الرقم المميز (' || pg_catalog.btrim(v_payload ->> 'serialNumber') ||
                ') مستخدم بالفعل لوحدة نشطة أخرى في مساحة العمل. راجع شاشة فحص الأرقام المميزة المكررة.';
    end if;

    return new;
end;
$function$;

revoke all on function private.reject_duplicate_active_serial_number() from public, anon, authenticated;
