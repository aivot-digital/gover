import {expect} from '@playwright/test';
import {Permission} from '../../../src/data/permissions/permission';
import {openStaff, test, type AssignmentFixture} from '../../fixtures/administration';
import {checkStep, press} from '../../reporting/scenario';

interface AuditEntry {id: number; triggerType: string; entityType: string | null; entityRef: string | null; message: string}

const rootElement = () => ({
    type: 3, id: 'wurzel', name: 'wurzel', weight: 12,
    children: [{type: 15, id: 'feld', label: 'Feld', weight: 12, required: false}],
});

async function preset(fixture: AssignmentFixture, label: string) {
    await fixture.api.ensurePermissions(Permission.PRESET_CREATE, Permission.PRESET_READ, Permission.PRESET_UPDATE,
        Permission.PRESET_DELETE, Permission.AUDIT_LOG_READ);
    const title = `${fixture.prefix} ${label}`;
    const entry = await fixture.api.post<{key: string; title: string}>('/api/presets/', {title, rootElement: rootElement()});
    const path = `/api/presets/${encodeURIComponent(entry.key)}/`;
    fixture.deferCleanup(async () => {
        const response = await fixture.api.response('GET', path);
        try {
            if (response.status() === 404) return;
            expect(response.ok(), 'Verify the preset before deleting it').toBe(true);
            expect(await response.json()).toMatchObject({key: entry.key, title});
        } finally {
            await response.dispose();
        }
        await fixture.api.delete(path);
    });
    expect(entry.title).toBe(title);
    return entry;
}

const audit = async (fixture: AssignmentFixture, key: string) =>
    (await fixture.api.all<AuditEntry>(`/api/audit-logs/?entityRef=${encodeURIComponent(key)}`)).sort((left, right) => left.id - right.id);

test('editing and deleting a preset version records the version as the audit object', {tag: ['@requires-auth', '@writes']}, async ({fixture}) => {
    await test.step('Edit and delete the first version, then inspect its audit details', async () => {
        const entry = await preset(fixture, 'Vorlage');
        const version = await fixture.api.get<Record<string, unknown>>(`/api/presets/${entry.key}/versions/1/`);
        await fixture.api.put(`/api/presets/${entry.key}/versions/1/`, {...version, rootElement: {...rootElement(), name: 'geändert'}});
        await fixture.api.delete(`/api/presets/${entry.key}/versions/1/`);

        const entries = await audit(fixture, entry.key);
        const versionEntries = entries.filter(item => item.message.includes('Vorlagenversion'));
        expect(versionEntries.map(item => `${item.triggerType}:${item.entityType}`)).toEqual([
            'Update:PresetVersionEntity', 'Delete:PresetVersionEntity',
        ]);
        const deletion = versionEntries.at(-1)!;
        expect(deletion.message).toContain('gelöscht');
        expect(entries.filter(item => item.triggerType === 'Delete' && item.entityType === 'PresetEntity'), 'The deletion of a version is not filed under the preset').toEqual([]);

        // The audit log shows the entry with its object type.
        const page = fixture.staff;
        await openStaff(page, '/audit-log');
        const row = page.getByRole('row').filter({hasText: deletion.message});
        await expect(row).toBeVisible({timeout: 60_000});
        await press(row, 'Mehr Informationen');
        const dialog = page.getByRole('dialog');
        await expect(dialog.getByText('Objekttyp: PresetVersionEntity')).toBeVisible({timeout: 30_000});
        await checkStep(page, 'Check the object type for the deleted version', dialog.getByText('Objekttyp: PresetVersionEntity'));
    });
});

test('the audit log distinguishes publishing and revoking a version from deleting its preset', {tag: ['@requires-auth', '@writes']}, async ({fixture}) => {
    await test.step('Publish, try deleting, revoke and then remove the version and its preset', async () => {
        await fixture.api.ensurePermissions(Permission.PRESET_PUBLISH_LOCAL);
        const entry = await preset(fixture, 'Lebenszyklus');
        await fixture.api.put(`/api/presets/${entry.key}/versions/1/publish/`, {});
        const refused = await fixture.api.response('DELETE', `/api/presets/${entry.key}/versions/1/`);
        expect(refused.status(), 'A published version cannot be deleted').toBe(409);
        await fixture.api.put(`/api/presets/${entry.key}/versions/1/revoke/`, {});
        await fixture.api.delete(`/api/presets/${entry.key}/versions/1/`);
        await fixture.api.delete(`/api/presets/${entry.key}/`);

        const entries = await audit(fixture, entry.key);
        expect(entries.map(item => `${item.triggerType}:${item.entityType}`)).toEqual([
            'Create:PresetEntity',
            'Update:PresetVersionEntity', 'Update:PresetVersionEntity',
            'Delete:PresetVersionEntity',
            'Delete:PresetEntity',
        ]);
    });
});
