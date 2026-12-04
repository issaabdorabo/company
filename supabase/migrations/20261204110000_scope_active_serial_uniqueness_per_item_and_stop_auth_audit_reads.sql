-- Correct the active serial-number rule:
-- 1) The same printed number is allowed on different catalogue items.
-- 2) Only active serials for a live item and warehouse are considered.
-- 3) Historical serial rows for removed warehouse-item associations are ignored.
-- Also stop reading Supabase's internal Auth audit table for the app dashboard.
-- Supabase Auth may continue maintaining its own internal audit history.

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
    v_item_id bigint;
    v_warehouse_id bigint;
    v_existing uuid;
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

    -- A serial without its parent item/warehouse cannot represent active stock.
    if v_item_id is null or v_warehouse_id is null then
        return new;
    end if;

    -- Disbursed rows are historical source records, not active stock.
    if nullif(pg_catalog.btrim(v_payload ->> 'disbursedVoucherId'), '') is not null then
        return new;
    end if;

    -- Ignore orphaned serial history after the catalogue item or warehouse was deleted.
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

    -- An explicit removal from this warehouse makes old serial rows historical.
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

    -- Metadata edits to the same active item's same serial do not create a new claim.
    if tg_op = 'UPDATE'
       and old.entity_type = 'serial'
       and not old.is_deleted
       and pg_catalog.lower(pg_catalog.btrim(coalesce(old.payload ->> 'serialNumber', ''))) = v_serial
       and nullif(pg_catalog.btrim(old.payload ->> 'itemId'), '') = v_item_id::text
       and nullif(pg_catalog.btrim(old.payload ->> 'disbursedVoucherId'), '') is null then
        return new;
    end if;

    -- Lock by workspace + item + serial, not workspace + serial.
    -- Thus identical numbers on two different products are valid.
    perform pg_catalog.pg_advisory_xact_lock(
        pg_catalog.hashtextextended(
            v_workspace::text || ':serial:' || v_item_id::text || ':' || v_serial,
            0
        )
    );

    select r.id
      into v_existing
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
        raise exception using
            errcode = '23505',
            message = 'الرقم المميز (' || pg_catalog.btrim(v_payload ->> 'serialNumber') ||
                ') مستخدم بالفعل لوحدة نشطة أخرى للصنف نفسه. راجع شاشة فحص الأرقام المميزة المكررة.';
    end if;

    return new;
end;
$function$;

revoke all on function private.reject_duplicate_active_serial_number() from public, anon, authenticated;

-- Patch the existing owner dashboard function without depending on the Auth schema's
-- internal audit table. App-side AUTH_SESSION_FAILURE telemetry remains separate.
do $migration$
declare
    v_def text;
    v_declarations text := $old$
    v_auth_total integer := 0;
    v_auth_logins integer := 0;
$old$;
    v_auth_query text := $old$
    -- Auth audit database storage is optional in Supabase Auth settings.
    -- Do not return user emails, phone numbers, IP addresses or payloads.
    select
        count(*)::integer,
        count(*) filter (where coalesce(payload::jsonb ->> 'action', '') in ('login', 'user_login'))::integer
    into v_auth_total, v_auth_logins
    from auth.audit_log_entries
    where created_at >= v_since;
$old$;
    v_auth_fields text := $old$
        'auth_audit_events', v_auth_total,
        'auth_login_events', v_auth_logins,
        'has_auth_audit_rows', v_auth_total > 0,
$old$;
begin
    v_def := pg_catalog.pg_get_functiondef(
        'private.get_owner_security_dashboard(uuid,integer)'::regprocedure
    );

    if position('auth.audit_log_entries' in v_def) = 0 then
        raise exception 'Auth audit query was not found in the existing dashboard function; inspect the function before applying this migration';
    end if;

    v_def := replace(v_def, v_declarations, '');
    v_def := replace(v_def, v_auth_query, '');
    v_def := replace(v_def, v_auth_fields, '');

    if position('auth.audit_log_entries' in v_def) > 0
       or position('v_auth_total' in v_def) > 0
       or position('v_auth_logins' in v_def) > 0 then
        raise exception 'Auth audit references remain in the dashboard function; migration stopped without replacing it';
    end if;

    execute v_def;
end;
$migration$;
