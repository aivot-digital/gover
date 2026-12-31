import {readFile} from 'node:fs/promises';
import {expect} from '@playwright/test';
import {test} from '../../fixtures/process';
import {assertNoSecrets, assertPackage, pdfText} from '../../fixtures/artifacts';
import {
    automaticKeys, finalKeys, task, archiveStep,
    expectPdfSummary, loadAutomaticFiles, reachAutomaticExports,
} from '../../fixtures/export-assertions';

test('delivers each automatic export as a separate downloadable attachment', {tag: ['@requires-auth', '@writes']}, async ({exportFixture}) => {
    const run = await exportFixture.start();
    await reachAutomaticExports(run);
    const tasks = await run.tasks();
    const attachments = await run.attachments();
    const sets = (await run.api.get<{content: Array<{id: number; dataKey: string; name: string; processInstanceTaskId: number}>}>(
        `/api/process-instance-attachment-sets/?processInstanceId=${run.instanceId}&size=100`,
    )).content;
    const generated = new Map<string, {key: string; bytes: Buffer; fileName: string}>();
    await run.openStaff('exportPruefen');
    for (const dataKey of automaticKeys) {
        const current = await task(run, dataKey);
        expect(current.status).toBe('Completed');
        const next = tasks.find(candidate => candidate.previousProcessInstanceTaskId === current.id);
        expect(next?.previousProcessNodePortKey).toBe('output');
        const file = attachments.filter(attachment => attachment.processInstanceTaskId === current.id);
        expect(file).toHaveLength(1);
        const set = sets.filter(candidate => candidate.processInstanceTaskId === current.id);
        expect(set).toHaveLength(1);
        expect(set[0]).toMatchObject({id: file[0].attachmentSetId, dataKey, name: file[0].fileName});
        const downloadEvent = run.staff.waitForEvent('download');
        await run.staff.getByRole('button', {name: `${file[0].fileName} herunterladen`, exact: true}).click();
        const download = await downloadEvent;
        const path = await download.path();
        expect(path).toBeTruthy();
        const bytes = await readFile(path!);
        expect(download.suggestedFilename()).toBe(file[0].fileName);
        expect(bytes.equals(await run.attachmentBytes(file[0].key)), 'Downloaded attachment matches the stored export').toBe(true);
        generated.set(dataKey, {key: file[0].key, bytes, fileName: file[0].fileName});
    }
    const full = generated.get('pdfVoll')!;
    expect(full.fileName).toBe(`Vorgangsverlauf-${run.caseNumber}.pdf`);
    const text = pdfText(full.bytes);
    expectPdfSummary(text, run);
    expect(text).toContain('Bisheriger Verlauf mit 5 Aufgaben');
    expect(text).toContain('5. Fachlichen Prüfnachweis erstellen');
    expect(text).toContain('Vermerk vor dem Export – geprüft');
    expect(text).not.toContain('6. Verlaufsprotokoll vollständig erstellen');
    expect(generated.get('verlaufspaket')!.fileName).toBe(`Verlaufspaket-${run.caseNumber}.zip`);
    expect(generated.get('vorgangspaket')!.fileName).toBe('Vorgangspaket – Exportprüfung.zip');
    expect(pdfText(generated.get('pdfAusschnitt')!.bytes)).toContain(run.caseNumber);
    assertPackage(generated.get('verlaufspaket')!.bytes, 'History', run.caseNumber);
    assertPackage(generated.get('vorgangspaket')!.bytes, 'Instance', run.caseNumber);
});

test('starts the automatic PDF at the selected process element', {tag: ['@requires-auth', '@writes']}, async ({exportFixture}) => {
    const run = await exportFixture.start();
    await reachAutomaticExports(run);
    const generated = await loadAutomaticFiles(run, ['pdfAusschnitt']);
    const selected = generated.get('pdfAusschnitt')!;
    expect(selected.fileName).toBe('Verlaufsprotokoll – Prüfausschnitt.pdf');
    const text = pdfText(selected.bytes);
    expect(text).toContain('Ausschnitt aus dem Vorgangsverlauf (Aufgaben 3 bis 6)');
    expect(text).toContain('3. Angaben prüfen und ergänzen');
    expect(text).toContain('6. Verlaufsprotokoll vollständig erstellen');
    expect(text).not.toContain('1. Testformular übermitteln');
    expect(text).not.toContain('2. Testaktenzeichen vergeben');
    expect(text).not.toContain('7. Verlaufsprotokoll als Ausschnitt erstellen');
    expect(text).not.toContain('Ereignisse des Vorgangs');
});

test('keeps the automatic export unchanged when the case advances', {tag: ['@requires-auth', '@writes']}, async ({exportFixture}) => {
    const run = await exportFixture.start();
    await reachAutomaticExports(run);
    const current = await task(run, 'vorgangspaket');
    const key = String(current.nodeData.attachmentKey);
    const original = await run.attachmentBytes(key);
    const archive = assertPackage(original, 'Instance', run.caseNumber);
    expect(archive.instance.status).toBe('Running');
    expect(archive.history.map(step => step.dataKey)).toEqual(finalKeys.slice(0, 8));
    expect(archive.instance.exportedAt).toBe(current.started);
    expect(archive.events.some(event => event.taskId === current.id)).toBe(false);
    expect(archive.attachments.some(file => file.taskId === current.id)).toBe(false);
    expect(archive.pdfText).not.toContain('9. Vorgangspaket erstellen');
    await run.completeFinal();
    await expect.poll(async () => (await run.instance()).status).toBe('Completed');
    expect(original.equals(await run.attachmentBytes(key)), 'The stored export remains unchanged').toBe(true);
    const later = assertPackage((await run.download('History')).bytes, 'History', run.caseNumber);
    expect(later.history.map(step => step.dataKey)).toEqual(finalKeys);
    expect(later.instance.status).toBe('Completed');
    expect(later.pdfText).toContain('11. Testvorgang abschließen');
    expect(later.taskData(archiveStep(later, 'exportPruefen')).processData.abschluss).toMatchObject({ergebnis: 'Exportdateien geprüft'});
});

test('passes only mapped export details to the next task', {tag: ['@requires-auth', '@writes']}, async ({exportFixture}) => {
    const run = await exportFixture.start();
    await reachAutomaticExports(run);
    const tasks = await run.tasks();
    const generated = await loadAutomaticFiles(run, automaticKeys);
    await run.openStaff('exportPruefen');
    await expect(run.staff.getByRole('textbox', {name: /^Dateiname des Vorgangspakets/})).toHaveValue('Vorgangspaket – Exportprüfung.zip');
    const taskCount = run.staff.getByRole('spinbutton', {name: /^Anzahl der Aufgaben im Vorgangspaket/})
        .or(run.staff.getByRole('textbox', {name: /^Anzahl der Aufgaben im Vorgangspaket/}));
    await expect(taskCount).toHaveValue('8');
    for (const file of generated.values()) {
        await expect(run.staff.getByRole('button', {name: `${file.fileName} herunterladen`, exact: true})).toBeVisible();
    }
    const counts = [5, 4, 7, 8];
    for (const [index, dataKey] of automaticKeys.entries()) {
        const current = await task(run, dataKey);
        const file = generated.get(dataKey)!;
        expect(current.nodeData).toMatchObject({
            fileName: file.fileName, attachmentKey: file.key, sizeBytes: file.bytes.length, taskCount: counts[index],
            mimeType: index < 2 ? 'application/pdf' : 'application/zip', scope: ['Pdf', 'Pdf', 'History', 'Instance'][index],
            exportedAt: expect.any(String),
            files: [expect.objectContaining({name: file.fileName, originalFileName: file.fileName, size: file.bytes.length,
                uri: `process-instance-attachment:${file.key}`})],
        });
        expect(Number.isNaN(Date.parse(String(current.nodeData.exportedAt)))).toBe(false);
        const nextTask = tasks.find(candidate => candidate.previousProcessInstanceTaskId === current.id);
        expect(nextTask).toBeDefined();
        expect(nextTask!.previousProcessNodePortKey).toBe('output');
        const previous = tasks.find(candidate => candidate.id === current.previousProcessInstanceTaskId);
        expect(previous).toBeDefined();
        if (dataKey !== 'vorgangspaket') {
            expect(current.processData).toEqual(previous!.processData);
        } else {
            expect(current.processData).toEqual({
                ...previous!.processData,
                exportErgebnis: {
                    dateiname: file.fileName, dateigroesse: file.bytes.length,
                    aufgabenanzahl: counts[index], exportzeitpunkt: current.nodeData.exportedAt,
                },
            });
        }
    }
});

test('preserves added, changed and removed values in the exported history', {tag: ['@requires-auth', '@writes']}, async ({exportFixture}) => {
    const run = await exportFixture.start();
    await reachAutomaticExports(run);
    const generated = await loadAutomaticFiles(run, automaticKeys);
    const instance = assertPackage(generated.get('vorgangspaket')!.bytes, 'Instance', run.caseNumber);
    const updated = instance.taskData(archiveStep(instance, 'datenAendern'));
    expect(updated.changes.available).toBe(true);
    expect(updated.changes.changes).toEqual(expect.arrayContaining([
        {path: ['veranstaltung', 'ort'], kind: 'changed', before: 'Rathaus', after: 'Stadtpark'},
        {path: ['pruefung', 'freigegebenerOrt'], kind: 'added', before: null, after: 'Stadtpark'},
        {path: ['veranstaltung', 'vorlaeufig'], kind: 'removed', before: 'Entwurf 1', after: null},
    ]));
    expect(updated.processData.veranstaltung).toMatchObject({ort: 'Stadtpark', teilnehmende: 42});
    expect(updated.processData.veranstaltung).not.toHaveProperty('vorlaeufig');
    expect(updated.changes.changes.some(change => change.path.includes('teilnehmende'))).toBe(false);
    expect(instance.taskData(archiveStep(instance, 'pdfVoll')).changes).toEqual({available: true, changes: []});
});

test('omits internal storage references from automatic PDF and ZIP exports', {tag: ['@requires-auth', '@writes']}, async ({exportFixture}) => {
    const run = await exportFixture.start();
    await reachAutomaticExports(run);
    const tasks = await run.tasks();
    const attachments = await run.attachments();
    const generated = await loadAutomaticFiles(run, automaticKeys);
    const history = assertPackage(generated.get('verlaufspaket')!.bytes, 'History', run.caseNumber);
    const instance = assertPackage(generated.get('vorgangspaket')!.bytes, 'Instance', run.caseNumber);
    const proof = instance.taskData(archiveStep(instance, 'pruefnachweis'));
    const proofTask = await task(run, 'pruefnachweis');
    expect(proofTask.nodeData.storagePathFromRoot).toEqual(expect.any(String));
    expect(proofTask.nodeData.storageProviderId).toEqual(expect.any(Number));
    expect(proofTask.processData.interneTestdaten).toMatchObject({
        speicherpfad: proofTask.nodeData.storagePathFromRoot,
        speicheranbieter: proofTask.nodeData.storageProviderId,
    });
    expect(proof.nodeData.fileName).toBe('Prüfnachweis.pdf');
    expect(proof.nodeData).not.toHaveProperty('storagePathFromRoot');
    expect(proof.nodeData).not.toHaveProperty('storageProviderId');
    expect(proof.processData.interneTestdaten ?? {}).not.toHaveProperty('speicherpfad');
    expect(proof.processData.interneTestdaten ?? {}).not.toHaveProperty('speicheranbieter');
    const secrets = [
        ...attachments.map(attachment => attachment.storagePathFromRoot),
        ...tasks.map(item => item.accessKey),
        (await run.instance()).accessKey,
    ].filter(Boolean);
    assertNoSecrets(instance, secrets);
    assertNoSecrets(history, secrets);
    assertNoSecrets(generated.get('pdfVoll')!.bytes, secrets);
});
