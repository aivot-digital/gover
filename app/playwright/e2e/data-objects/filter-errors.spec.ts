import {expect} from '@playwright/test';
import {openStaff, test} from '../../fixtures/administration';
import {end, freeTask, literal, manualStart, node, selection} from '../../fixtures/assignment';
import {cities} from '../../fixtures/data-object-scripts';
import {checkStep, press} from '../../reporting/scenario';

const example = '[{path: "ort", operator: "eq", value: "Musterstadt"}]';
const noList = (received: string) => `Die Feldfilter müssen als Liste übergeben werden, zum Beispiel ${example}. Übergeben wurde: ${received}.`;
const unknownOperator = (operator: string) => `Der Feldfilter für „bezeichnung“ verwendet den unbekannten Vergleich „${operator}“. Unterstützt werden „eq“ und „ne“.`;
const failedStep = 'Die Verarbeitung mit dem Low-Code-Skript konnte nicht abgeschlossen werden.';

test('an uncaught filter error stops the case and records the cause in the event log', {tag: ['@requires-auth', '@writes']}, async ({fixture}) => {
    const {model} = await cities(fixture);
    const key = JSON.stringify(model.key);
    const process = await fixture.create([
        manualStart(),
        node(2, 'skript', 'de.aivot.core.js', {
            js_code: literal(`({...$, ergebnis: _data_objects_v1.list(${key}, {path: 'bezeichnung', operator: 'eq', value: 'Musterstadt'}).length})`),
        }, 'Skript'),
        freeTask(3, 'work', literal([selection('user', fixture.user.id)])),
        end(4),
    ]);
    const run = await process.start();

    const task = await run.waitForTask('skript', 'Failed');
    await expect.poll(async () => (await run.instance()).status).toBe('Failed');
    // The next task never starts with a result that looks like "no data object matches".
    expect(await run.task('work')).toBeUndefined();
    const events = await fixture.api.all<{level: string; title: string; message: string; processInstanceTaskId: number | null; details: Record<string, unknown>}>(
        `/api/process-instance-events/?processInstanceId=${run.instanceId}`);
    const errors = events.filter(event => event.level === 'Error' && event.processInstanceTaskId === task.id);
    expect(errors.map(event => event.message)).toEqual([failedStep]);
    expect(errors[0].details.causeMessage).toContain(noList('Object'));

    const page = fixture.staff;
    await openStaff(page, `/process-instances/${run.instanceId}/history`);
    const script = page.getByRole('button', {name: /^2\. Skript:/});
    await expect(script).toBeVisible({timeout: 30_000});
    if (await script.getAttribute('aria-expanded') !== 'true') {
        await checkStep(page, 'Open “2. Skript” in the case history', script, () => script.click());
    }
    const details = page.getByRole('region', {name: /^2\. Skript:/});
    await expect(details.getByRole('alert')).toContainText(failedStep, {timeout: 30_000});
    await press(details, 'Ereignisprotokoll öffnen');
    const log = page.getByRole('dialog');
    const error = log.getByText('Prozessausführungsfehler', {exact: true});
    await checkStep(page, 'Inspect “Prozessausführungsfehler”', error, () => error.click());
    // The message of the event names the failed step, its details name the reason.
    const reason = log.getByText(/Die Feldfilter müssen als Liste übergeben werden/).first();
    await expect(reason).toBeVisible({timeout: 30_000});
    await reason.scrollIntoViewIfNeeded();
    // The details may also include diagnostic data. Capture only the reviewed event title.
    await checkStep(page, 'Verify that the event explains why the filter was rejected', error);
});

test('an invalid filter only marks the affected form field as erroneous', {tag: ['@requires-auth', '@writes']}, async ({fixture}) => {
    const {model} = await cities(fixture);
    const key = JSON.stringify(model.key);
    const count = (id: string, label: string, operator: string) => ({
        type: 15, id, label, weight: 12, required: false,
        value: {javascriptCode: {code: `String(_data_objects_v1.list(${key}, [{path: 'bezeichnung', operator: '${operator}', value: 'Musterstadt'}]).length)`}},
    });
    const process = await fixture.create([
        manualStart(),
        freeTask(2, 'work', literal([selection('user', fixture.user.id)]), {children: [
            count('treffer', 'Treffer in Musterstadt', 'eq'),
            count('tippfehler', 'Treffer mit Tippfehler', 'equals'),
        ]}),
        end(3),
    ]);
    const run = await process.start();

    const page = await run.openStaff('work', fixture.staff);
    const accepted = page.getByRole('textbox', {name: /^Treffer in Musterstadt/});
    await expect(accepted).toHaveValue('2', {timeout: 30_000});
    await checkStep(page, 'Check that “Treffer in Musterstadt” displays two results', accepted);
    // The form element shows the rejection as its error and stays empty; the other element keeps its value.
    const rejected = page.getByRole('textbox', {name: /^Treffer mit Tippfehler/});
    await expect(rejected).toHaveValue('', {timeout: 30_000});
    await expect(rejected).toHaveAccessibleDescription(new RegExp(
        `^Bei der Erzeugung des dynamischen Wertes ist ein Fehler aufgetreten: .*${unknownOperator('equals').replaceAll('.', '\\.')}$`));
    await checkStep(page, 'Check the error description for “Treffer mit Tippfehler”', rejected);
});
