-- Deleted data objects stay in their table to keep their ID reserved, but can no longer be opened. The search
-- listed them anyway, so its results led to a "not found" page. The view is otherwise unchanged from V1_2_0.
create or replace view v_search_items(origin_table, origin_table_subset, label, id, searchable_element, search_text, user_id, permissions) as
SELECT 'assets'::text                                                                     AS origin_table,
    NULL::text                                                                         AS origin_table_subset,
    v_storage_index_items_with_assets.filename                                         AS label,
       (v_storage_index_items_with_assets.storage_provider_id::character varying::text || ','::text) ||
       v_storage_index_items_with_assets.path_from_root::character varying::text          AS id,
       to_tsvector('german'::regconfig, v_storage_index_items_with_assets.filename::text) AS searchable_element,
       v_storage_index_items_with_assets.filename                                         AS search_text,
       usp.user_id,
       usp.permissions
FROM v_storage_index_items_with_assets
         CROSS JOIN v_user_system_permission usp
WHERE v_storage_index_items_with_assets.directory = false
  AND v_storage_index_items_with_assets.missing = false
UNION ALL
SELECT 'data_object_items'::text                                                                    AS origin_table,
    NULL::text                                                                                   AS origin_table_subset,
    data_object_items.id                                                                         AS label,
       (data_object_items.schema_key::text || ','::text) || data_object_items.id::text              AS id,
    to_tsvector('german'::regconfig, data_object_items.id::text) ||
    to_tsvector('german'::regconfig, data_object_items.data)                                     AS searchable_element,
       (data_object_items.id::text || ' '::text) || data_object_items.data::character varying::text AS search_text,
       usp.user_id,
       usp.permissions
FROM data_object_items
    CROSS JOIN v_user_system_permission usp
WHERE data_object_items.deleted IS NULL
UNION ALL
SELECT 'data_object_schemas'::text                                      AS origin_table,
    NULL::text                                                       AS origin_table_subset,
    data_object_schemas.name                                         AS label,
       data_object_schemas.key::character varying                       AS id,
       to_tsvector('german'::regconfig, data_object_schemas.name::text) AS searchable_element,
       data_object_schemas.name                                         AS search_text,
       usp.user_id,
       usp.permissions
FROM data_object_schemas
    CROSS JOIN v_user_system_permission usp
UNION ALL
SELECT 'departments'::text                                      AS origin_table,
    NULL::text                                               AS origin_table_subset,
    departments.name                                         AS label,
       departments.id::character varying                        AS id,
       to_tsvector('german'::regconfig, departments.name::text) AS searchable_element,
       departments.name                                         AS search_text,
       udp.user_id,
       udp.permissions
FROM departments
    JOIN v_user_department_permissions udp ON udp.department_id = departments.id
UNION ALL
SELECT 'teams'::text                                      AS origin_table,
    NULL::text                                         AS origin_table_subset,
    teams.name                                         AS label,
       teams.id::character varying                        AS id,
       to_tsvector('german'::regconfig, teams.name::text) AS searchable_element,
       teams.name                                         AS search_text,
       utp.user_id,
       utp.permissions
FROM teams
    JOIN v_user_team_permissions utp ON utp.team_id = teams.id
UNION ALL
SELECT 'users'::text                                                                                                                            AS origin_table,
    NULL::text                                                                                                                               AS origin_table_subset,
    COALESCE(NULLIF(users.full_name, ''::text), users.email::text,
             users.id::text)                                                                                                                 AS label,
       users.id::character varying                                                                                                              AS id,
       to_tsvector('german'::regconfig, COALESCE(users.full_name, ''::text)) || to_tsvector('german'::regconfig,
                                                                                            COALESCE(users.email, ''::character varying)::text) AS searchable_element,
       TRIM(BOTH FROM (COALESCE(users.full_name, ''::text) || ' '::text) ||
                      COALESCE(users.email, ''::character varying)::text)                                                                       AS search_text,
       usp.user_id,
       usp.permissions
FROM users
    CROSS JOIN v_user_system_permission usp
WHERE users.deleted_in_idp = false
UNION ALL
SELECT 'process_nodes'::text                                                           AS origin_table,
    process_nodes.process_node_definition_key::character varying                    AS origin_table_subset,
       COALESCE(process_nodes.name, process_nodes.data_key, ''::character varying)     AS label,
       process_nodes.id::character varying                                             AS id,
       to_tsvector('german'::regconfig, COALESCE(process_nodes.name, ''::character varying)::text) ||
       to_tsvector('german'::regconfig, COALESCE(process_nodes.description, ''::text)) AS searchable_element,
       TRIM(BOTH FROM (COALESCE(process_nodes.name, ''::character varying)::text || ' '::text) ||
                      COALESCE(process_nodes.description, ''::text))                   AS search_text,
       upp.user_id,
       array_unique_union_agg(upp.permissions)                                         AS permissions
FROM process_nodes
    JOIN v_user_process_access_permissions upp ON upp.target_process_id = process_nodes.process_id
WHERE COALESCE(process_nodes.name, ''::character varying)::text <> ''::text
   OR COALESCE(process_nodes.description, ''::text) <> ''::text
GROUP BY process_nodes.id, process_nodes.process_node_definition_key, process_nodes.name, process_nodes.data_key,
    process_nodes.description, upp.user_id
UNION ALL
SELECT 'identity_providers'::text                                      AS origin_table,
    NULL::text                                                      AS origin_table_subset,
    identity_providers.name                                         AS label,
       identity_providers.key::character varying                       AS id,
       to_tsvector('german'::regconfig, identity_providers.name::text) AS searchable_element,
       identity_providers.name                                         AS search_text,
       usp.user_id,
       usp.permissions
FROM identity_providers
    CROSS JOIN v_user_system_permission usp
UNION ALL
SELECT 'payment_providers'::text                                      AS origin_table,
    NULL::text                                                     AS origin_table_subset,
    payment_providers.name                                         AS label,
       payment_providers.key::character varying                       AS id,
       to_tsvector('german'::regconfig, payment_providers.name::text) AS searchable_element,
       payment_providers.name                                         AS search_text,
       usp.user_id,
       usp.permissions
FROM payment_providers
    CROSS JOIN v_user_system_permission usp
UNION ALL
SELECT 'storage_providers'::text                                      AS origin_table,
    NULL::text                                                     AS origin_table_subset,
    storage_providers.name                                         AS label,
       storage_providers.id::character varying                        AS id,
       to_tsvector('german'::regconfig, storage_providers.name::text) AS searchable_element,
       storage_providers.name                                         AS search_text,
       usp.user_id,
       usp.permissions
FROM storage_providers
    CROSS JOIN v_user_system_permission usp
UNION ALL
SELECT 'presets'::text                                                           AS origin_table,
    NULL::text                                                                AS origin_table_subset,
    ((preset_version_with_details.title::text || ' (Version '::text) || preset_version_with_details.version) ||
    ')'::text                                                                 AS label,
    (preset_version_with_details.preset_key || ','::text) ||
    preset_version_with_details.version::character varying::text              AS id,
       to_tsvector('german'::regconfig, preset_version_with_details.title::text) AS searchable_element,
       preset_version_with_details.title                                         AS search_text,
       usp.user_id,
       usp.permissions
FROM preset_version_with_details
    CROSS JOIN v_user_system_permission usp
UNION ALL
SELECT 'secrets'::text                                      AS origin_table,
    NULL::text                                           AS origin_table_subset,
    secrets.name                                         AS label,
       secrets.key::character varying                       AS id,
       to_tsvector('german'::regconfig, secrets.name::text) AS searchable_element,
       secrets.name                                         AS search_text,
       usp.user_id,
       usp.permissions
FROM secrets
    CROSS JOIN v_user_system_permission usp
UNION ALL
SELECT 'themes'::text                                      AS origin_table,
    NULL::text                                          AS origin_table_subset,
    themes.name                                         AS label,
       themes.id::character varying                        AS id,
       to_tsvector('german'::regconfig, themes.name::text) AS searchable_element,
       themes.name                                         AS search_text,
       usp.user_id,
       usp.permissions
FROM themes
    CROSS JOIN v_user_system_permission usp
UNION ALL
SELECT 'code_lists'::text                                                           AS origin_table,
    NULL::text                                                                   AS origin_table_subset,
    code_lists.name                                                              AS label,
       code_lists.key                                                               AS id,
       to_tsvector('german'::regconfig, code_lists.name::text) ||
       to_tsvector('german'::regconfig, code_lists.key::text)                       AS searchable_element,
       TRIM(BOTH FROM (code_lists.name::text || ' '::text) || code_lists.key::text) AS search_text,
       usp.user_id,
       usp.permissions
FROM code_lists
         CROSS JOIN v_user_system_permission usp
UNION ALL
SELECT 'domain_roles'::text                                      AS origin_table,
    NULL::text                                                AS origin_table_subset,
    domain_roles.name                                         AS label,
       domain_roles.id::character varying                        AS id,
       to_tsvector('german'::regconfig, domain_roles.name::text) AS searchable_element,
       domain_roles.name                                         AS search_text,
       usp.user_id,
       usp.permissions
FROM domain_roles
    CROSS JOIN v_user_system_permission usp
UNION ALL
SELECT 'system_roles'::text                                      AS origin_table,
    NULL::text                                                AS origin_table_subset,
    system_roles.name                                         AS label,
       system_roles.id::character varying                        AS id,
       to_tsvector('german'::regconfig, system_roles.name::text) AS searchable_element,
       system_roles.name                                         AS search_text,
       usp.user_id,
       usp.permissions
FROM system_roles
    CROSS JOIN v_user_system_permission usp
UNION ALL
SELECT 'processes'::text                                                                   AS origin_table,
    NULL::text                                                                          AS origin_table_subset,
    ((p.internal_title::text || ' (Version '::text) || pv.process_version) || ')'::text AS label,
    (p.id::character varying::text || ','::text) || pv.process_version                  AS id,
       to_tsvector('german'::regconfig, p.internal_title::text)                            AS searchable_element,
       p.internal_title                                                                    AS search_text,
       usp.user_id,
       array_unique_union_agg(usp.permissions)                                             AS permissions
FROM process_versions pv
         JOIN processes p ON pv.process_id = p.id
         JOIN v_user_process_access_permissions usp ON usp.target_process_id = p.id
GROUP BY p.id, p.internal_title, pv.process_version, usp.user_id
UNION ALL
SELECT 'process_instances'::text                                                               AS origin_table,
    NULL::text                                                                              AS origin_table_subset,
    pi.case_number::character varying::text ||
       CASE
           WHEN pi.assigned_file_numbers = '{}'::character varying[] THEN ''::text
           ELSE (' ('::text || array_to_string(pi.assigned_file_numbers, ', '::text)) || ')'::text
END                                                                                 AS label,
       pi.id::character varying                                                                AS id,
       to_tsvector('german'::regconfig, pi.case_number::character varying::text) ||
       to_tsvector('german'::regconfig, array_to_string(pi.assigned_file_numbers, ', '::text)) AS searchable_element,
       concat_ws(' '::text, pi.case_number, array_to_string(pi.assigned_file_numbers, ', '::text),
                 compact_case_number_search_key(pi.case_number::text))                         AS search_text,
       upp.user_id,
       array_unique_union_agg(upp.permissions)                                                 AS permissions
FROM process_instances pi
         JOIN v_user_process_instance_access_permissions upp ON upp.target_process_instance_id = pi.id
GROUP BY pi.id, pi.case_number, pi.assigned_file_numbers, upp.user_id;
