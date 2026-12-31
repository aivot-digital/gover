import {expect} from '@playwright/test';
import {test} from '../../fixtures/administration';
import {createDataModel, createDataObject, deleteDataObject, type DataObject} from '../../fixtures/data-objects';
import {retrieve, runScript} from '../../fixtures/data-object-scripts';

test('scripts and the object list agree when an object is deleted', {tag: ['@requires-auth', '@writes']}, async ({fixture}) => {
    await test.step('Compare the lookup and list results for a retained, deleted and unknown object', async () => {
        const model = await createDataModel(fixture);
        const kept = await createDataObject(fixture, model, 'Bleibt bestehen');
        const removed = await createDataObject(fixture, model, 'Wird gelöscht');
        await deleteDataObject(fixture, removed);

        const {result} = await runScript(fixture, `({
            einzeln: ${retrieve(removed)},
            unbekannt: ${retrieve({schemaKey: model.key, id: 'gibt-es-nicht'})},
            liste: _data_objects_v1.list(${JSON.stringify(model.key)}, null).map(item => item.$id),
        })`);
        const values = result as {einzeln: unknown; unbekannt: unknown; liste: string[]};
        expect(values.einzeln ?? null).toBeNull();
        expect(values.unbekannt ?? null, 'A deleted object and one that never existed look the same').toBeNull();
        expect(values.liste).toEqual([kept.id]);

        expect((await fixture.api.response('GET', `/api/data-objects/${model.key}/items/${removed.id}/`)).status()).toBe(404);
        const listed = await fixture.api.all<DataObject>(`/api/data-objects/${model.key}/items/`);
        expect(listed.map(item => item.id)).toEqual([kept.id]);
    });
});

test('a deleted sequential number stays reserved and unreadable', {tag: ['@requires-auth', '@writes']}, async ({fixture}) => {
    await test.step('Delete the second object, add another and look up numbers one through three', async () => {
        const model = await createDataModel(fixture, '__SERIAL__');
        const first = await createDataObject(fixture, model, 'Erstes');
        const second = await createDataObject(fixture, model, 'Zweites');
        await deleteDataObject(fixture, second);
        const third = await createDataObject(fixture, model, 'Drittes');
        expect([first.id, second.id, third.id]).toEqual(['1', '2', '3']);

        const {result} = await runScript(fixture, `[1, 2, 3].map(id => ${`_data_objects_v1.retrieve(${JSON.stringify(model.key)}, String(id))`}).map(item => item == null ? null : item.bezeichnung)`);
        expect(result).toEqual(['Erstes', null, 'Drittes']);
    });
});
