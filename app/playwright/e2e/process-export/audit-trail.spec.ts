import {expect} from '@playwright/test';
import {Permission} from '../../../src/data/permissions/permission';
import {test, type ExportRun} from '../../fixtures/process';
import {assertPackage, pdfText} from '../../fixtures/artifacts';
import {press} from '../../reporting/scenario';

const exportButton = 'Vorgang exportieren';

interface AuditEntry {
    id: number;
    actorId: string;
    actorType: string;
    triggerType: string;
    entityType: string;
    entityRef: string;
    entityRefType: string;
    module: string;
    metadata: {scope: string; excerpt: boolean; taskCount: number; attachmentCount: number};
}

async function exportAuditEntries(run: ExportRun) {
    const query = new URLSearchParams({triggerType: 'Export', entityRef: String(run.instanceId), size: '100'});
    const result = await run.api.get<{content: AuditEntry[]}>(`/api/audit-logs/?${query}`);
    return result.content.filter(row => row.triggerType === 'Export' && row.entityType === 'ProcessInstanceEntity'
        && row.entityRef === String(run.instanceId));
}

test('records each successful export once in the audit log', {tag: ['@requires-auth', '@writes']}, async ({exportFixture}) => {
    const run = await exportFixture.start();
    await run.api.ensurePermissions(Permission.AUDIT_LOG_READ);
    const actor = await run.api.get<{id: string}>('/api/users/self/');
    const path = `/api/process-instances/${run.instanceId}/export/`;
    const options = await run.api.get<{tasks: {id: number}[]; attachments: {key: string}[]}>(path);
    expect(options.tasks.length).toBeGreaterThan(0);
    expect(options.attachments.length).toBeGreaterThan(0);
    expect(await exportAuditEntries(run)).toHaveLength(0);

    const pdf = await run.download('Pdf');
    expect(pdfText(pdf.bytes)).toContain('Vorgangsverlauf');
    await expect.poll(() => exportAuditEntries(run)).toHaveLength(1);
    const first = (await exportAuditEntries(run))[0];
    expect(first).toMatchObject({actorId: actor.id, actorType: 'User', triggerType: 'Export', entityRef: String(run.instanceId),
        entityRefType: 'id', module: 'Vorgänge',
        metadata: {scope: 'Pdf', excerpt: false, taskCount: options.tasks.length, attachmentCount: 0}});

    const task = options.tasks[0];
    await run.download('Pdf', {firstTaskId: task.id, lastTaskId: task.id});
    await expect.poll(() => exportAuditEntries(run)).toHaveLength(2);
    const second = (await exportAuditEntries(run)).find(row => row.id !== first.id)!;
    expect(second).toMatchObject({actorId: actor.id, triggerType: 'Export',
        metadata: {scope: 'Pdf', excerpt: true, taskCount: 1, attachmentCount: 0}});

    const pkg = await run.download('Instance', {attachmentKeys: [options.attachments[0].key]});
    const archive = assertPackage(pkg.bytes, 'Instance', run.caseNumber);
    await expect.poll(() => exportAuditEntries(run)).toHaveLength(3);
    const third = (await exportAuditEntries(run)).find(row => row.id !== first.id && row.id !== second.id)!;
    expect(third).toMatchObject({actorId: actor.id, triggerType: 'Export',
        metadata: {scope: 'Instance', excerpt: false, taskCount: archive.history.length, attachmentCount: 1}});
});

test('closing the export dialog leaves the audit log unchanged', {tag: ['@requires-auth', '@writes']}, async ({exportFixture}) => {
    const run = await exportFixture.start();
    await run.api.ensurePermissions(Permission.AUDIT_LOG_READ);
    expect(await exportAuditEntries(run)).toHaveLength(0);

    await run.openExport();
    const dialog = run.staff.getByRole('dialog', {name: exportButton});
    await expect(dialog.getByRole('button', {name: 'Herunterladen'})).toBeEnabled();
    await press(dialog, 'Abbrechen');
    await expect(dialog).toHaveCount(0);
    expect(await exportAuditEntries(run)).toHaveLength(0);
});

test('rejecting an empty file selection leaves the audit log unchanged', {tag: ['@requires-auth', '@writes']}, async ({exportFixture}) => {
    const run = await exportFixture.start();
    await run.api.ensurePermissions(Permission.AUDIT_LOG_READ);
    const path = `/api/process-instances/${run.instanceId}/export/`;
    expect(await exportAuditEntries(run)).toHaveLength(0);
    const bad = await run.api.response('POST', path, {scope: 'Instance', attachmentKeys: []});
    expect(bad.status()).toBe(400);
    expect(await exportAuditEntries(run)).toHaveLength(0);
});
