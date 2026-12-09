-- ===== File number counters =====

-- Keeps the last counter value issued per file number series, so the next number never repeats one that was issued
-- to a process instance deleted since. The series is the rendered template with its counter placeholder, for example
-- AZ-2026-%I(4), or %I for serial file numbers.
create table file_number_counters
(
    series     varchar(128) not null
        primary key,
    last_value bigint       not null
);
