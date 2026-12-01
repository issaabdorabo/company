-- Restrict operation history visibility to the owner and users who can view
-- at least one warehouse included in the operation.
DROP POLICY IF EXISTS operations_read ON public.stock_operations;

CREATE POLICY operations_read
ON public.stock_operations
FOR SELECT
TO authenticated
USING (
  private.is_workspace_owner(workspace_id)
  OR EXISTS (
    SELECT 1
    FROM public.warehouse_memberships wm
    WHERE wm.user_id = (SELECT auth.uid())
      AND wm.warehouse_id = ANY(public.stock_operations.warehouse_ids)
      AND COALESCE((wm.permissions ->> 'canView')::boolean, false)
  )
);
