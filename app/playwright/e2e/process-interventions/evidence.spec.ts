import {expect} from '@playwright/test';
import {readFile} from 'node:fs/promises';
import {test, type InterventionRun} from '../../fixtures/intervention';
import {
    effectivePermissions, eventTitles, evidenceFile, expectResponse, grantDomainRole, interveneUi, interventionAudit,
    interventionEvents, interventionRequest, LOCK, PROCESS_READ, READ, type Upload,
} from '../../fixtures/staff-intervention';
import {checkStep} from '../../reporting/scenario';

async function attachmentSets(run: InterventionRun) {
    return run.api.all<{id: number; processInstanceTaskId: number | null; name: string; intervention: {actor: string} | null}>(
        `/api/process-instance-attachment-sets/?processInstanceId=${run.instanceId}`);
}

test('links every decision to its author, downloadable evidence and audit entry', {tag: ['@requires-auth', '@writes', '@requires-denied-staff']}, async ({interventionFixture}) => {
    test.setTimeout(600_000);
    const run = await interventionFixture.start();
    const other = await interventionFixture.login(true);
    await grantDomainRole(run.api, interventionFixture.deferCleanup, run.departmentId, other.user.id, [PROCESS_READ, READ, LOCK]);
    const previousFiles = await run.attachments();
    expect(previousFiles.some(file => file.originalFileName === 'Nachweis.pdf')).toBe(true);
    const originalBytes = await run.attachmentBytes(previousFiles[0].key);
    const actions = [
        {action: 'InstanceLocked', note: 'Sperre: Prüfung der Angaben', page: run.staff, actor: run.user.id},
        {action: 'InstanceUnlocked', note: 'Entsperrung: Prüfung vollständig', page: other.page, actor: other.user.id},
        {action: 'InstanceTerminated', note: 'Manuell beendet: Sachverhalt erledigt', page: run.staff, actor: run.user.id},
    ] as const;
    const references = [];
    for (const [index, entry] of actions.entries()) {
        const files = [evidenceFile(`${index}-Nachweis-A.pdf`, `NACHWEIS-A-${index}`), evidenceFile(`${index}-Nachweis-B.pdf`, `NACHWEIS-B-${index}`)];
        const result = await interveneUi(run, entry.action, entry.note, entry.page, files);
        references.push({...entry, eventId: result.eventId, files});
    }
    const events = await interventionEvents(run);
    expect(events.map(event => event.id)).toEqual(references.map(entry => entry.eventId));
    const sets = await attachmentSets(run);
    const attachments = await run.attachments();
    const ids = new Set<number>();
    for (const [index, entry] of references.entries()) {
        const event = events[index];
        expect(event).toMatchObject({eventType: entry.action, message: `Vermerk: ${entry.note}`, triggeringUserId: entry.actor,
            processInstanceTaskId: null});
        expect(Number.isFinite(Date.parse(event.timestamp))).toBe(true);
        if (index > 0) expect(Date.parse(event.timestamp)).toBeGreaterThanOrEqual(Date.parse(events[index - 1].timestamp));
        expect(event.details.attachmentSetId).toBeDefined();
        ids.add(event.details.attachmentSetId!);
        const set = sets.find(item => item.id === event.details.attachmentSetId);
        expect(set).toMatchObject({processInstanceTaskId: null, intervention: {actor: expect.any(String)}});
        const files = attachments.filter(file => file.attachmentSetId === set!.id);
        expect(files).toHaveLength(2);
        expect(files.map(file => file.key).sort()).toEqual(event.details.attachments!.map(file => file.key).sort());
        for (const file of entry.files) {
            const attachment = files.find(item => item.originalFileName === file.name)!;
            expect(attachment).toBeDefined();
            expect(await run.attachmentBytes(attachment.key)).toEqual(file.buffer);
        }
    }
    expect(ids.size).toBe(3);
    expect(await run.attachmentBytes(previousFiles[0].key)).toEqual(originalBytes);
    expect(sets.filter(set => set.intervention != null).map(set => set.id).sort()).toEqual([...ids].sort());
    const audit = await interventionAudit(run);
    expect(audit).toHaveLength(3);
    expect(audit.map(row => row.metadata.eventId).sort()).toEqual(references.map(entry => entry.eventId).sort());
    for (const entry of references) expect(audit.find(row => row.metadata.eventId === entry.eventId)?.actorId).toBe(entry.actor);
    await run.openHistory();
    const section = run.staff.getByRole('region', {name: 'Manuelle Eingriffe'});
    await checkStep(run.staff, 'The history shows all three decisions', section.getByText('Manuelle Eingriffe', {exact: true}), async () => {
        await expect(section.getByRole('listitem')).toHaveCount(3);
    });
    for (const [index, entry] of references.entries()) {
        const row = section.getByRole('listitem').filter({hasText: eventTitles[entry.action]});
        await row.getByRole('button', {name: 'Details anzeigen'}).click();
        const dialog = run.staff.getByRole('dialog', {name: eventTitles[entry.action]});
        await expect(dialog.getByText(`Vermerk: ${entry.note}`, {exact: true})).toBeVisible();
        for (const file of entry.files) {
            const download = run.staff.waitForEvent('download');
            await dialog.getByRole('button', {name: file.name, exact: true}).click();
            const result = await download;
            expect(result.suggestedFilename()).toBe(file.name);
            expect(await readFile(await result.path())).toEqual(file.buffer);
        }
        await dialog.getByText('Schließen', {exact: true}).click();
        const set = sets.find(item => item.id === events[index].details.attachmentSetId)!;
        await expect(row).toContainText(set.intervention!.actor);
    }
    await run.staff.reload();
    await expect(section.getByRole('listitem')).toHaveCount(3);
    // Runtime diagram's attachment list attributes these taskless sets to the respective intervention.
    await run.staff.goto(`/staff/processes/${run.processId}/versions/1?instanceId=${run.instanceId}`);
    await run.staff.getByRole('button', {name: 'Anlagensätze anzeigen'}).click({timeout: 60_000});
    for (const set of sets.filter(item => ids.has(item.id))) {
        const label = run.staff.getByText(set.name, {exact: true});
        await expect(label).toBeVisible();
        await expect(label.locator('..')).toContainText(set.intervention!.actor);
    }
    // The trigger's ordinary upload display excludes evidence that belongs to a later intervention.
    await run.staff.getByRole('dialog', {name: 'Anlagensätze'}).getByText('Schließen', {exact: true}).click();
    const form = run.nodes.find(node => node.dataKey === 'eingang')!;
    const trigger = run.staff.locator(`[data-node-id="${form.id}"]`).filter({hasText: 'Testformular übermitteln'});
    await trigger.getByRole('button', {name: 'Daten', exact: true}).click({timeout: 60_000});
    const nodeDialog = run.staff.getByRole('dialog', {name: 'Elementdaten'});
    await expect(nodeDialog.getByText('Anlagensätze', {exact: true})).toBeVisible();
    await expect(nodeDialog.getByText(/0-Nachweis-A\.pdf/)).toHaveCount(0);
    expect(await interventionAudit(run)).toHaveLength(3);
});

test('rejects invalid evidence without changing the case and accepts corrected files', {tag: ['@requires-auth', '@writes']}, async ({interventionFixture}) => {
    const run = await interventionFixture.start({uploads: false});
    const sets = await attachmentSets(run);
    const original = await run.attachments();
    const before = await interventionEvents(run);
    const audit = await interventionAudit(run);
    const valid = evidenceFile('gültig.pdf', 'DOKUMENT');
    const invalid: Upload[][] = [
        [{name: 'leer.pdf', mimeType: 'application/pdf', buffer: Buffer.alloc(0)}],
        [{name: 'datei.exe', mimeType: 'application/octet-stream', buffer: Buffer.from('INVALID-FILE-TYPE')}],
        [evidenceFile('Doppelt.pdf', 'A'), evidenceFile('doppelt.pdf', 'B')],
        [{...valid, name: `${'a'.repeat(300)}.pdf`}],
    ];
    for (const files of invalid) {
        const response = await interventionRequest(run, 'InstanceLocked', 'Ungültige Nachweise', run.api, files);
        expect(response.status()).toBeGreaterThanOrEqual(400);
        expect(response.status()).toBeLessThan(500);
        expect((await run.instance()).status).toBe('Running');
        expect(await interventionEvents(run)).toEqual(before);
        expect(await attachmentSets(run)).toEqual(sets);
        expect(await run.attachments()).toEqual(original);
        expect(await interventionAudit(run)).toEqual(audit);
    }
    await interveneUi(run, 'InstanceLocked', 'Nachweise korrigiert', run.staff, [valid]);
    expect(await interventionEvents(run)).toHaveLength(before.length + 1);
    expect(await interventionAudit(run)).toHaveLength(audit.length + 1);
    expect((await run.attachments()).filter(file => file.originalFileName === valid.name)).toHaveLength(1);
});

test('rejects oversized evidence without changing the case', {tag: ['@requires-auth', '@writes']}, async ({interventionFixture}) => {
    const run = await interventionFixture.start({uploads: false});
    const limit = await run.staff.evaluate(() => window.AppConfig.maxAttachmentFileSizeInBytes);
    expect(Number.isSafeInteger(limit)).toBe(true);
    test.skip(limit <= 0 || limit >= 110 * 1024 * 1024, 'Configure a positive attachment limit below 110 MiB.');

    const sets = await attachmentSets(run);
    const original = await run.attachments();
    const before = await interventionEvents(run);
    const audit = await interventionAudit(run);
    const large = evidenceFile('zu-gross.pdf', 'DOKUMENT');
    large.buffer = Buffer.concat([large.buffer, Buffer.alloc(limit)]);
    const response = await interventionRequest(run, 'InstanceLocked', 'Zu großer Nachweis', run.api, [large]);
    // The storage provider rejects an oversized file with 400, the multipart request limit with 413.
    expect([400, 413]).toContain(response.status());
    expect((await run.instance()).status).toBe('Running');
    expect(await interventionEvents(run)).toEqual(before);
    expect(await attachmentSets(run)).toEqual(sets);
    expect(await run.attachments()).toEqual(original);
    expect(await interventionAudit(run)).toEqual(audit);
});

test('keeps evidence available only to authorised readers of the case', {tag: ['@requires-auth', '@writes', '@requires-denied-staff']}, async ({interventionFixture}) => {
    const run = await interventionFixture.start({uploads: false});
    const foreign = await interventionFixture.start({uploads: false});
    const reader = await interventionFixture.login(true);
    await grantDomainRole(run.api, interventionFixture.deferCleanup, run.departmentId, reader.user.id, [PROCESS_READ, READ]);
    const pdf = evidenceFile('Leserechte.pdf', 'LESERECHTE');
    const lock = await interveneUi(run, 'InstanceLocked', 'Sperre mit Nachweis', run.staff, [pdf]);
    const key = (await interventionEvents(run)).find(event => event.id === lock.eventId)!.details.attachments![0].key;
    const filePath = `/api/process-instance-attachments/${key}/file/?download=true`;
    await expect.poll(async () => (await effectivePermissions(reader.api, run.instanceId)).has(READ)).toBe(true);
    expect(await (await reader.api.response('GET', filePath)).body()).toEqual(pdf.buffer);
    const otherPdf = evidenceFile('Fremd.pdf', 'FREMD');
    const terminated = await interveneUi(foreign, 'InstanceTerminated', 'Fremder Vorgang', foreign.staff, [otherPdf]);
    const foreignKey = (await interventionEvents(foreign)).find(event => event.id === terminated.eventId)!.details.attachments![0].key;
    await expectResponse(await reader.api.response('GET', `/api/process-instance-attachments/${foreignKey}/file/?download=true`), 403);
    const anonymous = await foreign.participant.request.get(filePath);
    expect([401, 403]).toContain(anonymous.status());
    await interveneUi(run, 'InstanceTerminated', 'Beendigung mit erhaltenem Nachweis');
    expect(await (await reader.api.response('GET', filePath)).body()).toEqual(pdf.buffer);
});
