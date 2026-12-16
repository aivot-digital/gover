-- Change history (Änderungsverlauf) of process models.
--
-- Database triggers record every row change of a process model as a full snapshot, so the history also covers
-- cascading deletes, the version bookkeeping triggers and every write path of the application. A later rollback
-- reconstructs earlier states from these snapshots. Entries can only be added; they disappear only together with
-- their process, which is the only way to finally delete a process (see the concept, "Versionen").

-- The previous process_changes table was never written by Prosuna itself, but its API allowed creating entries.
-- Keep such rows under a legacy name instead of dropping them.
do
$$
    begin
        if exists(select 1 from process_changes) then
            alter table process_changes rename to process_changes_legacy;
            alter index process_changes_pkey rename to process_changes_legacy_pkey;
            alter sequence process_changes_id_seq rename to process_changes_legacy_id_seq;
        else
            drop table process_changes;
        end if;
    end;
$$;

create table process_changes
(
    id                          bigserial
        primary key,
    -- Groups the entries of one user action. One request runs in several transactions, so this is not the
    -- transaction ID.
    change_set_id               uuid                                   not null,
    recorded_at                 timestamp with time zone default now() not null,
    process_id                  integer                                not null
        references processes
            on delete cascade,
    -- No foreign key: the history of a deleted draft stays available.
    process_version             integer,
    entity_type                 varchar(16)                            not null
        constraint process_changes_entity_type_check
            check (entity_type in ('PROCESS', 'VERSION', 'NODE', 'EDGE', 'TEST_CONFIG')),
    entity_key                  varchar(32)                            not null,
    operation                   varchar(16)                            not null
        constraint process_changes_operation_check
            check (operation in ('INSERT', 'UPDATE', 'DELETE', 'BASELINE')),
    changed_columns             jsonb                    default '[]'::jsonb not null,
    -- Full row after the change, or before it for deletions.
    row_data                    jsonb                                  not null,
    actor_type                  varchar(16)                            not null
        constraint process_changes_actor_type_check
            check (actor_type in ('USER', 'SYSTEM', 'UNATTRIBUTED')),
    -- No foreign key: system actors have no account, and accounts are only flagged as deleted.
    actor_id                    varchar(64),
    request_route               varchar(255),
    restored_from_change_set_id uuid,
    comment                     varchar(512)
);

create index process_changes_process_version_idx
    on process_changes (process_id, process_version, id);

create index process_changes_entity_idx
    on process_changes (process_id, entity_type, entity_key, id);

create index process_changes_change_set_idx
    on process_changes (change_set_id);

-- Records one row change of a process model table. TG_ARGV[0] is the entity type of the table.
-- The application sets the change set, actor and route per transaction with set_config (ProcessChangeContext).
create function fun_record_process_change() returns trigger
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
                                 changed_columns, row_data, actor_type, actor_id, request_route)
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
            left(nullif(current_setting('prosuna.request_route', true), ''), 255));

    return null;
end;
$$;

create trigger trg_record_process_change
    after insert or update or delete
    on processes
    for each row
execute function fun_record_process_change('PROCESS');

create trigger trg_record_process_change
    after insert or update or delete
    on process_versions
    for each row
execute function fun_record_process_change('VERSION');

create trigger trg_record_process_change
    after insert or update or delete
    on process_nodes
    for each row
execute function fun_record_process_change('NODE');

create trigger trg_record_process_change
    after insert or update or delete
    on process_edges
    for each row
execute function fun_record_process_change('EDGE');

create trigger trg_record_process_change
    after insert or update or delete
    on process_test_configs
    for each row
execute function fun_record_process_change('TEST_CONFIG');

-- Entries of the change history are never changed. They are only deleted together with their process.
create function fun_protect_process_changes() returns trigger
    language plpgsql
as
$$
begin
    if TG_OP = 'DELETE' then
        if not exists(select 1 from processes where id = OLD.process_id) then
            return OLD;
        end if;
    end if;

    raise exception 'The change history of processes cannot be modified (%).', TG_OP;
end;
$$;

create trigger trg_protect_process_changes
    before update or delete
    on process_changes
    for each row
execute function fun_protect_process_changes();

create trigger trg_protect_process_changes_truncate
    before truncate
    on process_changes
    for each statement
execute function fun_protect_process_changes();

-- Record the current state of every existing process once, so the history and later rollbacks start from a complete
-- state. Each process gets its own change set.
with change_sets as (select id as process_id, gen_random_uuid() as change_set_id
                     from processes),
     baseline as (select p.id as process_id, null::integer as process_version, 'PROCESS' as entity_type,
                         p.id::text as entity_key, to_jsonb(p) as row_data, 1 as sort_group, p.id::bigint as sort_key
                  from processes p
                  union all
                  select v.process_id, v.process_version, 'VERSION', v.process_version::text, to_jsonb(v), 2,
                         v.process_version
                  from process_versions v
                  union all
                  select n.process_id, n.process_version, 'NODE', n.id::text, to_jsonb(n), 3, n.id
                  from process_nodes n
                  union all
                  select e.process_id, e.process_version, 'EDGE', e.id::text, to_jsonb(e), 4, e.id
                  from process_edges e
                  union all
                  select t.process_id, t.process_version, 'TEST_CONFIG', t.id::text, to_jsonb(t), 5, t.id
                  from process_test_configs t)
insert
into process_changes (change_set_id, process_id, process_version, entity_type, entity_key, operation, row_data,
                      actor_type, actor_id)
select change_sets.change_set_id,
       baseline.process_id,
       baseline.process_version,
       baseline.entity_type,
       baseline.entity_key,
       'BASELINE',
       baseline.row_data,
       'SYSTEM',
       'migration'
from baseline
         join change_sets using (process_id)
order by baseline.process_id, baseline.sort_group, baseline.sort_key;
