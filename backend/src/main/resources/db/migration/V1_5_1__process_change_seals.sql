-- Hash chain (Hash-Kette) over the change history of process models, so changes made directly in the database are
-- detected. ProcessChangeIntegrityService seals new entries asynchronously in a single job: chaining them inside the
-- recording trigger would queue every save of a process behind one row and fail concurrent saves under REPEATABLE READ.
--
-- Limit: a database superuser can always rewrite data. Through the application nobody can change entries, and the
-- checks below detect changes made directly in the database, unless the whole chain is recomputed.

-- Entries waiting for their seal. A work queue, not part of the evidence: an entry missing from it stays unsealed,
-- which the check reports.
create table process_change_seal_queue
(
    change_id bigint
        primary key
        references process_changes
            on delete cascade
);

create table process_change_seals
(
    -- No foreign key to process_changes: a seal whose entry was deleted directly in the database must remain, so the
    -- check can report the missing entry.
    change_id    bigint
        primary key,
    process_id   integer                                not null
        references processes
            on delete cascade,
    chain_seq    bigint                                 not null,
    content_hash bytea                                  not null,
    -- Null for the first seal of a process.
    prev_hash    bytea,
    hash         bytea                                  not null,
    sealed_at    timestamp with time zone default now() not null,
    constraint process_change_seals_chain_unique
        unique (process_id, chain_seq)
);

-- Seals are protected like the entries: they disappear only together with their process.
create trigger trg_protect_process_change_seals
    before update or delete
    on process_change_seals
    for each row
execute function fun_protect_process_changes();

create trigger trg_protect_process_change_seals_truncate
    before truncate
    on process_change_seals
    for each statement
execute function fun_protect_process_changes();

create function fun_queue_process_change_seal() returns trigger
    language plpgsql
as
$$
begin
    insert into process_change_seal_queue (change_id) values (NEW.id);
    return null;
end;
$$;

create trigger trg_queue_process_change_seal
    after insert
    on process_changes
    for each row
execute function fun_queue_process_change_seal();

-- Entries recorded before this migration, including the baseline.
insert into process_change_seal_queue (change_id)
select id
from process_changes;

-- Hash over every field of an entry. The text of jsonb is canonical (sorted keys, fixed formatting), and the timestamp
-- is rendered in UTC, so the hash does not depend on the session that computes it.
create function fun_process_change_content_hash(p_change process_changes) returns bytea
    language sql
    stable
as
$$
select sha256(convert_to(jsonb_build_object(
                                 'id', p_change.id,
                                 'change_set_id', p_change.change_set_id,
                                 'recorded_at',
                                 to_char(p_change.recorded_at at time zone 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.US"Z"'),
                                 'process_id', p_change.process_id,
                                 'process_version', p_change.process_version,
                                 'entity_type', p_change.entity_type,
                                 'entity_key', p_change.entity_key,
                                 'operation', p_change.operation,
                                 'changed_columns', p_change.changed_columns,
                                 'row_data', p_change.row_data,
                                 'actor_type', p_change.actor_type,
                                 'actor_id', p_change.actor_id,
                                 'request_route', p_change.request_route,
                                 'restored_from_change_set_id', p_change.restored_from_change_set_id,
                                 'comment', p_change.comment
                         )::text, 'UTF8'));
$$;

-- Seals up to p_limit queued entries and returns how many it sealed. Each process has its own chain, ordered by the
-- time of sealing. Run it at READ COMMITTED: it reads the last seal after taking the lock.
create function fun_seal_process_changes(p_limit integer) returns integer
    language plpgsql
as
$$
declare
    v_change       process_changes;
    v_last_seq     bigint;
    v_last_hash    bytea;
    v_content_hash bytea;
    v_count        integer := 0;
begin
    -- Only one sealer may extend the chains at a time, also across several backend instances.
    if not pg_try_advisory_xact_lock(hashtext('prosuna.process_change_seals')) then
        return 0;
    end if;

    for v_change in select change.*
                    from process_change_seal_queue queue
                             join process_changes change on change.id = queue.change_id
                    order by queue.change_id
                    limit p_limit
        loop
            select chain_seq, hash
            into v_last_seq, v_last_hash
            from process_change_seals
            where process_id = v_change.process_id
            order by chain_seq desc
            limit 1;

            v_content_hash := fun_process_change_content_hash(v_change);

            insert into process_change_seals (change_id, process_id, chain_seq, content_hash, prev_hash, hash)
            values (v_change.id,
                    v_change.process_id,
                    coalesce(v_last_seq, 0) + 1,
                    v_content_hash,
                    v_last_hash,
                    sha256(coalesce(v_last_hash, ''::bytea) || v_content_hash));

            delete from process_change_seal_queue where change_id = v_change.id;
            v_count := v_count + 1;
        end loop;

    return v_count;
end;
$$;

-- Brings a recorded or a live row into a comparable form. Timestamps are rendered in the session time zone through the
-- row type of the table, and only the columns of the recorded snapshot count, so columns added later are no unrecorded
-- changes. The bookkeeping columns are the ones fun_record_process_change ignores.
create function fun_comparable_process_change_state(p_entity_type varchar, p_state jsonb, p_recorded jsonb) returns jsonb
    language sql
    stable
as
$$
select coalesce(jsonb_object_agg(normalized.key, normalized.value), '{}'::jsonb)
from jsonb_each(case p_entity_type
                    when 'PROCESS' then to_jsonb(jsonb_populate_record(null::processes, p_state))
                    when 'VERSION' then to_jsonb(jsonb_populate_record(null::process_versions, p_state))
                    when 'NODE' then to_jsonb(jsonb_populate_record(null::process_nodes, p_state))
                    when 'EDGE' then to_jsonb(jsonb_populate_record(null::process_edges, p_state))
                    when 'TEST_CONFIG' then to_jsonb(jsonb_populate_record(null::process_test_configs, p_state))
    end) normalized
where p_recorded ? normalized.key
  and normalized.key <> all
      (array ['created', 'updated', 'lock_version', 'version_count', 'drafted_version', 'published_version']);
$$;

-- Lists every integrity problem of the change history, for one process or for all (p_process_id null):
-- broken hash chains, changed, missing or unsealed entries, and live rows that differ from the state the history
-- reconstructs. Entries younger than p_unsealed_grace may still wait for their seal.
create function fun_find_process_change_problems(p_process_id integer, p_unsealed_grace interval)
    returns table
            (
                process_id  integer,
                change_id   bigint,
                entity_type varchar,
                entity_key  varchar,
                problem     varchar
            )
    language sql
    stable
as
$$
with seals as (select seal.*,
                      row_number() over chain as expected_seq,
                      lag(seal.hash) over chain as expected_prev_hash
               from process_change_seals seal
               where p_process_id is null
                  or seal.process_id = p_process_id
               window chain as (partition by seal.process_id order by seal.chain_seq)),
     latest as (select distinct on (change.process_id, change.entity_type, change.entity_key) change.process_id,
                                                                                               change.entity_type,
                                                                                               change.entity_key,
                                                                                               change.operation,
                                                                                               change.row_data
                from process_changes change
                where p_process_id is null
                   or change.process_id = p_process_id
                order by change.process_id, change.entity_type, change.entity_key, change.id desc),
     recorded as (select *
                  from latest
                  where operation <> 'DELETE'),
     live as (select p.id as process_id, 'PROCESS'::varchar as entity_type, p.id::varchar as entity_key, to_jsonb(p) as state
              from processes p
              where p_process_id is null
                 or p.id = p_process_id
              union all
              select v.process_id, 'VERSION', v.process_version::varchar, to_jsonb(v)
              from process_versions v
              where p_process_id is null
                 or v.process_id = p_process_id
              union all
              select n.process_id, 'NODE', n.id::varchar, to_jsonb(n)
              from process_nodes n
              where p_process_id is null
                 or n.process_id = p_process_id
              union all
              select e.process_id, 'EDGE', e.id::varchar, to_jsonb(e)
              from process_edges e
              where p_process_id is null
                 or e.process_id = p_process_id
              union all
              select t.process_id, 'TEST_CONFIG', t.id::varchar, to_jsonb(t)
              from process_test_configs t
              where p_process_id is null
                 or t.process_id = p_process_id)
select seal.process_id, seal.change_id, null::varchar, null::varchar, 'SEAL_SEQUENCE_GAP'::varchar
from seals seal
where seal.chain_seq <> seal.expected_seq
union all
select seal.process_id, seal.change_id, null, null, 'SEAL_LINK_BROKEN'
from seals seal
where seal.prev_hash is distinct from seal.expected_prev_hash
union all
select seal.process_id, seal.change_id, null, null, 'SEAL_HASH_INVALID'
from seals seal
where seal.hash <> sha256(coalesce(seal.prev_hash, ''::bytea) || seal.content_hash)
union all
select seal.process_id, seal.change_id, null, null, 'ENTRY_MISSING'
from seals seal
where not exists(select 1 from process_changes change where change.id = seal.change_id)
union all
select seal.process_id, change.id, change.entity_type, change.entity_key, 'ENTRY_CHANGED'
from seals seal
         join process_changes change on change.id = seal.change_id
where seal.content_hash <> fun_process_change_content_hash(change)
union all
select change.process_id, change.id, change.entity_type, change.entity_key, 'ENTRY_NOT_SEALED'
from process_changes change
where (p_process_id is null or change.process_id = p_process_id)
  and change.recorded_at < now() - p_unsealed_grace
  and not exists(select 1 from process_change_seals seal where seal.change_id = change.id)
union all
select coalesce(live.process_id, recorded.process_id),
       null,
       coalesce(live.entity_type, recorded.entity_type),
       coalesce(live.entity_key, recorded.entity_key),
       case
           when recorded.row_data is null then 'STATE_NOT_RECORDED'
           when live.state is null then 'DELETION_NOT_RECORDED'
           else 'CHANGE_NOT_RECORDED'
           end
from live
         full join recorded
                   on recorded.process_id = live.process_id
                       and recorded.entity_type = live.entity_type
                       and recorded.entity_key = live.entity_key
where recorded.row_data is null
   or live.state is null
   or fun_comparable_process_change_state(live.entity_type, live.state, recorded.row_data)
    is distinct from fun_comparable_process_change_state(recorded.entity_type, recorded.row_data, recorded.row_data);
$$;
