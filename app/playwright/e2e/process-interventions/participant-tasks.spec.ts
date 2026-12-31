import {expect} from '@playwright/test';
import {pdfPayload, test} from '../../fixtures/intervention';
import {
    expectBlocked, formRequest, intervene, openIntervention, sendIntervention, taskApi, uniqueEmail,
    verifyBlockedMutations,
} from '../../fixtures/participant';
import {formOptions, input, note, openForm, submitForm} from '../../fixtures/participant-form';
import {checkStep} from '../../reporting/scenario';

test('resumes an open participant task using the same link after unlocking', {tag: ['@requires-auth', '@writes', '@mailpit']}, async ({interventionFixture: fixture, browser, baseURL}) => {
    const recipient = uniqueEmail();
    const run = await fixture.start(formOptions(recipient));
    const link = await openForm(run, recipient);
    const page = run.participant;
    await input(page).fill('Ungespeicherte Eingabe');
    const before = await run.waitForTask('nachforderung', 'AwaitingCustomer');
    await intervene(run, 'Vorgang sperren', note);
    await expectBlocked(page);
    expect(new URL(page.url()).pathname === new URL(link).pathname, 'The same task link remains open').toBe(true);
    await expect(input(page)).toHaveCount(0);
    await expect(page.getByText(note, {exact: false})).toHaveCount(0);
    await verifyBlockedMutations(page, taskApi(link));
    const stranger = await browser.newContext({baseURL, locale: 'de-DE', storageState: {cookies: [], origins: []}});
    try {
        const reopened = await stranger.newPage();
        await reopened.goto(link, {waitUntil: 'domcontentloaded', timeout: 90_000});
        await expectBlocked(reopened);
        await expect(input(reopened)).toHaveCount(0);
    } finally {await stranger.close();}
    const during = await run.waitForTask('nachforderung', 'AwaitingCustomer');
    expect(during.id).toBe(before.id);
    expect(during.processData).toEqual(before.processData);
    expect(during.nodeData).toEqual(before.nodeData);
    await intervene(run, 'Vorgang entsperren');
    await expect(input(page)).toBeEditable();
    expect(new URL(page.url()).pathname === new URL(link).pathname, 'The same task link remains open').toBe(true);
    await submitForm(run, page);
    await run.waitForTask('pruefung', 'AwaitingStaff');
    expect((await run.tasks()).filter(task => task.processNodeId === during.processNodeId)).toHaveLength(1);
});

for (const locked of [false, true]) {
    test(`ends the open participant task in a ${locked ? 'locked' : 'running'} case and preserves earlier receipts`, {tag: ['@requires-auth', '@writes', '@mailpit']}, async ({interventionFixture: fixture}) => {
        const recipient = uniqueEmail();
        const run = await fixture.start({ ...formOptions(recipient), model: model => {
            formOptions(recipient).model(model);
            formRequest(model, 'zweiteNachforderung');
        }});
        const firstLink = await openForm(run, recipient);
        await submitForm(run, run.participant);
        const secondLink = await openForm(run, recipient, 'zweiteNachforderung');
        const before = await run.waitForTask('zweiteNachforderung', 'AwaitingCustomer');
        if (locked) await intervene(run, 'Vorgang sperren');
        await intervene(run, 'Vorgang beenden');
        await expectBlocked(run.participant, true);
        await verifyBlockedMutations(run.participant, taskApi(secondLink));
        await run.participant.reload();
        await expectBlocked(run.participant, true);
        await expect(input(run.participant)).toHaveCount(0);
        const after = await run.waitForTask('zweiteNachforderung', 'Aborted');
        expect(after.id).toBe(before.id);
        expect(after.processData).toEqual(before.processData);
        expect(after.nodeData).toEqual(before.nodeData);
        await run.participant.goto(firstLink, {waitUntil: 'domcontentloaded', timeout: 90_000});
        await expectBlocked(run.participant, true);
        await expect(run.participant.getByText('Die angeforderten Angaben wurden erfolgreich übermittelt.', {exact: true})).toBeVisible();
        await expect(input(run.participant)).toHaveCount(0);
        expect((await run.participant.request.get(taskApi(firstLink))).ok()).toBe(true);
        expect((await run.instance()).status).toBe('Aborted');
        const staffNode = run.nodes.find(node => node.dataKey === 'pruefung')!;
        expect((await run.tasks()).filter(task => task.processNodeId === staffNode.id)).toHaveLength(0);
    });
}

test('keeps staff actions reachable on desktop and shows the lock on mobile and desktop', {tag: ['@requires-auth', '@writes', '@mailpit']}, async ({interventionFixture: fixture}) => {
    const recipient = uniqueEmail();
    const run = await fixture.start({...formOptions(recipient), model: model => {
        formOptions(recipient).model(model);
        model.nodes.find(node => node.dataKey === 'nachforderung')!.deadlines = {formSubmission: {days: 1, strict: false}};
    }});
    const link = await openForm(run, recipient);
    for (const size of [{width: 1280, height: 720}, {width: 1440, height: 900}]) {
        await run.staff.setViewportSize(size);
        const dialog = await openIntervention(run, 'Vorgang sperren', note);
        const upload = dialog.getByRole('button', {name: 'Dateien auswählen', exact: true});
        await upload.scrollIntoViewIfNeeded();
        await checkStep(run.staff, `Add evidence at ${size.width} × ${size.height}`, upload, async () => {
            await expect(upload).toBeInViewport();
        });
        const payload = pdfPayload(`Viewport-${size.width}.pdf`, 'Nachweis für die Bedienbarkeit');
        await dialog.locator('input[type=file]').setInputFiles({name: payload.name, mimeType: payload.mimeType, buffer: payload.bytes});
        await expect(dialog.getByText(payload.name, {exact: true})).toBeVisible();
        await expect(dialog.getByRole('button', {name: 'Vorgang sperren', exact: true})).toBeInViewport();
        await sendIntervention(run, dialog, 'Vorgang sperren');
        for (const customerSize of [{width: 390, height: 844}, {width: 1440, height: 900}]) {
            await run.participant.setViewportSize(customerSize);
            await run.participant.goto(link, {waitUntil: 'domcontentloaded', timeout: 90_000});
            await expectBlocked(run.participant);
            expect(await run.participant.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(customerSize.width + 2);
        }
        const unlock = await openIntervention(run, 'Vorgang entsperren', 'Frist und Eingaben erreichbar');
        const deadline = unlock.getByRole('group', {name: /Aufgabe „Angaben anfordern“/});
        await deadline.scrollIntoViewIfNeeded();
        await expect(deadline.getByRole('combobox', {name: /Umgang mit der Frist/})).toBeVisible();
        await expect(unlock.getByRole('button', {name: 'Vorgang entsperren', exact: true})).toBeInViewport();
        await sendIntervention(run, unlock, 'Vorgang entsperren');
        const terminate = await openIntervention(run, 'Vorgang beenden', 'Beendigungsdialog prüfen');
        await expect(terminate.getByText('Sie können den Vorgang nach der Beendigung nicht wieder aufnehmen.', {exact: true})).toBeVisible();
        await expect(terminate.getByRole('button', {name: 'Vorgang beenden', exact: true})).toBeInViewport();
        await terminate.getByRole('button', {name: 'Abbrechen', exact: true}).click();
        await expect(terminate).toBeHidden();
        await expect(input(run.participant)).toBeEditable();
    }
    await submitForm(run, run.participant);
    await run.waitForTask('pruefung', 'AwaitingStaff');
});
