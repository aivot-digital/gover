alter table process_work_requests
    add column handoff_delivery_failures integer not null default 0,
    add constraint process_work_requests_handoff_delivery_failures_check
        check (handoff_delivery_failures >= 0 and (kind = 4 or handoff_delivery_failures = 0));
