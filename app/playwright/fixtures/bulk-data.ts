import type {AssignmentFixture} from './assignment';
import {requireModelKey, type DataModel} from './data-objects';
import {isolatedQuery as sql} from './isolation';

/**
 * Bulk data for lists that load several pages. The rows are written straight into the disposable test database,
 * carry the prefix of the current test and are removed with it.
 */

function requirePrefix(prefix: string) {
    if (!/^e2e-[a-f0-9]{12}$/.test(prefix)) throw new Error('Bulk test data requires the prefix of the current test.');
    return prefix;
}

function requireCount(count: number) {
    if (!Number.isSafeInteger(count) || count < 0 || count > 5000) throw new Error('Unexpected amount of bulk test data.');
    return count;
}

const padded = (index: string) => `lpad(${index}::text, 4, '0')`;

// Bind cleanup to the IDs returned by this insert as well as the unique test marker.
// A cached count or a prefix match alone cannot establish ownership.
function insertedIds(statement: string, count: number) {
    const ids = sql(statement + ' RETURNING id').split('\n').filter(Boolean);
    if (ids.length !== count || !ids.every(id => /^[1-9]\d*$/.test(id))) {
        throw new Error('Unexpected identifiers while preparing the disposable list.');
    }
    return ids.join(',') || 'NULL';
}

/** Top-level departments named `<prefix> Massen-OE 0001` and so on. */
export function seedDepartments(fixture: AssignmentFixture, count: number) {
    const prefix = requirePrefix(fixture.prefix);
    const ids = insertedIds(`INSERT INTO departments (name, depth, postal_address, technical_support_email, special_support_email, imprint, common_privacy, common_accessibility, created, updated)
         SELECT '${prefix} Massen-OE ' || ${padded('n')}, 0, 'Teststraße 1, 12345 Teststadt', '${prefix}@example.test', '${prefix}@example.test',
                'Testdaten', 'Testdaten', 'Testdaten', now(), now()
         FROM generate_series(1, ${requireCount(count)}) AS n`, count);
    fixture.deferCleanup(async () => {
        sql(`DELETE FROM departments d WHERE d.id IN (${ids}) AND d.name LIKE '${prefix} Massen-OE %'
             AND NOT EXISTS (SELECT 1 FROM processes WHERE department_id = d.id)`);
    });
}

/** Teams named `<prefix> Massen-Team 0001` and so on. A second call continues the numbering. */
export function seedTeams(fixture: AssignmentFixture, count: number) {
    const prefix = requirePrefix(fixture.prefix);
    const ids = insertedIds(`INSERT INTO teams (name)
         SELECT '${prefix} Massen-Team ' || lpad((n + (SELECT count(*) FROM teams WHERE name LIKE '${prefix} Massen-Team %'))::text, 4, '0')
         FROM generate_series(1, ${requireCount(count)}) AS n`, count);
    fixture.deferCleanup(async () => {
        sql(`DELETE FROM teams WHERE id IN (${ids}) AND name LIKE '${prefix} Massen-Team %'`);
    });
}

// These users only exist in the disposable database. Do not run directory synchronization
// alongside list scenarios. It would mark them as removed.
export function seedUsers(fixture: AssignmentFixture, count: number) {
    const prefix = requirePrefix(fixture.prefix);
    const ids = sql(`INSERT INTO users (id, email, first_name, last_name, enabled, verified)
         SELECT gen_random_uuid()::text, '${prefix}-m' || ${padded('n')} || '@example.test', 'Mitglied', '${prefix} ' || ${padded('n')}, true, true
         FROM generate_series(1, ${requireCount(count)}) AS n RETURNING id`).split('\n').filter(Boolean);
    if (ids.length !== count || !ids.every(id => /^[a-f0-9-]{36}$/.test(id))) throw new Error('Unexpected test account identifiers.');
    const owned = `id IN (${ids.map(id => `'${id}'`).join(',') || 'NULL'}) AND email LIKE '${prefix}-m%@example.test'`;
    fixture.deferCleanup(async () => {
        sql(`DELETE FROM users WHERE ${owned}`);
    });
    return owned;
}

export function seedMembers(fixture: AssignmentFixture, departmentId: number, count: number) {
    const prefix = requirePrefix(fixture.prefix);
    if (!Number.isSafeInteger(departmentId) || departmentId <= 0) throw new Error('Invalid department.');
    const owned = seedUsers(fixture, count);
    const department = `SELECT id FROM departments WHERE id = ${departmentId} AND name LIKE '${prefix} %'`;
    const ids = insertedIds(`INSERT INTO department_memberships (department_id, user_id)
        SELECT ${departmentId}, id FROM users WHERE ${owned} AND EXISTS (${department})`, count);
    fixture.deferCleanup(async () => {
        sql(`DELETE FROM department_memberships WHERE id IN (${ids}) AND department_id IN (${department})
              AND user_id IN (SELECT id FROM users WHERE ${owned})`);
    });
}

/** Data objects `Objekt 0001` and so on in a model of the test. A second call continues the numbering. */
export function seedDataObjects(fixture: AssignmentFixture, model: DataModel, count: number) {
    const key = requireModelKey(model, fixture);
    sql(`INSERT INTO data_object_items (schema_key, id, data)
         SELECT '${key}', gen_random_uuid()::text,
                jsonb_build_object('bezeichnung', 'Objekt ' || lpad((n + (SELECT count(*) FROM data_object_items WHERE schema_key = '${key}'))::text, 4, '0'))
         FROM generate_series(1, ${requireCount(count)}) AS n;`);
}

/** Copies of a model of the test, named `<prefix> Massen-Modell 0001` and so on. */
export function seedDataModels(fixture: AssignmentFixture, source: DataModel, count: number) {
    const prefix = requirePrefix(fixture.prefix);
    const key = requireModelKey(source, fixture);
    const copyKey = `qac${prefix.slice(4)}`;
    const keys = sql(`INSERT INTO data_object_schemas (key, name, description, id_gen, schema, display_fields)
         SELECT '${copyKey}' || ${padded('n')}, '${prefix} Massen-Modell ' || ${padded('n')}, description, id_gen, schema, display_fields
         FROM data_object_schemas, generate_series(1, ${requireCount(count)}) AS n WHERE key = '${key}' RETURNING key`).split('\n').filter(Boolean);
    if (keys.length !== count || !keys.every(key => new RegExp(`^${copyKey}[0-9]{4}$`).test(key))) {
        throw new Error('Unexpected data model keys.');
    }
    fixture.deferCleanup(async () => {
        const ids = keys.map(key => `'${key}'`).join(',') || 'NULL';
        sql(`DELETE FROM data_object_schemas WHERE key IN (${ids}) AND name LIKE '${prefix} Massen-Modell %'`);
    });
}

/**
 * Copies of a published process with a form, each with its own published version and form element. The copies are
 * named `<prefix> Massen-Formular 0001` and so on; a second call continues the numbering.
 */
export function seedPublishedForms(fixture: AssignmentFixture, source: {processId: number; slug: string}, count: number) {
    const prefix = requirePrefix(fixture.prefix);
    if (!Number.isSafeInteger(source.processId) || !new RegExp(`^${prefix}-[a-f0-9]{8}$`).test(source.slug)) throw new Error('The source form must belong to the current test.');
    const copies = (alias: string) => `${alias}.slug LIKE '${prefix}-massen-formular-%'`;
    let ids = 'NULL';
    fixture.deferCleanup(async () => {
        sql(`DELETE FROM process_nodes WHERE process_id IN (SELECT copy.id FROM processes AS copy WHERE copy.id IN (${ids}) AND ${copies('copy')});
             DELETE FROM process_versions WHERE process_id IN (SELECT copy.id FROM processes AS copy WHERE copy.id IN (${ids}) AND ${copies('copy')});
             DELETE FROM processes AS copy WHERE copy.id IN (${ids}) AND ${copies('copy')};`);
    });
    // Three statements, so that the triggers of each table see the rows of the statement before.
    ids = insertedIds(`INSERT INTO processes (internal_title, department_id, access_key, slug)
         SELECT '${prefix} Massen-Formular ' || numbered.number, original.department_id, gen_random_uuid(), '${prefix}-massen-formular-' || numbered.number
         FROM (SELECT lpad((n + (SELECT count(*) FROM processes AS copy WHERE ${copies('copy')}))::text, 4, '0') AS number
               FROM generate_series(1, ${requireCount(count)}) AS n) AS numbered,
              processes AS original
         WHERE original.id = ${source.processId} AND original.slug = '${source.slug}'`, count);
    sql(`INSERT INTO process_versions (process_id, process_version, status, public_title, case_number_type, case_number_template,
             legal_support_department_id, technical_support_department_id, imprint_department_id, privacy_department_id, accessibility_department_id)
         SELECT copy.id, 1, original.status, copy.internal_title, original.case_number_type, original.case_number_template,
             original.legal_support_department_id, original.technical_support_department_id, original.imprint_department_id,
             original.privacy_department_id, original.accessibility_department_id
         FROM processes AS copy, process_versions AS original
         WHERE copy.id IN (${ids}) AND ${copies('copy')} AND NOT EXISTS (SELECT 1 FROM process_versions AS existing WHERE existing.process_id = copy.id)
           AND original.process_id = ${source.processId} AND original.process_version = 1 AND original.status = 1;

         INSERT INTO process_nodes (process_id, process_version, name, description, data_key, process_node_definition_key,
             process_node_definition_version, configuration, output_mappings, deadlines)
         SELECT copy.id, 1, original.name, original.description, original.data_key, original.process_node_definition_key,
             original.process_node_definition_version,
             jsonb_set(original.configuration, '{formLayout,value,publicTitle}', to_jsonb(copy.internal_title)),
             original.output_mappings, original.deadlines
         FROM processes AS copy, process_nodes AS original
         WHERE copy.id IN (${ids}) AND ${copies('copy')} AND NOT EXISTS (SELECT 1 FROM process_nodes AS existing WHERE existing.process_id = copy.id)
           AND original.process_id = ${source.processId} AND original.process_version = 1
           AND original.process_node_definition_key = 'de.aivot.form.form';`);
}
