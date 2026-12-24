import {expect, type BrowserContext, type Page} from '@playwright/test';
import {randomUUID} from 'node:crypto';
import {Permission} from '../../src/data/permissions/permission';
import {signIn} from '../pages/staff-login';
import {identityAccount, identityAdminConfig, registerIdentity} from './assignment-identity';
import {model} from './assignment-model';
import {AssignmentProcess} from './assignment-run';
import {environment} from './environment';
import {
    StaffApi,
    cleanupOwned,
    cleanupProcess,
    literal,
    type AuthoredValue,
    type Instance,
    type Model,
    type Node,
    type StaffUser,
    type Task,
} from './process';
import {staffTest} from './staff';

export * from './assignment-model';
export * from './assignment-run';
export {StaffApi, literal};
export type {AuthoredValue, Instance, Model, Node, Task};

export const READ = Permission.PROCESS_INSTANCE_READ;
export const EDIT_TASK = Permission.PROCESS_INSTANCE_EDIT_TASK;
export const REASSIGN = Permission.PROCESS_INSTANCE_REASSIGN;
export const PROCESS_READ = Permission.PROCESS_DEFINITION_READ;
export const TRIGGER = Permission.PROCESS_INSTANCE_TRIGGER;
export const taskPermissions: string[] = [READ, EDIT_TASK, PROCESS_READ];
export const staffPermissions: string[] = [...taskPermissions, TRIGGER];

type NamedResource = {id: number; name: string};
type ProcessInfo = {id: number; slug: string};
type Cleanup = () => Promise<unknown>;
export type Login = {page: Page; api: StaffApi; user: StaffUser};
export interface TestAccount extends StaffUser {
    email: string;
    firstName: string;
    lastName: string;
    fullName: string;
    login(): Promise<Login>;
}
type Grant = {id: number; roleId: number; remove(): Promise<void>};

function cleanupNamed(api: StaffApi, collection: string, entry: NamedResource, name: string) {
    return cleanupOwned<NamedResource>(api, collection, entry.id, (current) => current.name === name);
}

export interface AssignmentFixture {
    api: StaffApi;
    staff: Page;
    user: StaffUser;
    departmentId: number;
    prefix: string;
    newPage(): Promise<Page>;
    login(denied?: boolean): Promise<Login>;
    account(label: string, permissions?: string[], departmentId?: number): Promise<TestAccount>;
    department(label: string): Promise<NamedResource>;
    team(label: string): Promise<NamedResource>;
    grant(userId: string, departmentId: number, permissions: string[]): Promise<Grant>;
    grantTeam(userId: string, teamId: number, permissions: string[]): Promise<Grant>;
    create(input: Model | Node[], options?: {allowProblems?: boolean; departmentId?: number}): Promise<AssignmentProcess>;
    deputy(original: TestAccount, deputy: TestAccount): Promise<void>;
    systemRole(account: TestAccount, permissions: string[]): Promise<void>;
    deferCleanup(fn: Cleanup): void;
}

export const assignmentTest = staffTest.extend<{fixture: AssignmentFixture}>({
    fixture: async ({browser, page, proxy}, use, info) => {
        if (!info.tags.includes('@writes') || !info.tags.includes('@requires-auth') || !environment.writesEnabled) {
            throw new Error('Assignment scenarios require an approved write target and staff login.');
        }
        if (info.tags.includes('@identity-admin')) {
            identityAdminConfig();
        }
        // Exercise the real asynchronous worker, including flows with several successive assignments.
        if (info.timeout === 60_000) info.setTimeout(360_000);
        const contexts: BrowserContext[] = [];
        const cleanup: Cleanup[] = [];
        const prefix = `e2e-${randomUUID().replaceAll('-', '').slice(0, 12)}`;

        async function newPage() {
            const context = await browser.newContext({
                baseURL: environment.baseURL,
                proxy,
                locale: 'de-DE',
                viewport: {width: 1440, height: 900},
                storageState: {cookies: [], origins: []},
            });
            contexts.push(context);
            return context.newPage();
        }

        async function login(denied = false, credentials = denied ? environment.deniedStaff : environment.staff): Promise<Login> {
            if (!credentials) throw new Error('The requested staff login is not configured.');
            const staff = await newPage();
            await signIn(staff, credentials);
            const api = new StaffApi(staff);
            return {page: staff, api, user: await api.get<StaffUser>('/api/users/self/')};
        }

        try {
            await page.goto('/staff/');
            const api = new StaffApi(page);
            await api.ensurePermissions(
                Permission.DEPARTMENT_CREATE,
                Permission.DEPARTMENT_READ,
                Permission.DEPARTMENT_DELETE,
                Permission.DEPARTMENT_MEMBERSHIP_CREATE,
                Permission.DEPARTMENT_MEMBERSHIP_READ,
                Permission.DEPARTMENT_MEMBERSHIP_DELETE,
                Permission.PROCESS_DEFINITION_CREATE,
                Permission.PROCESS_DEFINITION_READ,
                Permission.PROCESS_DEFINITION_UPDATE,
                Permission.PROCESS_DEFINITION_DELETE,
                Permission.PROCESS_INSTANCE_READ,
            );
            const admin = {page, user: await api.get<StaffUser>('/api/users/self/')};

            async function department(label: string) {
                const entry = await api.post<NamedResource>('/api/departments/', {
                    name: `${prefix} ${label}`,
                    depth: 0,
                    postalAddress: 'Teststraße 1, 12345 Teststadt',
                    technicalSupportEmail: `${prefix}@example.test`,
                    specialSupportEmail: `${prefix}@example.test`,
                    imprint: 'Testdaten',
                    commonPrivacy: 'Testdaten',
                    commonAccessibility: 'Testdaten',
                });
                cleanup.push(() => cleanupNamed(api, '/api/departments/', entry, `${prefix} ${label}`));
                return entry;
            }

            async function membership(type: 'department' | 'team', userId: string, domainId: number, permissions: string[]): Promise<Grant> {
                await api.ensurePermissions(Permission.DOMAIN_ROLE_CREATE, Permission.DOMAIN_ROLE_READ, Permission.DOMAIN_ROLE_DELETE);
                if (type === 'team') {
                    await api.ensurePermissions(
                        Permission.TEAM_MEMBERSHIP_CREATE,
                        Permission.TEAM_MEMBERSHIP_READ,
                        Permission.TEAM_MEMBERSHIP_DELETE,
                    );
                }
                const name = `${prefix} ${randomUUID().slice(0, 8)}`;
                const role = await api.post<NamedResource>('/api/user-roles/', {name, description: 'E2E', permissions});
                cleanup.push(() => cleanupNamed(api, '/api/user-roles/', role, name));
                const path = `/api/${type}-memberships/`;
                const entry = await api.post<{id: number}>(path, {[`${type}Id`]: domainId, userId, roleIds: [role.id]});
                const removeMembership = async () => {
                    const domain = await api.get<NamedResource>(`/api/${type}s/${domainId}/`);
                    if (domain.id !== domainId || !domain.name.startsWith(prefix + ' ')) {
                        throw new Error('Membership does not belong to this scenario.');
                    }
                    await cleanupOwned<{id: number; userId: string; [key: string]: unknown}>(
                        api,
                        path,
                        entry.id,
                        (current) => current.userId === userId && current[`${type}Id`] === domainId,
                    );
                };
                cleanup.push(removeMembership);
                return {id: entry.id, roleId: role.id, remove: removeMembership};
            }

            const ownDepartment = await department('Verwaltung');
            const adminMembership = await api.post<{id: number}>('/api/department-memberships/', {
                departmentId: ownDepartment.id,
                userId: admin.user.id,
                roleIds: [],
            });
            cleanup.push(async () => {
                const department = await api.get<NamedResource>(`/api/departments/${ownDepartment.id}/`);
                expect(department.name).toBe(`${prefix} Verwaltung`);
                await cleanupOwned<{id: number; departmentId: number; userId: string}>(
                    api,
                    '/api/department-memberships/',
                    adminMembership.id,
                    (current) => current.userId === admin.user.id && current.departmentId === ownDepartment.id,
                );
            });
            const fixture: AssignmentFixture = {
                api,
                staff: admin.page,
                user: admin.user,
                departmentId: ownDepartment.id,
                prefix,
                login,
                newPage,
                department,
                deferCleanup(fn) {
                    cleanup.push(fn);
                },
                async team(label) {
                    await api.ensurePermissions(Permission.TEAM_CREATE, Permission.TEAM_READ, Permission.TEAM_DELETE);
                    const team = await api.post<NamedResource>('/api/teams/', {name: `${prefix} ${label}`});
                    cleanup.push(() => cleanupNamed(api, '/api/teams/', team, `${prefix} ${label}`));
                    return team;
                },
                grant: (userId, departmentId, permissions) => membership('department', userId, departmentId, permissions),
                grantTeam: (userId, teamId, permissions) => membership('team', userId, teamId, permissions),
                async deputy(original, deputy) {
                    await api.ensurePermissions(Permission.DEPUTY_CREATE, Permission.DEPUTY_READ, Permission.DEPUTY_DELETE);
                    const path = '/api/user-deputies/';
                    const relation = await api.post<{id: number}>(path, {
                        originalUserId: original.id,
                        deputyUserId: deputy.id,
                        fromDate: '2000-01-01',
                        untilDate: null,
                    });
                    cleanup.push(() =>
                        cleanupOwned<{id: number; originalUserId: string; deputyUserId: string}>(
                            api,
                            path,
                            relation.id,
                            (current) =>
                                current.originalUserId === original.id &&
                                current.deputyUserId === deputy.id &&
                                original.lastName === prefix &&
                                deputy.lastName === prefix,
                        ),
                    );
                },
                async systemRole(account, permissions) {
                    await api.ensurePermissions(
                        Permission.SYSTEM_ROLE_CREATE,
                        Permission.SYSTEM_ROLE_READ,
                        Permission.SYSTEM_ROLE_DELETE,
                        Permission.USER_UPDATE,
                    );
                    const name = `${prefix} ${randomUUID().slice(0, 8)}`;
                    const path = `/api/users/${account.id}/`;
                    const original = await api.get<StaffUser>(path);
                    if (original.email !== account.email || original.lastName !== prefix) throw new Error('Unexpected account.');
                    const role = await api.post<NamedResource>('/api/system-roles/', {name, permissions});
                    cleanup.push(async () => {
                        const current = await api.get<StaffUser>(path);
                        if (current.id !== account.id || current.email !== account.email) throw new Error('Unexpected account.');
                        if (current.systemRoleId === role.id) await api.put(path, {...current, systemRoleId: original.systemRoleId});
                        await cleanupNamed(api, '/api/system-roles/', role, name);
                    });
                    await api.put(path, {...original, systemRoleId: role.id});
                },
                async account(label, permissions = staffPermissions, departmentId = ownDepartment.id) {
                    await api.ensurePermissions(Permission.USER_CREATE, Permission.USER_READ, Permission.USER_DELETE);
                    const email = `${prefix}-${randomUUID().slice(0, 8)}@example.test`;
                    const firstName = label,
                        lastName = prefix;
                    const ability = permissions.includes(Permission.PROCESS_INSTANCE_EDIT_TASK) ? 'with permission to edit tasks'
                        : permissions.includes(Permission.PROCESS_INSTANCE_READ) ? 'with permission to read cases'
                        : 'without a task editing grant';
                    const account = await staffTest.step(`Create a test account “${label}” ${ability}`, () =>
                        api.post<TestAccount>('/api/users/', {email, firstName, lastName, enabled: true, verified: true, systemRoleId: null}));
                    cleanup.push(async () => {
                        const response = await api.response('GET', `/api/users/${account.id}/`);
                        if (response.status() === 404) return;
                        expect(response.ok(), 'Cannot verify the test account before removal').toBe(true);
                        const current = await response.json();
                        if (current.deletedInIdp) return;
                        if (current.id !== account.id || current.email !== email || current.lastName !== prefix) {
                            throw new Error('Refusing to remove an account that belongs to another scenario.');
                        }
                        await api.delete(`/api/users/${account.id}/`);
                    });
                    expect(account.email).toBe(email);
                    expect(account.lastName).toBe(prefix);
                    registerIdentity(account);
                    let password: string | undefined;
                    if (permissions.length) await fixture.grant(account.id, departmentId, permissions);
                    return {
                        ...account,
                        firstName,
                        lastName,
                        email,
                        fullName: account.fullName ?? `${firstName} ${lastName}`,
                        login: async () => {
                            if (!info.tags.includes('@identity-admin')) throw new Error('Missing @identity-admin for account login.');
                            if (!password) {
                                await api.ensurePermissions(Permission.USER_UPDATE);
                                password = `${randomUUID().replaceAll('-', '')}Aa9!`;
                                await api.put(`/api/users/${account.id}/password/`, {password});
                                await identityAccount(account, 'verify');
                            }
                            const session = await login(false, {username: email, password});
                            expect(session.user.id, 'Wrong account after sign-in').toBe(account.id);
                            return session;
                        },
                    };
                },
                async create(input, options = {}) {
                    const definition = Array.isArray(input) ? model(input) : structuredClone(input);
                    const departmentId = options.departmentId ?? ownDepartment.id;
                    definition.process.slug = `${prefix}-${randomUUID().slice(0, 8)}`;
                    definition.process.internalTitle = `E2E Dynamische Zuweisung ${definition.process.slug}`;
                    definition.process.departmentId = departmentId;
                    definition.version.publicTitle = definition.process.internalTitle;
                    for (const field of [
                        'legalSupportDepartmentId',
                        'technicalSupportDepartmentId',
                        'imprintDepartmentId',
                        'privacyDepartmentId',
                        'accessibilityDepartmentId',
                    ]) {
                        definition.version[field] = departmentId;
                    }
                    const created = await api.post<ProcessInfo>('/api/processes/import/', definition);
                    cleanup.push(() => cleanupProcess(api, created.id, definition.process.slug));
                    expect(created.slug).toBe(definition.process.slug);
                    const nodes = await api.all<Node>(`/api/process-nodes/?processId=${created.id}&processVersion=1`);
                    const process = new AssignmentProcess(fixture, created.id, created.slug, departmentId, nodes);
                    if (!options.allowProblems) {
                        const problems = await process.problems();
                        expect(problems.nodeProblems, 'Imported process element configuration').toEqual([]);
                        expect(problems.versionProblems, 'Imported process version configuration').toEqual([]);
                    }
                    return process;
                },
            };
            await use(fixture);
        } finally {
            const errors: unknown[] = [];
            for (const action of cleanup.reverse()) {
                try {
                    await action();
                } catch (error) {
                    errors.push(error);
                }
            }
            for (const context of contexts) {
                try {
                    await context.close();
                } catch (error) {
                    errors.push(error);
                }
            }
            if (errors.length) throw new AggregateError(errors, 'Some test resources could not be cleaned up.');
        }
    },
});
