alter table process_work_requests
    add column handoff_invitation jsonb,
    drop constraint process_work_requests_kind_check,
    add constraint process_work_requests_kind_check
        check (kind = ANY (ARRAY[0, 1, 2, 3, 4])),
    add constraint process_work_requests_handoff_invitation_check
        check ((kind = 4) = (handoff_invitation is not null));
