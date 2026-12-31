import {expect, type APIResponse, type Page} from '@playwright/test';
import type {Permission} from '../../src/data/permissions/permission';
import type {Page as Paginated} from '../../src/models/dtos/page';
import type {PermissionSet} from '../../src/modules/permissions/models/permission-set';
import {hasSystemPermission} from '../../src/modules/permissions/utils/permission-utils';
import {environment} from './environment';
import {test} from './test';

export type {Paginated};

/** Use the cookies of this browser, including for permission-denied and anonymous checks. */
export class StaffApi {
    private csrf?: string;

    constructor(public readonly page: Page) {}

    async ensurePermissions(...keys: Permission[]) {
        const origin = await this.page.evaluate(() => new URL(window.AppConfig.apiHostname, location.href).origin);
        if (origin !== environment.baseURL) throw new Error('Unexpected API target for a write test.');
        const grants = await this.get<PermissionSet>('/api/permissions/self/');
        for (const key of keys) {
            expect(hasSystemPermission(grants, key), `Missing system permission ${key}`).toBe(true);
        }
    }

    private async options(method: string, path: string) {
        const url = new URL(path, environment.baseURL);
        if (!path.startsWith('/api/') || url.origin !== environment.baseURL || !url.pathname.startsWith('/api/')) {
            throw new Error('Expected a relative Prosuna API path.');
        }
        const headers: Record<string, string> = {};
        if (method !== 'GET' && method !== 'HEAD') {
            if (!environment.writesEnabled || !test.info().tags.includes('@writes')) {
                throw new Error('API writes require @writes and E2E_WRITE_ORIGIN.');
            }
            // Use the server's session token even during navigation or when a page has already been closed.
            if (!this.csrf) {
                const initial = await this.response('GET', '/api/public/system/file-extensions/');
                await initial.dispose();
            }
            if (!this.csrf) throw new Error('The application did not provide a CSRF token for this session.');
            headers['X-CSRF-TOKEN'] = this.csrf;
        }
        return {method, headers, maxRedirects: 0};
    }

    async response(method: string, path: string, data?: unknown, timeout = 30_000): Promise<APIResponse> {
        const response = await this.page.request.fetch(path, {...await this.options(method, path), data, timeout});
        this.csrf = response.headers()['x-csrf-token'] ?? this.csrf;
        return response;
    }

    async multipart(method: 'POST' | 'PUT', path: string, multipart: FormData | Record<string, string>, timeout = 30_000): Promise<APIResponse> {
        const response = await this.page.request.fetch(path, {...await this.options(method, path), multipart, timeout});
        this.csrf = response.headers()['x-csrf-token'] ?? this.csrf;
        return response;
    }

    private async call<T>(method: string, path: string, data?: unknown): Promise<T> {
        const response = await this.response(method, path, data);
        try {
            // Paths and response bodies may include access keys.
            if (!response.ok()) throw new Error(`${method} /api/${path.split('/')[2]}/ failed with HTTP ${response.status()}.`);
            if (response.status() === 204 || (await response.body()).length === 0) return undefined as T;
            return await response.json() as T;
        } finally {
            await response.dispose();
        }
    }

    get<T>(path: string) {return this.call<T>('GET', path);}
    post<T>(path: string, data: unknown) {return this.call<T>('POST', path, data);}
    put<T>(path: string, data: unknown) {return this.call<T>('PUT', path, data);}
    delete<T = void>(path: string) {return this.call<T>('DELETE', path);}

    async all<T>(path: string): Promise<T[]> {
        const result: T[] = [];
        for (let page = 0; ; page++) {
            const batch = await this.get<Paginated<T>>(`${path}${path.includes('?') ? '&' : '?'}size=100&page=${page}`);
            result.push(...batch.content);
            if (page + 1 >= batch.page.totalPages) return result;
        }
    }
}

async function currentRecord<T extends {id: number}>(api: StaffApi, collection: string, id: number) {
    if (!Number.isSafeInteger(id) || id < 1) throw new Error('Invalid test resource ID.');
    const response = await api.response('GET', `${collection}${id}/`);
    try {
        if (response.status() === 404) return;
        expect(response.ok(), `Cannot check ownership of ${collection}${id}/`).toBe(true);
        const item = await response.json() as T;
        expect(item.id, 'Resource ID differs from the one created in this test').toBe(id);
        return item;
    } finally {
        await response.dispose();
    }
}

export async function cleanupOwned<T extends {id: number}>(
    api: StaffApi, collection: string, id: number, matches: (item: T) => boolean,
) {
    const current = await currentRecord<T>(api, collection, id);
    if (!current) return;
    expect(matches(current), `Refusing to delete ${collection}${id}/ with an unexpected test marker`).toBe(true);
    if (collection === '/api/departments/') {
        // A failed child cleanup must never turn into a cascading deletion on an older backend.
        const check = await api.get<{managedProcessCount: number}>(`${collection}${id}/deletion-check/`);
        expect(check.managedProcessCount, 'Refusing to delete a department that still manages processes').toBe(0);
    }
    await api.delete(`${collection}${id}/`);
}

interface ProcessOwner {
    processId: number;
    slug: string;
    user: {id: string};
    version?: number;
}

interface Claim {
    id: number;
    processId: number;
    processVersion: number;
    owningUserId: string;
}

async function ownedProcess(api: StaffApi, id: number, slug: string) {
    const process = await currentRecord<{id: number; slug: string}>(api, '/api/processes/', id);
    if (!process) return;
    expect(/^e2e-[a-z0-9-]+$/.test(slug) && process.slug === slug,
        'Refusing to clean up a process with a different namespace').toBe(true);
    return process;
}

// A claim has no name. Its marker is the unique namespace of the dedicated parent process.
export async function assertOwnedClaim(api: StaffApi, owner: ProcessOwner, claimId: number): Promise<boolean> {
    const claim = await currentRecord<Claim>(api, '/api/process-test-claims/', claimId);
    if (!claim) return false;
    expect(Boolean(await ownedProcess(api, owner.processId, owner.slug)), 'The parent process must still exist').toBe(true);
    expect(claim.processId).toBe(owner.processId);
    expect(claim.processVersion).toBe(owner.version ?? 1);
    expect(claim.owningUserId === owner.user.id, 'Another staff account owns this test session').toBe(true);
    return true;
}

export async function cleanupClaim(api: StaffApi, owner: ProcessOwner, claimId: number) {
    if (await assertOwnedClaim(api, owner, claimId)) {
        await api.delete(`/api/process-test-claims/${claimId}/`);
    }
}

export async function cleanupProcess(api: StaffApi, processId: number, slug: string, regularInstanceId?: number) {
    if (!await ownedProcess(api, processId, slug)) return;
    // The backend would also delete *all* child instances. Never use that cascade to recover from failed claim cleanup.
    const claims = await api.all<{id: number}>(`/api/process-test-claims/?processId=${processId}`);
    expect(claims.length, 'A test session is still attached to this process').toBe(0);
    const instances = await api.all<{id: number; processId: number; createdForTestClaimId: number | null}>(
        `/api/process-instances/?processId=${processId}`,
    );
    const owned = instances.length === 0 || (instances.length === 1 && instances[0].id === regularInstanceId
        && instances[0].processId === processId && instances[0].createdForTestClaimId === null);
    expect(owned, 'Unexpected process instances would be deleted').toBe(true);
    await api.delete(`/api/processes/${processId}/`);
}
