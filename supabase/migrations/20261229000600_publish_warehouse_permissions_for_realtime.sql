-- Notify online workspace devices as soon as delegated or owner-granted
-- warehouse permissions change. RLS still limits which rows each user can observe.
ALTER PUBLICATION supabase_realtime ADD TABLE public.warehouse_memberships;
