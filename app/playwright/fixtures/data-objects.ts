import {randomUUID} from 'node:crypto';
import {expect} from '@playwright/test';
import type {AssignmentFixture} from './assignment';

export interface DataModel {key: string; name: string}
export interface DataObject {id: string; schemaKey: string; data: Record<string, unknown>}

const models = new WeakMap<DataModel, AssignmentFixture>();
const created = new WeakMap<DataObject, {fixture: AssignmentFixture; path: string}>();

const textField = (id: string, label: string) => ({type: 15, id, label, weight: 12, required: false});

/** A data model with the single text field `bezeichnung`. Its data objects are removed together with the model. */
export async function createDataModel(fixture: AssignmentFixture, idGen: '__UUID__' | '__SERIAL__' = '__UUID__'): Promise<DataModel> {
    const key = `qa${randomUUID().replaceAll('-', '').slice(0, 14)}`;
    const name = `${fixture.prefix} Datenmodell ${key.slice(-4)}`;
    const model = await fixture.api.post<DataModel>('/api/data-objects/', {
        key, name, description: 'E2E-Datenmodell', idGen,
        schema: {type: 3, id: 'wurzel', name: 'wurzel', weight: 12, children: [textField('bezeichnung', 'Bezeichnung')]},
        displayFields: ['bezeichnung'],
    });
    fixture.deferCleanup(async () => {
        const path = `/api/data-objects/${key}/`;
        const response = await fixture.api.response('GET', path);
        try {
            if (response.status() === 404) return;
            expect(response.ok(), 'Verify the data model before cleanup').toBe(true);
            expect(await response.json()).toMatchObject({key, name});
        } finally {
            await response.dispose();
        }
        await fixture.api.delete(path);
    });
    expect(model).toMatchObject({key, name});
    models.set(model, fixture);
    return model;
}

export async function createDataObject(fixture: AssignmentFixture, model: DataModel, bezeichnung: string) {
    const schemaKey = requireModelKey(model, fixture);
    const item = await fixture.api.post<DataObject>(`/api/data-objects/${schemaKey}/items/`, {id: '', schemaKey, data: {bezeichnung}});
    expect(item.schemaKey).toBe(schemaKey);
    expect(item.id).toMatch(/^[a-zA-Z0-9-]+$/);
    created.set(item, {fixture, path: `/api/data-objects/${schemaKey}/items/${item.id}/`});
    return item;
}

export async function deleteDataObject(fixture: AssignmentFixture, item: DataObject) {
    const owner = created.get(item);
    if (owner?.fixture !== fixture || owner.path !== `/api/data-objects/${item.schemaKey}/items/${item.id}/`) {
        throw new Error('Expected a data object created by the current test.');
    }
    await fixture.api.delete(owner.path);
    created.delete(item);
}

export function requireModelKey(model: DataModel, owner: AssignmentFixture) {
    if (models.get(model) !== owner || !/^qa[a-f0-9]{14}$/.test(model.key)) {
        throw new Error('Data objects require a data model of the current test.');
    }
    return model.key;
}
