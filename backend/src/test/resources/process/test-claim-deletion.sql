insert into users (id, first_name, last_name, email, enabled, deleted_in_idp)
values ('tester', 'Ada', 'Beispiel', 'ada@example.org', true, false);
insert into departments (id, name, created, updated) values (1, 'Test', now(), now());
insert into processes (id, internal_title, department_id, access_key, slug)
values (1, 'Test', 1, gen_random_uuid(), 'test-claim-deletion');
insert into process_versions (process_id, process_version, public_title) values (1, 1, 'Test');
insert into process_nodes (id, process_id, process_version, data_key, process_node_definition_key, process_node_definition_version)
values (1, 1, 1, 'assignment', 'de.aivot.core.assign_instance', 1);
insert into process_test_claims (id, access_key, process_id, process_version, owning_user_id)
values (8, 'test-session', 1, 1, 'tester');
insert into process_instances (id, case_number, access_key, process_id, initial_process_version, initial_node_id, status, created_for_test_claim_id)
values (42, 'test-instance', 'instance', 1, 1, 1, 1, 8);

insert into storage_providers (id, storage_provider_definition_key, storage_provider_definition_version, name, description, type)
values (1, 'test', 1, 'Test', '', 0);
insert into storage_index_items (storage_provider_id, storage_provider_type, path_from_root, directory, filename, metadata)
values (1, 0, '/evidence.pdf', false, 'evidence.pdf', '{}'),
       (1, 0, '/task.pdf', false, 'task.pdf', '{}');
insert into process_instance_attachment_sets (id, name, data_key, process_instance_id)
values (1, 'Nachweise zur Sperrung', 'intervention_test', 42);
insert into process_instance_attachments (key, file_name, original_file_name, attachment_set_id, process_instance_id,
                                          storage_provider_id, storage_path_from_root, uploaded_by_user_id)
values (gen_random_uuid(), 'evidence.pdf', 'evidence.pdf', 1, 42, 1, '/evidence.pdf', 'tester');
insert into process_instance_events (process_instance_id, title, event_type, details)
values (42, 'Gesperrt', 'InstanceLocked', '{"attachmentSetId":1}'),
       (42, 'Entsperrt', 'InstanceUnlocked', '{}');
