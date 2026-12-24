import {expect, type APIResponse, type Locator, type Page} from '@playwright/test';
import {randomUUID} from 'node:crypto';
import {Permission} from '../../src/data/permissions/permission';
import type {PermissionSet} from '../../src/modules/permissions/models/permission-set';
import {hasProcessInstancePermission} from '../../src/modules/permissions/utils/permission-utils';
import {checkStep} from '../reporting/scenario';
import {pdfPayload, type InterventionRun, type StaffApi} from './intervention';
import {cleanupOwned} from './process-resources';

export const actionTitles = {
    InstanceLocked: 'Vorgang sperren',
    InstanceUnlocked: 'Vorgang entsperren',
    InstanceTerminated: 'Vorgang beenden',
} as const;
export type Action = keyof typeof actionTitles;
export type ActionLabel = typeof actionTitles[Action];
export const eventTitles = {
    InstanceLocked: 'Vorgang gesperrt',
    InstanceUnlocked: 'Vorgang entsperrt',
    InstanceTerminated: 'Vorgang manuell beendet',
} as const;
export type Upload = {name: string; mimeType: string; buffer: Buffer};

export function evidenceFile(name: string, marker: string): Upload {
    const pdf = pdfPayload(name, marker);
    return {name: pdf.name, mimeType: pdf.mimeType, buffer: pdf.bytes};
}

export interface InterventionEvent {
    id: number;
    timestamp: string;
    eventType: string | null;
    level: string;
    title: string;
    message: string;
    triggeringUserId: string | null;
    processInstanceTaskId: number | null;
    details: {
        attachmentSetId?: number;
        attachments?: {key: string; fileName: string}[];
        [key: string]: unknown;
    };
}
export const READ = Permission.PROCESS_INSTANCE_READ;
export const LOCK = Permission.PROCESS_INSTANCE_PAUSE_RESUME;
export const END = Permission.PROCESS_INSTANCE_TERMINATE;
export const PROCESS_READ = Permission.PROCESS_DEFINITION_READ;

export async function csrfHeaders(page: Page) {
    const token = await page.evaluate(() => JSON.parse(localStorage.getItem('auth_expiration') ?? '{}').csrfToken as string | undefined);
    return token ? {'X-CSRF-TOKEN': token} : undefined;
}

export async function openIntervention(run: InterventionRun, action: Action, page = run.staff) {
    return openDecisionDialog(run, actionTitles[action], page);
}

export async function openDecisionDialog(run: InterventionRun, label: ActionLabel, page = run.staff) {
    await run.openInstance(page);
    if (page === run.staff) {
        const permissions = await effectivePermissions(run.api, run.instanceId);
        const required = label === actionTitles.InstanceTerminated ? END : LOCK;
        expect(permissions.has(required), `Missing permission ${required} for this case`).toBe(true);
    }
    await page.getByRole('button', {name: label, exact: true}).click({timeout: 60_000});
    const dialog = page.getByRole('dialog', {name: label});
    await expect(dialog).toBeVisible();
    return dialog;
}

export async function interveneUi(run: InterventionRun, action: Action, note: string, page = run.staff, uploads: Upload[] = []) {
    const dialog = await openIntervention(run, action, page);
    return submitIntervention(run, action, note, dialog, uploads);
}

export async function submitIntervention(run: InterventionRun, action: Action, note: string, dialog: Locator, uploads: Upload[] = []) {
    const page = dialog.page();
    await dialog.getByRole('textbox', {name: /^Vermerk/}).fill(note);
    if (uploads.length) await dialog.locator('input[type="file"]').setInputFiles(uploads);
    await checkStep(page, `Review the details before selecting “${actionTitles[action]}”`, dialog.getByRole('button', {name: actionTitles[action], exact: true}));
    const responsePromise = page.waitForResponse(response => response.url().endsWith(`/api/process-instances/${run.instanceId}/interventions/`)
        && response.request().method() === 'POST', {timeout: 90_000});
    await dialog.getByRole('button', {name: actionTitles[action], exact: true}).click({timeout: 60_000});
    const response = await responsePromise;
    expect(response.status(), 'The intervention must be saved').toBe(200);
    await expect(dialog).toHaveCount(0, {timeout: 60_000});
    const status = page.getByRole('row', {name: /^Vorgangsstatus/});
    await expect(status).toBeVisible();
    if (action === 'InstanceUnlocked') await expect(status).not.toContainText('Gesperrt');
    else await expect(status).toContainText(action === 'InstanceLocked' ? 'Gesperrt' : 'Manuell beendet');
    await checkStep(page, `Check the case status after “${actionTitles[action]}”`, status);
    return await response.json() as {eventId: number; status: string};
}

export async function interventionRequest(run: InterventionRun, action: Action, note: string, api = run.api, uploads: Upload[] = [],
    overrides: Record<string, unknown> = {}) {
    // Use authoritative details from the privileged test account for rejected requests, too.
    const details = await run.details();
    const deadlines = action === 'InstanceUnlocked' ? [
        ...(details.instance.deadline ? [{taskId: null, strategy: 'Keep', date: null, confirmExpiry: false}] : []),
        ...details.activeTasks.filter(task => task.deadline).map(task => ({taskId: task.id, strategy: 'Keep', date: null, confirmExpiry: false})),
    ] : [];
    const request = {
        intervention: action,
        expectedStatus: details.instance.status,
        lastLockEventId: details.lastLockEventId ?? details.currentLock?.id ?? null,
        paidTaskIds: details.paidTaskIds ?? [],
        pendingPaymentTaskIds: details.pendingPaymentTaskIds ?? [],
        note,
        deadlines,
        ...overrides,
    };
    const multipart = new FormData();
    multipart.append('request', new Blob([JSON.stringify(request)], {type: 'application/json'}), 'request.json');
    for (const upload of uploads) multipart.append('files', new Blob([new Uint8Array(upload.buffer)], {type: upload.mimeType}), upload.name);
    return api.page.request.post(`/api/process-instances/${run.instanceId}/interventions/`, {
        headers: await csrfHeaders(api.page), multipart, maxRedirects: 0, timeout: 60_000,
    });
}

export async function expectResponse(response: APIResponse, status: number, reason?: string) {
    expect(response.status(), 'Unexpected response for the requested case action').toBe(status);
    if (reason) expect(await response.json()).toMatchObject({details: {reason}});
}

export async function interventionEvents(run: InterventionRun) {
    return (await run.api.all<InterventionEvent>(`/api/process-instance-events/?processInstanceId=${run.instanceId}`))
        .filter(event => event.eventType && event.eventType in eventTitles)
        .sort((a, b) => a.id - b.id);
}

export async function interventionAudit(run: InterventionRun) {
    const rows = await run.api.all<{id: number; actorId: string; triggerType: string; entityType: string; entityRef: string;
        metadata: {eventId?: number}; message: string}>(`/api/audit-logs/?entityRef=${run.instanceId}&size=100`);
    return rows.filter(row => row.entityType === 'ProcessInstanceEntity' && row.triggerType === 'Update' && row.metadata?.eventId != null);
}

export async function grantDomainRole(api: StaffApi, deferCleanup: (fn: () => Promise<unknown>) => void,
    departmentId: number, userId: string, permissions: string[]) {
    await api.ensurePermissions(Permission.DOMAIN_ROLE_CREATE, Permission.DOMAIN_ROLE_READ, Permission.DOMAIN_ROLE_DELETE,
        Permission.DEPARTMENT_MEMBERSHIP_CREATE, Permission.DEPARTMENT_MEMBERSHIP_READ, Permission.DEPARTMENT_MEMBERSHIP_DELETE);
    const name = `E2E Eingriffe ${randomUUID().slice(0, 12)}`;
    const role = await api.post<{id: number; name: string; description: string; lockVersion: number; permissions: string[]}>('/api/user-roles/', {
        name, description: 'Berechtigungen im Interventionstest', permissions,
    });
    deferCleanup(() => cleanupOwned<typeof role>(api, '/api/user-roles/', role.id, current => current.name === name));
    const membership = await api.post<{id: number; departmentId: number; userId: string}>('/api/department-memberships/', {departmentId, userId, roleIds: [role.id]});
    deferCleanup(async () => {
        const owner = await api.get<typeof role>(`/api/user-roles/${role.id}/`);
        expect(owner.id === role.id && owner.name === name, 'Unexpected test role').toBe(true);
        await cleanupOwned<typeof membership>(api, '/api/department-memberships/', membership.id, current =>
            current.departmentId === departmentId && current.userId === userId);
    });
    return role;
}

export async function effectivePermissions(api: StaffApi, instanceId: number) {
    const grants = await api.get<PermissionSet>('/api/permissions/self/');
    const system = grants.systemPermissions.flatMap(row => row.permissions);
    const scoped = grants.processInstancePermissions.filter(row => row.processInstanceId === instanceId)
        .flatMap(row => row.permissions);
    return {system, scoped, has: (permission: string) => hasProcessInstancePermission(grants, instanceId, permission)};
}
