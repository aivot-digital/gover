-- Align only the configured full-access role with new installations.
update system_roles r
set permissions = array_append(r.permissions, 'process_definition.statistics'::varchar),
    lock_version = lock_version + 1,
    updated = current_timestamp
from system_configs c
where c.key = 'system_roles.most_privileged_role'
  and c.value = r.id::text
  and 'process_definition.read' = any(r.permissions)
  and 'process_instance.read' = any(r.permissions)
  and not ('process_definition.statistics' = any(r.permissions));
