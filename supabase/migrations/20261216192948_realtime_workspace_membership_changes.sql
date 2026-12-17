-- Publish workspace membership changes so each account can immediately reconcile
-- its local MAIN/SUB role after an ownership transfer.
alter publication supabase_realtime add table public.workspace_members;
