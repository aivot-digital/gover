import {checkStep} from '../../reporting/scenario';
import {expect} from '@playwright/test';
import {formValues, literal, type Model, type Task} from '../../fixtures/process';
import {pdfText, readJson, readZip, type ExportChanges, type ExportStep} from '../../fixtures/artifacts';
import {csrfHeaders} from '../../fixtures/staff-intervention';
import {test, prompt, type AiRun} from '../../fixtures/ai';

function historyEntry(run: AiRun, task: Task) {
    return run.staff.locator(`#history-${run.instanceId}-task-${task.id}`);
}

async function openActiveHistory(run: AiRun, task: Task, target: 'active' | 'current' = 'active') {
    await run.staff.goto(`/staff/process-instances/${run.instanceId}/history?taskId=${target}`);
    const entry = historyEntry(run, task);
    await expect(entry.getByRole('button', {name: /KI-Auswertung/})).toHaveAttribute('aria-expanded', 'true');
    await expect(entry.getByText('Dieses Prozesselement wird derzeit automatisch ausgeführt.')).toBeVisible();
    await checkStep(run.staff, 'Open the running “KI-Auswertung” in the history',
        entry.getByRole('button', {name: /KI-Auswertung/}));
    return entry;
}

function extendHistory(model: Model) {
    // The form and the original file number are the first two tasks. Put the KI task
    // just beyond the first page by assigning 18 additional, distinct file numbers.
    const assignment = model.nodes.find(node => node.dataKey === 'aktenzeichen')!;
    const firstEdge = model.edges.find(edge => edge.fromNodeId === assignment.id)!;
    const destination = firstEdge.toNodeId;
    let previous = firstEdge;
    for (let index = 1; index <= 18; index++) {
        const id = 100 + index;
        model.nodes.push({
            ...assignment,
            id,
            name: `Aktenzeichen ${index}`,
            dataKey: `aktenzeichen${index}`,
            configuration: {...assignment.configuration, existingFileNumber: literal(`AZ-E2E-${index}`)},
        });
        previous.toNodeId = id;
        previous = {...firstEdge, id, fromNodeId: id, toNodeId: destination};
        model.edges.push(previous);
    }
}

test(`a running AI task appears on the second history page and in the preview`, {tag: ['@requires-auth', '@writes', '@isolated', '@external-service']}, async ({ai}) => {
    const run = await ai.start('text', {model: extendHistory});
    const task = await run.waitForTask('ki', 'Executing');
    const call = await run.provider.waitForCall(0);
    const next = run.nodes.find(node => node.dataKey === 'exportPruefen')!;
    for (const target of ['active', 'current'] as const) {
        const entry = await openActiveHistory(run, task, target);
        await expect(run.staff.getByRole('button', {name: 'Aktuelle Seite 2'})).toBeVisible();
        await expect(entry.getByRole('button', {name: /^21\. KI-Auswertung:/})).toBeVisible();
        const preview = run.staff.getByRole('list', {name: 'Voraussichtliche nächste Schritte'});
        await expect(preview.getByRole('listitem').first()).toContainText(next.name);
    }

    call.reply('Freigegebener Text');
    await run.waitForTask('exportPruefen', 'AwaitingStaff');
});

test(`a running AI task is visible in the process diagram`, {tag: ['@requires-auth', '@writes', '@isolated', '@external-service']}, async ({ai}) => {
    const run = await ai.start('text');
    const task = await run.waitForTask('ki', 'Executing');
    const call = await run.provider.waitForCall(0);
    await run.staff.goto(`/staff/processes/${run.processId}/versions/1?instanceId=${run.instanceId}`);
    await run.staff.getByRole('button', {name: 'Ansicht einpassen'}).click();
    const node = run.staff.locator(`[data-node-id="${task.processNodeId}"]`);
    const icon = node.locator('svg.MuiSvgIcon-colorInfo');
    await expect(icon).toBeVisible();
    await icon.hover();
    await expect(run.staff.getByRole('tooltip', {name: 'Wird ausgeführt'})).toBeVisible();
    await checkStep(run.staff, 'Hover over the task in the diagram and check “Wird ausgeführt”',
        run.staff.getByRole('tooltip', {name: 'Wird ausgeführt'}));
    await expect(node.getByRole('button', {name: 'Aktionen zur Aufgabe'})).toBeDisabled();
    call.reply('Freigegebener Text');
    await run.waitForTask('exportPruefen', 'AwaitingStaff');
});

test(`a running AI task cannot be edited, reassigned or started again by staff`, {tag: ['@requires-auth', '@writes', '@isolated', '@external-service']}, async ({ai}) => {
    const run = await ai.start('text');
    const task = await run.waitForTask('ki', 'Executing');
    const call = await run.provider.waitForCall(0);
    const entry = await openActiveHistory(run, task);
    await expect(entry.getByRole('link', {name: 'Aufgabe aufrufen'})).toHaveCount(0);
    await expect(entry.getByRole('button', {name: 'Aufgabe erneut ausführen'})).toHaveCount(0);
    await run.openInstance();
    await expect(run.staff.getByText('Keine aktive Aufgabe', {exact: true})).toBeVisible();
    await expect(run.staff.getByRole('button', {name: 'Aktive Aufgabe aufrufen'})).toBeDisabled();
    expect((await run.details()).activeTasks).toEqual([]);
    const list = `/staff/processes/${run.processId}/versions/1/instances/${run.instanceId}/tasks`;
    await run.staff.goto(`${list}?filter=open`);
    await expect(run.staff.getByText('Keine passenden Aufgaben gefunden.')).toBeVisible();
    await run.staff.goto(`${list}?filter=all`);
    await expect(run.staff.getByRole('row').filter({hasText: 'KI-Auswertung'})).toContainText('Wird ausgeführt');

    const edit = `/api/processes/${run.instanceId}/tasks/${task.id}/`;
    expect((await run.api.response('GET', edit)).status()).toBe(403);
    const response = await run.staff.request.put(edit, {
        headers: await csrfHeaders(run.staff),
        multipart: {inputs: '{}'},
    });
    expect(response.status()).toBe(409);
    const path = `/api/process-instance-tasks/${task.id}/`;
    expect((await run.api.response('PUT', `${path}reassign/`, {assignedUserId: run.user.id})).status()).toBe(409);
    expect((await run.api.response('PUT', `${path}rerun-failed/`, {})).status()).toBe(400);
    expect(await run.api.get<Task>(path)).toMatchObject({status: 'Executing', assignedUserId: null, finished: null});
    expect(run.provider.calls).toHaveLength(1);
    call.reply('Freigegebener Text');
    await run.waitForTask('exportPruefen', 'AwaitingStaff');
});

test(`access to history, task details, exports and confidential inputs requires read permission`, {tag: ['@requires-auth', '@writes', '@isolated', '@external-service', '@requires-denied-staff']}, async ({ai, interventionFixture}) => {
    const run = await ai.start('text', {context: 'all'});
    const call = await run.provider.waitForCall(0);
    const task = await run.waitForTask('ki', 'Executing');
    const entry = await openActiveHistory(run, task);
    const snapshot = await run.api.get<Task>(`/api/process-instance-tasks/${task.id}/`);
    expect(snapshot.nodeData).toMatchObject({prompt, request: {model: 'e2e-model'}});
    expect(call.body.toString()).toContain(formValues.vorlaeufig);
    const displayed = await entry.innerText();
    expect(displayed).not.toContain(formValues.vorlaeufig);
    expect(displayed).not.toContain(run.provider.token);
    expect(displayed).not.toContain(prompt);
    await entry.getByRole('button', {name: 'Elementdaten anzeigen'}).click();
    const dialog = run.staff.getByRole('dialog', {name: 'Elementdaten'});
    await expect(dialog.getByTestId('expandable-code-block')).toContainText('request');
    await expect(dialog).not.toContainText(run.provider.token);
    await dialog.getByRole('button', {name: 'Schließen'}).last().click();
    await expect(run.staff.getByRole('button', {name: 'Vorgang exportieren'})).toBeVisible();

    const denied = await interventionFixture.login(true);
    const instancePath = `/api/process-instances/${run.instanceId}/`;
    for (const path of [`${instancePath}history/`, `${instancePath}details/`, `/api/process-instance-tasks/${task.id}/`, run.exportPath]) {
        expect((await denied.api.response('GET', path)).status(), path).toBe(403);
    }
    expect((await denied.api.response('POST', run.exportPath, {scope: 'History'})).status()).toBe(403);
    const details = denied.page.waitForResponse(response => new URL(response.url()).pathname === `${instancePath}details/`);
    await denied.page.goto(run.staff.url());
    expect((await details).status()).toBe(403);
    await expect(denied.page.getByText('KI-Auswertung', {exact: false})).toHaveCount(0);
    await expect(denied.page.getByRole('button', {name: 'Vorgang exportieren'})).toHaveCount(0);
    call.reply('Freigegebener Text');
    await run.waitForTask('exportPruefen', 'AwaitingStaff');
});

function addDeletion(model: Model) {
    const ai = model.nodes.find(node => node.dataKey === 'ki')!;
    const edge = model.edges.find(item => item.fromNodeId === ai.id)!;
    const id = 100;
    model.nodes.push({
        ...ai,
        id,
        dataKey: 'loeschen',
        name: 'Vorläufige Angabe entfernen',
        processNodeDefinitionKey: 'de.aivot.core.data_mapping',
        processNodeDefinitionVersion: 1,
        configuration: {
            cleanupEmptyContainers: literal(false),
            rules: literal([{
                id: 'vorlaeufig-loeschen',
                values: {operation: literal('delete'), source: literal('veranstaltung.vorlaeufig')},
            }]),
        },
        outputMappings: {},
    });
    model.edges.push({...edge, id, fromNodeId: id, viaPort: 'output'});
    edge.toNodeId = id;
}

async function exportedChanges(run: AiRun, task: Task) {
    const archive = readZip((await run.download('History')).bytes);
    const step = readJson<ExportStep[]>(archive, 'history.json').find(item => item.taskId === task.id);
    expect(step).toMatchObject({status: task.status});
    const prefix = `tasks/${String(step!.number).padStart(3, '0')}-${task.id}`;
    return readJson<ExportChanges>(archive, `${prefix}/changes.json`);
}

test(`history exports distinguish a running task from a later field deletion`, {tag: ['@requires-auth', '@writes', '@isolated', '@external-service']}, async ({ai}) => {
    const run = await ai.start('text', {model: addDeletion});
    const task = await run.waitForTask('ki', 'Executing');
    const call = await run.provider.waitForCall(0);
    const predecessor = (await run.tasks()).find(item => item.id === task.previousProcessInstanceTaskId);
    expect(predecessor?.processData).toMatchObject({veranstaltung: {vorlaeufig: formValues.vorlaeufig}});
    const entry = await openActiveHistory(run, task);
    await entry.getByRole('button', {name: 'Datenänderungen anzeigen'}).click();
    const dialog = run.staff.getByRole('dialog', {name: 'Änderungen an den Vorgangsdaten'});
    await expect(dialog).toContainText('Die Aufgabe ist noch nicht abgeschlossen.');
    // Both surfaces and the successful deletion must be checked even when an earlier assertion fails.
    await checkStep(run.staff, 'Check the data changes while the AI task is running', dialog);
    expect.soft(await dialog.innerText(), 'Keine Löschung während der Ausführung').not.toMatch(/Entfernte Felder: [1-9]/);
    expect.soft(await dialog.getByTestId('expandable-code-block').count(), 'Vergleich erst nach Abschluss verfügbar').toBe(0);
    await dialog.getByRole('button', {name: 'Schließen'}).last().click();
    const pdf = pdfText((await run.download('Pdf')).bytes);
    expect.soft(pdf).toContain('Wird ausgeführt');
    const pending = await exportedChanges(run, task);
    expect.soft(pending, 'changes.json enthält keinen Vergleich für die laufende Aufgabe').toEqual({available: false, changes: []});

    call.reply('Freigegebener Text');
    const deletion = await run.waitForTask('loeschen', 'Completed');
    await run.waitForTask('exportPruefen', 'AwaitingStaff');
    await run.openHistory();
    const completed = historyEntry(run, deletion);
    await completed.getByRole('button', {name: /Vorläufige Angabe entfernen/}).click();
    await completed.getByRole('button', {name: 'Datenänderungen anzeigen'}).click();
    await expect(dialog).toContainText('Entfernte Felder: 1');
    await dialog.getByRole('button', {name: 'Schließen'}).last().click();
    expect(await exportedChanges(run, deletion)).toEqual({
        available: true,
        changes: [{path: ['veranstaltung', 'vorlaeufig'], kind: 'removed', before: formValues.vorlaeufig, after: null}],
    });
});
