-- Align only the configured most privileged role with new installations.
update system_roles r
set permissions = array_append(r.permissions, 'process_instance.export'::varchar),
    lock_version = lock_version + 1,
    updated = current_timestamp
from system_configs c
where c.key = 'system_roles.most_privileged_role'
  and c.value = r.id::text
  and 'process_instance.read' = any(r.permissions)
  and not ('process_instance.export' = any(r.permissions));
