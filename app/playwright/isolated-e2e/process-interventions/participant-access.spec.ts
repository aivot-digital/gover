import {expect} from '@playwright/test';
import {accelerateTaskDeadline} from '../../fixtures/deadline-db';
import {literal, pdfPayload, test, uploadFile} from '../../fixtures/intervention';
import {
    participantAccounts, chooseMailBinding, createOidcMailBinding, expectBlocked, formRequest, gate, intervene, mailLink, nodeId,
    openIntervention, requestLayout, sendIntervention, taskApi, uniqueEmail,
} from '../../fixtures/participant';
import {formOptions, input, note, openForm, submit, submitForm} from '../../fixtures/participant-form';
import {authenticateIdentity} from '../../pages/identity';
import {checkStep} from '../../reporting/scenario';

test('expires the request and disables its link at the strict submission deadline', {tag: ['@requires-auth', '@writes', '@isolated', '@database', '@mailpit']}, async ({interventionFixture: fixture}) => {
    const recipient = uniqueEmail();
    const options = formOptions(recipient);
    const run = await fixture.start({...options, model: model => {
        options.model(model);
        const requestNode = model.nodes.find(node => node.dataKey === 'nachforderung')!;
        requestNode.deadlines = {formSubmission: {days: 1, strict: true}};
        const end = model.nodes.find(node => node.dataKey === 'abschluss')!;
        const overdueNodeId = nodeId(model);
        model.nodes.push({...end, id: overdueNodeId, dataKey: 'fristablauf', name: 'Abschluss wegen Fristüberschreitung'});
        model.edges.push({id: Math.max(...model.edges.map(edge => edge.id)) + 1, processId: 0, processVersion: 1,
            fromNodeId: requestNode.id, toNodeId: overdueNodeId, viaPort: 'form_submission_overdue'});
    }});
    const before = await run.waitForTask('nachforderung', 'AwaitingCustomer');
    expect(before.assignedCustomerIdentityId).toBe('participant');
    expect(before.deadlineKey).toBe('formSubmission');
    expect(before.deadlineStrict).toBe(true);
    expect(Date.parse(before.deadline!)).toBeGreaterThan(Date.now());
    const link = await openForm(run, recipient);

    accelerateTaskDeadline(run, before.id, 'AwaitingCustomer', -60, {strict: true, locked: false});
    const expired = await run.waitForTask('nachforderung', 'DeadlineExceeded');
    expect(expired.id).toBe(before.id);
    expect(expired.processData).toEqual(before.processData);
    expect(expired.nodeData._deadlineExceeded).toMatchObject({deadlineKey: 'formSubmission'});
    expect(expired.executionSummaryMarkdown).toContain('Übermittlungsfrist überschritten');
    const successor = await run.waitForTask('fristablauf', 'Completed');
    expect(successor.previousProcessInstanceTaskId).toBe(before.id);
    expect(successor.previousProcessNodePortKey).toBe('form_submission_overdue');
    await expect.poll(async () => (await run.instance()).status, {timeout: 30_000}).toBe('Completed');
    expect((await run.tasks()).filter(task => task.processNodeId === run.nodes.find(node => node.dataKey === 'pruefung')!.id)).toHaveLength(0);

    const events = (await run.events()).filter(event => event.title === 'Frist überschritten' && event.processInstanceTaskId === before.id);
    expect(events).toMatchObject([{
        concernedIdentityId: 'participant',
        concernedIdentityTitle: 'Beteiligte Person',
        details: {deadlineKey: 'formSubmission', viaPort: 'form_submission_overdue'},
    }]);

    await run.participant.goto(link, {waitUntil: 'domcontentloaded'});
    const notice = run.participant.getByText('Die Bearbeitungsfrist ist abgelaufen. Eine Bearbeitung ist nicht mehr möglich.', {exact: true});
    await expect(notice).toBeVisible();
    await checkStep(run.participant, 'Reopen the original link and check that the deadline has passed', notice);
    await expect(input(run.participant)).toHaveCount(0);
    await expect(submit(run.participant)).toHaveCount(0);
});

for (const end of [false, true]) {
    test(`protects identity data and unrelated task links after ${end ? 'ending' : 'locking'} the case`, {tag: ['@requires-auth', '@writes', '@isolated', '@mailpit', '@requires-oidc']}, async ({interventionFixture: fixture, browser, baseURL}) => {
        const recipient = uniqueEmail();
        const {providerKey, providerName, account, wrongAccount} = participantAccounts();
        const binding = await createOidcMailBinding(fixture, providerKey);
        const run = await fixture.start({...formOptions(recipient), model: model => {
            formOptions(recipient).model(model);
            formRequest(model, 'einladung', 'second', {recipientMode: 'new', recipientEmailAddress: account.email, uiDefinition: requestLayout('einladung', true),
                newIdentities: [{id: 'second', title: 'Weitere beteiligte Person', allowsMail: false, isOptional: false,
                    options: [{identityProviderKey: providerKey, additionalScopes: []}]}]});
            formRequest(model, 'identitaetsaufgabe', 'second', {uiDefinition: requestLayout('identitaetsaufgabe', true)});
        }});
        const firstLink = await openForm(run, recipient);
        await submitForm(run, run.participant);
        const invitation = await mailLink(run, 'einladung', account.email);
        const participantContext = await browser.newContext({baseURL, locale: 'de-DE', storageState: {cookies: [], origins: []}});
        const authorizedContext = await browser.newContext({baseURL, locale: 'de-DE', storageState: {cookies: [], origins: []}});
        const wrongContext = await browser.newContext({baseURL, locale: 'de-DE', storageState: {cookies: [], origins: []}});
        const anonymousContext = await browser.newContext({baseURL, locale: 'de-DE', storageState: {cookies: [], origins: []}});
        try {
            const other = await participantContext.newPage();
            await other.goto(invitation, {waitUntil: 'domcontentloaded', timeout: 90_000});
            await authenticateIdentity(other, providerName, account);
            await chooseMailBinding(other, binding, account.email);
            const proof = pdfPayload('Identitaetsnachweis.pdf', 'Nur fuer autorisierte beteiligte Person');
            await uploadFile(other, 'Nachweis der beteiligten Person', proof);
            await submitForm(run, other, 'einladung', 'Zweite Identität');
            const activeLink = await mailLink(run, 'identitaetsaufgabe', account.email);
            const file = (await run.attachments()).find(attachment => attachment.originalFileName === proof.name)!;
            expect(file).toBeTruthy();
            const attachmentEndpoint = `${taskApi(activeLink)}attachments/${file.key}/file/?download=true`;
            const correct = await authorizedContext.newPage();
            await correct.goto(activeLink, {waitUntil: 'domcontentloaded', timeout: 90_000});
            await authenticateIdentity(correct, providerName, account);
            await correct.getByRole('button', {name: 'Fortfahren', exact: true}).click();
            await expect(input(correct)).toBeEditable();
            const authorized = await correct.request.get(attachmentEndpoint);
            expect(authorized.ok()).toBe(true);
            expect(await authorized.body()).toEqual(proof.bytes);
            expect((await correct.request.get(`${taskApi(activeLink)}attachments/${crypto.randomUUID()}/file/?download=true`)).status()).toBe(404);
            const wrongInstancePath = attachmentEndpoint.replace(`/api/public/processes/${(await run.instance()).accessKey}/`, `/api/public/processes/${crypto.randomUUID()}/`);
            expect((await correct.request.get(wrongInstancePath)).status()).toBe(404);
            const wrong = await wrongContext.newPage();
            await wrong.goto(activeLink, {waitUntil: 'domcontentloaded', timeout: 90_000});
            await authenticateIdentity(wrong, providerName, wrongAccount);
            await expect(wrong.getByText('Anderes Konto erforderlich', {exact: true})).toBeVisible();
            await expect(input(wrong)).toHaveCount(0);
            expect([401, 403]).toContain((await wrong.request.get(attachmentEndpoint)).status());
            const stranger = await anonymousContext.newPage();
            await stranger.goto(activeLink, {waitUntil: 'domcontentloaded', timeout: 90_000});
            const before = await stranger.request.get(taskApi(activeLink));
            expect(before.ok()).toBe(true);
            expect(await before.json()).toMatchObject({layout: null, data: null, events: null});
            const unauthenticated = await stranger.request.put(`${taskApi(activeLink)}?event=submit`, {multipart: {inputs: JSON.stringify({ergaenzung: literal('Fremde Angabe')})}});
            expect(unauthenticated.status()).toBe(401);
            expect([401, 403]).toContain((await stranger.request.get(attachmentEndpoint)).status());
            expect((await correct.request.get(`${taskApi(firstLink)}attachments/${file.key}/file/?download=true`)).status()).toBe(404);
            await intervene(run, end ? 'Vorgang beenden' : 'Vorgang sperren', note);
            await other.goto(activeLink, {waitUntil: 'domcontentloaded', timeout: 90_000});
            await expectBlocked(other, end);
            await expectBlocked(correct, end);
            await expectBlocked(wrong, end);
            await expectBlocked(stranger, end);
            for (const page of [other, correct, wrong, stranger]) {
                await expect(page.getByText(note, {exact: false})).toHaveCount(0);
                await expect(input(page)).toHaveCount(0);
                const blockedDownload = await page.request.get(attachmentEndpoint);
                expect(blockedDownload.status()).toBe(409);
                expect(await blockedDownload.json()).toMatchObject({details: {reason: 'instance_blocked'}});
                expect((await page.request.get(`${taskApi(invitation)}attachments/${file.key}/file/?download=true`)).status()).toBe(404);
            }
            const parent = `/api/public/processes/${(await run.instance()).accessKey}/`;
            const invisible = await stranger.request.get(parent);
            expect(invisible.ok()).toBe(true);
            expect((await invisible.json()).tasks ?? []).toHaveLength(0);
            const first = await stranger.request.get(`${parent}?task=${encodeURIComponent(new URL(firstLink).pathname.split('/').at(-1)!)}`);
            const visible = (await first.json()).tasks as {accessKey: string}[];
            expect(visible.every(task => task.accessKey !== new URL(activeLink).pathname.split('/').at(-1))).toBe(true);
            const staleStarts = [
                {endpoint: `${taskApi(activeLink)}identity/start/`, origin: activeLink},
                {endpoint: `${taskApi(invitation)}identities/second/providers/${providerKey}/start/`, origin: invitation},
            ];
            for (const {endpoint, origin} of staleStarts) {
                const redirected = await stranger.request.get(`${endpoint}?origin=${encodeURIComponent(origin)}`, {maxRedirects: 0});
                expect(redirected.status()).toBe(302);
                expect(new URL(redirected.headers().location, origin).pathname === new URL(origin).pathname, 'Redirect to the original task').toBe(true);
                const invalid = await stranger.request.get(`${endpoint}?origin=${encodeURIComponent('https://invalid.example.test/')}`, {maxRedirects: 0});
                expect(invalid.status()).toBe(409);
                expect(invalid.headers().location).toBeUndefined();
            }
            const foreignCompleted = await stranger.request.get(taskApi(invitation));
            expect(foreignCompleted.ok()).toBe(true);
            const receipt = await foreignCompleted.json();
            expect(receipt.data).toEqual({});
            expect(JSON.stringify(receipt)).not.toContain('Zweite Identität');
            expect((await run.instance()).status).toBe(end ? 'Aborted' : 'Locked');
        } finally {await participantContext.close(); await authorizedContext.close(); await wrongContext.close(); await anonymousContext.close();}
    });
}

test('recovers after a lock during task loading and a failed status refresh', {tag: ['@requires-auth', '@writes', '@isolated', '@mailpit', '@fault-injection']}, async ({interventionFixture: fixture}) => {
    const recipient = uniqueEmail();
    const run = await fixture.start(formOptions(recipient));
    const link = await mailLink(run, 'nachforderung', recipient);
    const page = run.participant;
    const dialog = await openIntervention(run, 'Vorgang sperren', 'Sperrung während Ladevorgang');
    const api = taskApi(link);
    const statusPath = `/api/public/processes/${(await run.instance()).accessKey}/`;
    const requested = gate();
    const proceed = gate();
    const resumePolls = gate();
    let taskHeld = false;
    let statusSeen = false;
    let conflictObtained = false;
    let failedRefresh = false;
    const actualBlocked = page.waitForResponse(response => new URL(response.url()).pathname === api && response.status() === 409);
    await page.context().route(url => url.pathname === api, async route => {
        if (route.request().method() === 'GET' && !taskHeld) {
            taskHeld = true;
            requested.release();
            await proceed.wait;
            const response = await route.fetch();
            conflictObtained = response.status() === 409;
            await route.fulfill({response});
        } else await route.continue();
    });
    await page.context().route(url => url.pathname === statusPath, async route => {
        if (!statusSeen) { statusSeen = true; await route.continue(); return; }
        if (!conflictObtained) {
            // A timer-driven poll which started before the real 409 may finish afterwards. Do not fail that poll.
            await resumePolls.wait;
        } else if (!failedRefresh) {
            // The refresh triggered by the real 409 receives the transient error; the following timer poll is real.
            failedRefresh = true;
            await route.fulfill({status: 503, contentType: 'application/json', body: JSON.stringify({status: 503, message: 'Test: Status vorübergehend nicht verfügbar', details: null, displayableToUser: true})});
            resumePolls.release();
            return;
        }
        await route.continue();
    });
    try {
        await page.goto(link, {waitUntil: 'domcontentloaded'});
        await requested.wait;
        await sendIntervention(run, dialog, 'Vorgang sperren');
        proceed.release();
        expect(await (await actualBlocked).json()).toMatchObject({details: {reason: 'instance_blocked'}});
        await expect.poll(() => failedRefresh).toBe(true);
        await test.step('The task stays locked after a failed status refresh', () => expectBlocked(page));
        expect(new URL(page.url()).pathname === new URL(link).pathname, 'The same task link remains open').toBe(true);
        await intervene(run, 'Vorgang entsperren');
        await expect(input(page)).toBeEditable();
        await submitForm(run, page);
        await run.waitForTask('pruefung', 'AwaitingStaff');
    } finally {proceed.release(); resumePolls.release(); await page.context().unrouteAll({behavior: 'wait'});}
});
