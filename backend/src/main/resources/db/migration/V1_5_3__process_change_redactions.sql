-- Recorded removal of a secret from the change history (Änderungsverlauf), e.g. a key pasted into a process element.
-- Operators run fun_redact_process_change_text in the database; Prosuna offers no UI or endpoint for it.
--
-- A removal replaces the secret in the stored entries and records who removed it, when and why, together with the
-- content hashes before and after. The seals stay unchanged, so the integrity check can still prove that an entry
-- changed only through recorded removals.

create table process_change_redactions
(
    id                    bigserial
        primary key,
    -- No foreign key to process_changes, like the seals: the record is evidence of its own.
    change_id             bigint                                         not null,
    process_id            integer                                        not null
        references processes
            on delete cascade,
    reason                varchar(512)                                   not null,
    redacted_by           varchar(128)             default session_user not null,
    redacted_at           timestamp with time zone default now()        not null,
    previous_content_hash bytea                                          not null,
    content_hash          bytea                                          not null
);

create index process_change_redactions_change_idx
    on process_change_redactions (change_id, id);

-- Same as in V1_5_0, additionally letting fun_redact_process_change_text replace the data of an entry.
create or replace function fun_protect_process_changes() returns trigger
    language plpgsql
as
$$
begin
    if TG_OP = 'DELETE' then
        if not exists(select 1 from processes where id = OLD.process_id) then
            return OLD;
        end if;
    end if;

    -- Only the redaction function sets this setting, and only the data of the entry may change.
    if TG_OP = 'UPDATE'
        and TG_TABLE_NAME = 'process_changes'
        and current_setting('prosuna.process_change_redaction', true) = 'true'
        and (to_jsonb(NEW) - 'row_data') = (to_jsonb(OLD) - 'row_data') then
        return NEW;
    end if;

    raise exception 'The change history of processes cannot be modified (%).', TG_OP;
end;
$$;

create trigger trg_protect_process_change_redactions
    before update or delete
    on process_change_redactions
    for each row
execute function fun_protect_process_changes();

create trigger trg_protect_process_change_redactions_truncate
    before truncate
    on process_change_redactions
    for each statement
execute function fun_protect_process_changes();

-- Replaces every occurrence of p_text in the data of all history entries with [entfernt] and records each removal.
-- Returns the number of changed entries. Only sealed entries can be changed, so the seals still cover the original
-- content.
create function fun_redact_process_change_text(p_text text, p_reason text) returns integer
    language plpgsql
as
$$
declare
    -- Occurrences inside the stored JSON are escaped like a JSON string.
    v_escaped  text := substr(to_jsonb(p_text)::text, 2, length(to_jsonb(p_text)::text) - 2);
    v_change   process_changes;
    v_previous bytea;
    v_count    integer := 0;
begin
    -- A short value would match unrelated text in many entries.
    if p_text is null or length(p_text) < 8 then
        raise exception 'The text to remove must have at least 8 characters.';
    end if;
    if p_reason is null or length(trim(p_reason)) = 0 then
        raise exception 'A reason for the removal is required.';
    end if;

    if exists(select 1
              from process_changes change
              where strpos(change.row_data::text, v_escaped) > 0
                and not exists(select 1 from process_change_seals seal where seal.change_id = change.id)) then
        raise exception 'Some entries containing the text are not sealed yet. Retry in a minute.';
    end if;

    for v_change in select *
                    from process_changes
                    where strpos(row_data::text, v_escaped) > 0
                    order by id
                    for update
        loop
            v_previous := fun_process_change_content_hash(v_change);

            perform set_config('prosuna.process_change_redaction', 'true', true);
            update process_changes
            set row_data = replace(row_data::text, v_escaped, '[entfernt]')::jsonb
            where id = v_change.id;
            perform set_config('prosuna.process_change_redaction', '', true);

            insert into process_change_redactions (change_id, process_id, reason, previous_content_hash, content_hash)
            select change.id, change.process_id, p_reason, v_previous, fun_process_change_content_hash(change)
            from process_changes change
            where change.id = v_change.id;

            v_count := v_count + 1;
        end loop;

    return v_count;
end;
$$;

-- Same as in V1_5_1, except that an entry may differ from its seal through an unbroken chain of recorded removals:
-- the first removal starts from the sealed content hash, each further one from the previous result, and the last one
-- ends at the current content.
create or replace function fun_find_process_change_problems(p_process_id integer, p_unsealed_grace interval)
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
     redactions as (select redaction.*,
                           coalesce(lag(redaction.content_hash) over removals, seal.content_hash) as expected_previous_hash,
                           row_number() over (partition by redaction.change_id order by redaction.id desc) as reverse_order
                    from process_change_redactions redaction
                             left join process_change_seals seal on seal.change_id = redaction.change_id
                    where p_process_id is null
                       or redaction.process_id = p_process_id
                    window removals as (partition by redaction.change_id order by redaction.id)),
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
select redaction.process_id, redaction.change_id, null, null, 'REDACTION_LINK_BROKEN'
from redactions redaction
where redaction.previous_content_hash is distinct from redaction.expected_previous_hash
union all
select seal.process_id, change.id, change.entity_type, change.entity_key, 'ENTRY_CHANGED'
from seals seal
         join process_changes change on change.id = seal.change_id
         left join redactions last_redaction
                   on last_redaction.change_id = change.id and last_redaction.reverse_order = 1
where coalesce(last_redaction.content_hash, seal.content_hash) <> fun_process_change_content_hash(change)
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
