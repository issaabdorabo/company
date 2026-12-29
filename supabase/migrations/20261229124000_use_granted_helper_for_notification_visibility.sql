-- Use the authenticated-callable private RLS helper for notification reads.
-- The lower-level notification wrapper intentionally is not executable by clients.

DROP POLICY IF EXISTS notifications_read ON public.user_notifications;
CREATE POLICY notifications_read
ON public.user_notifications
FOR SELECT
TO authenticated
USING (
  recipient_user_id = (SELECT auth.uid())
  AND (
    related_operation_id IS NULL
    OR EXISTS (
      SELECT 1
        FROM public.stock_operations so
       WHERE so.id = user_notifications.related_operation_id
         AND private.can_read_stock_operation_categories(
           so.workspace_id,
           so.warehouse_ids,
           so.payload
         )
    )
  )
);
