import {execFileSync} from 'node:child_process';
import {randomUUID} from 'node:crypto';
import {readFile} from 'node:fs/promises';
import {resolve} from 'node:path';
import {expect, type BrowserContext, type Locator, type Page} from '@playwright/test';
import type {AltchaWidgetElement} from 'altcha';
import {Permission} from '../../src/data/permissions/permission';
import {signIn} from '../pages/staff-login';
import {checkStep} from '../reporting/scenario';
import {environment} from './environment';
import {requireIsolated} from './isolation';
import {staffTest} from './staff';
import {assertOwnedClaim, cleanupClaim, cleanupOwned, cleanupProcess, StaffApi, type Paginated} from './process-resources';

export {expect};
export {assertOwnedClaim, cleanupClaim, cleanupOwned, cleanupProcess, StaffApi, type Paginated} from './process-resources';

export type ExportScope = 'Pdf' | 'History' | 'Instance';
export type AuthoredValue = {type: string; value?: unknown; [key: string]: unknown};
export const literal = (value: unknown) => ({type: 'Literal', value});
export type Node = {
    id: number;
    dataKey: string;
    name: string;
    processNodeDefinitionKey: string;
    processNodeDefinitionVersion: number;
    configuration: Record<string, AuthoredValue>;
    outputMappings: Record<string, string>;
    deadlines: Record<string, unknown>;
    [key: string]: unknown;
};
export type Edge = {id: number; fromNodeId: number; toNodeId: number; viaPort: string; [key: string]: unknown};
export interface Model {
    process: {id: number; slug: string; internalTitle: string; departmentId: number | null; [key: string]: unknown};
    version: {publicTitle: string; [key: string]: unknown};
    nodes: Node[];
    edges: Edge[];
    [key: string]: unknown;
}
export interface StaffUser {id: string; systemRoleId: number | null; firstName?: string; lastName?: string; email?: string}
interface Department {id: number; name: string}
interface Claim {id: number; accessKey: string}
interface Process {id: number; slug: string}
export interface Task {
    id: number;
    processNodeId: number;
    processInstanceId: number;
    accessKey: string;
    status: string;
    statusOverride: string | null;
    started: string;
    finished: string | null;
    previousProcessInstanceTaskId: number | null;
    restartForTaskId: number | null;
    previousProcessNodePortKey: string | null;
    processVersion: number;
    assignedUserId: string | null;
    assignedCustomerIdentityId: string | null;
    processData: Record<string, unknown>;
    nodeData: Record<string, unknown>;
    runtimeData: Record<string, unknown>;
    executionSummaryMarkdown: string | null;
    deadline: string | null;
    deadlineKey: string | null;
    deadlineStrict: boolean;
}
export interface Instance {
    id: number;
    caseNumber: string;
    accessKey: string;
    status: string;
    createdForTestClaimId: number | null;
    assignedFileNumbers: string[];
    initialProcessVersion: number;
    started: string;
    finished: string | null;
    keepUntil: string | null;
    deadline: string | null;
    statusOverride: string | null;
    assignedUserId: string | null;
}
export interface Attachment {
    key: string;
    fileName: string;
    originalFileName: string;
    processInstanceTaskId: number | null;
    attachmentSetId: number;
    storageProviderId: number;
    storagePathFromRoot: string;
    sizeInBytes: number | null;
    removedAt?: string | null;
}
export interface FilePayload {name: string; mimeType: string; bytes: Buffer}
export interface ExportRequestOptions {firstTaskId?: number; lastTaskId?: number; attachmentKeys?: string[]}
export interface ExportFile {bytes: Buffer; fileName: string; contentType: string; responseHeaders: Record<string, string>}
export interface SelectableExportOptions {
    tasks: Array<{id: number; name: string; started: string}>;
    attachments: Array<{key: string; name: string; taskId: number | null}>;
}
export interface ExportOptions {
    uploads?: boolean;
    model?: (model: Model) => void;
    intake?: (page: Page) => Promise<void>;
    afterSubmit?: (page: Page, submissionPath: string) => Promise<void>;
    waitFor?: {dataKey: string; status: string};
    waitForFirst?: boolean;
    departmentId?: number;
    skipMembership?: boolean;
    allowProblems?: boolean;
    template?: Model;
    resourceLabel?: string;
    identityEmail?: string;
    additionalIdentityEmails?: string[];
    regular?: boolean;
    existingTestClaim?: Claim;
}

export const formValues = {
    titel: 'Frühlingsfest – Musik & Begegnung',
    ort: 'Rathaus',
    neuerOrt: 'Stadtpark',
    vorlaeufig: 'Entwurf 1',
    teilnehmende: 42,
    beschreibung: 'Erste Beschreibung',
};

export async function solveCaptcha(page: Page): Promise<void> {
    const widget = page.locator('altcha-widget');
    await expect(widget).toBeVisible({timeout: 30_000});
    const [challenge] = await Promise.all([
        page.waitForResponse(response => {
            const url = new URL(response.url());
            return url.origin === environment.baseURL && url.pathname === '/api/public/captcha/challenge/';
        }),
        widget.getByText(/Ich bin ein Mensch/).click(),
    ]);
    expect(challenge.ok(), `Captcha challenge returned HTTP ${challenge.status()}`).toBe(true);
    await expect.poll(() => widget.evaluate(element => (element as AltchaWidgetElement).getState()), {timeout: 60_000}).toBe('verified');
    await expect(widget.getByRole('checkbox')).toBeChecked();
}

export function pdfPayload(name: string, text: string, minimumBytes = 0): FilePayload {
    const escaped = text.replaceAll('\\', '\\\\').replaceAll('(', '\\(').replaceAll(')', '\\)');
    const stream = `BT /F1 14 Tf 50 700 Td (${escaped}) Tj ET`;
    const objects = [
        '<< /Type /Catalog /Pages 2 0 R >>',
        '<< /Type /Pages /Kids [3 0 R] /Count 1 >>',
        '<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Resources << /Font << /F1 5 0 R >> >> /Contents 4 0 R >>',
        `<< /Length ${Buffer.byteLength(stream)} >>\nstream\n${stream}\nendstream`,
        '<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>',
    ];
    let source = '%PDF-1.4\n';
    // Pad the PDF with valid comments for size-limit tests before computing the cross-reference table.
    if (minimumBytes > 0) {
        const comment = `% ${'p'.repeat(1000)}\n`;
        source += comment.repeat(Math.ceil(minimumBytes / comment.length));
    }
    const offsets = [0];
    for (const [index, object] of objects.entries()) {
        offsets.push(Buffer.byteLength(source));
        source += `${index + 1} 0 obj\n${object}\nendobj\n`;
    }
    const xref = Buffer.byteLength(source);
    source += `xref\n0 ${offsets.length}\n0000000000 65535 f \n`;
    source += offsets.slice(1).map(offset => `${String(offset).padStart(10, '0')} 00000 n \n`).join('');
    source += `trailer\n<< /Size ${offsets.length} /Root 1 0 R >>\nstartxref\n${xref}\n%%EOF\n`;
    return {name, mimeType: 'application/pdf', bytes: Buffer.from(source)};
}

export function zipPayload(): FilePayload {
    const bytes = execFileSync('python3', ['-c', `import io, sys, zipfile
buffer = io.BytesIO()
with zipfile.ZipFile(buffer, 'w') as archive:
    archive.writestr(zipfile.ZipInfo('hinweis.txt'), 'Ordinary uploaded ZIP – TEST CONTENT')
sys.stdout.buffer.write(buffer.getvalue())`]);
    return {name: 'Weitere-Anlage.zip', mimeType: 'application/zip', bytes};
}

export async function uploadFile(page: Page, label: string, payload: FilePayload) {
    const control = page.getByLabel(label).and(page.locator('input[type="file"]'));
    await expect(control).toBeEnabled();
    await control.setInputFiles({name: payload.name, mimeType: payload.mimeType, buffer: payload.bytes});
}

export async function selectOption(page: Page, scope: Locator, label: RegExp | string, option: RegExp | string) {
    await scope.getByRole('combobox', {name: label}).click();
    await page.getByRole('option', {name: option}).click();
}

const scopeLabels = {Pdf: 'Verlaufsprotokoll (PDF)', History: 'Verlaufspaket (ZIP)', Instance: 'Vorgangspaket (ZIP)'};
const scopeTypes = {Pdf: 'application/pdf', History: 'application/zip', Instance: 'application/zip'};

function exportName(headers: Record<string, string>): string {
    const disposition = headers['content-disposition'] ?? '';
    const encoded = disposition.match(/filename\*=UTF-8''([^;]+)/i)?.[1];
    return encoded ? decodeURIComponent(encoded) : disposition.match(/filename="([^"]+)"/)?.[1] ?? '';
}

interface Login {page: Page; api: StaffApi; user: StaffUser}

export class ExportRun {
    readonly staff: Page;
    readonly api: StaffApi;
    readonly user: StaffUser;
    readonly uploads: FilePayload[];
    private claim?: Claim;
    private item?: Instance;

    constructor(login: Login, readonly participant: Page, readonly processId: number, readonly departmentId: number,
                readonly slug: string, public nodes: Node[], readonly options: ExportOptions,
                private readonly deferCleanup: (fn: () => Promise<unknown>) => void) {
        this.staff = login.page;
        this.api = login.api;
        this.user = login.user;
        this.uploads = options.uploads === false ? [] : [pdfPayload('Nachweis.pdf', 'TEST-ANLAGE-A'), pdfPayload('Nachweis.pdf', 'TEST-ANLAGE-B')];
    }

    get regularInstanceId() {return this.options.regular ? this.item?.id : undefined;}
    get instanceId() {if (!this.item) throw new Error('Start the test process first.'); return this.item.id;}
    get caseNumber() {if (!this.item) throw new Error('Start the test process first.'); return this.item.caseNumber;}
    get claimId() {if (!this.claim) throw new Error('Start the test process first.'); return this.claim.id;}
    get exportPath() {return `/api/process-instances/${this.instanceId}/export/`;}

    async start(): Promise<this> {
        if (this.claim || this.item) throw new Error('A test process has already been started. Create a new fixture for another instance.');
        if (this.options.existingTestClaim) {
            const claim = this.options.existingTestClaim;
            expect(await assertOwnedClaim(this.api, this, claim.id), 'The current test session must exist').toBe(true);
            this.claim = claim;
        } else if (this.options.regular) {
            requireIsolated();
            await this.api.ensurePermissions(Permission.PROCESS_DEFINITION_PUBLISH_LOCAL);
            await this.api.put(`/api/process-versions/${this.processId}/1/publish/`, {});
        } else {
            await this.api.ensurePermissions(Permission.PROCESS_DEFINITION_PUBLISH_TEST);
            const claim = await this.api.post<Claim>('/api/process-test-claims/', {processId: this.processId, processVersion: 1});
            this.deferCleanup(() => cleanupClaim(this.api, this, claim.id));
            expect(await assertOwnedClaim(this.api, this, claim.id)).toBe(true);
            this.claim = claim;
        }
        const filter = this.claim ? `createdForTestClaimId=${this.claim.id}` : `processId=${this.processId}`;
        const previousIds = new Set((await this.api.all<Instance>(`/api/process-instances/?${filter}`)).map(instance => instance.id));
        this.nodes = await this.api.all<Node>(`/api/process-nodes/?processId=${this.processId}&processVersion=1`);
        const form = this.nodes.find(node => node.processNodeDefinitionKey === 'de.aivot.form.form');
        if (!form) throw new Error('Test model is missing the form trigger.');
        const slug = String(form.configuration.formSlug?.value ?? 'exporttest');
        const page = this.participant;
        const extensions = await this.api.get<string[]>('/api/public/system/file-extensions/');
        if (this.options.uploads !== false && extensions.includes('zip')) this.uploads.push(zipPayload());
        const testClaim = this.claim ? `?test-claim=${encodeURIComponent(this.claim.accessKey)}` : '';
        await page.goto(`/form/${this.slug}/${slug}${testClaim}`, {waitUntil: 'domcontentloaded'});
        const continueWithoutIdentity = page.getByRole('button', {name: 'Ohne Anmeldung fortfahren'});
        const next = page.getByRole('button', {name: 'Weiter', exact: true});
        if (this.options.identityEmail) {
            const emails = page.getByRole('textbox', {name: /E-Mail-Adresse/});
            const identities = [this.options.identityEmail, ...this.options.additionalIdentityEmails ?? []];
            await expect(emails).toHaveCount(identities.length);
            // The common identity form uses the same label for each party in the configured order.
            await emails.first().fill(this.options.identityEmail);
            for (const [index, email] of (this.options.additionalIdentityEmails ?? []).entries()) await emails.nth(index + 1).fill(email);
            await page.getByRole('button', {name: 'Mit Formular fortfahren'}).click();
        } else {
            await expect(continueWithoutIdentity.or(next).first()).toBeVisible({timeout: 30_000});
            if (await continueWithoutIdentity.isVisible()) await continueWithoutIdentity.click();
        }
        await expect(next).toBeVisible({timeout: 30_000});
        const fields: Array<[RegExp, string]> = [
            [/^Bezeichnung der Veranstaltung/, formValues.titel],
            [/^Ursprünglicher Veranstaltungsort/, formValues.ort],
            [/^Neuer Veranstaltungsort/, formValues.neuerOrt],
            [/^Vorläufige Angabe/, formValues.vorlaeufig],
            [/^Anzahl der Teilnehmenden/, String(formValues.teilnehmende)],
            [/^Beschreibung/, formValues.beschreibung],
        ];
        for (const [label, value] of fields) {
            const input = page.getByRole('textbox', {name: label}).or(page.getByRole('spinbutton', {name: label}));
            if (await input.count()) await input.fill(value);
        }
        for (const [index, label] of ['Anlage A (PDF)', 'Anlage B (PDF)', 'Weitere Anlage (ZIP)'].entries()) {
            if (this.uploads[index] && await page.getByLabel(label).count()) {
                await uploadFile(page, label, this.uploads[index]);
            }
        }
        await this.options.intake?.(page);
        await next.click();
        await page.getByRole('checkbox', {name: /Zusammenfassung meiner Angaben geprüft/}).check();
        await next.click();
        await solveCaptcha(page);
        const submit = page.getByRole('button', {name: 'Angaben übermitteln', exact: true});
        const submissionPath = `/api/public/form/${this.slug}/${slug}/submit/`;
        const send = () => checkStep(page, 'Submit the reviewed form with “Angaben übermitteln”', submit, () => submit.click());
        if (this.options.afterSubmit) {
            await send();
            await this.options.afterSubmit(page, submissionPath);
        } else {
            const [response] = await Promise.all([
                page.waitForResponse(response => {
                    // The claim is a query parameter and must never appear in assertion messages.
                    const url = new URL(response.url());
                    return url.origin === environment.baseURL && url.pathname === submissionPath
                        && response.request().method() === 'POST';
                }, {timeout: 90_000}),
                send(),
            ]);
            expect(response.ok(), 'Form intake submission succeeded').toBe(true);
        }
        await expect.poll(async () => {
            const items = await this.api.all<Instance>(`/api/process-instances/?${filter}`);
            const created = items.filter(instance => !previousIds.has(instance.id));
            expect(created.length, 'Only this submission may add a new instance').toBeLessThanOrEqual(1);
            this.item = created[0];
            return this.item?.id ?? 0;
        }, {timeout: 60_000}).toBeGreaterThan(0);
        if (this.options.waitFor) {
            await this.waitForTask(this.options.waitFor.dataKey, this.options.waitFor.status);
        } else if (this.options.waitForFirst !== false) {
            await this.waitForTask('pruefung', 'AwaitingStaff');
            await this.openStaff('pruefung');
        }
        return this;
    }

    instance() {return this.api.get<Instance>(`/api/process-instances/${this.instanceId}/`);}

    async tasks(): Promise<Task[]> {
        const tasks = await this.api.all<Task>(`/api/process-instance-tasks/?processInstanceId=${this.instanceId}`);
        return tasks.sort((a, b) => a.started.localeCompare(b.started) || a.id - b.id);
    }

    history() {
        return this.api.get<{tasks: Paginated<Task>; predecessors: Task[]; activeTasks: unknown[]}>(`/api/process-instances/${this.instanceId}/history/?size=100`);
    }

    attachments(replaced = false) {
        return this.api.all<Attachment>(`/api/process-instance-attachments/?processInstanceId=${this.instanceId}&replaced=${replaced}`);
    }

    async attachmentBytes(key: string): Promise<Buffer> {
        const response = await this.api.response('GET', `/api/process-instance-attachments/${key}/file/?download=true`);
        try {
            expect(response.ok(), 'Download the selected attachment').toBe(true);
            return await response.body();
        } finally {
            await response.dispose();
        }
    }

    async waitForTask(dataKey: string, status: string | readonly string[]): Promise<Task> {
        const statuses = typeof status === 'string' ? [status] : status;
        const node = this.nodes.find(item => item.dataKey === dataKey);
        if (!node) throw new Error(`Process element ${dataKey} is missing.`);
        let task: Task | undefined;
        await expect.poll(async () => {
            const tasks = await this.tasks();
            task = tasks.filter(item => item.processNodeId === node.id).at(-1);
            if (task && statuses.includes(task.status)) return task.status;
            const failed = tasks.findLast(item => item.status === 'Failed');
            if (failed && !statuses.includes('Failed') && (await this.instance()).status === 'Failed' &&
                !tasks.some(item => item.restartForTaskId === failed.id)) {
                throw new Error(`The process failed at task ${failed.id} before ${dataKey} reached the expected status.`);
            }
            return task?.status ?? 'not started';
        }, {timeout: 90_000, message: `Task ${dataKey} reaches ${statuses.join(' or ')}`}).toMatch(new RegExp(`^(?:${statuses.join('|')})$`));
        return task!;
    }

    async openStaff(dataKey: string) {
        const task = await this.waitForTask(dataKey, ['AwaitingStaff', 'InProgress']);
        await this.staff.goto(`/staff/tasks/${this.instanceId}/${task.id}/edit`, {waitUntil: 'domcontentloaded'});
        await expect(this.staff.getByRole('button', {name: 'Erledigung bestätigen', exact: true})).toBeVisible({timeout: 30_000});
        return this.staff;
    }

    async completeFirst(options: {remark?: string} = {}) {
        await this.openStaff('pruefung');
        const description = this.staff.getByRole('textbox', {name: /^Beschreibung ergänzen/});
        if (await description.count()) await description.fill('Erste Beschreibung – geprüft');
        const result = this.staff.getByRole('textbox', {name: /^Prüfergebnis/});
        if (await result.count()) await result.fill('Fachlich geprüft');
        await this.staff.getByRole('textbox', {name: /^Vermerk/}).fill(options.remark ?? 'Vermerk vor dem Export – geprüft');
        const confirm = this.staff.getByRole('button', {name: 'Erledigung bestätigen', exact: true});
        await checkStep(this.staff, 'Enter the review result and select “Erledigung bestätigen”', confirm, () => confirm.click());
        return this.waitForTask('pruefung', 'Completed');
    }

    async completeFinal() {
        await this.openStaff('exportPruefen');
        const result = this.staff.getByRole('textbox', {name: /^Ergebnis der (?:Export|Abschluss)prüfung/});
        if (await result.count()) await result.fill('Exportdateien geprüft');
        await this.staff.getByRole('textbox', {name: /^Vermerk/}).fill('Vermerk nach dem Export – abgeschlossen');
        const confirm = this.staff.getByRole('button', {name: 'Erledigung bestätigen', exact: true});
        await checkStep(this.staff, 'Complete the final review with “Erledigung bestätigen”', confirm, () => confirm.click());
        return this.waitForTask('exportPruefen', 'Completed');
    }

    async openHistory() {
        await this.staff.goto(`/staff/process-instances/${this.instanceId}/history`, {waitUntil: 'domcontentloaded'});
        await expect(this.staff.getByText('Verlauf des Vorgangs', {exact: true})).toBeVisible({timeout: 30_000});
        return this.staff;
    }

    async openExport() {
        const dialog = this.staff.getByRole('dialog', {name: 'Vorgang exportieren'});
        if (await dialog.isVisible()) return dialog;
        const button = this.staff.getByRole('button', {name: 'Vorgang exportieren', exact: true});
        if (!await button.isVisible()) await this.openHistory();
        await checkStep(this.staff, 'Open “Vorgang exportieren” from the case history', button, () => button.click());
        await expect(dialog).toBeVisible();
        return dialog;
    }

    exportOptions() {return this.api.get<SelectableExportOptions>(this.exportPath);}

    async directExport(scope: ExportScope, options: ExportRequestOptions = {}): Promise<ExportFile> {
        const response = await this.api.response('POST', this.exportPath, {scope, ...options}, 120_000);
        if (!response.ok()) throw new Error(`Export ${scope} failed with HTTP ${response.status()}`);
        const responseHeaders = response.headers();
        return {bytes: await response.body(), fileName: exportName(responseHeaders), contentType: responseHeaders['content-type']?.split(';')[0], responseHeaders};
    }

    async download(scope: ExportScope, options: ExportRequestOptions = {}): Promise<ExportFile> {
        await this.api.ensurePermissions(Permission.PROCESS_INSTANCE_EXPORT);
        await this.openHistory();
        const available = await this.exportOptions();
        const dialog = await this.openExport();
        await expect(dialog.getByRole('button', {name: 'Herunterladen'})).toBeEnabled();
        if (scope !== 'Pdf') await selectOption(this.staff, dialog, /Exportumfang/, scopeLabels[scope]);
        if (options.firstTaskId != null || options.lastTaskId != null) {
            const first = available.tasks.findIndex(task => task.id === options.firstTaskId);
            const last = available.tasks.findIndex(task => task.id === options.lastTaskId);
            expect(first, 'First available task').toBeGreaterThanOrEqual(0);
            expect(last, 'Last available task').toBeGreaterThanOrEqual(first);
            const excerpt = dialog.getByRole('checkbox', {name: /Nur einen Ausschnitt/});
            await checkStep(this.staff, `Select “Nur einen Ausschnitt” and set the task range from ${first + 1} to ${last + 1}`,
                excerpt, () => excerpt.check());
            await selectOption(this.staff, dialog, /Erste Aufgabe/, new RegExp(`^${first + 1}\\. `));
            await selectOption(this.staff, dialog, /Letzte Aufgabe/, new RegExp(`^${last + 1}\\. `));
        }
        if (options.attachmentKeys != null) {
            const choice = dialog.getByRole('checkbox', {name: /Nur ausgewählte Anlagen/});
            await checkStep(this.staff, 'Limit the files with “Nur ausgewählte Anlagen beifügen”', choice, () => choice.check());
            for (const key of options.attachmentKeys) {
                const file = available.attachments.find(item => item.key === key);
                if (!file) throw new Error(`Attachment ${key} is not selectable.`);
                const checkbox = dialog.locator('[data-form-field]').filter({hasText: key.slice(0, 8)})
                    .getByRole('checkbox', {name: file.name, exact: true});
                await expect(checkbox).toHaveAccessibleDescription(new RegExp(key.slice(0, 8)));
                await checkbox.check();
            }
        }
        const [response, download] = await Promise.all([
            this.staff.waitForResponse(response => response.url() === `${environment.baseURL}${this.exportPath}`
                && response.request().method() === 'POST', {timeout: 120_000}).then(response => {
                if (!response.ok()) throw new Error(`Export ${scope} failed with HTTP ${response.status()}`);
                return response;
            }),
            this.staff.waitForEvent('download', {timeout: 120_000}),
            checkStep(this.staff, `Select “Herunterladen” for “${scopeLabels[scope]}”`, dialog,
                () => dialog.getByRole('button', {name: 'Herunterladen'}).click()),
        ]);
        expect(await download.failure()).toBeNull();
        const bytes = await readFile(await download.path());
        const responseHeaders = await response.allHeaders();
        const contentType = responseHeaders['content-type']?.split(';')[0];
        expect(contentType).toBe(scopeTypes[scope]);
        expect(download.suggestedFilename()).toBe(exportName(responseHeaders));
        expect(bytes.equals(await response.body()), 'Browser file matches the actual response bytes').toBe(true);
        await expect(dialog).toBeHidden();
        return {bytes, fileName: download.suggestedFilename(), contentType, responseHeaders};
    }
}

export interface ExportFixture {
    create(options?: ExportOptions): Promise<ExportRun>;
    start(options?: ExportOptions): Promise<ExportRun>;
    login(denied?: boolean): Promise<Login>;
    deferCleanup(fn: () => Promise<unknown>): void;
}

interface Membership {
    id: number;
    departmentId: number;
    userId: string;
}

export const test = staffTest.extend<{exportFixture: ExportFixture}>({
    exportFixture: async ({checkTarget, browser, proxy, storageState}, use, info) => {
        if (!info.tags.includes('@writes') || !info.tags.includes('@requires-auth') || !environment.writesEnabled) {
            throw new Error('Process fixtures require @requires-auth, @writes and E2E_WRITE_ORIGIN.');
        }
        // A single export can take up to two minutes after intake and worker processing.
        if (info.timeout === 60_000) info.setTimeout(360_000);
        const contexts: BrowserContext[] = [];
        const cleanup: Array<() => Promise<unknown>> = [];
        const membershipKeys = new Set<string>();

        // An explicitly empty storage state prevents staff cookies reaching the participant or restricted account.
        async function newPage(staff = false) {
            const context = await browser.newContext({
                baseURL: checkTarget,
                proxy,
                locale: 'de-DE',
                acceptDownloads: true,
                storageState: staff ? storageState : {cookies: [], origins: []},
            });
            contexts.push(context);
            context.setDefaultTimeout(15_000);
            context.setDefaultNavigationTimeout(30_000);
            return context.newPage();
        }

        const fixture: ExportFixture = {
            deferCleanup(fn) {cleanup.push(fn);},
            async login(denied = false) {
                if (denied && (!info.tags.includes('@requires-denied-staff') || !environment.deniedStaff)) {
                    throw new Error('Use @requires-denied-staff for restricted account tests.');
                }
                const page = await newPage(!denied);
                if (denied) await signIn(page, environment.deniedStaff);
                else await page.goto('/staff/', {waitUntil: 'domcontentloaded'});
                const api = new StaffApi(page);
                await api.ensurePermissions();
                return {page, user: await api.get<StaffUser>('/api/users/self/'), api};
            },
            async create(options = {}) {
                const token = randomUUID().replaceAll('-', '').slice(0, 16);
                const session = await fixture.login();
                const {api, user} = session;
                const slug = `e2e-${options.resourceLabel?.toLowerCase() ?? 'export'}-${token}`;
                if (!/^e2e-[a-z0-9-]+$/.test(slug)) throw new Error('Invalid test process namespace.');
                let departmentId = options.departmentId;
                await api.ensurePermissions(
                    Permission.DEPARTMENT_READ,
                    ...(departmentId == null ? [Permission.DEPARTMENT_CREATE, Permission.DEPARTMENT_DELETE] : []),
                    ...(!options.skipMembership ? [
                        Permission.DEPARTMENT_MEMBERSHIP_CREATE, Permission.DEPARTMENT_MEMBERSHIP_READ,
                        Permission.DEPARTMENT_MEMBERSHIP_DELETE,
                    ] : []),
                    Permission.PROCESS_DEFINITION_CREATE, Permission.PROCESS_DEFINITION_READ, Permission.PROCESS_DEFINITION_DELETE,
                    Permission.PROCESS_INSTANCE_READ,
                );
                if (departmentId == null) {
                    const recipient = `${slug}@example.test`;
                    const name = `E2E ${options.resourceLabel ?? 'Vorgangsexport'} ${token}`;
                    const department = await api.post<Department>('/api/departments/', {
                        name, depth: 0, postalAddress: 'Teststraße 1, 12345 Teststadt',
                        technicalSupportEmail: recipient, specialSupportEmail: recipient, imprint: 'Testdaten',
                        commonPrivacy: 'Testdaten', commonAccessibility: 'Testdaten',
                    });
                    departmentId = department.id;
                    cleanup.push(() => cleanupOwned<Department>(api, '/api/departments/', department.id, item => item.name === name));
                    expect(department.name === name).toBe(true);
                }
                const membershipKey = `${departmentId}/${user.id}`;
                if (!options.skipMembership && !membershipKeys.has(membershipKey)) {
                    const parent = await api.get<Department>(`/api/departments/${departmentId}/`);
                    const membership = await api.post<Membership>('/api/department-memberships/', {departmentId, userId: user.id, roleIds: []});
                    membershipKeys.add(membershipKey);
                    cleanup.push(async () => {
                        const current = await api.get<Department>(`/api/departments/${departmentId}/`);
                        expect(current.id === departmentId && current.name === parent.name).toBe(true);
                        await cleanupOwned<Membership>(api, '/api/department-memberships/', membership.id,
                            item => item.departmentId === departmentId && item.userId === user.id);
                    });
                }
                const model = options.template ? structuredClone(options.template)
                    : JSON.parse(await readFile(resolve(__dirname, '../models/export-process.json'), 'utf8')) as Model;
                options.model?.(model);
                model.process.slug = slug;
                model.process.internalTitle = `E2E ${options.resourceLabel ?? 'Vorgangsexport'} ${token}`;
                model.process.departmentId = departmentId;
                model.version.publicTitle = model.process.internalTitle;
                for (const field of ['legalSupportDepartmentId', 'technicalSupportDepartmentId', 'imprintDepartmentId', 'privacyDepartmentId', 'accessibilityDepartmentId']) {
                    model.version[field] = departmentId;
                }
                for (const node of model.nodes) {
                    if (node.processNodeDefinitionKey === 'de.aivot.core.manual_action' &&
                        !node.configuration.assignment_context_selection && !node.configuration.assignment_context) {
                        node.configuration.assignment_context_selection = literal([{type: 'user', id: user.id}]);
                        node.configuration.assignment_context_general_preference = literal('none');
                        node.configuration.assignment_context_repeat_preference = literal('none');
                    }
                }
                const proc = await api.post<Process>('/api/processes/import/', model);
                let run: ExportRun | undefined;
                cleanup.push(() => cleanupProcess(api, proc.id, slug, run?.regularInstanceId));
                expect(proc.slug).toBe(slug);
                const nodes = await api.all<Node>(`/api/process-nodes/?processId=${proc.id}&processVersion=1`);
                if (options.allowProblems !== true) {
                    const problems = await api.get<{versionProblems: unknown[]; nodeProblems: unknown[]}>(`/api/process-versions/${proc.id}/1/problems/`);
                    expect(problems.nodeProblems, 'Imported process node configuration').toEqual([]);
                    expect(problems.versionProblems, 'Imported process version configuration').toEqual([]);
                }
                run = new ExportRun(session, await newPage(), proc.id, departmentId, proc.slug, nodes, options, fixture.deferCleanup);
                return run;
            },
            async start(options) {return (await fixture.create(options)).start();},
        };
        try {
            await use(fixture);
        } finally {
            const errors: unknown[] = [];
            for (const action of [...cleanup.reverse(), ...contexts.map(context => () => context.close())]) {
                try {await action();} catch (error) {errors.push(error);}
            }
            if (errors.length) throw new AggregateError(errors, `${errors.length} process fixture cleanup operations failed.`);
        }
    },
});
