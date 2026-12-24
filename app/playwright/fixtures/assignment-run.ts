import {expect, test} from '@playwright/test';
import {Permission} from '../../src/data/permissions/permission';
import {press} from '../reporting/scenario';
import type {AssignmentFixture, Login} from './assignment';
import type {Configuration} from './assignment-model';
import {ExportRun, assertOwnedClaim, cleanupClaim, type ExportOptions, type Instance, type Node, type Task} from './process';

export type AssignmentOption = {id: string; name: string; inAssignmentContext: boolean};
type TestClaim = {id: number; accessKey: string};

export class AssignmentProcess {
    private claim?: TestClaim;
    public version = 1;

    constructor(
        public readonly fixture: AssignmentFixture,
        public readonly processId: number,
        public readonly slug: string,
        public readonly departmentId: number,
        public nodes: Node[],
    ) {}

    get api() {
        return this.fixture.api;
    }
    get staff() {
        return this.fixture.staff;
    }
    get user() {
        return this.fixture.user;
    }
    get claimId() {
        return this.claim?.id;
    }

    node(dataKey: string) {
        const found = this.nodes.find((item) => item.dataKey === dataKey);
        if (!found) throw new Error(`Missing process element ${dataKey}.`);
        return found;
    }

    async refresh() {
        this.nodes = await this.api.all<Node>(`/api/process-nodes/?processId=${this.processId}&processVersion=${this.version}`);
        return this.nodes;
    }

    async saveNode(value: Node) {
        const saved = await this.api.put<Node>(`/api/process-nodes/${value.id}/`, value);
        await this.refresh();
        return saved;
    }

    problems() {
        return this.api.get<{versionProblems: unknown[]; nodeProblems: unknown[]}>(
            `/api/process-versions/${this.processId}/${this.version}/problems/`,
        );
    }

    async publish() {
        await this.api.ensurePermissions(Permission.PROCESS_DEFINITION_PUBLISH_LOCAL);
        return this.api.response('PUT', `/api/process-versions/${this.processId}/${this.version}/publish/`, {});
    }

    async addPreset(type: 'orgUnit' | 'team', id: number, permissions: string[]) {
        await this.api.ensurePermissions(Permission.PROCESS_DEFINITION_UPDATE);
        // The preset belongs to its marked process and is deleted with that process.
        return this.api.post<{id: number}>('/api/process-instance-access-control-presets/', {
            sourceDepartmentId: type === 'orgUnit' ? id : null,
            sourceTeamId: type === 'team' ? id : null,
            targetProcessId: this.processId,
            targetProcessVersion: this.version,
            permissions,
        });
    }

    async ensureClaim() {
        if (!this.claim) {
            await this.api.ensurePermissions(Permission.PROCESS_DEFINITION_PUBLISH_TEST, Permission.PROCESS_INSTANCE_TRIGGER);
            this.claim = await this.api.post<TestClaim>('/api/process-test-claims/', {
                processId: this.processId,
                processVersion: this.version,
            });
            const claim = this.claim;
            this.fixture.deferCleanup(() => cleanupClaim(this.api, this, claim.id));
        }
        expect(await assertOwnedClaim(this.api, this, this.claim.id), 'The current test session must exist').toBe(true);
        return this.claim;
    }

    async start(inputs: Configuration = {}, actor?: Login): Promise<AssignmentRun> {
        const claim = await this.ensureClaim();
        const login = actor ?? {page: this.staff, user: this.user, api: this.api};
        const trigger = this.nodes.find((item) => item.processNodeDefinitionKey === 'de.aivot.core.manual_trigger');
        if (!trigger) throw new Error('Manual trigger missing.');
        const response = await test.step('Start a new case with “Manueller Start” in the test session', () =>
            login.api.multipart('POST', `/api/manual-triggers/${trigger.id}/tests/${claim.id}/start/`, {inputs: JSON.stringify(inputs)}));
        expect(response.ok(), `Starting the test case returned HTTP ${response.status()}`).toBe(true);
        const {instanceId} = (await response.json()) as {instanceId: number | null};
        expect(instanceId).not.toBeNull();
        return new AssignmentRun(this, instanceId!);
    }

    async startForm(options: ExportOptions = {}) {
        const claim = await this.ensureClaim();
        const run = new ExportRun(
            {page: this.staff, api: this.api, user: this.user},
            await this.fixture.newPage(),
            this.processId,
            this.departmentId,
            this.slug,
            this.nodes,
            {uploads: false, waitForFirst: false, ...options, existingTestClaim: claim},
            (fn) => this.fixture.deferCleanup(fn),
        );
        return run.start();
    }
}

export class AssignmentRun {
    constructor(
        public readonly process: AssignmentProcess,
        public readonly instanceId: number,
    ) {}
    get api() {
        return this.process.api;
    }
    get staff() {
        return this.process.staff;
    }
    get user() {
        return this.process.user;
    }
    get nodes() {
        return this.process.nodes;
    }
    get processId() {
        return this.process.processId;
    }
    get departmentId() {
        return this.process.departmentId;
    }

    instance() {
        return this.api.get<Instance>(`/api/process-instances/${this.instanceId}/`);
    }

    async tasks() {
        const tasks = await this.api.all<Task>(`/api/process-instance-tasks/?processInstanceId=${this.instanceId}`);
        return tasks.sort((a, b) => a.id - b.id);
    }

    async task(dataKey: string) {
        const id = this.process.node(dataKey).id;
        return (await this.tasks()).findLast((task) => task.processNodeId === id);
    }

    async waitForTask(dataKey: string, status: string | readonly string[], previousId?: number): Promise<Task> {
        const statuses = typeof status === 'string' ? [status] : status;
        let task: Task | undefined;
        await expect
            .poll(
                async () => {
                    task = await this.task(dataKey);
                    if (task && task.id !== previousId && statuses.includes(task.status)) return task.status;
                    if (!statuses.includes('Failed') && (await this.instance()).status === 'Failed') {
                        throw new Error(`The test case failed while waiting for ${dataKey}.`);
                    }
                    return task?.id === previousId ? 'previous task' : (task?.status ?? 'not started');
                },
                {timeout: 90_000, message: `Task ${dataKey} reaches ${statuses.join(' or ')}`},
            )
            .toMatch(new RegExp(`^(?:${statuses.join('|')})$`));
        return task!;
    }

    events() {
        return this.api.all<{
            id: number;
            level: string;
            title: string;
            message: string;
            processInstanceTaskId: number | null;
            triggeringUserId: string | null;
        }>(`/api/process-instance-events/?processInstanceId=${this.instanceId}`);
    }

    options(taskId: number) {
        return test.step('Open “Aufgabe zuweisen” and compare eligible people under “Zugewiesen an”', () =>
            this.api.get<AssignmentOption[]>(`/api/process-instance-tasks/${taskId}/assignment-options/`));
    }

    reassignTask(taskId: number, assignedUserId: string) {
        return this.api.put<Task>(`/api/process-instance-tasks/${taskId}/reassign/`, {assignedUserId});
    }

    reassignInstance(assignedUserId: string | null) {
        return this.api.put<Instance>(`/api/process-instances/${this.instanceId}/reassign/`, {assignedUserId});
    }

    async openStaff(dataKey: string, page = this.staff) {
        const task = await this.waitForTask(dataKey, ['AwaitingStaff', 'InProgress']);
        await page.goto(`/staff/tasks/${this.instanceId}/${task.id}/edit`, {waitUntil: 'domcontentloaded'});
        return page;
    }

    async complete(dataKey: string, page = this.staff) {
        await this.openStaff(dataKey, page);
        const action = page.getByRole('button', {name: 'Erledigung bestätigen', exact: true});
        await expect(action).toBeVisible({timeout: 30_000});
        const remark = page.getByRole('textbox', {name: /^Vermerk/});
        if (await remark.isVisible()) await remark.fill('E2E – Aufgabe erledigt');
        await press(page, 'Erledigung bestätigen');
        return this.waitForTask(dataKey, 'Completed');
    }
}

export async function expectAssignmentFailure(
    run: AssignmentRun,
    key: string,
    reason: 'config' | 'assignment' | 'permission' = 'permission',
) {
    const task = await run.waitForTask(key, ['Failed', 'AwaitingStaff', 'Completed']);
    expect(task.status, 'The task must stop before an assignee is selected').toBe('Failed');
    expect(task.assignedUserId).toBeNull();
    await expect.poll(async () => (await run.instance()).status).toBe('Failed');
    const events = await run.events();
    const errors = events.filter((event) => event.level === 'Error' && event.processInstanceTaskId === task.id);
    expect(errors.length, 'The failed assignment must be recorded in the case history').toBeGreaterThan(0);
    const description = JSON.stringify(errors);
    const code = reason === 'config' ? 'InvalidConfiguration' : 'InvalidAssignment';
    const message = {
        config: /dynamische Konfiguration.*nicht aufgelöst/i,
        assignment: /Personenkreis.*keine geeignete Person/i,
        permission: /Personenkreis.*Person|berechtigte Person/i,
    }[reason];
    expect(description.includes('ProcessNodeExecutionException' + code), 'Record the specific reason for failure: ' + code).toBe(true);
    expect(message.test(description), 'Explain the assignment error to the case worker').toBe(true);
    const endNode = run.process.node('abschluss');
    expect((await run.tasks()).some((entry) => entry.processNodeId === endNode.id)).toBe(false);
}
