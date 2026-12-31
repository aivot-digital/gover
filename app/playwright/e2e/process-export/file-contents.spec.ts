import {expect} from '@playwright/test';
import {test, literal} from '../../fixtures/process';
import {assertPackage, pdfText} from '../../fixtures/artifacts';
import {findNode, graph, prefix, simpleFinish, completed, automaticFile, testPdf, uploadPdf} from '../../fixtures/export-scenarios';

test('includes just the submission copy when no files were uploaded', {tag: ['@requires-auth', '@writes']}, async ({exportFixture}) => {
    const run = await exportFixture.start({uploads: false});
    const downloaded = assertPackage((await run.download('Instance')).bytes, 'Instance', run.caseNumber);
    expect(downloaded.attachments).toHaveLength(1);
    expect(downloaded.attachments[0].originalFileName).toBe('Kopie der Angaben.pdf');
    expect(pdfText(downloaded.entries.get(downloaded.attachments[0].path!)!)).toContain('Bezeichnung der Veranstaltung');
});

test('keeps identically named files separate and omits the removed draft', {tag: ['@requires-auth', '@writes']}, async ({exportFixture}) => {
    const first = testPdf('TEST-DUPLIKAT-A');
    const second = testPdf('TEST-DUPLIKAT-B');
    const discarded = testPdf('TEST-NUR-ZWISCHENZEITLICH');
    const run = await exportFixture.start({uploads: false, model: model => {
        const definition = findNode(model, 'pruefung').configuration.ui_definition as {value: {children: unknown[]}};
        definition.value.children.push({type: 22, id: 'vorlaeufigeAnlage', label: 'Vorläufige Anlage', destinationKey: 'temp.attachment',
            weight: 12, extensions: ['pdf'], isMultifile: false, minFiles: 0, maxFiles: 1, submittedFileName: 'Entwurf'});
        simpleFinish(model);
    }, intake: async page => {
        await uploadPdf(page, 'Anlage A (PDF)', 'Gleich.pdf', first);
        await uploadPdf(page, 'Anlage B (PDF)', 'Gleich.pdf', second);
    }});
    await run.openStaff('pruefung');
    await uploadPdf(run.staff, 'Vorläufige Anlage', 'Entwurf.pdf', discarded);
    await expect.poll(async () => (await run.attachments()).some(file => file.originalFileName === 'Entwurf.pdf')).toBe(true);
    const temporary = (await run.attachments()).find(file => file.originalFileName === 'Entwurf.pdf')!;
    await run.staff.getByRole('button', {name: `${temporary.fileName} entfernen`, exact: true}).click();
    await expect.poll(async () => (await run.attachments()).some(file => file.key === temporary.key), {timeout: 20_000}).toBe(false);
    const during = assertPackage((await run.download('Instance')).bytes, 'Instance', run.caseNumber);
    expect(during.attachments.some(file => file.key === temporary.key)).toBe(false);
    await run.completeFirst();
    await completed(run);
    const after = assertPackage((await run.download('Instance')).bytes, 'Instance', run.caseNumber);
    expect(after.attachments.some(file => file.key === temporary.key)).toBe(false);
    const copies = after.attachments.filter(file => file.originalFileName === 'Gleich.pdf');
    expect(copies).toHaveLength(2);
    expect(new Set(copies.map(file => file.path)).size).toBe(2);
    const bytes = copies.map(file => after.entries.get(file.path!)!);
    expect(bytes.some(value => value.equals(first))).toBe(true);
    expect(bytes.some(value => value.equals(second))).toBe(true);
});

test('keeps accented characters and page numbers throughout a long PDF', {tag: ['@requires-auth', '@writes']}, async ({exportFixture}) => {
    const run = await exportFixture.start({uploads: false, model: simpleFinish});
    const paragraphs = Array.from({length: 100}, (_, i) => `TEST-VERMERK-${String(i + 1).padStart(3, '0')} – Ä Ö Ü ß. Die fachliche Prüfung der Angaben wurde vollständig dokumentiert. Die zuständige Person hat die Voraussetzungen und die relevanten Unterlagen geprüft.`);
    await run.completeFirst({remark: paragraphs.join('\n\n')});
    await completed(run);
    const text = pdfText((await run.download('Pdf')).bytes);
    expect(text).toContain(run.caseNumber);
    expect(text).toContain('Ä Ö Ü ß');
    for (let index = 1; index <= paragraphs.length; index++) {
        expect(text).toContain(`TEST-VERMERK-${String(index).padStart(3, '0')}`);
    }
    expect(text.indexOf('TEST-VERMERK-001')).toBeLessThan(text.indexOf('TEST-VERMERK-100'));
    const pageNumbers = [...text.matchAll(/Seite\s+(\d+)\s+von\s+(\d+)/g)];
    const total = Number(pageNumbers[0]?.[2]);
    expect(total).toBeGreaterThanOrEqual(2);
    expect([...new Set(pageNumbers.map(page => Number(page[1])))]).toEqual(Array.from({length: total}, (_, index) => index + 1));
    expect(pageNumbers.every(page => Number(page[2]) === total)).toBe(true);
});

test('keeps original upload names and shortens generated UTF-8 filenames safely', {tag: ['@requires-auth', '@writes']}, async ({exportFixture}) => {
    const originalName = 'Überblick – Musik & Begegnung.pdf';
    const source = testPdf('TEST-SONDERZEICHEN');
    const run = await exportFixture.start({uploads: false, model: model => {
        findNode(model, 'pdfVoll').configuration.fileName = literal('  Überprüfung: Abschnitt/Ä.ZIP  ');
        findNode(model, 'pdfAusschnitt').configuration.fileName = literal(`${'Ä🧪'.repeat(90)}.zip`);
        graph(model, [...prefix, ['pruefung', 'pdfVoll', 'output'], ['pdfVoll', 'pdfAusschnitt', 'output'], ['pdfAusschnitt', 'abschluss', 'output']]);
    }, intake: page => uploadPdf(page, 'Anlage A (PDF)', originalName, source)});
    await run.completeFirst();
    await completed(run);
    const short = await automaticFile(run, 'pdfVoll');
    const long = await automaticFile(run, 'pdfAusschnitt');
    expect(short.file.fileName).toBe('Überprüfung_ Abschnitt_Ä.pdf');
    expect(long.file.fileName).toMatch(/^(?:Ä🧪)+(?:Ä)?\.pdf$/u);
    expect(Buffer.byteLength(long.file.fileName, 'utf8')).toBeLessThanOrEqual(255);
    expect(Buffer.byteLength(long.file.fileName, 'utf8')).toBeGreaterThan(245);
    expect(pdfText(short.bytes)).toContain(run.caseNumber);
    expect(pdfText(long.bytes)).toContain(run.caseNumber);
    const data = assertPackage((await run.download('Instance')).bytes, 'Instance', run.caseNumber);
    const attachment = data.attachments.find(file => file.originalFileName === originalName)!;
    expect(attachment.path).toContain(originalName);
    expect(data.entries.get(attachment.path!)).toEqual(source);
    for (const generated of [short, long]) {
        const item = data.attachments.find(file => file.key === generated.file.key)!;
        expect(item.path?.split('/').at(-1)).toBe(generated.file.fileName);
        expect(data.entries.get(item.path!)).toEqual(generated.bytes);
    }
});
