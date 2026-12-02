-- Historical audit import must obey the same canView grant as stock_operations.
-- The workspace owner retains full access to the complete workspace audit history.
drop policy if exists audit_read on public.operation_audit_logs;

create policy audit_read
on public.operation_audit_logs
for select
to authenticated
using (
  private.is_workspace_owner(workspace_id)
  or exists (
    select 1
    from public.stock_operations so
    join public.warehouse_memberships wm
      on wm.warehouse_id = any(so.warehouse_ids)
    where so.id = operation_audit_logs.operation_id
      and wm.user_id = (select auth.uid())
      and coalesce((wm.permissions ->> 'canView')::boolean, false)
  )
);
