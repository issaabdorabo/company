-- Keep personnel identity and owner-controlled dropdown choices unique across linked devices.
-- Soft-deleted cloud entities do not reserve numbers or option names.
CREATE UNIQUE INDEX IF NOT EXISTS cloud_entity_records_personnel_number_unique
ON public.cloud_entity_records (
    workspace_id,
    warehouse_id,
    lower(btrim(payload->>'personNumber'))
)
WHERE entity_type = 'personnel'
  AND NOT is_deleted
  AND nullif(btrim(coalesce(payload->>'personNumber', '')), '') IS NOT NULL;

CREATE UNIQUE INDEX IF NOT EXISTS cloud_entity_records_personnel_option_unique
ON public.cloud_entity_records (
    workspace_id,
    warehouse_id,
    lower(btrim(coalesce(payload->>'optionType', ''))),
    lower(btrim(coalesce(payload->>'name', '')))
)
WHERE entity_type = 'personnel_option'
  AND NOT is_deleted
  AND nullif(btrim(coalesce(payload->>'optionType', '')), '') IS NOT NULL
  AND nullif(btrim(coalesce(payload->>'name', '')), '') IS NOT NULL;
