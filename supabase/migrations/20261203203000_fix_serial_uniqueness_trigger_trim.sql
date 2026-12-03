-- Correct the trim helper qualification in the deferred active-serial constraint trigger.
-- Enforce unique active serial/unique identifiers across all devices in a workspace.
-- Historical source rows for units already disbursed/transferred are intentionally ignored.
-- The constraint trigger is deferred until transaction end so a transfer that marks the
-- source row disbursed and inserts the destination row in one snapshot is accepted.

create or replace function private.reject_duplicate_active_serial_number()
returns trigger
language plpgsql
security definer
set search_path = ''
as $function$
declare
    v_serial text;
    v_existing uuid;
begin
    if new.entity_type <> 'serial' or new.is_deleted then
        return new;
    end if;

    v_serial := pg_catalog.lower(pg_catalog.btrim(coalesce(new.payload ->> 'serialNumber', '')));
    if v_serial = '' then
        return new;
    end if;

    -- A unit that has already left this warehouse is history, not active stock.
    if nullif(pg_catalog.btrim(new.payload ->> 'disbursedVoucherId'), '') is not null then
        return new;
    end if;

    -- Editing the status/notes/sub-unit of an existing active row does not create a
    -- new identifier. Identifier changes and inserts are always checked.
    if tg_op = 'UPDATE'
       and old.entity_type = 'serial'
       and not old.is_deleted
       and pg_catalog.lower(pg_catalog.btrim(coalesce(old.payload ->> 'serialNumber', ''))) = v_serial
       and nullif(pg_catalog.btrim(old.payload ->> 'disbursedVoucherId'), '') is null then
        return new;
    end if;

    -- Serialize simultaneous attempts to claim the same number inside one workspace.
    perform pg_catalog.pg_advisory_xact_lock(
        pg_catalog.hashtextextended(new.workspace_id::text || ':serial:' || v_serial, 0)
    );

    select r.id
      into v_existing
      from public.cloud_entity_records r
     where r.workspace_id = new.workspace_id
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
            message = 'الرقم المميز (' || pg_catalog.btrim(new.payload ->> 'serialNumber') ||
                ') مستخدم بالفعل لوحدة نشطة أخرى في مساحة العمل. راجع شاشة فحص الأرقام المميزة المكررة.';
    end if;

    return new;
end;
$function$;

revoke all on function private.reject_duplicate_active_serial_number() from public, anon, authenticated;

drop trigger if exists cloud_entity_serial_unique_active on public.cloud_entity_records;
create constraint trigger cloud_entity_serial_unique_active
after insert or update of entity_type, is_deleted, payload
on public.cloud_entity_records
deferrable initially deferred
for each row
execute function private.reject_duplicate_active_serial_number();

