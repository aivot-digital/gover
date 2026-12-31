import {press} from '../../reporting/scenario';
import {mkdtemp, readFile, rm, truncate, writeFile} from 'node:fs/promises';
import {tmpdir} from 'node:os';
import {join} from 'node:path';
import type {Download, Locator, Page} from '@playwright/test';
import {expect} from '@playwright/test';
import {fileField, repeatField, textField} from '../../models/fields';
import {test, type ReviewRun} from '../../fixtures/data-review';
import {accept, bulkCorrect, choose, feedback, fillText, rate, rating, requestField, sendCorrection, submitCorrection, waitForSaved} from '../../pages/review';

test.describe.configure({timeout: 180_000});

const label = 'Anlagen';
const attachmentField = (overrides: Record<string, unknown> = {}) => fileField('files', label, {
    submittedFileName: 'Anlage-#',
    isMultifile: true,
    extensions: ['pdf'],
    maxFiles: 3,
    required: false,
    ...overrides,
});

type FilePayload = {name: string; mimeType: string; buffer: Buffer};
type Scope = Locator | Page;
type StoredFile = {name: string; originalFileName: string; uri: string; size: number};
type Attachment = {key: string; fileName: string; originalFileName: string; sizeInBytes: number};

function pdf(name: string, content: string): FilePayload {
    const stream = `BT /F1 14 Tf 50 700 Td (${content}) Tj ET`;
    const objects = [
        '<< /Type /Catalog /Pages 2 0 R >>',
        '<< /Type /Pages /Kids [3 0 R] /Count 1 >>',
        '<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Resources << /Font << /F1 5 0 R >> >> /Contents 4 0 R >>',
        `<< /Length ${Buffer.byteLength(stream)} >>\nstream\n${stream}\nendstream`,
        '<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>',
    ];
    let source = '%PDF-1.4\n';
    const offsets = [0];
    for (const [index, object] of objects.entries()) {
        offsets.push(Buffer.byteLength(source));
        source += `${index + 1} 0 obj\n${object}\nendobj\n`;
    }
    const xref = Buffer.byteLength(source);
    source += `xref\n0 ${offsets.length}\n0000000000 65535 f \n`;
    source += offsets.slice(1).map(offset => `${String(offset).padStart(10, '0')} 00000 n \n`).join('');
    source += `trailer\n<< /Size ${offsets.length} /Root 1 0 R >>\nstartxref\n${xref}\n%%EOF\n`;
    return {name, mimeType: 'application/pdf', buffer: Buffer.from(source)};
}

const original = pdf('ursprung.pdf', 'Urspruengliche Anlage');
const replacement = pdf('korrektur.pdf', 'Korrigierte Anlage');
const extra = pdf('ergaenzung.pdf', 'Zusaetzlicher Nachweis');

function uploadInput(scope: Scope, field = label) {
    return scope.locator(`label[title="${field}"]`)
        .locator('xpath=ancestor::*[@data-form-field-control-id][1]')
        .locator('input[type="file"]');
}

async function upload(scope: Scope, payload: FilePayload | FilePayload[], field = label) {
    const input = uploadInput(scope, field);
    await expect(input).toBeEnabled();
    await input.setInputFiles(payload);
}

function storedFiles(run: ReviewRun, field = 'files'): Promise<StoredFile[]> {
    return run.task().then(task => (task.processData[field] ?? []) as StoredFile[]);
}

async function attachments(run: ReviewRun, replaced = false): Promise<Attachment[]> {
    const result = await run.api.get<{content: Attachment[]}>(`/api/process-instance-attachments/?processInstanceId=${run.instanceId}&replaced=${replaced}&size=100`);
    // The form trigger also creates its own PDF copy of the submission. Only track the uploaded files in this review.
    return result.content.filter(file => file.originalFileName !== 'Kopie der Angaben.pdf');
}

async function downloadBytes(item: Download): Promise<Buffer> {
    const path = await item.path();
    expect(await item.failure()).toBeNull();
    return readFile(path);
}

async function download(page: Page, button: Locator): Promise<Buffer> {
    await expect(button).toBeEnabled();
    const pending = page.waitForEvent('download');
    await button.click();
    return downloadBytes(await pending);
}

async function verifyLockedDownload(page: Page, button: Locator, expected: Buffer) {
    // The disabled state of a review field must not make its download action inaccessible.
    await expect.soft(button).toBeEnabled({timeout: 2000});
    await button.scrollIntoViewIfNeeded();
    const bounds = await button.boundingBox();
    expect(bounds).not.toBeNull();
    const mouseDownload = page.waitForEvent('download', {timeout: 10_000}).catch(() => null);
    await page.mouse.click(bounds!.x + bounds!.width / 2, bounds!.y + bounds!.height / 2);
    const clickedFile = await mouseDownload;
    expect.soft(clickedFile, 'Clicking the visible download action should start a download').not.toBeNull();
    if (clickedFile) expect(await downloadBytes(clickedFile)).toEqual(expected);

    await button.focus();
    const focused = await button.evaluate(element => element === document.activeElement);
    expect.soft(focused, 'The download action must be keyboard-focusable').toBe(true);
    if (focused) {
        const keyboardDownload = page.waitForEvent('download', {timeout: 10_000}).catch(() => null);
        await page.keyboard.press('Enter');
        const keyboardFile = await keyboardDownload;
        expect.soft(keyboardFile, 'Enter on the focused download action should start a download').not.toBeNull();
        if (keyboardFile) expect(await downloadBytes(keyboardFile)).toEqual(expected);
    }
}

function downloadButton(scope: Scope, fileName: string) {
    return scope.getByRole('button', {name: `${fileName} herunterladen`, exact: true});
}

async function downloadFromReview(page: Page, fileName: string) {
    return download(page, downloadButton(page, fileName));
}

function removeButton(scope: Scope, fileName: string) {
    return scope.getByRole('button', {name: `${fileName} entfernen`, exact: true});
}

async function correctUpload(page: Page, comment: string) {
    await rate(page, label, 'Selbst korrigieren');
    await fillText(page, `Kommentar: ${label}`, comment);
}

async function openAttachmentHistory(run: ReviewRun) {
    await run.staff.goto(new URL(`/staff/process-instances/${run.instanceId}/history`, run.staff.url()).href);
    await run.staff.getByRole('link', {name: 'Im Prozessmodell ansehen'}).click();
    await run.staff.getByRole('button', {name: 'Anlagensätze anzeigen'}).click();
    const dialog = run.staff.getByRole('dialog', {name: 'Anlagensätze'});
    await expect(dialog).toBeVisible();
    return dialog;
}

test('uploads real initial and staff replacement files, then requires participant agreement', {tag: ['@requires-auth', '@writes', '@mailpit']}, async ({review}) => {
    const run = await review.start({
        fields: [attachmentField()],
        intake: page => upload(page, original),
        staffCorrections: 'agree',
        editableFields: 'marked',
    });
    const staff = run.staff;
    const [initial] = await storedFiles(run);
    expect(initial.originalFileName).toBe(original.name);
    expect(await downloadFromReview(staff, initial.name)).toEqual(original.buffer);
    const lockedRemove = removeButton(staff, initial.name);
    if (await lockedRemove.count() > 0) {
        await expect(lockedRemove).toBeDisabled();
    }
    await correctUpload(staff, 'Bitte den lesbaren Nachweis verwenden');
    await removeButton(staff, initial.name).click();
    await upload(staff, replacement);
    await expect(staff.getByText(replacement.name, {exact: true})).toBeVisible();
    await press(staff, 'Akzeptieren');
    await expect(rating(staff, label)).toHaveAccessibleDescription(/Ihre Korrektur braucht die Zustimmung der Beteiligten/);
    expect((await run.task()).nodeData.decision).not.toBe('accepted');
    const participant = await sendCorrection(run);
    expect((await storedFiles(run))[0].uri).toBe(initial.uri);
    const current = (await attachments(run)).find(file => file.originalFileName === replacement.name);
    expect(current).toBeDefined();
    expect(await downloadFromReview(participant, current!.fileName)).toEqual(replacement.buffer);
    await choose(participant, feedback(participant, label), 'Korrektur zustimmen');
    await submitCorrection(run);
    await expect(staff.getByText('Geeint', {exact: true})).toBeVisible();
    await accept(run);
    const [accepted] = await storedFiles(run);
    expect(accepted.originalFileName).toBe(replacement.name);
    expect((await attachments(run)).map(file => file.originalFileName)).toEqual([replacement.name]);
    expect((await attachments(run, true)).map(file => file.originalFileName)).toEqual([original.name]);
});

for (const editableFields of ['marked', 'all'] as const) {
    test(`participant adds/replaces an upload and staff must review it (${editableFields})`, {tag: ['@requires-auth', '@writes', '@mailpit']}, async ({review}) => {
        const run = await review.start({
            fields: [attachmentField(), textField('reason', 'Grund', {required: true})],
            intake: async page => {
                await upload(page, original);
                await fillText(page, 'Grund', 'Nachweis erforderlich');
            },
            editableFields,
        });
        const staff = run.staff;
        await requestField(staff, label, 'Bitte den Nachweis ersetzen und ergänzen');
        await rate(staff, 'Grund', 'Korrekt');
        const participant = await sendCorrection(run);
        if (editableFields === 'all') {
            await choose(participant, feedback(participant, 'Grund'), 'Angabe beibehalten');
        }
        const [initial] = await storedFiles(run);
        const lockedRemove = removeButton(participant, initial.name);
        if (await lockedRemove.count() > 0) {
            await expect(lockedRemove).toBeDisabled();
        }
        await choose(participant, feedback(participant, label), 'Angabe ändern');
        await removeButton(participant, initial.name).click();
        await upload(participant, [replacement, extra]);
        await expect(participant.getByText(replacement.name, {exact: true})).toBeVisible();
        await expect(participant.getByText(extra.name, {exact: true})).toBeVisible();
        await submitCorrection(run);
        await expect(rating(staff, label, 'Neu zu prüfen')).toBeVisible();
        expect((await storedFiles(run))[0].uri).toBe(initial.uri);
        await press(staff, 'Akzeptieren');
        await expect(rating(staff, label)).toHaveAccessibleDescription(/Wählen Sie eine Bewertung für dieses Feld/);
        const newFiles = (await attachments(run)).filter(file => [replacement.name, extra.name].includes(file.originalFileName));
        expect(newFiles).toHaveLength(2);
        for (const payload of [replacement, extra]) {
            const item = newFiles.find(file => file.originalFileName === payload.name)!;
            expect(await downloadFromReview(staff, item.fileName)).toEqual(payload.buffer);
        }
        await rate(staff, label, 'Korrekt');
        await accept(run);
        expect((await storedFiles(run)).map(file => file.originalFileName).sort()).toEqual([extra.name, replacement.name].sort());
        expect((await attachments(run, true)).map(file => file.originalFileName)).toEqual([original.name]);
    });
}

test('removes the last file and an entire row, preserving earlier files for download', {tag: ['@requires-auth', '@writes']}, async ({review}) => {
    const rowPdf = pdf('zeilennachweis.pdf', 'Datei in entferntem Datensatz');
    const run = await review.start({
        fields: [attachmentField(), repeatField('children', 'Kinder', [
            textField('name', 'Vorname', {required: true}),
            fileField('proof', 'Zeilennachweis', {submittedFileName: 'Zeilennachweis', required: false, extensions: ['pdf']}),
        ], {headlineTemplate: 'Kind #', addLabel: 'Kind hinzufügen', removeLabel: 'Kind entfernen'})],
        intake: async page => {
            await upload(page, original);
            await page.getByRole('button', {name: 'Kind hinzufügen'}).click();
            const row = page.getByRole('group', {name: 'Kind 1', exact: true});
            await fillText(row, 'Vorname', 'Alex');
            await upload(row, rowPdf, 'Zeilennachweis');
        },
    });
    const staff = run.staff;
    const [initial] = await storedFiles(run);
    const filesAtStart = await attachments(run);
    expect(filesAtStart).toHaveLength(2);
    await correctUpload(staff, 'Die letzte Anlage wird nicht mehr benötigt');
    await removeButton(staff, initial.name).click();
    await rate(staff, 'Kinder', 'Selbst korrigieren');
    await fillText(staff, 'Kommentar: Kinder', 'Datensatz ist überflüssig');
    await staff.getByRole('group', {name: 'Kind 1', exact: true}).getByRole('button', {name: 'Kind entfernen'}).click();
    await staff.getByRole('dialog').getByRole('button', {name: 'Löschen', exact: true}).click();
    await press(staff, 'Endgültig ablehnen');
    await run.waitForStatus('Completed');
    const task = await run.task();
    expect(task.nodeData.decision).toBe('rejected');
    expect((await storedFiles(run))).toEqual([]);
    expect(task.processData.children ?? []).toEqual([]);
    expect(await attachments(run)).toHaveLength(0);
    expect((await attachments(run, true)).map(file => file.key).sort()).toEqual(filesAtStart.map(file => file.key).sort());
    const history = await openAttachmentHistory(run);
    const earlier = history.getByRole('group', {name: 'Frühere Stände'});
    for (const payload of [original, rowPdf]) {
        const item = filesAtStart.find(file => file.originalFileName === payload.name)!;
        expect(await download(run.staff, downloadButton(earlier, item.fileName))).toEqual(payload.buffer);
    }
});

for (const isMultifile of [true, false]) {
    test(`same original filename with different bytes retains each historical version (${isMultifile ? 'multiple files' : 'single file'})`, {tag: ['@requires-auth', '@writes', '@mailpit']}, async ({review}) => {
        const versions = [pdf('nachweis.pdf', 'Stand eins'), pdf('nachweis.pdf', 'Stand zwei'), pdf('nachweis.pdf', 'Stand drei')];
        const run = await review.start({
            fields: [attachmentField({isMultifile, submittedFileName: isMultifile ? 'Nachweis-#' : 'Nachweis'})],
            intake: page => upload(page, versions[0]),
            staffCorrections: 'agree',
        });
        const staff = run.staff;
        const [initial] = await storedFiles(run);
        const [initialAttachment] = await attachments(run);
        await correctUpload(staff, 'Zweite Fassung');
        await removeButton(staff, initial.name).click();
        await upload(staff, versions[1]);
        const participant = await sendCorrection(run);
        const currentBefore = (await attachments(run)).find(file => file.key !== initialAttachment.key);
        expect(currentBefore).toBeDefined();
        const currentDownload = downloadButton(participant, currentBefore!.fileName);
        if (isMultifile) {
            expect(await download(participant, currentDownload)).toEqual(versions[1].buffer);
        } else {
            await verifyLockedDownload(participant, currentDownload, versions[1].buffer);
        }
        await choose(participant, feedback(participant, label), 'Angabe ändern');
        await removeButton(participant, currentBefore!.fileName).click();
        await upload(participant, versions[2]);
        await submitCorrection(run);
        await rate(staff, label, 'Korrekt');
        await accept(run);
        const current = await attachments(run);
        const earlier = await attachments(run, true);
        expect(current).toHaveLength(1);
        expect(earlier).toHaveLength(2);
        expect(new Set([current[0].key, ...earlier.map(file => file.key)]).size).toBe(3);
        expect([...current, ...earlier].every(file => file.originalFileName === versions[0].name)).toBe(true);
        const history = await openAttachmentHistory(run);
        const previous = history.getByRole('group', {name: 'Frühere Stände'});
        const previousDownloads = previous.getByRole('button', {name: /herunterladen$/});
        await expect(previousDownloads).toHaveCount(2);
        const previousContents: string[] = [];
        for (const button of await previousDownloads.all()) {
            previousContents.push((await download(run.staff, button)).toString());
        }
        expect(previousContents.sort()).toEqual(versions.slice(0, 2).map(version => version.buffer.toString()).sort());
        // Active and historical downloads may share the same configured filename.
        const active = downloadButton(history, current[0].fileName)
            .locator('xpath=self::*[not(ancestor::*[@aria-label="Frühere Stände"])]');
        await expect(active).toHaveCount(1);
        expect(await download(run.staff, active)).toEqual(versions[2].buffer);
    });
}

test('rejects invalid extensions and oversized files and enforces the maximum count', {tag: ['@requires-auth', '@writes']}, async ({review}) => {
    const run = await review.start({fields: [attachmentField({maxFiles: 2})], intake: async () => {}});
    const staff = run.staff;
    await correctUpload(staff, 'Zwei gültige Nachweise ergänzen');
    await upload(staff, {name: 'unzulässig.txt', mimeType: 'text/plain', buffer: Buffer.from('Test')});
    await expect(staff.getByText(/nicht erlaubte Dateiendung/)).toBeVisible();
    await expect(staff.getByText('unzulässig.txt', {exact: true})).toHaveCount(0);

    const maxBytes = await staff.evaluate(() => (globalThis as unknown as {AppConfig: {maxAttachmentFileSizeInBytes: number}}).AppConfig.maxAttachmentFileSizeInBytes);
    expect(maxBytes, 'The test instance must have a finite attachment upload limit').toBeGreaterThan(0);
    const temp = await mkdtemp(join(tmpdir(), 'prosuna-data-review-'));
    try {
        const oversized = join(temp, 'zu-gross.pdf');
        await writeFile(oversized, original.buffer);
        await truncate(oversized, maxBytes + 1);
        await uploadInput(staff).setInputFiles(oversized);
        await expect(staff.getByText(/Datei „zu-gross.pdf“ ist zu groß/)).toBeVisible();
        await expect(staff.getByText('zu-gross.pdf', {exact: true})).toHaveCount(0);
    } finally {
        await rm(temp, {recursive: true, force: true});
    }

    await upload(staff, [original, replacement, extra]);
    await expect(staff.getByText(/maximale Anzahl an Dateien erreicht/)).toBeVisible();
    await expect(uploadInput(staff)).toHaveCount(0);
    await expect(staff.getByText(extra.name, {exact: true})).toHaveCount(0);
    await accept(run);
    expect((await storedFiles(run)).map(file => file.originalFileName).sort()).toEqual([original.name, replacement.name].sort());
});

test('requires a mandatory attachment after a participant removes its last file', {tag: ['@requires-auth', '@writes', '@mailpit']}, async ({review}) => {
    const run = await review.start({
        fields: [attachmentField({required: true, minFiles: 1})],
        intake: page => upload(page, original),
    });
    await requestField(run.staff, label, 'Neuen Nachweis einreichen');
    const participant = await sendCorrection(run);
    const [initial] = await storedFiles(run);
    await choose(participant, feedback(participant, label), 'Angabe ändern');
    await removeButton(participant, initial.name).click();
    await participant.getByRole('button', {name: 'Korrektur übermitteln'}).click();
    await expect(uploadInput(participant)).toHaveAccessibleDescription(/(mindestens eine Datei|mindestens 1 Datei|Laden Sie .*Datei|Pflichtfeld)/i);
    expect((await run.task()).status).toBe('AwaitingCustomer');
    await upload(participant, replacement);
    await submitCorrection(run);
    await rate(run.staff, label, 'Korrekt');
    await accept(run);
    expect((await storedFiles(run)).map(file => file.originalFileName)).toEqual([replacement.name]);
});

test('saves staff upload drafts, survives reload, discards retracted files and avoids duplicate uploads', {tag: ['@requires-auth', '@writes']}, async ({review}) => {
    const run = await review.start({fields: [attachmentField()], intake: page => upload(page, original)});
    const staff = run.staff;
    const [initial] = await storedFiles(run);
    await correctUpload(staff, 'Entwurf einer Korrektur');
    await removeButton(staff, initial.name).click();
    await upload(staff, replacement);
    await expect.poll(async () => (await attachments(run)).filter(file => file.originalFileName === replacement.name).length).toBe(1);
    await waitForSaved(staff);
    const draft = (await attachments(run)).find(file => file.originalFileName === replacement.name)!;
    await staff.reload();
    await expect(downloadButton(staff, draft.fileName)).toBeVisible();
    expect(await downloadFromReview(staff, draft.fileName)).toEqual(replacement.buffer);
    await expect(rating(staff, label, 'Selbst korrigieren')).toBeVisible();
    expect((await attachments(run)).filter(file => file.originalFileName === replacement.name)).toHaveLength(1);
    await rate(staff, label, 'Korrekt');
    await expect(downloadButton(staff, initial.name)).toBeVisible();
    await waitForSaved(staff);
    await accept(run);
    expect((await storedFiles(run)).map(file => file.uri)).toEqual([initial.uri]);
    expect((await attachments(run)).map(file => file.originalFileName)).toEqual([original.name]);
    expect(await attachments(run, true)).toHaveLength(0);
});

test('participant reload discards an unsubmitted upload and resubmitting creates a single file', {tag: ['@requires-auth', '@writes', '@mailpit']}, async ({review}) => {
    const run = await review.start({fields: [attachmentField()], intake: page => upload(page, original), editableFields: 'marked'});
    await requestField(run.staff, label, 'Neuen Nachweis einreichen');
    const participant = await sendCorrection(run);
    const [initial] = await storedFiles(run);
    await choose(participant, feedback(participant, label), 'Angabe ändern');
    await upload(participant, replacement);
    await expect(participant.getByText(replacement.name, {exact: true})).toBeVisible();
    expect((await attachments(run)).map(file => file.originalFileName)).toEqual([original.name]);
    participant.once('dialog', dialog => dialog.accept());
    await participant.reload();
    await expect(downloadButton(participant, initial.name)).toBeVisible();
    await expect(participant.getByText(replacement.name, {exact: true})).toHaveCount(0);
    expect((await attachments(run)).map(file => file.originalFileName)).toEqual([original.name]);
    await choose(participant, feedback(participant, label), 'Angabe ändern');
    await removeButton(participant, initial.name).click();
    await upload(participant, replacement);
    await submitCorrection(run);
    await expect(rating(run.staff, label, 'Neu zu prüfen')).toBeVisible();
    await rate(run.staff, label, 'Korrekt');
    await accept(run);
    expect((await attachments(run)).map(file => file.originalFileName)).toEqual([replacement.name]);
    expect((await attachments(run, true)).map(file => file.originalFileName)).toEqual([original.name]);
});

test('corrects a genuine attachment in the deepest row of a three-level group', {tag: ['@requires-auth', '@writes', '@mailpit']}, async ({review}) => {
    const run = await review.start({
        fields: [repeatField('children', 'Kinder', [repeatField('claims', 'Nachweise', [repeatField('documents', 'Dokumente', [
            fileField('proof', 'Dokumentdatei', {extensions: ['pdf'], submittedFileName: 'Dokumentdatei'}),
        ], {headlineTemplate: 'Dokument #', addLabel: 'Dokument hinzufügen'})], {headlineTemplate: 'Nachweis #', addLabel: 'Nachweis hinzufügen'})], {headlineTemplate: 'Kind #', addLabel: 'Kind hinzufügen'})],
        intake: async page => {
            await press(page, 'Kind hinzufügen');
            const child = page.getByRole('group', {name: 'Kind 1', exact: true});
            await press(child, 'Nachweis hinzufügen');
            const claim = child.getByRole('group', {name: 'Nachweis 1', exact: true});
            await press(claim, 'Dokument hinzufügen');
            const document = claim.getByRole('group', {name: 'Dokument 1', exact: true});
            await upload(document, original, 'Dokumentdatei');
        },
        editableFields: 'marked',
    });
    const staff = run.staff;
    const nested = (page: Page) => page.getByRole('group', {name: 'Kind 1', exact: true})
        .getByRole('group', {name: 'Nachweis 1', exact: true})
        .getByRole('group', {name: 'Dokument 1', exact: true});
    const [initial] = await attachments(run);
    await verifyLockedDownload(staff, downloadButton(nested(staff), initial.fileName), original.buffer);
    await choose(staff, rating(nested(staff), 'Dokumentdatei'), 'Korrektur durch Beteiligte Person');
    await fillText(nested(staff), 'Kommentar: Dokumentdatei', 'Bitte neue Datei hochladen');
    await bulkCorrect(staff);
    const participant = await sendCorrection(run);
    await choose(participant, feedback(nested(participant), 'Dokumentdatei'), 'Angabe ändern');
    await removeButton(nested(participant), initial.fileName).click();
    await upload(nested(participant), replacement, 'Dokumentdatei');
    await submitCorrection(run);
    await expect(rating(nested(staff), 'Dokumentdatei', 'Neu zu prüfen')).toBeVisible();
    await choose(staff, rating(nested(staff), 'Dokumentdatei'), 'Korrekt');
    await accept(run);
    expect((await attachments(run)).map(file => file.originalFileName)).toEqual([replacement.name]);
    expect((await attachments(run, true)).map(file => file.originalFileName)).toEqual([original.name]);
});
