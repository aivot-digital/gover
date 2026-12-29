import {expect} from '@playwright/test';
import {snackbar, test} from '../../fixtures/administration';
import {checkStep} from '../../reporting/scenario';
import {
    channel, expectError, failureTags, failSaves, list, openNotifications, toggle, type Definition, type NotificationView,
} from './settings';

async function rejectedChange(view: NotificationView, failure: Awaited<ReturnType<typeof failSaves>>, setting: Definition, name: string) {
    const {page} = view;
    const control = channel(page, setting, name);
    const before = await control.isChecked();
    const failed = failure.count();
    await checkStep(page, `Change “${name}” for “${setting.label}” and check that the switch returns to its saved state`, control, async () => {
        await control.click();
        await expect.poll(failure.count).toBe(failed + 1);
        await expectError(page, setting);
        await expect(control).toBeEnabled();
        await expect(control).toBeChecked({checked: before});
        expect(failure.count()).toBe(failed + 1);
    });
}

for (const fault of ['status', 'abort'] as const) {
    const reason = fault === 'status' ? 'an HTTP 500 response' : 'a lost connection';
    test(`Every notification switch returns to its saved state after ${reason}`, {tag: failureTags}, async ({fixture}) => {
        const account = await fixture.account('Schalter', []);
        const view = await openNotifications(account);
        const {page, api, settings} = view;
        const before = await list(api, account.id);
        const switches = page.getByRole('switch');
        const count = settings.flatMap(setting => setting.options).length;
        expect(count).toBeGreaterThan(0);
        await expect(switches).toHaveCount(count);
        const failure = await test.step(`Simulate ${reason} when saving a channel`, () => failSaves(view, fault));
        try {
            for (const setting of settings) {
                for (const option of setting.options) await rejectedChange(view, failure, setting, option.label);
            }
            await expect(snackbar(page, /aktiviert\.|deaktiviert\./)).toHaveCount(0);
            expect(await list(api, account.id), 'The server kept all previous settings').toEqual(before);
        } finally {
            await failure.restore();
        }

        await test.step('Reload and compare all switches with the values shown after the error', async () => {
            const shown = () => switches.evaluateAll(controls => controls.map(control => (control as HTMLInputElement).checked));
            const state = await shown();
            await page.reload();
            await expect(switches).toHaveCount(count, {timeout: 60_000});
            expect(await shown()).toEqual(state);
        });
    });
}

test('A failed change restores both previously enabled and previously disabled channels', {tag: failureTags}, async ({fixture}) => {
    const account = await fixture.account('Schalter Richtungen', []);
    const view = await openNotifications(account);
    const {api, mail, task} = view;
    const initial = await mail.isChecked();
    let previous = await list(api, account.id);
    for (const checked of [!initial, initial]) {
        await toggle(view, task, 'E-Mail');
        await expect(mail).toBeChecked({checked});
        const saved = await list(api, account.id);
        expect(saved).not.toEqual(previous);
        previous = saved;
        const failure = await test.step('Have the server reject the next change', () => failSaves(view, 'status'));
        try {
            await rejectedChange(view, failure, task, 'E-Mail');
            expect(await list(api, account.id)).toEqual(saved);
        } finally {
            await failure.restore();
        }
    }
});
