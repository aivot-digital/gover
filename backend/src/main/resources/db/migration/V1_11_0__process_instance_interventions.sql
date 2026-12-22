alter table process_instance_events add column if not exists event_type varchar(32);
create index if not exists process_instance_events_event_type_idx
    on process_instance_events (process_instance_id, event_type, timestamp desc, id desc)
    where event_type is not null;

-- Match the seeded full-access role without expanding the grants of staff who may only pause a case.
update system_roles
set permissions = array_append(permissions, 'process_instance.terminate'::varchar),
    lock_version = lock_version + 1, updated = current_timestamp
where id::text = (select value from system_configs where key = 'system_roles.most_privileged_role')
  and 'process_instance.delete' = any(permissions)
  and 'process_instance.pause_resume' = any(permissions)
  and not ('process_instance.terminate' = any(permissions));
