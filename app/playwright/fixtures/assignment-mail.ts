import {expect, request, test, type Page} from '@playwright/test';
import {checkStep, press} from '../reporting/scenario';
import {openStaff, snackbar} from './administration';
import {
    end, freeTask, literal, manualStart, selection, staffPermissions, REASSIGN,
    type AssignmentFixture, type AssignmentRun, type Task, type TestAccount,
} from './assignment';
import {identityAccount} from './assignment-identity';
import {requireIsolated} from './isolation';
import {sync} from './identity-sync';

export const mailTags = ['@requires-auth', '@writes', '@isolated', '@external-service', '@identity-admin', '@mailpit', '@database'];
export const permissions = [...staffPermissions, REASSIGN];
export const taskSetting = 'mail.notification.process.task-assigned';
export const instanceSetting = 'mail.notification.process.instance-assignment-changed';
const prefix = '[Prosuna] [Test] ';
export const subject = {
    taskAssigned: prefix + 'Ihnen wurde eine Aufgabe zugewiesen',
    taskReassigned: prefix + 'Ihnen wurde eine Aufgabe neu zugewiesen',
    taskUnassigned: prefix + 'Zuweisung zur Aufgabe aufgehoben',
    deputyTaskReassigned: prefix + 'In Vertretung: Aufgabe neu zugewiesen',
    deputyTaskUnassigned: prefix + 'In Vertretung: Zuweisung zur Aufgabe aufgehoben',
    instanceAssigned: prefix + 'Vorgang zugewiesen',
    instanceReassigned: prefix + 'Vorgang neu zugewiesen',
    instanceUnassigned: prefix + 'Zuweisung zum Vorgang aufgehoben',
    deputyInstanceAssigned: prefix + 'In Vertretung: Vorgang zugewiesen',
    deputyInstanceReassigned: prefix + 'In Vertretung: Vorgang neu zugewiesen',
    deputyInstanceUnassigned: prefix + 'In Vertretung: Zuweisung zum Vorgang aufgehoben',
};

interface Summary {ID: string; Subject: string; To: {Address: string}[]}
interface Message {Text: string}

class Mailbox {
    private readonly seen = new Set<string>();

    constructor(readonly label: string, private readonly recipient: string) {}

    private async read(includeBody = false) {
        requireIsolated('@mailpit');
        const api = await request.newContext({
            baseURL: process.env.E2E_MAILPIT_URL, maxRedirects: 0, storageState: {cookies: [], origins: []},
        });
        try {
            const response = await api.get('/api/v1/search', {params: {query: 'to:' + this.recipient, limit: 200}});
            expect(response.ok(), 'Search the test mailbox').toBe(true);
            const {messages} = await response.json() as {messages: Summary[] | null};
            const fresh = (messages ?? []).filter(mail => !this.seen.has(mail.ID) &&
                mail.To.some(to => to.Address === this.recipient));
            const bodies: Message[] = [];
            if (includeBody) {
                for (const mail of fresh) {
                    const content = await api.get('/api/v1/message/' + encodeURIComponent(mail.ID));
                    expect(content.ok(), 'Read the new notification').toBe(true);
                    bodies.push(await content.json() as Message);
                }
            }
            return {fresh, bodies};
        } finally {
            await api.dispose();
        }
    }

    async mark() {
        for (const message of (await this.read()).fresh) this.seen.add(message.ID);
    }

    async expectNew(subjects: string[]): Promise<Message[]> {
        return test.step(`Check the new mail for ${this.label} with subject “${subjects.join('” and “')}”`, async () => {
            const expected = [...subjects].sort();
            let received: Message[] = [];
            await expect.poll(async () => {
                const {fresh, bodies} = await this.read(true);
                const actual = fresh.map(mail => mail.Subject).sort();
                if (expected.length !== actual.length || expected.some((s, i) => s !== actual[i])) return false;
                for (const message of fresh) this.seen.add(message.ID);
                received = bodies;
                return true;
            }, {timeout: 45_000, message: 'Expect only the specified assignment notifications'}).toBe(true);
            return received;
        });
    }

    async expectNothingNew() {
        await test.step(`Verify that ${this.label} receives no new mail for this action`, async () => {
            // A single immediate lookup would miss delayed delivery. Check throughout the observation window.
            const until = Date.now() + 2_500;
            await expect.poll(async () => {
                if ((await this.read()).fresh.length) throw new Error('An unexpected notification arrived.');
                return Date.now() >= until;
            }, {intervals: [200, 400, 800], timeout: 10_000}).toBe(true);
        });
    }
}

export interface Person {account: TestAccount; mail: Mailbox}

export async function people(fixture: AssignmentFixture, ...labels: string[]) {
    return peopleWith(fixture, permissions, ...labels);
}

export async function peopleWith(fixture: AssignmentFixture, granted: string[], ...labels: string[]): Promise<Person[]> {
    const result: Person[] = [];
    for (const label of labels) {
        const account = await fixture.account(label, granted);
        await identityAccount(account, 'verify');
        result.push({account, mail: new Mailbox(label, account.email)});
    }
    await test.step('Synchronize the verified test addresses before assigning work', async () => {
        await sync(fixture);
        for (const {account} of result) {
            const record = await fixture.api.get<{verified: boolean}>(`/api/users/${account.id}/`);
            expect(record.verified).toBe(true);
        }
    });
    return result;
}

export function operatorMailbox(fixture: AssignmentFixture) {
    if (!fixture.user.email) throw new Error('The dedicated operator account requires a test address.');
    return new Mailbox('the operator', fixture.user.email);
}

export async function deputize(fixture: AssignmentFixture, original: Person, deputy: Person) {
    await test.step(`Designate ${deputy.mail.label} as deputy for ${original.mail.label}`, () =>
        fixture.deputy(original.account, deputy.account));
}

export async function markAll(...mailboxes: Mailbox[]) {
    for (const mailbox of mailboxes) await mailbox.mark();
}

export async function openTask(fixture: AssignmentFixture, assignee: Person) {
    const process = await fixture.create([
        manualStart(), freeTask(2, 'work', literal([selection('user', assignee.account.id)])), end(3),
    ]);
    const run = await process.start();
    const task = await run.waitForTask('work', 'AwaitingStaff');
    expect(task.assignedUserId).toBe(assignee.account.id);
    await assignee.mail.expectNew([subject.taskAssigned]);
    return {run, task};
}

type Actor = Pick<AssignmentFixture, 'api'>;
export function reassignTask(actor: Actor, task: Task, to: Person) {
    return test.step(`Assign the task to ${to.mail.label} with “Aufgabe zuweisen”`, () =>
        actor.api.put<Task>(`/api/process-instance-tasks/${task.id}/reassign/`, {assignedUserId: to.account.id}));
}

export function reassignInstance(actor: Actor, run: AssignmentRun, to: Person | null) {
    return test.step(to ? `Assign the case to ${to.mail.label} with “Vorgang zuweisen”` : 'Remove the case assignment', () =>
        actor.api.put(`/api/process-instances/${run.instanceId}/reassign/`, {assignedUserId: to?.account.id ?? null}));
}

export async function assignInUi(page: Page, kind: 'Aufgabe' | 'Vorgang', path: string, to: TestAccount) {
    await openStaff(page, path);
    await press(page, `${kind} zuweisen`);
    const dialog = page.getByRole('dialog', {name: `${kind} zuweisen`});
    await dialog.getByRole('combobox', {name: /Zugewiesen an/}).click();
    const option = page.getByRole('option', {name: to.fullName});
    await checkStep(page, 'Select the new test assignee under “Zugewiesen an”', option, () => option.click());
    await press(dialog, 'Zuweisung speichern');
    const notice = snackbar(page, 'Die Zuweisung wurde gespeichert.');
    await expect(notice).toBeVisible();
    await checkStep(page, 'Check “Die Zuweisung wurde gespeichert.”', notice);
    await expect(dialog).toBeHidden();
}

export const failureEvents = async (run: AssignmentRun) =>
    (await run.events()).filter(event => /konnte nicht versendet werden/.test(`${event.title} ${event.message}`));
