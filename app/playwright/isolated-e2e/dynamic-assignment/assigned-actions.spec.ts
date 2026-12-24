import {expect, request, type Page} from '@playwright/test';
import {randomUUID} from 'node:crypto';
import {
    assignment,
    constant,
    end,
    expression,
    freeTask,
    literal,
    lowCode,
    manualStart,
    model,
    noCode,
    node,
    selection,
    assignmentTest as test,
    variable,
    type AssignmentProcess,
} from '../../fixtures/assignment';
import {identity, requestLayout} from '../../fixtures/participant';
import {payAction, paymentProvider, tlsReady, transactionKey} from '../../fixtures/payment';
import {formValues, type ExportRun, type Task} from '../../fixtures/process';
import {press} from '../../reporting/scenario';

const read = 'process_instance.read';
const edit = 'process_instance.edit_task';
const reassign = 'process_instance.reassign';
const text = (id: string, label: string, destinationKey = id) => ({
    type: 15,
    id,
    label,
    destinationKey,
    required: true,
    weight: 12,
});
const group = (id: string, children: Record<string, unknown>[]) => ({
    type: 3,
    id,
    name: id,
    weight: 12,
    children,
});
const userSelection = (id: string) => [selection('user', id)];
const userExpression = (path: string) =>
    noCode(expression('assignment-selection', constant('user'), {type: 'NoCodeProcessDataReference', path}));
const userScript = (id: string) => lowCode(JSON.stringify(userSelection(id)));
const currentInstanceAssignee = lowCode("[{type: 'user', id: $$.assignedUserId}]");
const emailAddress = () => `dynamic-assignment-${randomUUID()}@example.test`;
const expectedSubject = () => `E2E ${randomUUID()}`;

function assigned(task: Task, userId: string, fieldId: string) {
    expect(task.assignedUserId).toBe(userId);
    expect(task.runtimeData.resolvedAssignmentSelection).toEqual({fieldId: `${fieldId}_selection`, selection: userSelection(userId)});
}

async function openTask(page: Page, instanceId: number, task: Task, eventLabel: string) {
    await page.goto(`/staff/tasks/${instanceId}/${task.id}/edit`, {waitUntil: 'domcontentloaded'});
    await expect(page.getByRole('button', {name: eventLabel, exact: true})).toBeVisible({timeout: 30_000});
}

async function completeEvent(page: Page, eventLabel: string) {
    await press(page, eventLabel);
}

function formStart() {
    return node(
        1,
        'eingang',
        'de.aivot.form.form',
        {
            formSlug: literal('start'),
            formLayout: literal({
                type: 0,
                id: 'assignment-form',
                publicTitle: 'E2E Fachliche Angaben',
                showOnFormIndexPage: false,
                children: [
                    {
                        type: 1,
                        id: 'angaben',
                        title: 'Angaben',
                        children: [text('titel', 'Bezeichnung der Veranstaltung', 'veranstaltung.titel')],
                    },
                    {type: 19, id: 'zusammenfassung'},
                    {type: 18, id: 'uebermittlung'},
                ],
            }),
            identities: literal([identity()]),
        },
        'Formular übermitteln',
    );
}

function personList(id: number, userId: string) {
    return node(
        id,
        'personenkreis',
        'de.aivot.core.js',
        {
            js_code: literal(`({...$, zielkonto: ${JSON.stringify(userId)}, personenkreis: ${JSON.stringify(userSelection(userId))}})`),
        },
        'Personenkreis ermitteln',
    );
}

function instanceAssignment(id: number, userId: string) {
    return node(
        id,
        'zustaendigkeit',
        'de.aivot.core.assign_instance',
        {
            mode: literal('automatic'),
            ...assignment(userScript(userId), 'automaticAssignmentContext'),
        },
        'Vorgang zuweisen',
    );
}

test(
    'Each submitted region routes its case to the matching staff member',
    {tag: ['@requires-auth', '@writes', '@identity-admin', '@mailpit', '@external-service', '@isolated']},
    async ({fixture}) => {
        const north = await fixture.account('Zuständigkeit Nord');
        const south = await fixture.account('Zuständigkeit Süd');
        const prepare = node(
            2,
            'personenkreis',
            'de.aivot.core.js',
            {
                js_code: literal(
                    `({...$, personenkreis: $.veranstaltung.titel === 'Nord' ? ${JSON.stringify(userSelection(north.id))} : ${JSON.stringify(userSelection(south.id))}})`,
                ),
            },
            'Personenkreis aus Zuständigkeitsbereich ermitteln',
        );
        const process = await fixture.create(
            model(
                [formStart(), prepare, freeTask(3, 'pruefung', variable('personenkreis')), end(4)],
                [
                    {fromNodeId: 1, toNodeId: 2, viaPort: 'input'},
                    {fromNodeId: 2, toNodeId: 3, viaPort: 'output'},
                    {fromNodeId: 3, toNodeId: 4, viaPort: 'output'},
                ],
            ),
        );
        for (const [region, account] of [
            ['Nord', north],
            ['Süd', south],
        ] as const) {
            await test.step(`Submit a case from the ${region} region`, async () => {
                const run = await process.startForm({
                    identityEmail: emailAddress(),
                    intake: async (page) => {
                        await page.getByRole('textbox', {name: /^Bezeichnung der Veranstaltung/}).fill(region);
                    },
                });
                const task = await run.waitForTask('pruefung', 'AwaitingStaff');
                assigned(task, account.id, 'assignment_context');
                expect(task.processData).toMatchObject({veranstaltung: {titel: region}});
                const actor = await account.login();
                await openTask(actor.page, run.instanceId, task, 'Erledigung bestätigen');
                const remark = actor.page.getByRole('textbox', {name: /^Vermerk/});
                if (await remark.isVisible()) await remark.fill(`Zuständigkeit ${region} geprüft`);
                await completeEvent(actor.page, 'Erledigung bestätigen');
                await run.waitForTask('pruefung', 'Completed');
                await run.waitForTask('abschluss', 'Completed');
            });
        }
    },
);

function manualMessage(subject: string, authoredSelection: Parameters<typeof assignment>[0]) {
    return {
        execution_type: literal('manual'),
        manual_subject: literal(subject),
        manual_content: literal('Bitte prüfen Sie die Angaben und bearbeiten Sie die angeforderte Aufgabe.'),
        ...assignment(authoredSelection, 'manual_assignment'),
    };
}

const throwingSelection = lowCode("(() => { throw new Error('Inaktiver Personenkreis darf nicht aufgelöst werden'); })()");

async function switchToAutomaticMessage(process: AssignmentProcess, dataKey: string, subject: string) {
    const before = process.node(dataKey);
    expect(before.configuration.execution_type).toEqual(literal('manual'));
    expect(before.configuration.manual_assignment_selection).toEqual(throwingSelection);
    await process.saveNode({
        ...before,
        configuration: {
            ...before.configuration,
            execution_type: literal('automatic'),
            automatic_subject: literal(subject),
            automatic_content: literal('Automatisch versandte Nachricht zur E2E-Erprobung.'),
        },
    });
    const after = process.node(dataKey);
    expect(after.configuration.execution_type).toEqual(literal('automatic'));
    expect(after.configuration.manual_assignment_selection).toEqual(throwingSelection);
    const problems = await process.problems();
    expect(problems.nodeProblems).toEqual([]);
    expect(problems.versionProblems).toEqual([]);
}

type ReceivedMessage = {Subject: string; Text: string; HTML: string; To: {Address: string}[]};

async function matchingMessages(recipient: string, subject?: string) {
    const mailpit = await request.newContext({baseURL: process.env.E2E_MAILPIT_URL!, maxRedirects: 0, storageState: {cookies: [], origins: []}});
    try {
        const search = await mailpit.get(`/api/v1/search?query=${encodeURIComponent(`to:${recipient}`)}`);
        expect(search.ok()).toBe(true);
        const {messages} = (await search.json()) as {messages: {ID: string; To: {Address: string}[]; Subject: string}[]};
        const candidates = (messages ?? []).filter(
            (message) => message.To.some((entry) => entry.Address === recipient) && (subject == null || message.Subject === subject),
        );
        return await Promise.all(
            candidates.map(async (message) => {
                const response = await mailpit.get(`/api/v1/message/${message.ID}`);
                expect(response.ok()).toBe(true);
                return (await response.json()) as ReceivedMessage;
            }),
        );
    } finally {
        await mailpit.dispose();
    }
}

async function receiveMessage(recipient: string, subject: string) {
    let messages: ReceivedMessage[] = [];
    await expect
        .poll(
            async () => {
                messages = await matchingMessages(recipient, subject);
                return messages.length;
            },
            {timeout: 30_000},
        )
        .toBe(1);
    return messages[0];
}

async function receivedTaskLink(run: Pick<ExportRun, 'instance' | 'participant'>, task: Task, message: ReceivedMessage) {
    const instance = await run.instance();
    const expectedPath = `/process/${instance.accessKey}/tasks/${task.accessKey}`;
    const urls = [...`${message.Text}\n${message.HTML}`.matchAll(/https?:\/\/[^\s"'<>]+\/process\/[^\s"'<>]+\/tasks\/[^\s"'<>]+/g)];
    const link = urls.find((match) => new URL(match[0]).pathname === expectedPath)?.[0];
    expect(
        !!link && new URL(link).origin === new URL(run.participant.url()).origin,
        'The invitation must refer to this task and installation',
    ).toBe(true);
    return expectedPath;
}

async function checkCompletedOnce(run: Pick<ExportRun, 'waitForTask' | 'tasks'>, dataKey: string, taskId: number, followup = 'abschluss') {
    expect((await run.waitForTask(dataKey, 'Completed')).id).toBe(taskId);
    const next = await run.waitForTask(followup, 'Completed');
    expect(next.previousProcessInstanceTaskId).toBe(taskId);
    expect((await run.tasks()).filter((task) => task.processNodeId === next.processNodeId)).toHaveLength(1);
}

test(
    'The calculated assignee can correct case data',
    {tag: ['@requires-auth', '@writes', '@identity-admin', '@external-service', '@isolated']},
    async ({fixture}) => {
        const responsible = await fixture.account('daten');
        const view = group('bearbeitung', [text('bearbeiten', 'Bearbeitbarer Wert', 'fachwert')]);
        const process = await fixture.create(
            model([
                manualStart(1, [text('fachwert', 'Ursprünglicher Wert'), text('zielkonto', 'Zuständiges Konto')]),
                node(
                    2,
                    'bearbeitung',
                    'de.aivot.core.data_change',
                    {
                        data_definition: literal(view),
                        ...assignment(lowCode("[{type:'user', id:$.zielkonto}]")),
                    },
                    'Vorgangsdaten bearbeiten',
                ),
                freeTask(3, 'folge', literal(userSelection(responsible.id))),
                end(4),
            ]),
        );
        const run = await process.start({fachwert: literal('Alt'), zielkonto: literal(responsible.id)});
        const task = await run.waitForTask('bearbeitung', 'AwaitingStaff');
        assigned(task, responsible.id, 'assignment_context');
        const actor = await responsible.login();
        await openTask(actor.page, run.instanceId, task, 'Daten übernehmen');
        const value = actor.page.getByRole('textbox', {name: /^Bearbeitbarer Wert/});
        await expect(value).toHaveValue('Alt');
        await value.fill('Geprüft und geändert');
        await completeEvent(actor.page, 'Daten übernehmen');
        expect((await run.waitForTask('bearbeitung', 'Completed')).nodeData.processedByUserId).toBe(responsible.id);
        const next = await run.waitForTask('folge', 'AwaitingStaff');
        expect(next.processData.fachwert).toBe('Geprüft und geändert');
        expect(next.previousProcessInstanceTaskId).toBe(task.id);
    },
);

for (const decision of ['approved', 'rejected'] as const) {
    test(
        `The assigned reviewer routes a decision to the ${decision} outcome`,
        {tag: ['@requires-auth', '@writes', '@identity-admin', '@external-service', '@isolated']},
        async ({fixture}) => {
            const responsible = await fixture.account('freigabe');
            const decisionNode = node(
                2,
                'freigabe',
                'de.aivot.core.approval',
                {
                    criteria: literal('Bitte prüfen Sie den dokumentierten Sachverhalt.'),
                    contentMode: literal('custom'),
                    customContent: literal('Fachliche Entscheidung zur E2E-Erprobung.'),
                    ...assignment(
                        noCode(expression('assignment-selection', constant('user'), {type: 'NoCodeProcessDataReference', path: 'zielkonto'})),
                        'assignmentContext',
                    ),
                },
                'Freigabe einholen',
            );
            const approved = {...end(3), dataKey: 'genehmigt', name: 'Genehmigt'};
            const rejected = {...end(4), dataKey: 'abgelehnt', name: 'Abgelehnt'};
            const process = await fixture.create(
                model(
                    [manualStart(1, [text('zielkonto', 'Zuständiges Konto')]), decisionNode, approved, rejected],
                    [
                        {fromNodeId: 1, toNodeId: 2, viaPort: 'output'},
                        {fromNodeId: 2, toNodeId: 3, viaPort: 'approved'},
                        {fromNodeId: 2, toNodeId: 4, viaPort: 'rejected'},
                    ],
                ),
            );
            const run = await process.start({zielkonto: literal(responsible.id)});
            const task = await run.waitForTask('freigabe', 'AwaitingStaff');
            assigned(task, responsible.id, 'assignmentContext');
            const actor = await responsible.login();
            const event = decision === 'approved' ? 'Freigabe erteilen' : 'Freigabe ablehnen';
            await openTask(actor.page, run.instanceId, task, event);
            await expect(actor.page.getByText('Bitte prüfen Sie den dokumentierten Sachverhalt.')).toBeVisible();
            await completeEvent(actor.page, event);
            const finished = await run.waitForTask('freigabe', 'Completed');
            expect(finished.nodeData).toMatchObject({decision, processedByUserId: responsible.id});
            const correct = await run.waitForTask(decision === 'approved' ? 'genehmigt' : 'abgelehnt', 'Completed');
            expect(correct.previousProcessInstanceTaskId).toBe(task.id);
            expect(
                (await run.tasks()).some(
                    (task) => task.processNodeId === process.node(decision === 'approved' ? 'abgelehnt' : 'genehmigt').id,
                ),
            ).toBe(false);
        },
    );
}

test(
    'The selected staff member can assign a file number',
    {tag: ['@requires-auth', '@writes', '@identity-admin', '@external-service', '@isolated']},
    async ({fixture}) => {
        const responsible = await fixture.account('aktenzeichen');
        const process = await fixture.create(
            model([
                manualStart(1),
                personList(2, responsible.id),
                {
                    ...node(3, 'aktenzeichen', 'de.aivot.core.assign_file_number', {
                        mode: literal('manual'),
                        taskView: literal('text'),
                        ...assignment(variable('personenkreis'), 'assignmentContext'),
                    }),
                    outputMappings: {fileNumber: 'aktenzeichen'},
                },
                freeTask(4, 'folge', literal(userSelection(responsible.id))),
                end(5),
            ]),
        );
        const run = await process.start();
        const task = await run.waitForTask('aktenzeichen', 'AwaitingStaff');
        assigned(task, responsible.id, 'assignmentContext');
        const actor = await responsible.login();
        await openTask(actor.page, run.instanceId, task, 'Aktenzeichen vergeben');
        const number = `AZ-E2E-${randomUUID().slice(0, 8)}`;
        await actor.page.getByRole('textbox', {name: /^Aktenzeichen/}).fill(number);
        await completeEvent(actor.page, 'Aktenzeichen vergeben');
        expect((await run.waitForTask('aktenzeichen', 'Completed')).nodeData.fileNumber).toBe(number);
        expect((await run.instance()).assignedFileNumbers).toContain(number);
        const next = await run.waitForTask('folge', 'AwaitingStaff');
        expect(next.processData.aktenzeichen).toBe(number);
    },
);

test(
    'The selected staff member can edit and send an email',
    {tag: ['@requires-auth', '@writes', '@identity-admin', '@mailpit', '@external-service', '@isolated']},
    async ({fixture}) => {
        const responsible = await fixture.account('mail');
        const recipient = emailAddress();
        const subject = expectedSubject();
        const process = await fixture.create(
            model([
                manualStart(1, [text('zielkonto', 'Zuständiges Konto')]),
                node(
                    2,
                    'nachricht',
                    'de.aivot.core.mail',
                    {
                        to: literal(recipient),
                        ...manualMessage(
                            subject,
                            noCode(
                                expression('assignment-selection', constant('user'), {type: 'NoCodeProcessDataReference', path: 'zielkonto'}),
                            ),
                        ),
                    },
                    'E-Mail versenden',
                ),
                end(3),
            ]),
        );
        const run = await process.start({zielkonto: literal(responsible.id)});
        const task = await run.waitForTask('nachricht', 'AwaitingStaff');
        assigned(task, responsible.id, 'manual_assignment');
        expect(await matchingMessages(recipient)).toHaveLength(0);
        const actor = await responsible.login();
        await openTask(actor.page, run.instanceId, task, 'E-Mail versenden');
        await actor.page.getByRole('textbox', {name: /^Betreff der E-Mail/}).fill(`${subject} geprüft`);
        await completeEvent(actor.page, 'E-Mail versenden');
        const message = await receiveMessage(recipient, `${subject} geprüft`);
        expect(message.Text).toContain('Bitte prüfen Sie die Angaben');
        await checkCompletedOnce(run, 'nachricht', task.id);
    },
);

for (const automatic of [false, true]) {
    test(
        `${automatic ? 'Automatic messages ignore an inactive assignment rule' : 'The selected staff member sends the message to the participant'}`,
        {tag: ['@requires-auth', '@writes', '@identity-admin', '@mailpit', '@external-service', '@isolated']},
        async ({fixture}) => {
            const responsible = await fixture.account('identitaet');
            const recipient = emailAddress();
            const subject = expectedSubject();
            const process = await fixture.create(
                model(
                    [
                        formStart(),
                        node(
                            2,
                            'nachricht',
                            'de.aivot.core.communication_message',
                            {
                                identityId: literal('participant'),
                                ...(automatic
                                    ? manualMessage(subject, throwingSelection)
                                    : manualMessage(
                                          subject,
                                          lowCode(
                                              `$.veranstaltung.titel === ${JSON.stringify(formValues.titel)} ? ${JSON.stringify(userSelection(responsible.id))} : []`,
                                          ),
                                      )),
                            },
                            'Nachricht an Identität senden',
                        ),
                        end(3),
                    ],
                    [
                        {fromNodeId: 1, toNodeId: 2, viaPort: 'input'},
                        {fromNodeId: 2, toNodeId: 3, viaPort: 'output'},
                    ],
                ),
            );
            if (automatic) await switchToAutomaticMessage(process, 'nachricht', subject);
            const run = await process.startForm({identityEmail: recipient, uploads: false, waitForFirst: false});
            if (automatic) {
                const task = await run.waitForTask('nachricht', 'Completed');
                expect(task.assignedUserId).toBeNull();
                expect(task.runtimeData.resolvedAssignmentSelection).toBeUndefined();
                expect((await receiveMessage(recipient, subject)).Text).toContain('Automatisch versandte Nachricht');
                await checkCompletedOnce(run, 'nachricht', task.id);
            } else {
                const task = await run.waitForTask('nachricht', 'AwaitingStaff');
                assigned(task, responsible.id, 'manual_assignment');
                expect(await matchingMessages(recipient, subject)).toHaveLength(0);
                const actor = await responsible.login();
                await openTask(actor.page, run.instanceId, task, 'Nachricht versenden');
                await actor.page.getByRole('textbox', {name: /^Betreff der Nachricht/}).fill(`${subject} geprüft`);
                await completeEvent(actor.page, 'Nachricht versenden');
                expect((await receiveMessage(recipient, `${subject} geprüft`)).To).toContainEqual(
                    expect.objectContaining({Address: recipient}),
                );
                await checkCompletedOnce(run, 'nachricht', task.id);
            }
        },
    );
}

for (const variant of ['variable', 'snapshot', 'automatic'] as const) {
    test(
        `${variant === 'snapshot' ? 'A response remains valid after the case assignee changes' : variant === 'automatic' ? 'An automatic request for information ignores the inactive assignment rule' : 'The selected staff member requests and receives additional information'}`,
        {tag: ['@requires-auth', '@writes', '@identity-admin', '@mailpit', '@external-service', '@isolated']},
        async ({fixture}) => {
            const responsible = await fixture.account('nachforderung');
            const recipient = emailAddress();
            const subject = expectedSubject();
            const prep = variant === 'snapshot' ? instanceAssignment(2, responsible.id) : personList(2, responsible.id);
            const message =
                variant === 'automatic'
                    ? manualMessage(subject, throwingSelection)
                    : manualMessage(subject, variant === 'snapshot' ? currentInstanceAssignee : variable('personenkreis'));
            const process = await fixture.create(
                model(
                    [
                        formStart(),
                        prep,
                        node(
                            3,
                            'nachforderung',
                            'de.aivot.core.form_request',
                            {
                                recipientMode: literal('existing'),
                                recipientIdentityId: literal('participant'),
                                uiDefinition: literal(requestLayout('nachforderung')),
                                ...message,
                            },
                            'Angaben anfordern',
                        ),
                        end(4),
                    ],
                    [
                        {fromNodeId: 1, toNodeId: 2, viaPort: 'input'},
                        {fromNodeId: 2, toNodeId: 3, viaPort: variant === 'snapshot' ? 'success' : 'output'},
                        {fromNodeId: 3, toNodeId: 4, viaPort: 'submitted'},
                    ],
                ),
            );
            if (variant === 'automatic') await switchToAutomaticMessage(process, 'nachforderung', subject);
            const run = await process.startForm({identityEmail: recipient, uploads: false, waitForFirst: false});
            let sentSubject = subject;
            let original: Task | undefined;
            if (variant !== 'automatic') {
                original = await run.waitForTask('nachforderung', 'AwaitingStaff');
                assigned(original, responsible.id, 'manual_assignment');
                expect(await matchingMessages(recipient, subject)).toHaveLength(0);
                const actor = await responsible.login();
                await openTask(actor.page, run.instanceId, original, 'Nachricht versenden');
                sentSubject = `${subject} geprüft`;
                await actor.page.getByRole('textbox', {name: /^Betreff der Nachricht/}).fill(sentSubject);
                await completeEvent(actor.page, 'Nachricht versenden');
            }
            const awaiting = await run.waitForTask('nachforderung', 'AwaitingCustomer');
            expect(awaiting.assignedUserId).toBeNull();
            if (original) {
                expect(awaiting.id).toBe(original.id);
                expect(awaiting.runtimeData.resolvedAssignmentSelection).toEqual(original.runtimeData.resolvedAssignmentSelection);
            }
            const received = await receiveMessage(recipient, sentSubject);
            const link = await receivedTaskLink(run, awaiting, received);
            if (variant === 'snapshot') {
                expect((await run.instance()).assignedUserId).toBe(responsible.id);
                await run.api.put(`/api/process-instances/${run.instanceId}/reassign/`, {assignedUserId: null});
                expect((await run.instance()).assignedUserId).toBeNull();
            }
            await run.participant.goto(link, {waitUntil: 'domcontentloaded'});
            const input = run.participant.getByRole('textbox', {name: /^Ergänzende Angabe/});
            await expect(input).toBeEditable({timeout: 30_000});
            await input.fill('Nachgereichte fachliche Angabe');
            await run.participant.getByRole('button', {name: 'Angaben übermitteln', exact: true}).click();
            const completed = await run.waitForTask('nachforderung', 'Completed');
            expect(completed.processData.ergaenzung).toBe('Nachgereichte fachliche Angabe');
            if (original) expect(completed.runtimeData.resolvedAssignmentSelection).toEqual(original.runtimeData.resolvedAssignmentSelection);
            await checkCompletedOnce(run, 'nachforderung', awaiting.id);
        },
    );
}

for (const variant of ['nocode', 'snapshot', 'automatic'] as const) {
    test(
        `${variant === 'snapshot' ? 'A payment remains valid after the case assignee changes' : variant === 'automatic' ? 'An automatic payment request ignores the inactive assignment rule' : 'The assigned staff member can request a test payment and receive confirmation'}`,
        {tag: ['@requires-auth', '@writes', '@identity-admin', '@mailpit', '@external-service', '@isolated']},
        async ({fixture}) => {
            test.skip(!tlsReady(), 'Configure a trusted TLS certificate for the local test payment service.');
            const payment = await paymentProvider(fixture);
            const responsible = await fixture.account('zahlung');
            const recipient = emailAddress();
            const subject = expectedSubject();
            const prep = variant === 'snapshot' ? instanceAssignment(2, responsible.id) : personList(2, responsible.id);
            const message =
                variant === 'automatic'
                    ? manualMessage(subject, throwingSelection)
                    : manualMessage(subject, variant === 'snapshot' ? currentInstanceAssignee : userExpression('zielkonto'));
            const process = await fixture.create(
                model(
                    [
                        formStart(),
                        prep,
                        node(
                            3,
                            'zahlung',
                            'de.aivot.core.payment_request',
                            {
                                recipientIdentityId: literal('participant'),
                                payment: literal(payment.config),
                                ...message,
                            },
                            'Zahlung anfordern',
                        ),
                        end(4),
                    ],
                    [
                        {fromNodeId: 1, toNodeId: 2, viaPort: 'input'},
                        {fromNodeId: 2, toNodeId: 3, viaPort: variant === 'snapshot' ? 'success' : 'output'},
                        {fromNodeId: 3, toNodeId: 4, viaPort: 'paid'},
                    ],
                ),
            );
            if (variant === 'automatic') await switchToAutomaticMessage(process, 'zahlung', subject);
            const run = await process.startForm({identityEmail: recipient, uploads: false, waitForFirst: false});
            let sentSubject = subject;
            let original: Task | undefined;
            if (variant !== 'automatic') {
                original = await run.waitForTask('zahlung', 'AwaitingStaff');
                assigned(original, responsible.id, 'manual_assignment');
                expect(await matchingMessages(recipient, subject)).toHaveLength(0);
                const actor = await responsible.login();
                await openTask(actor.page, run.instanceId, original, 'Zahlungsaufforderung versenden');
                sentSubject = `${subject} geprüft`;
                await actor.page.getByRole('textbox', {name: /^Betreff der Zahlungsaufforderung/}).fill(sentSubject);
                await completeEvent(actor.page, 'Zahlungsaufforderung versenden');
            }
            const awaiting = await run.waitForTask('zahlung', 'AwaitingPayment');
            expect(awaiting.assignedUserId).toBeNull();
            if (original) {
                expect(awaiting.id).toBe(original.id);
                expect(awaiting.runtimeData.resolvedAssignmentSelection).toEqual(original.runtimeData.resolvedAssignmentSelection);
            }
            const received = await receiveMessage(recipient, sentSubject);
            const link = await receivedTaskLink(run, awaiting, received);
            if (variant === 'snapshot') {
                expect((await run.instance()).assignedUserId).toBe(responsible.id);
                await run.api.put(`/api/process-instances/${run.instanceId}/reassign/`, {assignedUserId: null});
                expect((await run.instance()).assignedUserId).toBeNull();
            }
            await run.participant.goto(link, {waitUntil: 'domcontentloaded'});
            await expect(payAction(run.participant)).toBeVisible({timeout: 30_000});
            await payment.notify(run, awaiting, 'PAYED');
            const completed = await run.waitForTask('zahlung', 'Completed');
            expect(transactionKey(completed)).toBe(transactionKey(awaiting));
            expect(completed.nodeData.paymentStatus).toBe('PAYED');
            expect(payment.transactions).toHaveLength(1);
            expect(payment.statusRequests).toBeGreaterThan(0);
            if (original) expect(completed.runtimeData.resolvedAssignmentSelection).toEqual(original.runtimeData.resolvedAssignmentSelection);
            await checkCompletedOnce(run, 'zahlung', awaiting.id);
        },
    );
}

test(
    'A script assigns a case to a person with read access',
    {tag: ['@requires-auth', '@writes', '@identity-admin', '@external-service', '@isolated']},
    async ({fixture}) => {
        const responsible = await fixture.account('lesend', [read]);
        const process = await fixture.create(
            model(
                [
                    manualStart(1, [text('zielkonto', 'Zuständiges Konto')]),
                    node(
                        2,
                        'zustaendigkeit',
                        'de.aivot.core.assign_instance',
                        {
                            mode: literal('automatic'),
                            ...assignment(lowCode("[{type:'user', id:$.zielkonto}]"), 'automaticAssignmentContext'),
                        },
                        'Vorgang zuweisen',
                    ),
                    end(3),
                ],
                [
                    {fromNodeId: 1, toNodeId: 2, viaPort: 'output'},
                    {fromNodeId: 2, toNodeId: 3, viaPort: 'success'},
                ],
            ),
        );
        const run = await process.start({zielkonto: literal(responsible.id)});
        const task = await run.waitForTask('zustaendigkeit', 'Completed');
        expect(task.nodeData.assignedUserId).toBe(responsible.id);
        expect((await run.instance()).assignedUserId).toBe(responsible.id);
        await checkCompletedOnce(run, 'zustaendigkeit', task.id);
        const actor = await responsible.login();
        expect((await actor.api.get<{assignedUserId: string}>(`/api/process-instances/${run.instanceId}/`)).assignedUserId).toBe(
            responsible.id,
        );
    },
);

test(
    'The assigned staff member can select a case owner',
    {tag: ['@requires-auth', '@writes', '@identity-admin', '@external-service', '@isolated']},
    async ({fixture}) => {
        const responsible = await fixture.account('zuweisungsaufgabe', [read, edit, reassign, 'process_definition.read']);
        const recipient = await fixture.account('vorgang', [read]);
        const process = await fixture.create(
            model(
                [
                    manualStart(1, [text('zielkonto', 'Zuständiges Konto der Aufgabe')]),
                    node(
                        2,
                        'zustaendigkeit',
                        'de.aivot.core.assign_instance',
                        {
                            mode: literal('manual'),
                            taskDescription: literal('Wählen Sie die zuständige Person für den Vorgang.'),
                            ...assignment(
                                noCode(
                                    expression('assignment-selection', constant('user'), {
                                        type: 'NoCodeProcessDataReference',
                                        path: 'zielkonto',
                                    }),
                                ),
                                'manualAssignmentContext',
                            ),
                        },
                        'Vorgang zuweisen',
                    ),
                    end(3),
                ],
                [
                    {fromNodeId: 1, toNodeId: 2, viaPort: 'output'},
                    {fromNodeId: 2, toNodeId: 3, viaPort: 'success'},
                ],
            ),
        );
        const run = await process.start({zielkonto: literal(responsible.id)});
        const task = await run.waitForTask('zustaendigkeit', 'AwaitingStaff');
        assigned(task, responsible.id, 'manualAssignmentContext');
        expect((await run.instance()).assignedUserId).toBeNull();
        const actor = await responsible.login();
        await openTask(actor.page, run.instanceId, task, 'Vorgang zuweisen');
        const picker = actor.page.getByRole('combobox', {name: /^Zuständige Person/});
        await picker.click();
        await actor.page.getByRole('option', {name: recipient.fullName, exact: true}).click();
        await completeEvent(actor.page, 'Vorgang zuweisen');
        const done = await run.waitForTask('zustaendigkeit', 'Completed');
        expect(done.nodeData.assignedUserId).toBe(recipient.id);
        expect((await run.instance()).assignedUserId).toBe(recipient.id);
        expect(done.runtimeData.resolvedAssignmentSelection).toEqual(task.runtimeData.resolvedAssignmentSelection);
        expect(done.id).toBe(task.id);
        await checkCompletedOnce(run, 'zustaendigkeit', task.id);
    },
);
