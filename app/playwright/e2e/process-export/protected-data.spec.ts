import {randomUUID} from 'node:crypto';
import {expect} from '@playwright/test';
import {test} from '../../fixtures/process';
import {assertNoSecrets, assertPackage, pdfText} from '../../fixtures/artifacts';
import {assertProtectedReferences, unescapeMarkdown} from '../../fixtures/export-redaction';

test('excludes unsent staff drafts from the history package', {tag: ['@requires-auth', '@writes']}, async ({exportFixture}) => {
    const run = await exportFixture.start();
    const instance = await run.instance();
    const task = await run.waitForTask('pruefung', 'AwaitingStaff');
    const file = (await run.attachments()).find(attachment => Boolean(attachment.storagePathFromRoot));
    expect(file).toBeDefined();
    expect(Boolean(instance.accessKey && task.accessKey)).toBe(true);
    const draftMarker = `E2E-ENTWURF-${randomUUID()}`;
    await run.openStaff('pruefung');
    await run.staff.getByRole('textbox', {name: /Beschreibung ergänzen/}).fill(draftMarker);
    // Verify that this value actually reached the stored runtime data before checking its absence in the archive.
    await expect.poll(async () => {
        const current = (await run.tasks()).find(entry => entry.id === task.id);
        return JSON.stringify(current?.runtimeData ?? {}).includes(draftMarker);
    }).toBe(true);
    const draftExport = assertPackage((await run.download('History')).bytes, 'History', run.caseNumber);
    assertNoSecrets(draftExport, [draftMarker, instance.accessKey, task.accessKey, file!.storagePathFromRoot]);
});

test('removes access keys and storage paths while retaining the business remark', {tag: ['@requires-auth', '@writes']}, async ({exportFixture}) => {
    const run = await exportFixture.start();
    const instance = await run.instance();
    const task = await run.waitForTask('pruefung', 'AwaitingStaff');
    const file = (await run.attachments()).find(attachment => Boolean(attachment.storagePathFromRoot));
    expect(file).toBeDefined();
    expect(Boolean(instance.accessKey && task.accessKey)).toBe(true);
    const businessRemark = 'E2E geprüfter Vermerk – Fachliche Angabe bleibt erhalten';
    const references = {instanceKey: instance.accessKey, taskKey: task.accessKey, storagePath: file!.storagePathFromRoot};
    const referenceValues = Object.values(references);
    const foundReferences = (value: unknown) => Object.fromEntries(Object.entries(references)
        .map(([label, reference]) => [label, unescapeMarkdown(value).includes(reference)]));
    const allPresent = {instanceKey: true, taskKey: true, storagePath: true};
    await run.openStaff('pruefung');
    await run.staff.getByRole('textbox', {name: /^Beschreibung ergänzen/}).fill('Erste Beschreibung – geprüft');
    await run.staff.getByRole('textbox', {name: /^Prüfergebnis/}).fill('Fachlich geprüft');
    // Playwright records filled text in step titles. Insert this case's keys without exposing them in the report.
    const remark = run.staff.getByRole('textbox', {name: /^Vermerk/});
    await remark.focus();
    await remark.evaluate((_, value) => {
        if (!document.execCommand('insertText', false, value)) throw new Error('Cannot enter the confidential test reference.');
    }, `${businessRemark} ${referenceValues.join(' ')}`);
    // Wait for the actual authored remark to be stored, then complete the task. This also avoids a race with autosave.
    await expect.poll(async () => {
        const current = (await run.tasks()).find(entry => entry.id === task.id);
        const draft = current?.runtimeData.staffTaskViewData as {manualActionRemark?: {value?: string}} | undefined;
        return foundReferences(draft?.manualActionRemark?.value);
    }, {message: 'All three reference types occur in the persisted draft'}).toEqual(allPresent);
    await run.staff.getByRole('button', {name: 'Erledigung bestätigen', exact: true}).click();
    await run.waitForTask('pruefung', 'Completed');
    await run.waitForTask('exportPruefen', 'AwaitingStaff');
    const completed = (await run.tasks()).find(entry => entry.id === task.id)!;
    expect(foundReferences(completed.nodeData.remark), 'All reference types occur in the saved remark').toEqual(allPresent);
    const generated = await run.waitForTask('pruefnachweis', 'Completed');
    const technicalPath = generated.nodeData.storagePathFromRoot;
    expect(typeof technicalPath).toBe('string');
    const stored = generated.processData.interneTestdaten as Record<string, unknown>;
    expect(stored.speicherpfad === technicalPath).toBe(true);
    expect(typeof stored.speicheranbieter).toBe('number');

    const packageExport = assertPackage((await run.download('History')).bytes, 'History', run.caseNumber);
    const standalonePdf = (await run.download('Pdf')).bytes;
    const standaloneText = pdfText(standalonePdf);
    const protectedReferences = {...references, generatedStoragePath: String(technicalPath)};
    assertProtectedReferences(packageExport, standaloneText, protectedReferences);
    expect(standaloneText.includes(businessRemark), 'Business remark remains in PDF').toBe(true);
    const check = packageExport.history.find(step => step.taskId === completed.id)!;
    const exportedRemark = packageExport.taskData(check).nodeData.remark;
    const removed = {instanceKey: false, taskKey: false, storagePath: false};
    expect.soft(foundReferences(exportedRemark), 'Reference types remaining in exported Markdown').toEqual(removed);
    expect.soft(foundReferences(check.summary), 'Reference types remaining in exported execution summary').toEqual(removed);
    expect(String(exportedRemark ?? '').includes(businessRemark), 'Business remark remains in exported Markdown').toBe(true);
    const report = packageExport.history.find(step => step.taskId === generated.id)!;
    const exportedData = packageExport.taskData(report);
    expect(Object.hasOwn(exportedData.nodeData, 'storagePathFromRoot')).toBe(false);
    expect(Object.hasOwn(exportedData.nodeData, 'storageProviderId')).toBe(false);
    const projectedInternalData = exportedData.processData.interneTestdaten as Record<string, unknown> | undefined;
    expect(Object.hasOwn(projectedInternalData ?? {}, 'speicherpfad')).toBe(false);
    expect(Object.hasOwn(projectedInternalData ?? {}, 'speicheranbieter')).toBe(false);
    expect(exportedData.processData).toHaveProperty('pruefung.nachweisDateiname', 'Prüfnachweis.pdf');
});
