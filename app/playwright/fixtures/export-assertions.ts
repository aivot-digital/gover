import {expect} from '@playwright/test';
import {type Node, type ExportRun} from './process';
import {type ArchivePackage, type ExportStep} from './artifacts';

export const initialKeys = ['eingang', 'aktenzeichen', 'pruefung'];
export const automaticKeys = ['pdfVoll', 'pdfAusschnitt', 'verlaufspaket', 'vorgangspaket'];
export const finalKeys = [...initialKeys, 'datenAendern', 'pruefnachweis', ...automaticKeys, 'exportPruefen', 'abschluss'];
export const initialNames = ['Testformular übermitteln', 'Testaktenzeichen vergeben', 'Angaben prüfen und ergänzen'];

export function selectedNode(run: ExportRun, dataKey: string): Node {
    const node = run.nodes.find(candidate => candidate.dataKey === dataKey);
    expect(node, `Prozesselement ${dataKey}`).toBeDefined();
    return node!;
}

export async function task(run: ExportRun, dataKey: string) {
    const tasks = await run.tasks();
    const found = tasks.find(candidate => candidate.processNodeId === selectedNode(run, dataKey).id && candidate.status !== 'Restarted');
    expect(found, `Aufgabe ${dataKey}`).toBeDefined();
    return found!;
}

export function archiveStep(archive: ArchivePackage, dataKey: string): ExportStep {
    const step = archive.history.find(candidate => candidate.dataKey === dataKey);
    expect(step, `Archivierte Aufgabe ${dataKey}`).toBeDefined();
    return step!;
}

export function expectDownload(download: {fileName: string; contentType: string; responseHeaders: Record<string, string>; bytes: Buffer}, fileName: string, mime: string) {
    expect(download.fileName).toBe(fileName);
    expect(download.contentType.split(';')[0]).toBe(mime);
    expect(download.responseHeaders['cache-control']).toContain('no-store');
    expect(download.responseHeaders['content-disposition']).toContain('attachment');
    expect(download.bytes.length).toBeGreaterThan(0);
}

export function expectPdfSummary(text: string, run: ExportRun) {
    expect(text).toContain(run.caseNumber);
    expect(text).toContain('Vorgangskennung');
    expect(text).toContain('AZ-EXPORT-TEST-001');
    expect(text).toContain('Testvorgang');
    expect(text).toContain('Prozessversion bei Beginn');
    expect(text).toContain('Beginn');
    expect(text).toContain('Exportiert am');
    expect(text).toMatch(/Seite 1 von \d+/u);
}

export async function compareAttachmentBytes(run: ExportRun, archive: ArchivePackage) {
    for (const attachment of archive.attachments.filter(file => file.path != null)) {
        expect(archive.entries.get(attachment.path!)?.equals(await run.attachmentBytes(attachment.key)),
            'The exported attachment must match the stored file').toBe(true);
    }
}

export async function reachAutomaticExports(run: ExportRun) {
    await run.completeFirst();
    await run.waitForTask('exportPruefen', 'AwaitingStaff');
}

export async function manualAttachmentSelection(run: ExportRun) {
    const files = await run.attachments();
    const expectedKeys = files.map(file => file.key).sort();
    const uploadFiles = files.filter(file => run.uploads.some(upload => upload.name === file.originalFileName));
    expect(uploadFiles.length).toBe(run.uploads.length);
    expect(files.length).toBeGreaterThanOrEqual(3);
    return {expectedKeys, uploadFiles};
}

export async function loadAutomaticFiles(run: ExportRun, dataKeys: string[]) {
    const attachments = await run.attachments();
    const generated = new Map<string, {key: string; bytes: Buffer; fileName: string}>();
    for (const dataKey of dataKeys) {
        const current = await task(run, dataKey);
        expect(current.status).toBe('Completed');
        const files = attachments.filter(attachment => attachment.processInstanceTaskId === current.id);
        expect(files).toHaveLength(1);
        const file = files[0];
        generated.set(dataKey, {key: file.key, fileName: file.fileName, bytes: await run.attachmentBytes(file.key)});
    }
    return generated;
}
