import {expect} from '@playwright/test';
import {end, freeTask, literal, manualStart, node, selection, type AssignmentFixture} from './assignment';
import {createDataModel, createDataObject, type DataObject} from './data-objects';

/** Runs a script in a real process instance and returns what it stored in the process data. */
export async function runScript(fixture: AssignmentFixture, expression: string) {
    const process = await fixture.create([
        manualStart(),
        node(2, 'skript', 'de.aivot.core.js', {js_code: literal(`({...$, ergebnis: ${expression}})`)}, 'Skript'),
        freeTask(3, 'work', literal([selection('user', fixture.user.id)])),
        end(4),
    ]);
    const run = await process.start();
    await run.waitForTask('skript', 'Completed');
    const next = await run.waitForTask('work', 'AwaitingStaff');
    return {run, result: next.processData.ergebnis as unknown};
}

export const retrieve = (item: Pick<DataObject, 'schemaKey' | 'id'>) => `_data_objects_v1.retrieve(${JSON.stringify(item.schemaKey)}, ${JSON.stringify(item.id)})`;

export async function cities(fixture: AssignmentFixture) {
    const model = await createDataModel(fixture);
    const muster = [await createDataObject(fixture, model, 'Musterstadt'), await createDataObject(fixture, model, 'Musterstadt')];
    const beispiel = await createDataObject(fixture, model, 'Beispielstadt');
    return {model, muster: muster.map(item => item.id).sort(), beispiel: beispiel.id, all: [...muster.map(item => item.id), beispiel.id].sort()};
}

export type Outcome = {treffer?: string[]; abgelehnt?: string};

/**
 * Runs a low-code step that calls `list` once per entry with the given arguments. The step stores what each call
 * returned: the IDs of the data objects, or the reason with which the call was rejected.
 */
export async function listInScript(fixture: AssignmentFixture, calls: Record<string, string>) {
    const entries = Object.entries(calls).map(([name, call]) => `${JSON.stringify(name)}: versuch(() => _data_objects_v1.list(${call}))`);
    const process = await fixture.create([
        manualStart(),
        node(2, 'skript', 'de.aivot.core.js', {js_code: literal(`
            const versuch = aufruf => {
                try {
                    return {treffer: aufruf().map(item => item.$id).sort()};
                } catch (fehler) {
                    return {abgelehnt: fehler.message};
                }
            };
            ({...$, ergebnis: {${entries.join(',\n')}}})`)}, 'Skript'),
        freeTask(3, 'work', literal([selection('user', fixture.user.id)])),
        end(4),
    ]);
    const run = await process.start();
    await run.waitForTask('skript', 'Completed');
    const result = (await run.waitForTask('work', 'AwaitingStaff')).processData.ergebnis as Record<string, Outcome>;
    expect((await run.events()).filter(event => event.level === 'Error')).toEqual([]);
    return result;
}
