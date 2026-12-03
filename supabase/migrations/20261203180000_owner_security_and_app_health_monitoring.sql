-- Owner-only security and app health telemetry.
-- The mobile app can submit privacy-safe crash/sync markers; trusted database
-- triggers record successful changes to device and membership security controls.
-- Authentication log details are returned only as counts/actions, never emails or IPs.

create table if not exists public.app_security_events (
    id uuid primary key default gen_random_uuid(),
    workspace_id uuid not null references public.workspaces(id) on delete cascade,
    actor_user_id uuid references auth.users(id) on delete set null,
    device_id uuid references public.devices(id) on delete set null,
    event_type text not null,
    severity text not null default 'INFO',
    source text not null default 'ANDROID_CLIENT',
    summary text not null default '',
    metadata jsonb not null default '{}'::jsonb,
    occurred_at timestamptz not null default now(),
    created_at timestamptz not null default now(),
    constraint app_security_events_event_type_check check (
        event_type in (
            'APP_CRASH', 'NATIVE_CRASH', 'APP_ANR', 'SYNC_FAILURE',
            'AUTH_SESSION_FAILURE', 'PERMISSION_DENIED', 'CLIENT_EXCEPTION',
            'MEMBER_DEACTIVATED', 'MEMBER_REACTIVATED', 'MEMBER_ROLE_CHANGED',
            'DEVICE_REVOKED', 'DEVICE_RESTORED', 'WAREHOUSE_PERMISSION_CHANGED'
        )
    ),
    constraint app_security_events_severity_check check (severity in ('INFO', 'WARNING', 'ERROR', 'HIGH', 'CRITICAL')),
    constraint app_security_events_source_check check (source in ('ANDROID_CLIENT', 'DATABASE_TRIGGER')),
    constraint app_security_events_summary_length_check check (char_length(summary) <= 160),
    constraint app_security_events_metadata_size_check check (octet_length(metadata::text) <= 2048)
);

create index if not exists app_security_events_workspace_time_idx
    on public.app_security_events(workspace_id, occurred_at desc);
create index if not exists app_security_events_device_time_idx
    on public.app_security_events(device_id, occurred_at desc);

alter table public.app_security_events enable row level security;

revoke all on table public.app_security_events from anon, authenticated;
grant select, insert on table public.app_security_events to authenticated;

drop policy if exists app_security_events_owner_read on public.app_security_events;
create policy app_security_events_owner_read
on public.app_security_events
for select
to authenticated
using (private.is_workspace_owner(workspace_id));

drop policy if exists app_security_events_active_device_insert on public.app_security_events;
create policy app_security_events_active_device_insert
on public.app_security_events
for insert
to authenticated
with check (
    actor_user_id = (select auth.uid())
    and source = 'ANDROID_CLIENT'
    and exists (
        select 1
        from public.devices d
        join public.workspace_members m
          on m.workspace_id = d.workspace_id
         and m.user_id = d.user_id
        where d.id = app_security_events.device_id
          and d.workspace_id = app_security_events.workspace_id
          and d.user_id = (select auth.uid())
          and not d.is_revoked
          and m.is_active
    )
);

-- RPC is SECURITY INVOKER: its insert remains subject to the table's RLS policy.
create or replace function public.report_app_security_event(
    p_workspace uuid,
    p_device uuid,
    p_event_type text,
    p_severity text,
    p_summary text,
    p_metadata jsonb default '{}'::jsonb,
    p_occurred_at timestamptz default now()
) returns uuid
language plpgsql
volatile
security invoker
set search_path = ''
as $function$
declare
    v_id uuid;
    v_recent integer;
begin
    if (select auth.uid()) is null then
        raise exception 'AUTH_REQUIRED';
    end if;

    if p_event_type not in (
        'APP_CRASH', 'NATIVE_CRASH', 'APP_ANR', 'SYNC_FAILURE',
        'AUTH_SESSION_FAILURE', 'PERMISSION_DENIED', 'CLIENT_EXCEPTION'
    ) then
        raise exception 'INVALID_APP_EVENT_TYPE';
    end if;
    if p_severity not in ('INFO', 'WARNING', 'ERROR', 'HIGH', 'CRITICAL') then
        raise exception 'INVALID_APP_EVENT_SEVERITY';
    end if;
    if char_length(coalesce(p_summary, '')) > 160
       or octet_length(coalesce(p_metadata, '{}'::jsonb)::text) > 2048
       or jsonb_typeof(coalesce(p_metadata, '{}'::jsonb)) <> 'object' then
        raise exception 'APP_EVENT_PAYLOAD_TOO_LARGE';
    end if;

    select count(*) into v_recent
    from public.app_security_events e
    where e.device_id = p_device
      and e.actor_user_id = (select auth.uid())
      and e.created_at > now() - interval '1 minute';
    if v_recent >= 20 then
        raise exception 'APP_EVENT_RATE_LIMITED';
    end if;

    insert into public.app_security_events(
        workspace_id, actor_user_id, device_id, event_type,
        severity, source, summary, metadata, occurred_at
    )
    values (
        p_workspace, (select auth.uid()), p_device, p_event_type,
        p_severity, 'ANDROID_CLIENT', coalesce(nullif(trim(p_summary), ''), p_event_type),
        coalesce(p_metadata, '{}'::jsonb), coalesce(p_occurred_at, now())
    )
    returning id into v_id;

    return v_id;
end;
$function$;

revoke all on function public.report_app_security_event(uuid, uuid, text, text, text, jsonb, timestamptz) from public, anon;
grant execute on function public.report_app_security_event(uuid, uuid, text, text, text, jsonb, timestamptz) to authenticated;

-- This private SECURITY DEFINER helper is not exposed through the Data API.
-- The public RPC below is SECURITY INVOKER and delegates to this narrowly scoped,
-- owner-checked function. Only aggregates and sanitized event summaries are returned.
create or replace function private.get_owner_security_dashboard(
    p_workspace uuid,
    p_hours integer default 24
) returns jsonb
language plpgsql
stable
security definer
set search_path = ''
as $function$
declare
    v_hours integer := greatest(1, least(coalesce(p_hours, 24), 168));
    v_since timestamptz;
    v_total integer := 0;
    v_critical integer := 0;
    v_high integer := 0;
    v_warning integer := 0;
    v_crashes integer := 0;
    v_anrs integer := 0;
    v_sync_failures integer := 0;
    v_permission_denials integer := 0;
    v_auth_total integer := 0;
    v_auth_logins integer := 0;
    v_hourly jsonb := '[]'::jsonb;
    v_recent jsonb := '[]'::jsonb;
begin
    if (select auth.uid()) is null then
        raise exception 'AUTH_REQUIRED';
    end if;
    if not private.is_workspace_owner(p_workspace) then
        raise exception 'OWNER_REQUIRED';
    end if;

    v_since := now() - make_interval(hours => v_hours);

    select
        count(*)::integer,
        count(*) filter (where severity = 'CRITICAL')::integer,
        count(*) filter (where severity = 'HIGH')::integer,
        count(*) filter (where severity in ('WARNING', 'ERROR'))::integer,
        count(*) filter (where event_type in ('APP_CRASH', 'NATIVE_CRASH'))::integer,
        count(*) filter (where event_type = 'APP_ANR')::integer,
        count(*) filter (where event_type = 'SYNC_FAILURE')::integer,
        count(*) filter (where event_type = 'PERMISSION_DENIED')::integer
    into
        v_total, v_critical, v_high, v_warning, v_crashes, v_anrs,
        v_sync_failures, v_permission_denials
    from public.app_security_events
    where workspace_id = p_workspace
      and occurred_at >= v_since;

    -- Auth audit database storage is optional in Supabase Auth settings.
    -- Do not return user emails, phone numbers, IP addresses or payloads.
    select
        count(*)::integer,
        count(*) filter (where coalesce(payload::jsonb ->> 'action', '') in ('login', 'user_login'))::integer
    into v_auth_total, v_auth_logins
    from auth.audit_log_entries
    where created_at >= v_since;

    select coalesce(
        jsonb_agg(coalesce(e.event_count, 0) order by h.hour_bucket),
        '[]'::jsonb
    )
    into v_hourly
    from generate_series(
        date_trunc('hour', v_since),
        date_trunc('hour', now()),
        interval '1 hour'
    ) as h(hour_bucket)
    left join (
        select date_trunc('hour', occurred_at) as hour_bucket, count(*)::integer as event_count
        from public.app_security_events
        where workspace_id = p_workspace
          and occurred_at >= v_since
        group by date_trunc('hour', occurred_at)
    ) e on e.hour_bucket = h.hour_bucket;

    select coalesce(
        jsonb_agg(
            jsonb_build_object(
                'event_type', x.event_type,
                'severity', x.severity,
                'summary', x.summary,
                'occurred_at', x.occurred_at,
                'source', x.source
            )
            order by x.occurred_at desc
        ),
        '[]'::jsonb
    )
    into v_recent
    from (
        select event_type, severity, summary, occurred_at, source
        from public.app_security_events
        where workspace_id = p_workspace
          and occurred_at >= v_since
        order by occurred_at desc
        limit 12
    ) x;

    return jsonb_build_object(
        'window_hours', v_hours,
        'total_events', v_total,
        'critical_events', v_critical,
        'high_events', v_high,
        'warning_events', v_warning,
        'app_crashes', v_crashes,
        'app_anrs', v_anrs,
        'sync_failures', v_sync_failures,
        'permission_denials', v_permission_denials,
        'auth_audit_events', v_auth_total,
        'auth_login_events', v_auth_logins,
        'has_auth_audit_rows', v_auth_total > 0,
        'hourly_counts', v_hourly,
        'recent_events', v_recent
    );
end;
$function$;

revoke all on function private.get_owner_security_dashboard(uuid, integer) from public, anon, authenticated;
grant usage on schema private to authenticated;
grant execute on function private.get_owner_security_dashboard(uuid, integer) to authenticated;

-- SECURITY INVOKER public entry point: the private helper repeats the owner check.
create or replace function public.get_owner_security_dashboard(
    p_workspace uuid,
    p_hours integer default 24
) returns jsonb
language sql
stable
security invoker
set search_path = ''
as $function$
    select private.get_owner_security_dashboard(p_workspace, p_hours);
$function$;

revoke all on function public.get_owner_security_dashboard(uuid, integer) from public, anon;
grant execute on function public.get_owner_security_dashboard(uuid, integer) to authenticated;

-- Capture successful security-sensitive administration changes at database level.
create or replace function private.capture_security_control_change()
returns trigger
language plpgsql
security definer
set search_path = ''
as $function$
declare
    v_event_type text;
    v_severity text := 'WARNING';
    v_workspace uuid;
    v_device uuid;
    v_summary text;
    v_actor uuid := (select auth.uid());
    v_target uuid;
begin
    if tg_table_name = 'devices' then
        if old.is_revoked is not distinct from new.is_revoked then
            return new;
        end if;
        v_workspace := new.workspace_id;
        v_device := new.id;
        v_target := new.user_id;
        if new.is_revoked then
            v_event_type := 'DEVICE_REVOKED';
            v_severity := 'HIGH';
            v_summary := 'تم إيقاف جهاز مرتبط';
        else
            v_event_type := 'DEVICE_RESTORED';
            v_summary := 'تمت إعادة تفعيل جهاز مرتبط';
        end if;
    elsif tg_table_name = 'workspace_members' then
        if old.is_active is not distinct from new.is_active
           and old.role is not distinct from new.role then
            return new;
        end if;
        v_workspace := new.workspace_id;
        v_target := new.user_id;
        if old.is_active and not new.is_active then
            v_event_type := 'MEMBER_DEACTIVATED';
            v_severity := 'HIGH';
            v_summary := 'تم تعطيل عضوية مستخدم';
        elsif not old.is_active and new.is_active then
            v_event_type := 'MEMBER_REACTIVATED';
            v_summary := 'تمت إعادة تفعيل عضوية مستخدم';
        else
            v_event_type := 'MEMBER_ROLE_CHANGED';
            v_summary := 'تم تغيير دور أحد أعضاء مساحة العمل';
        end if;
    elsif tg_table_name = 'warehouse_memberships' then
        if old.permissions is not distinct from new.permissions then
            return new;
        end if;
        select workspace_id into v_workspace
        from public.warehouses
        where id = new.warehouse_id;
        v_target := new.user_id;
        v_event_type := 'WAREHOUSE_PERMISSION_CHANGED';
        v_summary := 'تم تحديث صلاحيات مخزن لمستخدم';
    else
        return new;
    end if;

    select d.id into v_device
    from public.devices d
    where d.workspace_id = v_workspace
      and d.user_id = v_actor
      and not d.is_revoked
    order by d.last_seen_at desc nulls last
    limit 1;

    insert into public.app_security_events(
        workspace_id, actor_user_id, device_id, event_type,
        severity, source, summary, metadata
    )
    values (
        v_workspace,
        v_actor,
        v_device,
        v_event_type,
        v_severity,
        'DATABASE_TRIGGER',
        v_summary,
        jsonb_build_object('target_user_id', v_target)
    );

    return new;
end;
$function$;

revoke all on function private.capture_security_control_change() from public, anon, authenticated;

drop trigger if exists app_security_audit_device_revocation on public.devices;
create trigger app_security_audit_device_revocation
after update of is_revoked on public.devices
for each row execute function private.capture_security_control_change();

drop trigger if exists app_security_audit_workspace_member on public.workspace_members;
create trigger app_security_audit_workspace_member
after update of is_active, role on public.workspace_members
for each row execute function private.capture_security_control_change();

drop trigger if exists app_security_audit_warehouse_membership on public.warehouse_memberships;
create trigger app_security_audit_warehouse_membership
after update of permissions on public.warehouse_memberships
for each row execute function private.capture_security_control_change();
