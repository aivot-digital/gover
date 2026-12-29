import {expect, type Route} from '@playwright/test';
import {test} from '../../fixtures/administration';
import {isolatedQuery, requireIsolated} from '../../fixtures/isolation';
import {checkStep} from '../../reporting/scenario';
import {
    channel, expectError, list, notificationTags, openNotifications, stored, taskSetting, toggle,
} from './settings';

test('Turning email back on after clearing all channels saves only email', {tag: notificationTags}, async ({fixture}) => {
    const view = await openNotifications(await fixture.account('Kanäle', []));
    const {mail, app, page, task, api} = view;
    await expect(mail).toBeChecked();
    await expect(app).toBeChecked();

    expect(await toggle(view, task, 'E-Mail')).toEqual(['app']);
    expect(await toggle(view, task, 'In-App'), 'An empty selection sends an empty list').toEqual([]);
    await test.step('Reload and verify that both channels are off', async () => {
        await page.reload();
        await expect(mail).not.toBeChecked({timeout: 60_000});
        await expect(app).not.toBeChecked();
    });

    expect(await toggle(view, task, 'E-Mail')).toEqual(['mail']);
    expect(await stored(api, taskSetting)).toEqual(['mail']);
    await test.step('Reload and verify that only “E-Mail” is on', async () => {
        await page.reload();
        await expect(mail).toBeChecked({timeout: 60_000});
        await expect(app).not.toBeChecked();
    });
});

test('Reactivating any notification saves only channels offered for that setting', {tag: notificationTags}, async ({fixture}) => {
    const view = await openNotifications(await fixture.account('Kanäle alle', []));
    const {page, api, settings, saves} = view;
    const offered = new Map(settings.map(entry => [entry.key, entry.options.map(option => option.value)]));
    await expect(page.getByRole('switch')).toHaveCount(settings.flatMap(setting => setting.options).length);

    for (const setting of settings) {
        const [first] = setting.options;
        for (const option of setting.options) {
            const control = channel(page, setting, option.label);
            await expect(control).toBeVisible();
            if (await control.isChecked()) await toggle(view, setting, option.label);
        }
        expect(saves.at(-1), 'Turning every channel off sends an empty list for this setting').toEqual({key: setting.key, value: []});
        expect(await toggle(view, setting, first.label)).toEqual([first.value]);
    }

    await test.step('Verify that the sent and saved lists contain only the offered channels', async () => {
        for (const change of saves) {
            expect(Array.isArray(change.value)).toBe(true);
            for (const value of change.value!) expect(offered.get(change.key)).toContain(value);
        }
        for (const setting of await list(api)) {
            if (!offered.has(setting.key)) continue;
            for (const value of setting.value ?? []) expect(offered.get(setting.key)).toContain(value);
        }
    });
});

test('Changing a notification removes a previously stored null channel', {tag: [...notificationTags, '@database']}, async ({fixture}) => {
    const account = await fixture.account('Kanäle Altbestand', []);
    await test.step('Prepare a test account with the old “null,mail” value for task notifications', async () => {
        if (!/^[a-f0-9-]{36}$/.test(account.id) || !/^e2e-[a-f0-9]{12}$/.test(fixture.prefix)
            || !/^e2e-[a-f0-9]{12}-[a-f0-9]{8}@example\.test$/.test(account.email)
            || !account.email.startsWith(fixture.prefix + '-')) throw new Error('Unexpected account.');
        const written = isolatedQuery(`INSERT INTO user_configs (user_id, key, value, public_config)
            SELECT id, '${taskSetting}', 'null,mail', false FROM users
            WHERE id = '${account.id}' AND last_name = '${fixture.prefix}' AND email = '${account.email}' RETURNING key`);
        expect(written).toBe(taskSetting);
    });

    const view = await openNotifications(account);
    const {api, page, mail, app, task} = view;
    expect(await stored(api, taskSetting)).toEqual(['null', 'mail']);
    await expect(mail).toBeChecked();
    await expect(app).not.toBeChecked();

    expect(await toggle(view, task, 'In-App')).toEqual(['mail', 'app']);
    expect(await stored(api, taskSetting), 'The obsolete channel is removed').toEqual(['mail', 'app']);
    await test.step('Reload and verify that both channels remain on', async () => {
        await page.reload();
        await expect(mail).toBeChecked({timeout: 60_000});
        await expect(app).toBeChecked();
    });
});

test('A pending save locks only the affected setting and restores it on failure', {tag: [...notificationTags, '@fault-injection']}, async ({fixture}) => {
    const view = await openNotifications(await fixture.account('Kanäle Sperre', []));
    const {page, mail, app, api, task, settings, saves, matches} = view;
    const other = settings.find(entry => entry.key !== taskSetting && entry.options.some(option => option.value === 'app'))!;
    const otherMail = channel(page, other, 'E-Mail');
    const otherChecked = await otherMail.isChecked();
    await expect(mail).toBeChecked();
    await expect(app).toBeChecked();
    const before = await stored(api, taskSetting);

    requireIsolated('@fault-injection');
    let held: Route | undefined;
    const target = (url: URL) => matches(url) && url.pathname.endsWith(`/${taskSetting}/`);
    await page.route(target, route => {
        if (route.request().method() !== 'PUT' || held) return route.fallback();
        held = route;
    });
    try {
        await checkStep(page, 'Turn off “E-Mail” for “Aufgabenzuweisung geändert” and delay its save', mail, () => mail.click());
        await expect.poll(() => !!held).toBe(true);
        await expect(mail).not.toBeChecked();
        await expect(mail).toBeDisabled();
        await expect(app).toBeDisabled();
        await expect(otherMail).toBeEnabled();
        await expect(channel(page, other, 'In-App')).toBeEnabled();
        // Exercise the guard against a second change during the pending save.
        await checkStep(page, 'Try to turn off “In-App” while the first change is pending', app, () => app.click({force: true}));
        await expect(app).toBeChecked();
        await toggle(view, other, 'E-Mail');
        expect(saves.filter(change => change.key === taskSetting)).toHaveLength(1);
        await expect(mail).toBeDisabled();
    } finally {
        if (held) await held.fulfill({status: 500, json: {status: 500}});
        await page.unroute(target);
    }

    await test.step('Fail the delayed save and verify that only the first setting reverts', async () => {
        await expectError(page, task);
        await expect(mail).toBeChecked();
        await expect(app).toBeChecked();
        await expect(mail).toBeEnabled();
        await expect(app).toBeEnabled();
        await expect(otherMail).toBeChecked({checked: !otherChecked});
        expect(await stored(api, taskSetting)).toEqual(before);
    });
    expect(await toggle(view, task, 'E-Mail')).toEqual(['app']);
    expect(await stored(api, taskSetting)).toEqual(['app']);
});

test('Keyboard users can change consecutive notification channels without losing focus', {tag: notificationTags}, async ({fixture}) => {
    const view = await openNotifications(await fixture.account('Kanäle Tastatur', []));
    const {page, mail, app, task, api} = view;
    await expect(mail).toBeChecked();
    await expect(app).toBeChecked();
    await checkStep(page, 'Move the keyboard focus to “E-Mail”', mail, () => mail.focus());
    expect(await toggle(view, task, 'E-Mail', true)).toEqual(['app']);
    await expect(mail).toBeFocused();
    expect(await toggle(view, task, 'E-Mail', true)).toEqual(['app', 'mail']);
    await expect(mail).toBeFocused();

    await checkStep(page, 'Press Tab to reach “In-App”', mail, () => page.keyboard.press('Tab'));
    await expect(app).toBeFocused();
    expect(await toggle(view, task, 'In-App', true)).toEqual(['mail']);
    await expect(app).toBeFocused();
    expect(await stored(api, taskSetting)).toEqual(['mail']);
});
