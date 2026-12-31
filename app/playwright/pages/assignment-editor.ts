import type {Locator, Page} from '@playwright/test';
import {expect} from '@playwright/test';
import type {Node, StaffApi} from '../fixtures/process';
import {checkStep} from '../reporting/scenario';

export const personField = 'assignment_context_selection';
export const preferences = {general: 'assignment_context_general_preference', repeat: 'assignment_context_repeat_preference'};
export type SelectionType = 'user' | 'team' | 'orgUnit';
export const typeLabels: Record<SelectionType, string> = {user: 'Person', team: 'Team', orgUnit: 'Organisationseinheit'};
export const modeLabels = ['Wert', 'Variable', 'Ausdruck (No-Code)', 'Skript (Low-Code)'] as const;
export type ModeLabel = (typeof modeLabels)[number];

export interface ProcessEditorTarget {
    processId: number;
    slug: string;
    api: StaffApi;
    staff: Page;
    user: {id: string};
}

export function editorPath(processId: number, nodeId: number, version = 1) {
    return `/staff/processes/${processId}/versions/${version}/nodes/${nodeId}`;
}

export async function openEditor(process: ProcessEditorTarget, node: Node, page = process.staff, version = 1) {
    await page.goto(editorPath(process.processId, node.id, version), {waitUntil: 'domcontentloaded'});
    const save = page.getByRole('button', {name: 'Konfiguration speichern'});
    const restore = page.getByRole('dialog', {name: 'Ungespeicherte Änderungen wiederherstellen?'});
    await expect(save.or(restore).first()).toBeVisible({timeout: 60_000});
    return page;
}

export function modeButton(page: Page) {
    return page.getByRole('button', {name: /Eingabemodus für Personenkreis ändern$/});
}

export async function checkModes(page: Page) {
    const button = modeButton(page);
    await expect(button).toHaveCount(1);
    await expect(button).toBeEnabled();
    await checkStep(page, 'Check the available assignment modes', button, () => button.click());
    for (const name of modeLabels)
        await expect(page.getByRole('menuitemradio', {name: new RegExp('^' + name.replace(/[()]/g, '\\$&'))})).toBeVisible();
    await page.keyboard.press('Escape');
}

export async function chooseMode(page: Page, mode: ModeLabel) {
    if ((await modeButton(page).getAttribute('aria-label'))?.startsWith(mode + ':')) return;
    const trigger = modeButton(page);
    await checkStep(page, `Change “Personenkreis” to “${mode}”`, trigger, () => trigger.click());
    await page.getByRole('menuitemradio', {name: new RegExp('^' + mode.replace(/[()]/g, '\\$&'))}).click();
}

export async function selectPerson(page: Page, name: string | RegExp) {
    const picker = page.getByRole('combobox', {name: /^Personenkreis/});
    await checkStep(page, 'Select the test person or group in “Personenkreis”', picker, () => picker.click());
    if (typeof name === 'string') await picker.fill(name);
    await page.getByRole('option', {name}).click();
    await page.keyboard.press('Escape');
}

export async function selectPreference(page: Page, field: 'general' | 'repeat', label: string) {
    const name = field === 'general' ? /^Bevorzugung bei der Zuweisung/ : /^Bevorzugung bei erneuter Ausführung/;
    const picker = page.getByRole('combobox', {name});
    await checkStep(page, `Select “${label}” as the assignment preference`, picker, () => picker.click());
    await page.getByRole('option', {name: new RegExp('^' + label)}).click();
}

export async function chooseVariable(page: Page, path: string) {
    await chooseMode(page, 'Variable');
    await page.getByRole('button', {name: /^Personenkreis: .*Variable referenzieren/}).click();
    const dialog = page.getByRole('dialog', {name: 'Variable referenzieren'});
    await dialog.getByRole('textbox', {name: /^Variablenpfad/}).fill(path);
    await dialog.getByRole('button', {name: 'Referenz verwenden'}).click();
    await expect(dialog).toBeHidden();
}

export async function lowCodeDialog(page: Page) {
    await chooseMode(page, 'Skript (Low-Code)');
    await page.getByRole('button', {name: /^Personenkreis: .*Skript (bearbeiten|ansehen)/}).click();
    const dialog = page.getByRole('dialog', {name: 'Skript für „Personenkreis“'});
    await expect(dialog).toBeVisible();
    return dialog;
}

export async function writeScript(page: Page, dialog: Locator, script: string) {
    const editor = dialog.locator('.monaco-editor');
    await expect(editor).toBeVisible();
    await editor.click();
    await page.keyboard.press('ControlOrMeta+a');
    await page.keyboard.insertText(script);
}

export async function chooseLowCode(page: Page, script: string) {
    const dialog = await lowCodeDialog(page);
    await writeScript(page, dialog, script);
    await dialog.getByRole('button', {name: 'Übernehmen', exact: true}).click();
    await expect(dialog).toBeHidden();
}

export async function noCodeDialog(page: Page) {
    await chooseMode(page, 'Ausdruck (No-Code)');
    const dialog = page.getByRole('dialog', {name: 'Ausdruck für „Personenkreis“'});
    const summary = page.getByRole('button', {name: /^Personenkreis: .*Ausdruck (bearbeiten|ansehen)/});
    await expect(dialog.or(summary).first()).toBeVisible();
    if (!(await dialog.isVisible())) await summary.click();
    await expect(dialog).toBeVisible();
    return dialog;
}

export async function buildAssignmentOperator(page: Page) {
    const dialog = await noCodeDialog(page);
    await dialog.getByRole('button', {name: 'Ausdruck hinzufügen'}).click();
    await page.getByRole('button', {name: 'Mit Funktion ermitteln'}).click();
    const picker = page.getByRole('dialog', {name: 'Funktion auswählen'});
    await picker.getByRole('button', {name: 'Personenkreis erstellen: Hinzufügen'}).click();
    await expect(dialog.getByRole('treeitem', {name: /Funktion Personenkreis erstellen/})).toBeVisible();
    return dialog;
}

export async function treeEdit(dialog: Locator, label: RegExp) {
    const row = dialog.getByRole('treeitem', {name: label});
    await expect(row).toBeVisible();
    await row.focus();
    await row.press('Enter');
}

export async function operatorType(page: Page, dialog: Locator, type: SelectionType) {
    const typeRow = dialog.getByRole('treeitem', {name: /^Typ: /});
    const label = await typeRow.getAttribute('aria-label');
    await treeEdit(dialog, /^Typ: /);
    if (label?.includes('leer')) {
        await page.getByRole('button', {name: typeLabels[type], exact: true}).click();
    } else {
        const input = page.getByRole('combobox', {name: 'Typ', exact: true});
        await input.click();
        await page.getByRole('option', {name: typeLabels[type], exact: true}).click();
        await page.keyboard.press('Escape');
    }
    await expect(dialog.getByRole('treeitem', {name: new RegExp('^Typ: ' + typeLabels[type])})).toBeVisible();
}

export async function operatorId(page: Page, dialog: Locator, id: string, suggestion?: string) {
    await treeEdit(dialog, /^ID: /);
    const source = page.getByRole('button', {name: 'Wert selbst festlegen'});
    const field = page
        .getByRole('textbox', {name: 'ID', exact: true})
        .or(page.getByRole('combobox', {name: 'ID', exact: true}))
        .or(page.getByRole('spinbutton', {name: 'ID', exact: true}));
    await expect(source.or(field).first()).toBeVisible();
    if (await source.isVisible()) await source.click();
    if (suggestion != null) {
        const combo = page.getByRole('combobox', {name: 'ID', exact: true});
        await expect(combo).toBeVisible();
        await combo.click();
        await page.getByRole('option', {name: suggestion}).click();
    } else {
        await expect(field).toBeVisible();
        await field.fill(id);
    }
    await page.keyboard.press('Escape');
    await expect(dialog.getByRole('treeitem', {name: /^ID: /})).not.toHaveAttribute('aria-label', /^ID: leer/);
}

export async function dismissOperandPopup(page: Page, dialog: Locator) {
    await page.keyboard.press('Escape');
    if (!(await dialog.isVisible())) await page.keyboard.press('Escape');
    await expect(dialog).toBeVisible();
}

export async function discardNoCode(page: Page, dialog: Locator) {
    await dismissOperandPopup(page, dialog);
    const cancel = dialog.getByRole('button', {name: 'Abbrechen', exact: true});
    await cancel.focus();
    await checkStep(page, 'Choose “Abbrechen” without applying the expression', cancel, () => cancel.press('Enter'));
    const confirm = page.getByRole('dialog', {name: 'Änderungen verwerfen?'});
    await expect(confirm).toBeVisible();
    await confirm.getByRole('button', {name: 'Änderungen verwerfen'}).click();
    await expect(dialog).toBeHidden();
}

export async function applyNoCode(dialog: Locator) {
    const apply = dialog.getByRole('button', {name: 'Übernehmen', exact: true});
    await expect(apply).toBeEnabled();
    await apply.focus();
    await checkStep(dialog.page(), 'Choose “Übernehmen” to keep the expression', apply, () => apply.press('Enter'));
    await expect(dialog).toBeHidden();
}

export async function readNode(process: ProcessEditorTarget, nodeId: number) {
    return process.api.get<Node>(`/api/process-nodes/${nodeId}/`);
}

export async function saveUi(process: ProcessEditorTarget, nodeId: number, page = process.staff) {
    const save = page.getByRole('button', {name: 'Konfiguration speichern'});
    const responsePromise = page.waitForResponse(
        (response) => new URL(response.url()).pathname === `/api/process-nodes/${nodeId}/` && response.request().method() === 'PUT',
        {timeout: 45_000},
    );
    await checkStep(page, 'Select “Konfiguration speichern” to save the assignment', save, () => save.click());
    const response = await responsePromise;
    expect(response.ok(), 'Saving the assignment must succeed').toBe(true);
    await expect(save).toBeDisabled({timeout: 10_000});
    return readNode(process, nodeId);
}

export async function derive(process: ProcessEditorTarget, node: Node, configuration = node.configuration) {
    return process.api.post<{
        effectiveValues: Record<string, unknown>;
        elementStates: Record<string, {error?: string | null; visible: boolean; inputValueDeferred?: boolean}>;
    }>(`/api/process-nodes/${node.id}/derive-configuration/`, {authoredElementValues: configuration, derivationOptions: {}});
}

export async function dryRun(process: ProcessEditorTarget, operand: unknown, processData?: Record<string, unknown>) {
    return process.api.post<{status: string; value: unknown; message?: string}>('/api/no-code/dry-run/', {expression: operand, processData});
}

export async function saveConfig(process: ProcessEditorTarget, node: Node, configuration: Node['configuration']) {
    return process.api.put<Node>(`/api/process-nodes/${node.id}/`, {...node, configuration});
}
