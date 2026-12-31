import {readFile} from 'node:fs/promises';
import {expect} from '@playwright/test';
import {Permission} from '../../../src/data/permissions/permission';
import {checkStep} from '../../reporting/scenario';
import {test, type ExportRun, type ExportScope} from '../../fixtures/process';
import {assertPackage, pdfText} from '../../fixtures/artifacts';
import {makeAttachmentUnavailable, startGotenbergProxy, startRetryEndpoint, temporarilyHideAttachment} from '../../fixtures/export-faults';
import {newNode, graph, prefix, completed, automaticFile, selectScope, testPdf, uploadPdf} from '../../fixtures/export-scenarios';

function exportPath(run: ExportRun) {
    return `/api/process-instances/${run.instanceId}/export/`;
}

async function exportAuditCount(run: ExportRun): Promise<number> {
    const result = await run.api.all<{entityRef: string; entityType: string; triggerType: string}>(
        `/api/audit-logs/?entityRef=${run.instanceId}&triggerType=Export`,
    );
    return result.filter(row => row.entityRef === String(run.instanceId) &&
        row.entityType === 'ProcessInstanceEntity' && row.triggerType === 'Export').length;
}

async function expectFailedDownload(run: ExportRun, scope: ExportScope, status: number, message: RegExp) {
    await run.api.ensurePermissions(Permission.AUDIT_LOG_READ, Permission.PROCESS_INSTANCE_EXPORT);
    const before = await exportAuditCount(run);
    const filesBefore = (await run.attachments()).map(file => file.key).sort();
    const dialog = await run.openExport();
    if (scope !== 'Pdf') await selectScope(run.staff, dialog, scope);
    const button = dialog.getByRole('button', {name: 'Herunterladen'});
    const downloads: string[] = [];
    const listener = (download: {suggestedFilename(): string}) => downloads.push(download.suggestedFilename());
    run.staff.on('download', listener);
    try {
        const failed = run.staff.waitForResponse(response => response.request().method() === 'POST' && new URL(response.url()).pathname === exportPath(run), {timeout: 120_000});
        await checkStep(run.staff, 'Select “Herunterladen” while the export is unavailable', button, () => button.click());
        expect((await failed).status()).toBe(status);
        await expect(dialog.getByRole('alert').filter({hasText: message})).toBeVisible({timeout: 30_000});
        await expect(button).toBeEnabled();
        expect(await exportAuditCount(run)).toBe(before);
        expect((await run.attachments()).map(file => file.key).sort()).toEqual(filesBefore);
        expect(downloads).toEqual([]);
    } finally {
        run.staff.off('download', listener);
    }
    return dialog;
}

async function restartFailed(run: ExportRun, taskName: string) {
    await run.api.ensurePermissions(Permission.PROCESS_INSTANCE_RESTART_FAILED);
    const failed = (await run.tasks()).findLast(task => task.status === 'Failed');
    expect(failed, 'Task to restart').toBeDefined();
    await run.openHistory();
    const retry = run.staff.getByRole('button', {name: 'Aufgabe erneut ausführen'});
    if (!(await retry.isVisible())) await run.staff.getByRole('button', {name: new RegExp(taskName)}).click();
    await expect(retry).toBeVisible();
    await retry.click();
    // The restart request is asynchronous. Wait for the worker to replace the failed attempt before checking the continuation.
    await expect.poll(async () => (await run.tasks()).some(task => task.restartForTaskId === failed!.id),
        {timeout: 30_000}).toBe(true);
}

test('retains evidence of the failed HTTP attempt after a successful retry', {tag: ['@requires-auth', '@writes', '@isolated', '@external-service', '@fault-injection']}, async ({exportFixture}) => {
    const endpoint = await startRetryEndpoint();
    try {
        const run = await exportFixture.start({uploads: false, model: model => {
            newNode(model, 'registerabfrage', 'Registerabfrage für Wiederholung', 'http_request', {
                httpMethod: 'GET', url: endpoint.url, responseStatusCode: ['200'], responseBodyType: 'json',
            });
            graph(model, [...prefix, ['pruefung', 'registerabfrage', 'output'], ['registerabfrage', 'abschluss', 'success']]);
        }});
        await run.completeFirst();
        const task = await run.waitForTask('registerabfrage', 'Failed');
        await expect.poll(async () => (await run.instance()).status).toBe('Failed');
        expect(endpoint.attempts).toBeGreaterThan(0);
        const before = assertPackage((await run.download('History')).bytes, 'History', run.caseNumber);
        const failed = before.history.find(step => step.taskId === task.id)!;
        expect(failed.status).toBe('Failed');
        expect(failed.events.some(event => event.level === 'Error')).toBe(true);
        expect(before.pdfText).toContain('Fehlgeschlagen');
        endpoint.recover();
        await restartFailed(run, 'Registerabfrage für Wiederholung');
        await completed(run);
        expect(endpoint.attempts).toBeGreaterThan(1);
        const after = assertPackage((await run.download('History')).bytes, 'History', run.caseNumber);
        const replacement = after.history.find(step => step.dataKey === 'registerabfrage')!;
        expect(replacement.taskId).not.toBe(failed.taskId);
        expect(replacement.restartForTaskId).toBe(failed.taskId);
        expect(replacement.status).toBe('Completed');
        expect(after.history.some(step => step.taskId === failed.taskId)).toBe(false);
        expect(after.taskData(replacement).nodeData.statusCode).toBe(200);
        expect(after.events.some(event => event.taskId === failed.taskId && event.level === 'Error')).toBe(true);
        expect(replacement.events.some(event => event.taskId === failed.taskId && event.manual && event.actor && /Erneute Ausführung/.test(event.title))).toBe(true);
        expect(replacement.events.some(event => event.taskId === failed.taskId && event.level === 'Error')).toBe(false);
        expect(after.pdfText).toContain('Erneute Ausführung der Aufgabe angefordert');
    } finally {
        await endpoint.close();
    }
});

test('offers no file selection and creates no empty directories without attachments', {tag: ['@requires-auth', '@writes', '@isolated', '@database']}, async ({exportFixture}) => {
    const run = await exportFixture.start({uploads: false});
    const attachments = await run.attachments();
    expect(attachments).toHaveLength(1);
    const restore = temporarilyHideAttachment(run, attachments[0].key);
    try {
        const dialog = await run.openExport();
        await selectScope(run.staff, dialog, 'Instance');
        await expect(dialog.getByText('Für diesen Vorgang sind keine Anlagen zum Exportieren verfügbar.')).toBeVisible();
        await expect(dialog.getByRole('checkbox', {name: 'Nur ausgewählte Anlagen beifügen'})).toHaveCount(0);
        const pending = run.staff.waitForEvent('download', {timeout: 120_000});
        await dialog.getByRole('button', {name: 'Herunterladen'}).click();
        const file = await pending;
        const data = assertPackage(await readFile(await file.path()), 'Instance', run.caseNumber);
        expect(data.attachments).toEqual([]);
        expect([...data.entries.keys()].some(path => path.startsWith('attachments/files/'))).toBe(false);
        expect(data.entries.get('README.md')!.toString()).toContain('enthält keine Anlagen als Dateien');
    } finally {
        restore();
    }
});

test('explains the uncompressed size limit and allows a smaller download', {tag: ['@requires-auth', '@writes', '@isolated']}, async ({exportFixture}) => {
    const limit = Number(process.env.PROSUNA_E2E_EXPORT_LIMIT_BYTES);
    test.skip(!Number.isSafeInteger(limit) || limit < 128_000 || limit > 8_000_000,
        'Configure an isolated backend with PROSUNA_EXPORT_MAX_UNCOMPRESSED_SIZE and set PROSUNA_E2E_EXPORT_LIMIT_BYTES to the effective limit (128 kB–8 MB).');
    const large = testPdf('GROESSENGRENZE', limit + 16_384);
    const run = await exportFixture.start({uploads: false, model: model => {
        graph(model, [...prefix, ['pruefung', 'vorgangspaket', 'output'], ['vorgangspaket', 'abschluss', 'output']]);
    }, intake: page => uploadPdf(page, 'Anlage A (PDF)', 'Exportgrenze.pdf', large)});
    const megabytes = new Intl.NumberFormat('de-DE', {maximumFractionDigits: 2}).format(limit / (1024 * 1024));
    const error = new RegExp(`Exportgrenze von ${megabytes.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')} MB`);
    const dialog = await expectFailedDownload(run, 'Instance', 400, error);
    await selectScope(run.staff, dialog, 'Pdf');
    const recovery = run.staff.waitForEvent('download');
    await dialog.getByRole('button', {name: 'Herunterladen'}).click();
    expect(pdfText(await readFile(await (await recovery).path()))).toContain(run.caseNumber);
    await expect(dialog).toBeHidden();
    await run.completeFirst();
    const failed = await run.waitForTask('vorgangspaket', 'Failed');
    expect((await run.attachments()).some(file => file.processInstanceTaskId === failed.id)).toBe(false);
});

test('restores the complete package after a missing attachment becomes available', {tag: ['@requires-auth', '@writes', '@isolated', '@database', '@fault-injection']}, async ({exportFixture}) => {
    const run = await exportFixture.start({uploads: false, model: model => {
        graph(model, [...prefix, ['pruefung', 'vorgangspaket', 'output'], ['vorgangspaket', 'abschluss', 'output']]);
    }, intake: page => uploadPdf(page, 'Anlage A (PDF)', 'Speicherfehler.pdf', testPdf('SPEICHERFEHLER'))});
    const file = (await run.attachments()).find(file => file.originalFileName === 'Speicherfehler.pdf')!;
    expect(file).toBeDefined();
    const restore = makeAttachmentUnavailable(run, file.key);
    try {
        const dialog = await expectFailedDownload(run, 'Instance', 500, /Anlage.*konnte nicht gelesen werden|Export konnte nicht erstellt werden/);
        await dialog.getByRole('button', {name: 'Abbrechen'}).click();
        const history = assertPackage((await run.download('History')).bytes, 'History', run.caseNumber);
        expect(history.attachments.find(item => item.key === file.key)?.exclusionCode).toBe('HISTORY_ONLY');
        await run.completeFirst();
        const failed = await run.waitForTask('vorgangspaket', 'Failed');
        expect((await run.attachments()).some(attachment => attachment.processInstanceTaskId === failed.id)).toBe(false);
    } finally {
        restore();
    }
    await restartFailed(run, 'Vorgangspaket erstellen');
    await completed(run);
    const generated = await automaticFile(run, 'vorgangspaket');
    const data = assertPackage(generated.bytes, 'Instance', run.caseNumber);
    const restored = data.attachments.find(item => item.key === file.key)!;
    expect(pdfText(data.entries.get(restored.path!)!)).toContain('SPEICHERFEHLER');
});

test('produces a valid PDF after the rendering service recovers', {tag: ['@requires-auth', '@writes', '@isolated', '@external-service', '@fault-injection']}, async ({exportFixture}) => {
    const port = Number(process.env.PROSUNA_E2E_GOTENBERG_PROXY_PORT);
    test.skip(!Number.isSafeInteger(port) || port <= 0 || !process.env.PROSUNA_E2E_GOTENBERG_TARGET_URL,
        'Requires a backend configured to use the local Gotenberg test proxy and PROSUNA_E2E_GOTENBERG_TARGET_URL.');
    const proxy = await startGotenbergProxy(port, process.env.PROSUNA_E2E_GOTENBERG_TARGET_URL!);
    try {
        const run = await exportFixture.start({uploads: false, model: model => {
            graph(model, [...prefix, ['pruefung', 'pdfVoll', 'output'], ['pdfVoll', 'abschluss', 'output']]);
        }});
        proxy.fail(run.caseNumber);
        const dialog = await expectFailedDownload(run, 'Pdf', 500, /Verlaufsprotokoll konnte nicht als PDF erstellt werden|Export konnte nicht erstellt werden/);
        await dialog.getByRole('button', {name: 'Abbrechen'}).click();
        expect(proxy.rejected).toBeGreaterThan(0);
        await run.completeFirst();
        const failed = await run.waitForTask('pdfVoll', 'Failed');
        expect((await run.attachments()).some(file => file.processInstanceTaskId === failed.id)).toBe(false);
        proxy.recover();
        await restartFailed(run, 'Verlaufsprotokoll vollständig erstellen');
        await completed(run);
        expect(pdfText((await automaticFile(run, 'pdfVoll')).bytes)).toContain(run.caseNumber);
    } finally {
        await proxy.close();
    }
});
