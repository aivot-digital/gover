-- Set while the status of a payment is stored but the task has not been notified of it, so the notification is repeated.
alter table payment_transactions
    add column notification_pending boolean not null default false;

create index idx_payment_transactions_notification_pending
    on payment_transactions (key)
    where notification_pending;
