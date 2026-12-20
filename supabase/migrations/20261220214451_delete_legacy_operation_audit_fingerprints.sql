create or replace function private.delete_operation_audit_logs_from_event()
returns trigger
language plpgsql
security definer
set search_path = ''
as $function$
begin
  if coalesce(new.payload ->> 'kind', '') <> 'AUDIT_LOG_DELETE' then
    return new;
  end if;

  delete from public.operation_audit_logs as a
  using public.stock_operations as source
  where a.workspace_id = new.workspace_id
    and a.operation_id = source.id
    and source.workspace_id = new.workspace_id
    and source.warehouse_ids && new.warehouse_ids
    and (
      a.operation_id in (
        select value::uuid
        from jsonb_array_elements_text(
          coalesce(new.payload -> 'operationIds', '[]'::jsonb)
        ) as refs(value)
        where value ~* '^[0-9a-f-]{36}$'
      )
      or a.id in (
        select value::uuid
        from jsonb_array_elements_text(
          coalesce(new.payload -> 'auditIds', '[]'::jsonb)
        ) as refs(value)
        where value ~* '^[0-9a-f-]{36}$'
      )
      or exists (
        select 1
        from jsonb_array_elements(
          coalesce(new.payload -> 'fingerprints', '[]'::jsonb)
        ) as fingerprints(value)
        where a.operation_type = coalesce(fingerprints.value ->> 'operationType', '')
          and a.title = coalesce(fingerprints.value ->> 'title', '')
          and a.details = coalesce(fingerprints.value ->> 'details', '')
          and (fingerprints.value ->> 'timestamp') ~ '^[0-9]{10,16}$'
          and (
            (
              coalesce(source.payload ->> 'actorName', '') =
                coalesce(fingerprints.value ->> 'actorName', '')
              and (
                source.payload ->> 'deviceName' is null
                or source.payload ->> 'deviceName' = coalesce(fingerprints.value ->> 'deviceName', '')
              )
              and (source.payload ->> 'timestamp') ~ '^[0-9]{10,16}$'
              and abs(
                extract(epoch from (
                  to_timestamp((source.payload ->> 'timestamp')::numeric / 1000.0)
                  - to_timestamp((fingerprints.value ->> 'timestamp')::numeric / 1000.0)
                ))
              ) <= 180
            )
            or (
              (
                nullif(source.payload ->> 'kind', '') is null
                or coalesce(source.payload ->> 'kind', '') = 'ENTITY_SNAPSHOT'
                or not coalesce((source.payload ->> 'timestamp') ~ '^[0-9]{10,16}$', false)
              )
              and (
                (
                  nullif(fingerprints.value ->> 'deviceName', '') is not null
                  and a.device_name = fingerprints.value ->> 'deviceName'
                )
                or a.actor_user_id::text = fingerprints.value ->> 'actorName'
              )
              and abs(
                extract(epoch from (
                  a.created_at
                  - to_timestamp((fingerprints.value ->> 'timestamp')::numeric / 1000.0)
                ))
              ) <= 180
            )
          )
      )
    );

  return new;
end;
$function$;

revoke all on function private.delete_operation_audit_logs_from_event() from public, anon, authenticated;
