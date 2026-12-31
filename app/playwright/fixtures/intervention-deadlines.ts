import {expect, type Locator, type Page} from '@playwright/test';
import {DateTime} from 'luxon';
import {checkStep} from '../reporting/scenario';
import {type InterventionFixture, type InterventionRun, type Model} from './intervention';
import {openIntervention} from './staff-intervention';

export const taskDays = 1;
export const instanceDays = 3;
export const expiryConfirmation = 'Ich bestätige, dass diese Aufgabe beim Entsperren wegen Fristüberschreitung automatisch beendet wird.';
export const unlockLabel = 'Vorgang entsperren';
export const strategyLabels = {
    Keep: 'Frist beibehalten',
    Extend: 'Um die Dauer der Sperre verlängern',
    Recalculate: /^Frist neu berechnen/,
    Set: 'Frist individuell festlegen',
} as const;
export type Strategy = keyof typeof strategyLabels;

interface RecordedDeadline {
    taskId: number | null;
    strategy: Strategy;
    previous: string;
    deadline: string;
    expiryConfirmed?: boolean;
}

export function modelWithDeadlines(strict: boolean, instance = true) {
    return (model: Model) => {
        model.version.instanceDeadlineDays = instance ? instanceDays : null;
        const manual = model.nodes.find(node => node.dataKey === 'pruefung')!;
        manual.deadlines = {processing: {days: taskDays, strict}};
        if (strict) {
            const end = model.nodes.find(node => node.dataKey === 'abschluss')!;
            const nodeId = Math.max(...model.nodes.map(node => node.id)) + 1;
            model.nodes.push({...end, id: nodeId, dataKey: 'fristablauf', name: 'Abschluss wegen Fristüberschreitung'});
            model.edges.push({
                id: Math.max(...model.edges.map(edge => edge.id)) + 1,
                processId: 0, processVersion: 1, fromNodeId: manual.id, toNodeId: nodeId, viaPort: 'processing_overdue',
            });
        }
    };
}

export function noDeadlines(model: Model) {
    model.version.instanceDeadlineDays = null;
    model.nodes.find(node => node.dataKey === 'pruefung')!.deadlines = {};
}

export async function startRun(fixture: InterventionFixture, model: (model: Model) => void) {
    const run = await fixture.create({uploads: false, model, waitForFirst: false});
    await run.start();
    await run.waitForTask('pruefung', 'AwaitingStaff');
    return run;
}

export async function getActiveDeadline(run: InterventionRun) {
    const details = await run.details();
    const active = details.activeTasks.find(task => task.status === 'AwaitingStaff');
    expect(active, 'The fixture has one open staff task').toBeDefined();
    return {details, task: active!};
}

export async function lock(run: InterventionRun) {
    const dialog = await openIntervention(run, 'InstanceLocked');
    await dialog.getByRole('textbox', {name: /Vermerk/}).fill('Fristerprobung – Bearbeitung aussetzen');
    await dialog.getByRole('button', {name: 'Vorgang sperren', exact: true}).click();
    await expect(dialog).toBeHidden();
    await expect.poll(async () => (await run.details()).instance.status).toBe('Locked');
}

export async function openUnlock(run: InterventionRun) {
    const dialog = await openIntervention(run, 'InstanceUnlocked');
    await dialog.getByRole('textbox', {name: /Vermerk/}).fill('Fristerprobung – Bearbeitung fortsetzen');
    return dialog;
}

export function instanceGroup(dialog: Locator) {
    return dialog.getByRole('group', {name: 'Bearbeitungsfrist des Vorgangs', exact: true});
}

export function taskGroup(dialog: Locator, taskId: number) {
    return dialog.getByRole('group', {name: new RegExp(`Aufgabe .+ \\(ID ${taskId}\\)$`)});
}

export async function selectStrategy(page: Page, group: Locator, strategy: Strategy) {
    await group.getByRole('combobox', {name: /Umgang mit der Frist/}).click();
    await page.getByRole('option', {name: strategyLabels[strategy]}).click();
}

export async function applicationZone(page: Page) {
    return page.evaluate(() => (window as unknown as {AppConfig: {applicationTimeZone: string}}).AppConfig.applicationTimeZone);
}

/** Use the accessible editable date/time sections of the MUI control as a person would. */
export async function fillDeadline(group: Locator, date: DateTime) {
    const clock = group.getByRole('group', {name: /Neuer Fristzeitpunkt/});
    for (const [name, format] of [['Tag', 'dd'], ['Monat', 'MM'], ['Jahr', 'yyyy'], ['Stunden', 'HH'], ['Minuten', 'mm']]) {
        const section = clock.getByRole('spinbutton', {name, exact: true});
        await section.click();
        await section.pressSequentially(date.toFormat(format));
    }
}

export async function submitUnlock(run: InterventionRun, dialog: Locator) {
    await checkStep(run.staff, 'Review the deadline settings before unlocking the case', dialog.getByRole('button', {name: unlockLabel, exact: true}));
    const responsePromise = run.staff.waitForResponse(response => response.url().endsWith(`/api/process-instances/${run.instanceId}/interventions/`) && response.request().method() === 'POST');
    await dialog.getByRole('button', {name: unlockLabel, exact: true}).click();
    const response = await responsePromise;
    expect(response.status(), 'Unlocking a case should succeed').toBe(200);
    const result = await response.json() as {eventId: number; status: string};
    await expect(dialog).toBeHidden();
    return result.eventId;
}

export async function recordedDeadlines(run: InterventionRun, eventId: number) {
    const event = (await run.events()).find(item => item.id === eventId)!;
    expect(event, 'Successful unlock has a persisted history event').toBeDefined();
    expect(event.title).toBe('Vorgang entsperrt');
    const deadlines = event.details.deadlines as RecordedDeadline[];
    expect(Array.isArray(deadlines)).toBe(true);
    return {event, deadlines};
}

export function assertExactDeadline(actual: string | null | undefined, expected: string) {
    expect(actual).toBeTruthy();
    expect(Date.parse(actual!)).toBe(Date.parse(expected));
}

export function assertCalculation(recorded: RecordedDeadline, expected: {
    strategy: Strategy; previous: string; lockTime: string; unlockTime: string; days: number; zone: string; setDate?: string;
}) {
    expect(recorded.strategy).toBe(expected.strategy);
    assertExactDeadline(recorded.previous, expected.previous);
    const previous = Date.parse(expected.previous);
    const unlock = Date.parse(expected.unlockTime);
    let result: number;
    switch (expected.strategy) {
        case 'Keep': result = previous; break;
        case 'Extend': result = previous + unlock - Date.parse(expected.lockTime); break;
        case 'Recalculate': result = DateTime.fromMillis(unlock, {zone: expected.zone}).plus({days: expected.days}).toMillis(); break;
        case 'Set': result = Date.parse(expected.setDate!); break;
    }
    // PostgreSQL persists micros, while the JavaScript Date oracle has millisecond precision.
    expect(Math.abs(Date.parse(recorded.deadline) - result)).toBeLessThanOrEqual(2);
}

export async function assertHistoryDialog(run: InterventionRun, taskId: number) {
    await run.openHistory();
    const manual = run.staff.getByRole('region', {name: 'Manuelle Eingriffe'});
    const item = manual.getByRole('listitem').filter({hasText: 'Vorgang entsperrt'});
    await expect(item).toHaveCount(1);
    await item.getByRole('button', {name: 'Details anzeigen'}).click();
    const dialog = run.staff.getByRole('dialog', {name: 'Vorgang entsperrt'});
    await expect(dialog.getByText('Fristen bei der Entsperrung', {exact: true})).toBeVisible();
    await expect(dialog.getByText(new RegExp(`Aufgabe \\(ID ${taskId}\\)`))).toBeVisible();
    await expect(dialog.getByText(/^Bisherige Frist:/)).toHaveCount(2);
    await expect(dialog.getByText(/^Frist nach der Entsperrung:/)).toHaveCount(2);
    await checkStep(run.staff, 'The case history records both deadline decisions',
        dialog.getByText('Fristen bei der Entsperrung', {exact: true}));
    await dialog.getByText('Schließen', {exact: true}).click();
}

export async function completeNormally(run: InterventionRun, taskId: number) {
    const before = await run.waitForTask('pruefung', 'AwaitingStaff');
    expect(before.id).toBe(taskId);
    const completed = await run.completeFirst();
    expect(completed.id).toBe(taskId);
    expect(completed.status).toBe('Completed');
    await run.waitForTask('exportPruefen', 'AwaitingStaff');
    const expiryNode = run.nodes.find(node => node.dataKey === 'fristablauf');
    if (expiryNode) expect((await run.tasks()).filter(task => task.processNodeId === expiryNode.id)).toHaveLength(0);
}

export async function assertExpired(run: InterventionRun, taskId: number) {
    const expired = await run.waitForTask('pruefung', 'DeadlineExceeded');
    expect(expired.id).toBe(taskId);
    expect(expired.nodeData._deadlineExceeded).toMatchObject({deadlineKey: 'processing'});
    expect(expired.executionSummaryMarkdown).toContain('Frist');
    const end = await run.waitForTask('fristablauf', 'Completed');
    await expect.poll(async () => (await run.details()).instance.status).toBe('Completed');
    const tasks = await run.tasks();
    expect(tasks.filter(task => task.processNodeId === end.processNodeId)).toHaveLength(1);
    expect(tasks.filter(task => task.processNodeId === run.nodes.find(node => node.dataKey === 'exportPruefen')!.id)).toHaveLength(0);
    const events = await run.events();
    expect(events.filter(event => event.title === 'Frist überschritten' && event.processInstanceTaskId === taskId)).toHaveLength(1);
}
