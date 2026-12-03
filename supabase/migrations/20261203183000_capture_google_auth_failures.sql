-- Count failed Google/Firebase sign-in stages queued by the mobile app.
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
    v_auth_failures integer := 0;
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
        count(*) filter (where event_type = 'PERMISSION_DENIED')::integer,
        count(*) filter (where event_type = 'AUTH_SESSION_FAILURE')::integer
    into
        v_total, v_critical, v_high, v_warning, v_crashes, v_anrs,
        v_sync_failures, v_permission_denials, v_auth_failures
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
        'auth_session_failures', v_auth_failures,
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
