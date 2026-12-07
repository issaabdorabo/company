-- Direct history reads in the Android client require table privileges in addition
-- to the existing row-level security policies. Keep access SELECT-only and do not
-- grant anon or any write privileges.
grant select on table public.stock_operations to authenticated;
grant select on table public.operation_audit_logs to authenticated;
