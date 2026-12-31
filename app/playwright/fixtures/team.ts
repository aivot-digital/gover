import {randomUUID} from 'node:crypto';
import {expect, type APIRequestContext, type Page} from '@playwright/test';
import {Permission} from '../../src/data/permissions/permission';
import type {PermissionSet} from '../../src/modules/permissions/models/permission-set';
import {hasSystemPermission} from '../../src/modules/permissions/utils/permission-utils';
import type {TeamEntity} from '../../src/modules/teams/entities/team-entity';
import {environment} from './environment';
import {staffTest} from './staff';

async function checkTeamPermissions(request: APIRequestContext) {
    const response = await request.get('/api/permissions/self/', {maxRedirects: 0});
    expect(response.ok(), 'Cannot read staff permissions').toBe(true);
    const permissions: PermissionSet = await response.json();

    // The team does not exist yet. Ensure the account can also remove it before creating it.
    for (const key of [Permission.TEAM_CREATE, Permission.TEAM_READ, Permission.TEAM_UPDATE, Permission.TEAM_DELETE]) {
        expect(hasSystemPermission(permissions, key), `Missing system permission ${key}`).toBe(true);
    }
}

class TestTeam {
    readonly name = `E2E-Team-${randomUUID()}`;
    readonly updatedName = `${this.name} updated`;
    private id?: number;

    constructor(private readonly page: Page) {}

    async create() {
        const page = this.page;
        await page.goto('/staff/teams/new');
        await expect(page.getByRole('heading', {name: 'Neues Team anlegen'})).toBeVisible();
        const apiOrigin = await page.evaluate(() => new URL(window.AppConfig.apiHostname, location.href).origin);
        expect(apiOrigin, 'Unexpected API target for a write test').toBe(environment.baseURL);
        await checkTeamPermissions(page.request);

        await page.getByRole('textbox', {name: 'Name des Teams'}).fill(this.name);
        const [response] = await Promise.all([
            page.waitForResponse(res => res.url() === `${environment.baseURL}/api/teams/` && res.request().method() === 'POST'),
            page.getByRole('button', {name: 'Speichern', exact: true}).click(),
        ]);
        expect(response.ok(), 'Team creation failed').toBe(true);
        const created: TeamEntity = await response.json();
        expect(created.name).toBe(this.name);
        expect(Number.isSafeInteger(created.id) && created.id > 0).toBe(true);
        this.id = created.id;
        await expect(page).toHaveURL(`/staff/teams/${created.id}`);
    }

    async expectDeleted() {
        expect(this.id, 'Create a test team before checking its removal').toBeDefined();
        const response = await this.page.request.get(`/api/teams/${this.id}/`, {maxRedirects: 0});
        expect(response.status(), 'The deleted team must no longer be retrievable').toBe(404);
        this.id = undefined;
    }

    async cleanup() {
        if (this.id == null) {
            return;
        }

        // The UI may have deleted the team even when a later assertion failed.
        const path = `/api/teams/${this.id}/`;
        const current = await this.page.request.get(path, {maxRedirects: 0});
        if (current.status() === 404) {
            return;
        }
        expect(current.ok(), `Cannot check cleanup for ${this.name}`).toBe(true);
        const team: TeamEntity = await current.json();
        expect(team.id).toBe(this.id);
        expect([this.name, this.updatedName]).toContain(team.name);
        const csrf = current.headers()['x-csrf-token'];
        if (!csrf) {
            throw new Error(`Cannot clean up ${this.name} without a CSRF token.`);
        }
        const deleted = await this.page.request.delete(path, {
            headers: {'X-CSRF-TOKEN': csrf},
            maxRedirects: 0,
        });
        expect(deleted.ok(), `Cleanup failed for ${this.name}`).toBe(true);
    }
}

export const teamTest = staffTest.extend<{team: TestTeam}>({
    team: async ({page}, use, info) => {
        if (!info.tags.includes('@writes') || !environment.writesEnabled) {
            throw new Error('Tests using the team fixture must opt in with @writes and E2E_WRITE_ORIGIN.');
        }
        const team = new TestTeam(page);
        try {
            await use(team);
        } finally {
            await team.cleanup();
        }
    },
});
