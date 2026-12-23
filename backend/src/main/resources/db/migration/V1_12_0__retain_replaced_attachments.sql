-- Attachments that were handed over to another party stay available for traceability after an upload field stops
-- referencing them. They are hidden like all removed attachments, but the end of their task does not delete them.
alter table process_instance_attachments
    add column retained boolean not null default false;
