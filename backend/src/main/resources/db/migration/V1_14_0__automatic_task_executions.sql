-- Slow automatic tasks run outside a database transaction in the status Executing (11).

-- The backend that runs such a task renews this timestamp. If it stays unchanged, the execution was interrupted.
alter table process_instance_tasks
    add column if not exists execution_heartbeat timestamp with time zone;

-- Statuses: Running, Paused, AwaitingPayment, AwaitingCustomer, InProgress, AwaitingStaff, Executing.
drop index if exists idx_process_instance_tasks_open_status;
create index idx_process_instance_tasks_open_status
    on process_instance_tasks (status)
    where (status = ANY (ARRAY[0, 1, 6, 7, 8, 9, 11]));
