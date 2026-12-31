import {ElementType} from '../../src/data/element-type/element-type';
import {randomUUID} from 'node:crypto';
import {expect, request, type APIRequestContext, type BrowserContext, type Page} from '@playwright/test';
import {Permission} from '../../src/data/permissions/permission';
import {groupField, textField, type Field} from '../models/fields';
import {authenticateIdentity, type OidcTestProvider} from '../pages/identity';
import {signIn} from '../pages/staff-login';
import {checkStep, press} from '../reporting/scenario';
import {environment} from './environment';
import {solveCaptcha} from './process';
import {StaffApi, assertOwnedClaim, cleanupClaim, cleanupOwned, cleanupProcess} from './process-resources';
import {staffTest} from './staff';

type Deadline = {days: number | null; strict: boolean};

export interface ReviewOptions {
    fields?: Field[];
    reviewFields?: Field[];
    internalFields?: Field[];
    intake?: (page: Page) => Promise<void>;
    editableFields?: 'marked' | 'all';
    staffCorrections?: 'accept' | 'agree';
    mailMode?: 'automatic' | 'manual';
    participantIdentity?: 'required' | 'optional' | 'missing';
    secondaryIdentity?: boolean;
    oidc?: OidcTestProvider;
    deadlines?: {dataReview?: Deadline; dataCorrection?: Deadline};
    reviewGoal?: string;
    mailSubject?: string;
    mailContent?: string;
}

interface StaffUser {id: string; systemRoleId: number | null}
interface Department {id: number; name: string}
interface Process {id: number; slug: string}
interface Claim {id: number; accessKey: string}
interface Node {id: number; dataKey: string; configuration: Record<string, unknown>}
interface Paginated<T> {content: T[]}
export interface Task {
    id: number;
    processNodeId: number;
    processInstanceId: number;
    accessKey: string;
    status: string;
    processData: Record<string, unknown>;
    runtimeData: Record<string, unknown>;
    nodeData: Record<string, unknown>;
    assignedUserId: string | null;
    deadline: string | null;
    deadlineKey: string | null;
    deadlineStrict: boolean;
    executionSummaryMarkdown: string | null;
}
export interface Instance {
    id: number;
    accessKey: string;
    caseNumber: string;
    status: string;
    createdForTestClaimId: number;
}
export interface Mail {
    id: string;
    subject: string;
    text: string;
    html: string;
    link: string;
}

function literal(value: unknown) {return {type: 'Literal', value};}

function model(options: ReviewOptions, slug: string, departmentId: number, userId: string, fields: Field[]) {
    const name = `E2E Datenprüfung ${slug}`;
    const mode = options.mailMode ?? 'automatic';
    const node = (id: number, provider: string, dataKey: string, nodeName: string, config: Record<string, unknown>, deadlines = {}) => ({
        id, processId: 0, processVersion: 1, processNodeDefinitionKey: provider, processNodeDefinitionVersion: 1,
        dataKey, name: nodeName, configuration: Object.fromEntries(Object.entries(config).map(([key, value]) => [key, literal(value)])),
        outputMappings: {}, deadlines, savedWithErrors: false, description: null, requirements: null, notes: null,
    });
    const identities = [{
        id: 'participant', title: 'Beteiligte Person', allowsMail: options.oidc == null,
        isOptional: options.participantIdentity !== undefined && options.participantIdentity !== 'required',
        options: options.oidc ? [{identityProviderKey: options.oidc.key, additionalScopes: []}] : [],
    }];
    if (options.secondaryIdentity) identities.push({id: 'secondary', title: 'Weitere beteiligte Person', allowsMail: true, isOptional: false, options: []});
    const nodes = [
        node(1, 'de.aivot.form.form', 'intake', 'Datenerfassung', {
            formSlug: 'intake',
            formLayout: {type: ElementType.FormLayout, id: 'intake-form', publicTitle: name, showOnFormIndexPage: false, children: [
                {type: ElementType.Step, id: 'intake-step', title: 'Angaben', children: fields},
                {type: ElementType.SummaryStep, id: 'intake-summary'},
                {type: ElementType.SubmitStep, id: 'intake-submit'},
            ]},
            identities,
        }),
        node(2, 'de.aivot.core.data_review', 'review', 'Datenprüfung und Korrektur', {
            reviewGoal: options.reviewGoal ?? 'Interne Prüfung der Angaben.',
            assignmentContext_selection: [{type: 'user', id: userId}],
            assignmentContext_general_preference: 'none',
            assignmentContext_repeat_preference: 'none',
            dataDefinition: groupField('review-fields', 'Zu prüfende Daten', options.reviewFields ?? fields),
            ...(options.internalFields ? {internalInformation: groupField('review-internal', 'Interne Zusatzinformationen', options.internalFields)} : {}),
            participantIdentityId: 'participant',
            editableFields: options.editableFields ?? 'marked',
            staffCorrections: options.staffCorrections ?? 'accept',
            execution_type: mode,
            [`${mode}_subject`]: options.mailSubject ?? 'Bitte Angaben prüfen',
            [`${mode}_content`]: options.mailContent ?? 'Bitte prüfen Sie Ihre Angaben.',
        }, options.deadlines ?? {}),
        node(3, 'de.aivot.core.default-termination', 'accepted', 'Akzeptiert', {}),
        node(4, 'de.aivot.core.default-termination', 'rejected', 'Endgültig abgelehnt', {}),
    ];
    const edges = [
        {fromNodeId: 1, toNodeId: 2, viaPort: 'input'},
        {fromNodeId: 2, toNodeId: 3, viaPort: 'accepted'},
        {fromNodeId: 2, toNodeId: 4, viaPort: 'rejected'},
    ];
    for (const [phase, deadline] of Object.entries(options.deadlines ?? {})) {
        if (!deadline.strict || deadline.days == null) continue;
        const id = nodes.length + 1;
        const port = phase === 'dataReview' ? 'data_review_overdue' : 'data_correction_overdue';
        nodes.push(node(id, 'de.aivot.core.default-termination', phase === 'dataReview' ? 'reviewOverdue' : 'correctionOverdue', port, {}));
        edges.push({fromNodeId: 2, toNodeId: id, viaPort: port});
    }
    return {
        process: {id: 0, departmentId, internalTitle: name, slug, versionCount: 0},
        version: {processId: 0, processVersion: 1, publicTitle: name, status: 'Drafted', caseNumberType: 'CROCKFORD_BASE32', retentionTimeValue: 30, retentionTimeUnit: 'Days', legalSupportDepartmentId: departmentId, technicalSupportDepartmentId: departmentId, imprintDepartmentId: departmentId, privacyDepartmentId: departmentId, accessibilityDepartmentId: departmentId},
        nodes,
        edges: edges.map((edge, index) => ({...edge, id: index + 1, processId: 0, processVersion: 1})),
        appVersion: '', appBuildNumber: '', createdByVendor: 'E2E', exportTimestamp: new Date().toISOString(),
    };
}

export class ReviewRun {
    public readonly api: StaffApi;
    public readonly secondaryRecipient: string;
    private seenMailIds = new Set<string>();

    constructor(public readonly staff: Page, public readonly participant: Page,
                public readonly processId: number, public readonly claimId: number,
                public readonly instanceId: number, public readonly taskId: number,
                public readonly recipient: string, public readonly intakeUrl: string,
                private readonly mailpit: APIRequestContext) {
        this.api = new StaffApi(staff);
        this.secondaryRecipient = `secondary-${recipient}`;
    }

    task(): Promise<Task> {return this.api.get(`/api/process-instance-tasks/${this.taskId}/`);}
    instance(): Promise<Instance> {return this.api.get(`/api/process-instances/${this.instanceId}/`);}
    history(): Promise<{tasks: Paginated<Task>; predecessors: Task[]; activeTasks: unknown[]}> {
        return this.api.get(`/api/process-instances/${this.instanceId}/history/?size=100`);
    }

    async waitForStatus(status: string) {
        await expect.poll(async () => (await this.task()).status, {timeout: 30_000}).toBe(status);
    }

    async openStaff(): Promise<Page> {
        await this.waitForStatus('AwaitingStaff');
        await this.staff.goto(`/staff/tasks/${this.instanceId}/${this.taskId}/edit`);
        await expect(this.staff.getByRole('button', {name: 'Akzeptieren', exact: true})).toBeVisible({timeout: 30_000});
        await checkStep(this.staff, 'Open the review in “Meine Aufgaben” and check each submitted field',
            this.staff.getByRole('button', {name: 'Akzeptieren', exact: true}));
        return this.staff;
    }

    async latestMail(): Promise<Mail> {
        if (!process.env.E2E_MAILPIT_URL) throw new Error('Mailpit is required.');
        const [instance, task] = await Promise.all([this.instance(), this.task()]);
        const taskPath = `/process/${instance.accessKey}/tasks/${task.accessKey}`;
        let match: Mail | undefined;
        await expect.poll(async () => {
            const response = await this.mailpit.get(`/api/v1/search?query=${encodeURIComponent(`to:${this.recipient}`)}`, {timeout: 10_000, maxRedirects: 0});
            if (!response.ok()) throw new Error(`Mailpit search failed (${response.status()})`);
            const found = await response.json() as {messages: Array<{ID: string; To: Array<{Address: string}>}>};
            for (const candidate of found.messages ?? []) {
                if (this.seenMailIds.has(candidate.ID) || !candidate.To.some(to => to.Address === this.recipient)) continue;
                const message = await this.mailpit.get(`/api/v1/message/${candidate.ID}`, {timeout: 10_000, maxRedirects: 0});
                if (!message.ok()) throw new Error(`Mailpit message failed (${message.status()})`);
                const {Subject, Text, HTML} = await message.json() as {Subject: string; Text: string; HTML: string};
                // Separate the correction CTA from any other messages (e.g. form submission confirmation).
                const links = [...(`${HTML}\n${Text}`).matchAll(/https?:\/\/[^\s"'<>]+\/process\/[^\s"'<>]+\/tasks\/[^\s"'<>]+/g)].map(result => result[0]);
                const link = links.find(link => {
                    const url = new URL(link);
                    return url.origin === environment.baseURL && !url.username && !url.password && url.pathname === taskPath;
                });
                if (link) {
                    match = {id: candidate.ID, subject: Subject, text: Text, html: HTML, link};
                    return true;
                }
            }
            return false;
        }, {timeout: 30_000}).toBe(true);
        return match!;
    }

    async openParticipant(): Promise<Page> {
        await this.waitForStatus('AwaitingCustomer');
        const mail = await this.latestMail();
        this.seenMailIds.add(mail.id);
        await this.participant.goto(mail.link);
        await expect(this.participant.getByRole('button', {name: 'Korrektur übermitteln', exact: true})).toBeVisible({timeout: 30_000});
        await checkStep(this.participant, 'Open the correction link as the participant',
            this.participant.getByRole('button', {name: 'Korrektur übermitteln', exact: true}));
        return this.participant;
    }
}

interface ReviewFixture {
    start(options?: ReviewOptions): Promise<ReviewRun>;
    unauthorizedStaff(): Promise<Page>;
}

export const test = staffTest.extend<{review: ReviewFixture}>({
    review: async ({browser, page: staff, baseURL}, use, info) => {
        const url = baseURL!;
        const contexts: BrowserContext[] = [];
        const cleanup: Array<() => Promise<unknown>> = [];
        const mailpit = await request.newContext({baseURL: process.env.E2E_MAILPIT_URL, storageState: {cookies: [], origins: []}});
        async function newPage() {
            const context = await browser.newContext({baseURL: url, storageState: {cookies: [], origins: []}, viewport: {width: 1440, height: 900}, locale: 'de-DE', acceptDownloads: true});
            contexts.push(context);
            context.setDefaultTimeout(15_000);
            context.setDefaultNavigationTimeout(30_000);
            return context.newPage();
        }
        try {
            await use({
                async start(options = {}) {
                    const token = randomUUID().replaceAll('-', '').slice(0, 16);
                    const slug = `e2e-review-${token}`;
                    const recipient = options.oidc?.account.email ?? `review-${token}@example.test`;
                    await staff.goto('/staff/');
                    const api = new StaffApi(staff);
                    await api.ensurePermissions(
                        Permission.DEPARTMENT_CREATE, Permission.DEPARTMENT_READ, Permission.DEPARTMENT_DELETE,
                        Permission.DEPARTMENT_MEMBERSHIP_CREATE, Permission.DEPARTMENT_MEMBERSHIP_READ,
                        Permission.DEPARTMENT_MEMBERSHIP_DELETE, Permission.PROCESS_DEFINITION_CREATE,
                        Permission.PROCESS_DEFINITION_READ, Permission.PROCESS_DEFINITION_DELETE,
                        Permission.PROCESS_DEFINITION_PUBLISH_TEST, Permission.PROCESS_INSTANCE_READ, Permission.PROCESS_INSTANCE_EDIT_TASK,
                    );
                    const user = await api.get<StaffUser>('/api/users/self/');
                    const department = await api.post<Department>('/api/departments/', {
                        name: `E2E Datenprüfung ${token}`, depth: 0, postalAddress: 'Teststraße 1, 12345 Teststadt',
                        technicalSupportEmail: recipient, specialSupportEmail: recipient,
                        imprint: 'Testdaten', commonPrivacy: 'Testdaten', commonAccessibility: 'Testdaten',
                    });
                    cleanup.push(() => cleanupOwned<Department>(api, '/api/departments/', department.id,
                        current => current.name === `E2E Datenprüfung ${token}`));
                    // The assignment resolver draws candidates from direct memberships in the process department.
                    const membership = await api.post<{id: number}>('/api/department-memberships/', {departmentId: department.id, userId: user.id, roleIds: []});
                    cleanup.push(() => cleanupOwned<{id: number; departmentId: number; userId: string}>(
                        api, '/api/department-memberships/', membership.id,
                        current => current.departmentId === department.id && current.userId === user.id,
                    ));
                    const fields = options.fields ?? [textField('name', 'Name'), textField('city', 'Ort')];
                    const proc = await api.post<Process>('/api/processes/import/', model(options, slug, department.id, user.id, fields));
                    cleanup.push(() => cleanupProcess(api, proc.id, slug));
                    expect(proc.slug).toBe(slug);
                    const claim = await api.post<Claim>('/api/process-test-claims/', {processId: proc.id, processVersion: 1});
                    cleanup.push(() => cleanupClaim(api, {processId: proc.id, slug, user}, claim.id));
                    expect(await assertOwnedClaim(api, {processId: proc.id, slug, user}, claim.id)).toBe(true);
                    const nodes = await api.get<Paginated<Node>>(`/api/process-nodes/?processId=${proc.id}&processVersion=1&size=100`);
                    const reviewNode = nodes.content.find(node => node.dataKey === 'review')!;
                    if (!reviewNode) throw new Error('Imported process is missing review node');
                    const problems = await api.get<{versionProblems: unknown[]; nodeProblems: unknown[]}>(`/api/process-versions/${proc.id}/1/problems/`);
                    expect(problems.nodeProblems, 'Imported process node configuration').toEqual([]);
                    expect(problems.versionProblems, 'Imported process version configuration').toEqual([]);
                    const participant = await newPage();
                    const intakeUrl = `/form/${proc.slug}/intake?test-claim=${encodeURIComponent(claim.accessKey)}`;
                    await participant.goto(intakeUrl);
                    await checkStep(participant, 'Open the test form and continue as the participant',
                        participant.getByRole('button', {name: /Mit Formular fortfahren|Ohne Anmeldung fortfahren/}).first());
                    const emails = participant.getByRole('textbox', {name: /E-Mail-Adresse/});
                    if (options.oidc) {
                        await authenticateIdentity(participant, options.oidc.name, options.oidc.account);
                        await expect(participant.getByText(`Mit „${options.oidc.name}“ angemeldet`, {exact: true})).toBeVisible({timeout: 30_000});
                    } else if (options.participantIdentity !== 'missing') {
                        await emails.first().fill(recipient);
                    }
                    if (options.secondaryIdentity) await emails.nth(1).fill(`secondary-${recipient}`);
                    const hasIdentity = options.participantIdentity !== 'missing' || options.secondaryIdentity;
                    await participant.getByRole('button', {name: hasIdentity ? 'Mit Formular fortfahren' : 'Ohne Anmeldung fortfahren'}).click();
                    await expect(participant.getByRole('button', {name: 'Weiter', exact: true})).toBeVisible({timeout: 30_000});
                    if (options.intake) await options.intake(participant);
                    else if (!options.fields) {
                        await checkStep(participant, 'Enter “Ida Muster” in “Name” and “Musterstadt” in “Ort”',
                            participant.getByRole('textbox', {name: /^Name(?: – optional)?$/}));
                        await participant.getByRole('textbox', {name: /^Name(?: – optional)?$/}).fill('Ida Muster');
                        await participant.getByRole('textbox', {name: /^Ort(?: – optional)?$/}).fill('Musterstadt');
                    }
                    await press(participant, 'Weiter');
                    const summary = participant.getByRole('checkbox', {name: /Zusammenfassung meiner Angaben geprüft/});
                    await checkStep(participant, 'Confirm the summary with “Zusammenfassung meiner Angaben geprüft”',
                        summary, () => summary.check());
                    await press(participant, 'Weiter');
                    await staffTest.step('Complete “Ich bin ein Mensch”', () => solveCaptcha(participant));
                    const submitted = participant.waitForResponse(response => response.url().includes('/submit/') && response.request().method() === 'POST');
                    await press(participant, 'Angaben übermitteln');
                    const response = await submitted;
                    expect(response.ok(), 'Form intake submission succeeded').toBe(true);
                    let instance: Instance | undefined;
                    let task: Task | undefined;
                    await expect.poll(async () => {
                        const instances = await api.get<Paginated<Instance>>(`/api/process-instances/?createdForTestClaimId=${claim.id}&size=10`);
                        instance = instances.content[0];
                        if (!instance) return 'Waiting for process instance';
                        if (instance.status === 'Failed') {
                            throw new Error('Test process failed before review.');
                        }
                        const tasks = await api.get<Paginated<Task>>(`/api/process-instance-tasks/?processInstanceId=${instance.id}&processNodeId=${reviewNode.id}`);
                        task = tasks.content[0];
                        if (task?.status === 'Failed') throw new Error('Review task failed during process execution');
                        return task?.status ?? `Process instance ${instance.status}`;
                    }, {timeout: 60_000}).toBe('AwaitingStaff');
                    const run = new ReviewRun(staff, participant, proc.id, claim.id, instance!.id, task!.id, recipient, intakeUrl, mailpit);
                    await run.openStaff();
                    return run;
                },
                async unauthorizedStaff() {
                    const page = await newPage();
                    if (!info.tags.includes('@requires-denied-staff') || !environment.deniedStaff) throw new Error('Missing restricted account.');
                    await signIn(page, environment.deniedStaff);
                    return page;
                },
            });
        } finally {
            try {
                for (const action of cleanup.reverse()) await action();
            } finally {
                await Promise.all([mailpit.dispose(), ...contexts.map(context => context.close())]);
            }
        }
    },
});
