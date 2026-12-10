-- Restoring a process version to an earlier state of its change history (Änderungsverlauf).
--
-- A restore never rewrites the history: it changes the live rows, and the recording triggers capture these changes
-- as a new change set that refers to the restored one (restored_from_change_set_id). A draft is restored in place;
-- for a published or revoked version, a new draft receives the earlier state. Settings of the process itself (title,
-- URL namespace, managing department) are never restored.

-- Same as in V1_5_0, additionally recording which change set a restore brought back.
create or replace function fun_record_process_change() returns trigger
    language plpgsql
as
$$
declare
    v_row             jsonb;
    v_process_id      integer;
    v_process_version integer;
    v_entity_key      varchar;
    v_changed_columns jsonb := '[]'::jsonb;
    v_change_set_id   uuid;
    v_actor_type      varchar;
begin
    if TG_OP = 'DELETE' then
        v_row := to_jsonb(OLD);
    else
        v_row := to_jsonb(NEW);
    end if;

    if TG_ARGV[0] = 'PROCESS' then
        v_process_id := (v_row ->> 'id')::integer;
        v_entity_key := v_row ->> 'id';
    elsif TG_ARGV[0] = 'VERSION' then
        v_process_id := (v_row ->> 'process_id')::integer;
        v_process_version := (v_row ->> 'process_version')::integer;
        v_entity_key := v_row ->> 'process_version';
    else
        v_process_id := (v_row ->> 'process_id')::integer;
        v_process_version := (v_row ->> 'process_version')::integer;
        v_entity_key := v_row ->> 'id';
    end if;

    -- Deleting a process deletes its history as well, so nothing is recorded for the rows cascading from it.
    if not exists(select 1 from processes where id = v_process_id) then
        return null;
    end if;

    if TG_OP = 'UPDATE' then
        select coalesce(jsonb_agg(new_values.key order by new_values.key), '[]'::jsonb)
        into v_changed_columns
        from jsonb_each(v_row) new_values
        where new_values.key <> all
              (array ['created', 'updated', 'lock_version', 'version_count', 'drafted_version', 'published_version'])
          and new_values.value is distinct from (to_jsonb(OLD) -> new_values.key);

        -- Timestamps, lock versions and version pointers are bookkeeping. Without this, every saved process element
        -- would also record its version, whose timestamp a trigger updates.
        if jsonb_array_length(v_changed_columns) = 0 then
            return null;
        end if;
    end if;

    v_change_set_id := nullif(current_setting('prosuna.change_set_id', true), '')::uuid;
    v_actor_type := nullif(current_setting('prosuna.actor_type', true), '');

    -- Writes that bypass the application's transaction hook still form one change set per transaction.
    if v_change_set_id is null then
        v_change_set_id := gen_random_uuid();
        v_actor_type := 'UNATTRIBUTED';
        perform set_config('prosuna.change_set_id', v_change_set_id::text, true);
        perform set_config('prosuna.actor_type', v_actor_type, true);
    end if;

    insert into process_changes (change_set_id, process_id, process_version, entity_type, entity_key, operation,
                                 changed_columns, row_data, actor_type, actor_id, request_route,
                                 restored_from_change_set_id)
    values (v_change_set_id,
            v_process_id,
            v_process_version,
            TG_ARGV[0],
            v_entity_key,
            TG_OP,
            v_changed_columns,
            v_row,
            coalesce(v_actor_type, 'UNATTRIBUTED'),
            nullif(current_setting('prosuna.actor_id', true), ''),
            left(nullif(current_setting('prosuna.request_route', true), ''), 255),
            nullif(current_setting('prosuna.restored_from_change_set_id', true), '')::uuid);

    return null;
end;
$$;

-- The number for a new version of a process. The history of a deleted version is kept, so its number is never given
-- out again: a new version with the same number would take over that history.
create function fun_next_process_version(p_process_id integer) returns integer
    language sql
    stable
as
$$
select greatest((select max(process_version) from process_versions where process_id = p_process_id),
                (select max(process_version) from process_changes where process_id = p_process_id),
                0) + 1;
$$;

-- A restore can give data keys and ports back to elements that have exchanged them since. It checks these unique
-- constraints only for the final state; everywhere else they stay checked per statement.
alter table process_nodes
    drop constraint process_nodes_process_id_process_version_data_key_key,
    add constraint process_nodes_process_id_process_version_data_key_key
        unique (process_id, process_version, data_key) deferrable initially immediate;
alter table process_edges
    drop constraint process_edges_from_node_id_via_port_key,
    add constraint process_edges_from_node_id_via_port_key
        unique (from_node_id, via_port) deferrable initially immediate;

-- The state of a process version after the history entry p_cut: per object its latest snapshot, without deleted
-- objects. Per row, the order of the entries is exact, because row locks serialize the writes to a row.
create function fun_process_version_state(p_process_id integer, p_process_version integer, p_cut bigint)
    returns table
            (
                entity_type varchar,
                entity_key  varchar,
                row_data    jsonb
            )
    language sql
    stable
as
$$
select latest.entity_type, latest.entity_key, latest.row_data
from (select distinct on (change.entity_type, change.entity_key) change.entity_type,
                                                                 change.entity_key,
                                                                 change.operation,
                                                                 change.row_data
      from process_changes change
      where change.process_id = p_process_id
        and change.process_version = p_process_version
        and change.id <= p_cut
      order by change.entity_type, change.entity_key, change.id desc) latest
where latest.operation <> 'DELETE';
$$;

-- Quoted list of the columns of p_table that a snapshot contains, without the excluded ones. Columns added after the
-- snapshot keep their current or default values.
create function fun_restorable_process_columns(p_table regclass, p_row jsonb, p_excluded text[]) returns text
    language sql
    stable
as
$$
select string_agg(quote_ident(attribute.attname), ', ' order by attribute.attnum)
from pg_attribute attribute
where attribute.attrelid = p_table
  and attribute.attnum > 0
  and not attribute.attisdropped
  and p_row ? attribute.attname
  and attribute.attname <> all (p_excluded);
$$;

-- A snapshot of a p_table row without its references to rows deleted since, e.g. a theme or a department. Writing them
-- back would fail; clearing them matches what the foreign key (on delete set null) did to the live row. Read from the
-- catalog, so foreign keys added later are covered as well.
create function fun_without_deleted_references(p_table regclass, p_row jsonb) returns jsonb
    language plpgsql
    stable
as
$$
declare
    v_reference record;
    v_exists    boolean;
    v_row       jsonb := p_row;
begin
    for v_reference in select source_column.attname::text      as source_column,
                              reference.confrelid::regclass    as target_table,
                              target_column.attname::text      as target_column
                       from pg_constraint reference
                                join pg_attribute source_column
                                     on source_column.attrelid = reference.conrelid
                                         and source_column.attnum = reference.conkey[1]
                                join pg_attribute target_column
                                     on target_column.attrelid = reference.confrelid
                                         and target_column.attnum = reference.confkey[1]
                       where reference.conrelid = p_table
                         and reference.contype = 'f'
                         and reference.confdeltype = 'n'
                         and cardinality(reference.conkey) = 1
        loop
            if v_row ->> v_reference.source_column is not null then
                execute format('select exists(select 1 from %s where %I = (select %I from jsonb_populate_record(null::%s, $1)))',
                               v_reference.target_table, v_reference.target_column, v_reference.source_column, p_table)
                    into v_exists
                    using v_row;
                if not v_exists then
                    v_row := jsonb_set(v_row, array [v_reference.source_column], 'null'::jsonb);
                end if;
            end if;
        end loop;

    return v_row;
end;
$$;

-- Restores the state of a process version after a change set of its history and returns the version that holds it:
-- the draft itself, or a new draft for a published or revoked version.
-- Errors: PC001 the change set does not belong to the version, PC002 the version did not exist yet at that point,
-- PC003 the process already has a draft.
create function fun_restore_process_version(p_process_id integer, p_process_version integer, p_change_set_id uuid)
    returns integer
    language plpgsql
as
$$
declare
    -- Never taken from a snapshot: bookkeeping, and the status of a version with its timestamps, which only
    -- publishing and revoking change.
    v_kept           text[] := array ['created', 'updated', 'lock_version', 'status', 'published', 'revoked'];
    v_cut            bigint;
    v_status         smallint;
    v_target_version integer;
    v_state          record;
    v_table          regclass;
    v_columns        text;
    v_live           jsonb;
    v_row            jsonb;
    v_new_id         integer;
    v_lock_version   bigint;
    v_node_ids       jsonb  := '{}'::jsonb;
begin
    select max(id)
    into v_cut
    from process_changes
    where process_id = p_process_id
      and change_set_id = p_change_set_id
      and (process_version = p_process_version or process_version is null);
    if v_cut is null then
        raise exception 'The change set % does not belong to version % of process %.',
            p_change_set_id, p_process_version, p_process_id using errcode = 'PC001';
    end if;

    drop table if exists pg_temp.restore_state;
    create temporary table restore_state on commit drop as
    select *
    from fun_process_version_state(p_process_id, p_process_version, v_cut);

    if not exists(select 1 from restore_state where entity_type = 'VERSION') then
        raise exception 'Version % of process % did not exist yet after the change set %.',
            p_process_version, p_process_id, p_change_set_id using errcode = 'PC002';
    end if;

    select status
    into v_status
    from process_versions
    where process_id = p_process_id
      and process_version = p_process_version;

    -- The changes of the restore refer to the restored change set.
    perform set_config('prosuna.restored_from_change_set_id', p_change_set_id::text, true);

    if v_status = 0 then
        v_target_version := p_process_version;

        -- Remove what was added after the change set. Deleting a process element also deletes its connections.
        delete
        from process_edges edge
        where edge.process_id = p_process_id
          and edge.process_version = v_target_version
          and not exists(select 1 from restore_state s where s.entity_type = 'EDGE' and s.entity_key = edge.id::varchar);
        delete
        from process_nodes node
        where node.process_id = p_process_id
          and node.process_version = v_target_version
          and not exists(select 1 from restore_state s where s.entity_type = 'NODE' and s.entity_key = node.id::varchar);
        delete
        from process_test_configs config
        where config.process_id = p_process_id
          and config.process_version = v_target_version
          and not exists(select 1
                         from restore_state s
                         where s.entity_type = 'TEST_CONFIG'
                           and s.entity_key = config.id::varchar);

        set constraints process_nodes_process_id_process_version_data_key_key, process_edges_from_node_id_via_port_key deferred;

        -- Update the remaining objects and bring back deleted ones with their original IDs. Process elements come
        -- before the connections that reference them.
        for v_state in select *
                       from restore_state
                       order by case entity_type when 'VERSION' then 0 when 'NODE' then 1 when 'TEST_CONFIG' then 2 else 3 end,
                                entity_key::integer
            loop
                v_table := case v_state.entity_type
                               when 'VERSION' then 'process_versions'::regclass
                               when 'NODE' then 'process_nodes'::regclass
                               when 'EDGE' then 'process_edges'::regclass
                               else 'process_test_configs'::regclass end;
                v_row := fun_without_deleted_references(v_table, v_state.row_data);

                if v_state.entity_type = 'VERSION' then
                    select to_jsonb(version)
                    into v_live
                    from process_versions version
                    where version.process_id = p_process_id
                      and version.process_version = v_target_version;
                else
                    execute format('select to_jsonb(live) from %s live where live.id = $1 and live.process_id = $2 and live.process_version = $3', v_table)
                        into v_live
                        using v_state.entity_key::integer, p_process_id, v_target_version;
                end if;

                if v_live is null then
                    -- Above every lock version the row had, so an editor that still shows it from before its
                    -- deletion reloads before saving.
                    select coalesce(max((change.row_data ->> 'lock_version')::bigint), 0) + 1
                    into v_lock_version
                    from process_changes change
                    where change.process_id = p_process_id
                      and change.entity_type = v_state.entity_type
                      and change.entity_key = v_state.entity_key;
                    v_columns := fun_restorable_process_columns(v_table, v_row, v_kept);
                    execute format('insert into %s (%s, lock_version) select %s, $2 from jsonb_populate_record(null::%s, $1)',
                                   v_table, v_columns, v_columns, v_table)
                        using v_row, v_lock_version;
                elsif fun_comparable_process_change_state(v_state.entity_type, v_live, v_row)
                    is distinct from fun_comparable_process_change_state(v_state.entity_type, v_row, v_row) then
                    v_columns := fun_restorable_process_columns(v_table, v_row,
                                                                v_kept || array ['id', 'process_id', 'process_version']);
                    -- A new lock version makes editors that still show the later state reload before saving.
                    if v_state.entity_type = 'VERSION' then
                        execute format('update process_versions set (%s) = (select %s from jsonb_populate_record(null::process_versions, $1)), lock_version = lock_version + 1 where process_id = $2 and process_version = $3',
                                       v_columns, v_columns)
                            using v_row, p_process_id, v_target_version;
                    else
                        execute format('update %s set (%s) = (select %s from jsonb_populate_record(null::%s, $1)), lock_version = lock_version + 1 where id = $2',
                                       v_table, v_columns, v_columns, v_table)
                            using v_row, v_state.entity_key::integer;
                    end if;
                end if;
            end loop;

        -- Checks the deferred constraints against the restored state now instead of at commit.
        set constraints process_nodes_process_id_process_version_data_key_key, process_edges_from_node_id_via_port_key immediate;
    else
        -- Published and revoked versions stay as they are; a new draft receives the earlier state.
        if exists(select 1 from process_versions where process_id = p_process_id and status = 0) then
            raise exception 'Process % already has a draft.', p_process_id using errcode = 'PC003';
        end if;

        v_target_version := fun_next_process_version(p_process_id);

        select fun_without_deleted_references('process_versions'::regclass, row_data)
        into v_row
        from restore_state
        where entity_type = 'VERSION';
        v_columns := fun_restorable_process_columns('process_versions'::regclass, v_row, v_kept || array ['process_id', 'process_version']);
        execute format('insert into process_versions (process_id, process_version, status, %s) select $2, $3, 0, %s from jsonb_populate_record(null::process_versions, $1)',
                       v_columns, v_columns)
            using v_row, p_process_id, v_target_version;

        -- Like creating a draft from a version (ProcessController.newVersionFromExisting): the current permission
        -- presets are copied, test profiles are not.
        insert into process_instance_access_control_presets (source_team_id, source_department_id, target_process_id,
                                                             target_process_version, permissions)
        select source_team_id, source_department_id, target_process_id, v_target_version, permissions
        from process_instance_access_control_presets
        where target_process_id = p_process_id
          and target_process_version = p_process_version;

        for v_state in select * from restore_state where entity_type = 'NODE' order by entity_key::integer
            loop
                v_row := fun_without_deleted_references('process_nodes'::regclass,
                                                        v_state.row_data || jsonb_build_object('process_version', v_target_version));
                v_columns := fun_restorable_process_columns('process_nodes'::regclass, v_row, v_kept || array ['id']);
                execute format('insert into process_nodes (%s) select %s from jsonb_populate_record(null::process_nodes, $1) returning id',
                               v_columns, v_columns)
                    into v_new_id
                    using v_row;
                v_node_ids := v_node_ids || jsonb_build_object(v_state.entity_key, v_new_id);
            end loop;

        for v_state in select * from restore_state where entity_type = 'EDGE' order by entity_key::integer
            loop
                v_row := fun_without_deleted_references('process_edges'::regclass, v_state.row_data || jsonb_build_object(
                        'process_version', v_target_version,
                        'from_node_id', v_node_ids -> (v_state.row_data ->> 'from_node_id'),
                        'to_node_id', v_node_ids -> (v_state.row_data ->> 'to_node_id')));
                v_columns := fun_restorable_process_columns('process_edges'::regclass, v_row, v_kept || array ['id']);
                execute format('insert into process_edges (%s) select %s from jsonb_populate_record(null::process_edges, $1)',
                               v_columns, v_columns)
                    using v_row;
            end loop;
    end if;

    return v_target_version;
end;
$$;
