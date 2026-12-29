import {expect} from '@playwright/test';
import {test} from '../../fixtures/administration';
import {createDataModel, createDataObject, deleteDataObject} from '../../fixtures/data-objects';
import {retrieve, runScript} from '../../fixtures/data-object-scripts';
import {isolatedQuery as sql} from '../../fixtures/isolation';

test('a script can retrieve a retained object but cannot read a deleted row', {tag: ['@requires-auth', '@writes', '@isolated', '@database']}, async ({fixture}) => {
    await test.step('Read two objects, delete one, check its reserved identifier and retry the script', async () => {
        const model = await createDataModel(fixture);
        const kept = await createDataObject(fixture, model, 'Bleibt bestehen');
        const removed = await createDataObject(fixture, model, 'Wird gelöscht');

        const before = await runScript(fixture, `({behalten: ${retrieve(kept)}, geloescht: ${retrieve(removed)}})`);
        expect(before.result).toMatchObject({
            behalten: {$id: kept.id, bezeichnung: 'Bleibt bestehen'}, geloescht: {$id: removed.id, bezeichnung: 'Wird gelöscht'},
        });

        await deleteDataObject(fixture, removed);
        // The row stays in the database to keep its identifier reserved, which is why the script could still read it.
        expect(sql(`SELECT count(*) FROM data_object_items WHERE schema_key = '${model.key}' AND id = '${removed.id}' AND deleted IS NOT NULL`)).toBe('1');

        const after = await runScript(fixture, `({behalten: ${retrieve(kept)}, geloescht: ${retrieve(removed)}})`);
        expect(after.result).toMatchObject({behalten: {$id: kept.id, bezeichnung: 'Bleibt bestehen'}});
        expect((after.result as {geloescht: unknown}).geloescht ?? null, 'The deleted data object is treated as missing').toBeNull();
        expect((await after.run.events()).filter(event => event.level === 'Error')).toEqual([]);
    });
});

test('a script cannot update the stored value of a deleted data object', {tag: ['@requires-auth', '@writes', '@isolated', '@database']}, async ({fixture}) => {
    await test.step('Try to rename a deleted object and check that its stored value stays unchanged', async () => {
        const model = await createDataModel(fixture);
        const removed = await createDataObject(fixture, model, 'Wird gelöscht');
        await deleteDataObject(fixture, removed);

        const {result} = await runScript(fixture, `_data_objects_v1.update(${JSON.stringify(model.key)}, ${JSON.stringify(removed.id)}, {bezeichnung: 'Wiederbelebt'})`);
        expect(result ?? null).toBeNull();
        expect(sql(`SELECT data->>'bezeichnung' FROM data_object_items WHERE schema_key = '${model.key}' AND id = '${removed.id}' AND deleted IS NOT NULL`)).toBe('Wird gelöscht');
    });
});
