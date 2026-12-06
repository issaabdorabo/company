-- Reduce online sync latency by acknowledging an already-applied receipt batch
-- in one authenticated RPC instead of one HTTP request per received operation.
create or replace function public.acknowledge_cloud_operations_received(
    p_operation_ids uuid[],
    p_device uuid
)
returns integer
language plpgsql
security definer
set search_path = ''
as $function$
declare
    v_operation_id uuid;
    v_acknowledged integer := 0;
begin
    if auth.uid() is null then
        raise exception 'AUTH_REQUIRED';
    end if;

    if p_device is null then
        raise exception 'DEVICE_NOT_AUTHORIZED';
    end if;

    if coalesce(cardinality(p_operation_ids), 0) > 500 then
        raise exception 'TOO_MANY_DELIVERY_RECEIPTS';
    end if;

    foreach v_operation_id in array coalesce(p_operation_ids, '{}'::uuid[])
    loop
        -- Reuse the existing per-receipt authorization and cleanup semantics.
        perform public.acknowledge_cloud_operation_received(v_operation_id, p_device);
        v_acknowledged := v_acknowledged + 1;
    end loop;

    return v_acknowledged;
end;
$function$;

revoke all on function public.acknowledge_cloud_operations_received(uuid[], uuid)
    from public, anon;
grant execute on function public.acknowledge_cloud_operations_received(uuid[], uuid)
    to authenticated;
