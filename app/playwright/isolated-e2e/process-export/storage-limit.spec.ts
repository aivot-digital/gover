import {expect} from '@playwright/test';
import {Permission} from '../../../src/data/permissions/permission';
import {environment} from '../../fixtures/environment';
import {checkConfig} from '../../fixtures/isolation-policy';
import {test} from '../../fixtures/process';
import {pdfText} from '../../fixtures/artifacts';
import {requireIsolated} from '../../fixtures/isolation';

interface StorageProvider {
    id: number;
    name: string;
    type: string;
    systemProvider: boolean;
    readOnlyStorage: boolean;
    maxFileSizeInBytes: number | null;
    [key: string]: unknown;
}

test('retries an automatic export after restoring the storage limit', {tag: ['@requires-auth', '@writes', '@isolated', '@fault-injection']}, async ({exportFixture}) => {
    const marker = requireIsolated('@fault-injection');
    const run = await exportFixture.start({uploads: false, model: model => {
        const keys = ['eingang', 'aktenzeichen', 'pruefung', 'pdfVoll', 'abschluss'];
        model.nodes = model.nodes.filter(node => keys.includes(node.dataKey));
        model.edges = keys.slice(0, -1).map((key, index) => ({
            id: index + 1, processId: 0, processVersion: 1,
            fromNodeId: model.nodes.find(node => node.dataKey === key)!.id,
            toNodeId: model.nodes.find(node => node.dataKey === keys[index + 1])!.id,
            viaPort: index === 0 ? 'input' : 'output',
        }));
    }});
    await run.api.ensurePermissions(Permission.STORAGE_PROVIDER_READ, Permission.STORAGE_PROVIDER_UPDATE,
        Permission.PROCESS_INSTANCE_RESTART_FAILED);
    const formCopy = (await run.attachments()).find(attachment => attachment.originalFileName === 'Kopie der Angaben.pdf');
    expect(formCopy).toBeDefined();
    const providerPath = `/api/storage-providers/${formCopy!.storageProviderId}/`;
    const original = await run.api.get<StorageProvider>(providerPath);
    expect(original.id).toBe(formCopy!.storageProviderId);
    expect(original.type).toBe('Attachments');
    expect(original.systemProvider).toBe(false);
    expect(original.readOnlyStorage).toBe(false);
    const originalPdf = await run.download('Pdf');
    const limit = Math.max(1, Math.floor(originalPdf.bytes.length / 4));
    expect(limit).toBeLessThan(originalPdf.bytes.length);
    const setLimit = async (expected: number | null, value: number | null) => {
        const configResponse = await run.api.response('GET', '/api/public/system/app-config.js');
        expect(configResponse.ok()).toBe(true);
        checkConfig(await configResponse.text(), environment.baseURL, marker);
        const current = await run.api.get<StorageProvider>(providerPath);
        expect(current.id === original.id && current.type === original.type && current.name === original.name
            && !current.systemProvider && !current.readOnlyStorage, 'Verify the disposable storage provider').toBe(true);
        if (current.maxFileSizeInBytes === value) return;
        expect(current.maxFileSizeInBytes, 'Do not overwrite a concurrent storage change').toBe(expected);
        const updated = await run.api.put<StorageProvider>(providerPath, {...current, maxFileSizeInBytes: value});
        expect(updated.maxFileSizeInBytes).toBe(value);
    };
    let failedTaskId: number;
    try {
        await setLimit(original.maxFileSizeInBytes, limit);
        const manual = await run.download('Pdf');
        expect(manual.bytes.length).toBeGreaterThan(limit);
        expect(pdfText(manual.bytes)).toContain(run.caseNumber);
        await run.completeFirst();
        const failed = await run.waitForTask('pdfVoll', 'Failed');
        failedTaskId = failed.id;
        expect((await run.attachments()).some(attachment => attachment.processInstanceTaskId === failed.id)).toBe(false);
        const sets = await run.api.all(`/api/process-instance-attachment-sets/?processInstanceId=${run.instanceId}&processInstanceTaskId=${failed.id}`);
        expect(sets).toEqual([]);
        const events = await run.api.all<{level: string; message: string}>(
            `/api/process-instance-events/?processInstanceId=${run.instanceId}&processInstanceTaskId=${failed.id}`,
        );
        expect(events.some(event => event.level === 'Error' && event.message.includes('Die Exportdatei überschreitet die zulässige Dateigröße des Speicheranbieters'))).toBe(true);
    } finally {
        await setLimit(limit, original.maxFileSizeInBytes);
    }
    const restart = await run.api.response('PUT', `/api/process-instance-tasks/${failedTaskId}/rerun-failed/`);
    expect(restart.ok()).toBe(true);
    await expect.poll(async () => (await run.tasks()).find(task => task.id === failedTaskId)?.status).toBe('Restarted');
    const exported = await run.waitForTask('pdfVoll', 'Completed');
    await run.waitForTask('abschluss', 'Completed');
    expect(exported.restartForTaskId).toBe(failedTaskId);
    const attachments = (await run.attachments()).filter(attachment => attachment.processInstanceTaskId === exported.id);
    expect(attachments).toHaveLength(1);
    const generated = await run.attachmentBytes(attachments[0].key);
    expect(generated.length).toBeGreaterThan(limit);
    expect(pdfText(generated)).toContain(run.caseNumber);
});
