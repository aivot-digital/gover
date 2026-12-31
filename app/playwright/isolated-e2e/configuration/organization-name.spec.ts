import {expect} from '@playwright/test';
import {Permission} from '../../../src/data/permissions/permission';
import {openStaff, snackbar, test, type AssignmentFixture} from '../../fixtures/administration';
import {requireIsolated} from '../../fixtures/isolation';
import {checkStep, press} from '../../reporting/scenario';

interface Definition {key: string; label: string}
interface Config {key: string; value: unknown}

async function organizationName(fixture: AssignmentFixture, value: string) {
    requireIsolated();
    await fixture.api.ensurePermissions(Permission.SYSTEM_CONFIG_READ, Permission.SYSTEM_CONFIG_UPDATE);
    const definitions = await fixture.api.get<Definition[]>('/api/system-configs/definitions/');
    const definition = definitions.find(entry => entry.label === 'Name der Organisation');
    if (!definition) throw new Error('The organization name setting is missing.');
    const {key} = definition;
    const current = async (fragment?: string) => {
        const query = fragment ? `?key=${encodeURIComponent(fragment)}` : '';
        const entries = await fixture.api.all<Config>(`/api/system-configs/${query}`);
        return entries.find(entry => entry.key === key)?.value;
    };
    const previous = await current();
    if (typeof previous !== 'string' || previous === value) throw new Error('Cannot safely restore the organization name.');
    fixture.deferCleanup(async () => {
        const latest = await current();
        if (latest === previous) return;
        if (latest !== value) throw new Error('The organization name changed outside this test.');
        await fixture.api.put(`/api/system-configs/${key}/`, {value: previous, changeConfirmed: true});
        expect((await current()) === previous, 'The previous organization name has been restored').toBe(true);
    });
    return {key, current};
}

test('exact and partial setting searches return the organization name saved in the interface', {tag: ['@requires-auth', '@writes', '@isolated']}, async ({fixture}) => {
    const value = `Musterstadt ${fixture.prefix}`;
    const {key, current} = await organizationName(fixture, value);
    const page = fixture.staff;
    await openStaff(page, '/settings/app');
    const field = page.getByRole('textbox', {name: /^Name der Organisation/});
    await expect(field).toBeVisible({timeout: 60_000});
    await test.step('Enter a unique test name under “Name der Organisation”', () => field.fill(value));
    await press(page.locator('form').filter({has: field}), 'Speichern');
    await expect(snackbar(page, /gespeichert/i).first()).toBeVisible();
    await expect(field).toHaveValue(value);
    await checkStep(page, 'Verify the saved organization name', field);

    await test.step('Compare the saved name with exact, partial and upper-case searches', async () => {
        expect(await current()).toBe(value);
        const last = key.split('.').at(-1)!;
        for (const fragment of [key, last, last.toUpperCase(), key.slice(2, -1), key.toUpperCase()]) {
            expect(await current(fragment), 'The search returns the stored value').toBe(value);
        }
    });
});
