import {expect} from '@playwright/test';
import {test} from '../../fixtures/process';
import {assertPackage, pdfText} from '../../fixtures/artifacts';
import {
    initialKeys, initialNames, finalKeys, task, archiveStep,
    compareAttachmentBytes, manualAttachmentSelection, expectPdfSummary, expectDownload, reachAutomaticExports,
} from '../../fixtures/export-assertions';

test('downloads the current case history as a PDF in processing order', {tag: ['@requires-auth', '@writes']}, async ({exportFixture}) => {
    const run = await exportFixture.start();
    const download = await run.download('Pdf');
    expectDownload(download, `Vorgangsverlauf-${run.caseNumber}.pdf`, 'application/pdf');
    const text = pdfText(download.bytes);
    expectPdfSummary(text, run);
    expect(text).toContain('Bisheriger Verlauf mit 3 Aufgaben');
    expect(text).toContain(`${run.caseNumber} Gestartet`);
    expect(text).toContain('Status: Wartet auf Bearbeitung');
    const positions = initialNames.map((name, i) => text.indexOf(`${i + 1}. ${name}`));
    expect(positions.every(position => position >= 0)).toBe(true);
    expect(positions).toEqual([...positions].sort((a, b) => a - b));
    expect(text).not.toContain('4. Vorgangsdaten gezielt verändern');
});

test('keeps the original task numbers and both ends of a PDF excerpt', {tag: ['@requires-auth', '@writes']}, async ({exportFixture}) => {
    const run = await exportFixture.start();
    const firstTask = await task(run, 'aktenzeichen');
    const lastTask = await task(run, 'pruefung');
    const download = await run.download('Pdf', {firstTaskId: firstTask.id, lastTaskId: lastTask.id});
    expectDownload(download, `Vorgangsverlauf-${run.caseNumber}.pdf`, 'application/pdf');
    const text = pdfText(download.bytes);
    expectPdfSummary(text, run);
    expect(text).toContain('Ausschnitt aus dem Vorgangsverlauf (Aufgaben 2 bis 3)');
    expect(text).toContain(`2. ${initialNames[1]}`);
    expect(text).toContain(`3. ${initialNames[2]}`);
    expect(text).not.toContain(`1. ${initialNames[0]}`);
    expect(text).not.toContain('Ereignisse des Vorgangs');
    expect(text).toContain('Weitere Aufgaben und vorgangsweite Ereignisse sind ausgeblendet');
});

test('downloads a single PDF task without including its predecessor', {tag: ['@requires-auth', '@writes']}, async ({exportFixture}) => {
    const run = await exportFixture.start();
    const lastTask = await task(run, 'pruefung');
    const single = pdfText((await run.download('Pdf', {firstTaskId: lastTask.id, lastTaskId: lastTask.id})).bytes);
    expect(single).toContain('Ausschnitt aus dem Vorgangsverlauf (Aufgabe 3)');
    expect(single).toContain(`3. ${initialNames[2]}`);
    expect(single).not.toContain(`2. ${initialNames[1]}`);
});

test('lists attachments without including their files in a history package', {tag: ['@requires-auth', '@writes']}, async ({exportFixture}) => {
    const run = await exportFixture.start();
    const {expectedKeys} = await manualAttachmentSelection(run);
    const download = await run.download('History');
    expectDownload(download, `Verlaufspaket-${run.caseNumber}.zip`, 'application/zip');
    const archive = assertPackage(download.bytes, 'History', run.caseNumber);
    expect(archive.instance.status).toBe('Running');
    expect(archive.instance.fileNumbers).toContain('AZ-EXPORT-TEST-001');
    expect(archive.instance.test).toBe(true);
    expect(archive.history.map(step => step.dataKey)).toEqual(initialKeys);
    expect(archive.events.length).toBeGreaterThan(0);
    const intake = archive.taskData(archiveStep(archive, 'eingang'));
    expect(intake.processData.veranstaltung).toMatchObject({
        titel: 'Frühlingsfest – Musik & Begegnung', ort: 'Rathaus', neuerOrt: 'Stadtpark',
        vorlaeufig: 'Entwurf 1', teilnehmende: 42, beschreibung: 'Erste Beschreibung',
    });
    expect(archive.taskData(archiveStep(archive, 'aktenzeichen')).nodeData).toMatchObject({fileNumber: 'AZ-EXPORT-TEST-001'});
    expect(archive.attachments.map(file => file.key).sort()).toEqual(expectedKeys);
    expect(archive.attachments.every(file => file.exclusionCode === 'HISTORY_ONLY' && file.path == null)).toBe(true);
    expect([...archive.entries.keys()].some(path => path.startsWith('attachments/files/'))).toBe(false);
    expect(archive.manifest.attachmentSelection).toBe(false);
    expect(archive.entries.get('README.md')!.toString()).toMatch(/Die Dateien\s+selbst sind nicht beigefügt\./u);
    expectPdfSummary(archive.pdfText, run);
});

test('preserves every attachment including PDFs with identical names', {tag: ['@requires-auth', '@writes']}, async ({exportFixture}) => {
    const run = await exportFixture.start();
    const {expectedKeys} = await manualAttachmentSelection(run);
    const download = await run.download('Instance');
    expectDownload(download, `Vorgangspaket-${run.caseNumber}.zip`, 'application/zip');
    const archive = assertPackage(download.bytes, 'Instance', run.caseNumber);
    expect(archive.manifest.attachmentSelection).toBe(false);
    expect(archive.attachments.map(file => file.key).sort()).toEqual(expectedKeys);
    expect(archive.attachments.every(file => file.path != null)).toBe(true);
    await compareAttachmentBytes(run, archive);
    for (const upload of run.uploads) {
        // Both PDF uploads deliberately share their filename but have different contents.
        const matchingFiles = archive.attachments.filter(file => file.originalFileName === upload.name && file.path != null);
        expect(matchingFiles.filter(file => archive.entries.get(file.path!)?.equals(upload.bytes))).toHaveLength(1);
    }
    const duplicateNames = archive.attachments.filter(file => file.fileName === 'Nachweis.pdf');
    expect(duplicateNames).toHaveLength(2);
    expect(new Set(duplicateNames.map(file => file.path)).size).toBe(2);
});

test('downloads only the selected attachment and retains the complete index', {tag: ['@requires-auth', '@writes']}, async ({exportFixture}) => {
    const run = await exportFixture.start();
    const {expectedKeys, uploadFiles} = await manualAttachmentSelection(run);
    const selected = uploadFiles[0];
    const archive = assertPackage((await run.download('Instance', {attachmentKeys: [selected.key]})).bytes, 'Instance', run.caseNumber);
    expect(archive.manifest.attachmentSelection).toBe(true);
    expect(archive.attachments.map(file => file.key).sort()).toEqual(expectedKeys);
    expect(archive.history.map(step => step.dataKey)).toEqual(initialKeys);
    expect(archive.attachments.filter(file => file.path != null).map(file => file.key)).toEqual([selected.key]);
    expect(archive.attachments.filter(file => file.key !== selected.key).every(file => file.exclusionCode === 'NOT_SELECTED')).toBe(true);
    await compareAttachmentBytes(run, archive);
    expect(archive.entries.get('README.md')!.toString()).toContain('nur die für den Export ausgewählten Anlagen');
});

test('shows work completed between two history exports', {tag: ['@requires-auth', '@writes']}, async ({exportFixture}) => {
    const run = await exportFixture.start();
    const before = assertPackage((await run.download('History')).bytes, 'History', run.caseNumber);
    expect(before.instance.status).toBe('Running');
    expect(before.instance.finished).toBeNull();
    expect(before.history.map(step => step.dataKey)).toEqual(initialKeys);
    await reachAutomaticExports(run);
    await run.completeFinal();
    await expect.poll(async () => (await run.instance()).status).toBe('Completed');
    const after = assertPackage((await run.download('History')).bytes, 'History', run.caseNumber);
    expect(after.instance.status).toBe('Completed');
    expect(after.instance.finished).toBeTruthy();
    expect(after.history.map(step => step.dataKey)).toEqual(finalKeys);
    expect(after.history.every(step => step.status === 'Completed')).toBe(true);
    expect(Date.parse(after.manifest.exportedAt)).toBeGreaterThan(Date.parse(before.manifest.exportedAt));
    expect(after.pdfText).toContain('11. Testvorgang abschließen');
    expect(after.pdfText).toContain('Vermerk vor dem Export – geprüft');
    expect(after.taskData(archiveStep(after, 'exportPruefen')).processData.abschluss).toMatchObject({ergebnis: 'Exportdateien geprüft'});
    expect(before.pdfText).not.toContain('11. Testvorgang abschließen');
});
