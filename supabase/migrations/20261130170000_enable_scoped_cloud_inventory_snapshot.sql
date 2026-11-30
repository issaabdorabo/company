-- Allow authenticated app clients to read only the cloud inventory rows
-- admitted by cloud_entity_records_read RLS, and invoke the validated snapshot RPC.
grant select on table public.cloud_entity_records to authenticated;
revoke all on function public.push_cloud_entity_snapshot(uuid,uuid,uuid,text,uuid[],text,text,jsonb) from public, anon;
grant execute on function public.push_cloud_entity_snapshot(uuid,uuid,uuid,text,uuid[],text,text,jsonb) to authenticated;
