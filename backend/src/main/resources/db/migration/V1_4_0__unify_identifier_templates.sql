-- Case numbers used %Y for two digits and %YYY for four. Match complete year tokens
-- so templates already written with %YY or %YYYY are safe on a repeated run.
-- Bump the optimistic lock on rewritten rows so a stale edit cannot restore the old template.
UPDATE process_versions
SET case_number_template = regexp_replace(
        regexp_replace(case_number_template, '%YYY(?!Y)', '%YYYY', 'g'),
        '%Y(?!Y)', '%YY', 'g'
    ),
    lock_version = lock_version + 1
WHERE case_number_type = 'TEMPLATE'
  AND case_number_template ~ '%(?:YYY|Y)(?!Y)'
  AND case_number_template !~ '%Y{5,}';

DO $$
DECLARE
    skipped_versions text[];
    skipped_models text[];
BEGIN
    -- The current syntax cannot express a literal Y immediately following a year token.
    SELECT array_agg(format('%s/%s', process_id, process_version) ORDER BY process_id, process_version)
    INTO skipped_versions
    FROM process_versions
    WHERE case_number_type = 'TEMPLATE'
      AND case_number_template ~ '%Y{5,}';

    IF skipped_versions IS NOT NULL THEN
        RAISE WARNING 'Case number templates with adjacent literal Y characters require manual conversion for process versions: %',
            skipped_versions;
    END IF;

    -- Data object templates used %Y for four digits. Raise the old padding widths
    -- of 1–3 to 4. Existing data object IDs stay in place and still count.
    WITH converted AS (
        SELECT key,
               regexp_replace(
                       regexp_replace(replace(id_gen, '%Y', '%YYYY'), '%I[1-3]', '%I(4)'),
                       '%I([4-9])', '%I(\1)'
               ) AS template
        FROM data_object_schemas
        WHERE id_gen ~ '%I[1-9]'
    ),
    migrated AS (
        UPDATE data_object_schemas AS schema
        SET id_gen = converted.template,
            lock_version = schema.lock_version + 1
        FROM converted
        WHERE schema.key = converted.key
          AND converted.template ~ '^(?:[A-Za-z0-9._~-]|%YYYY(?!Y)|%M|%D)*%I\([4-9]\)(?:[A-Za-z0-9._~-]|%YYYY(?!Y)|%M|%D)*$'
          AND char_length(converted.template) <= 64
          AND char_length(replace(converted.template, '%YYYY', '0000')) - char_length('%I(4)')
                + substring(converted.template FROM '%I\(([4-9])\)')::integer <= 64
        RETURNING schema.key
    )
    SELECT array_agg(converted.key ORDER BY converted.key)
    INTO skipped_models
    FROM converted
    WHERE NOT EXISTS (SELECT 1 FROM migrated WHERE migrated.key = converted.key);

    IF skipped_models IS NOT NULL THEN
        RAISE WARNING 'ID templates could not be migrated within the supported syntax and length limits for data models: %',
            skipped_models;
    END IF;
END $$;
