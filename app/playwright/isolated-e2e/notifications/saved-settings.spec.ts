import {expect} from '@playwright/test';
import {test} from '../../fixtures/administration';
import {type StaffApi} from '../../fixtures/assignment';
import {definitions, list, notificationTags, openNotifications, taskSetting, toggle} from './settings';

const save = (api: StaffApi, userId: string, value: string[]) =>
    api.put(`/api/user-configs/${userId}/${taskSetting}/`, {value});

const values = async (api: StaffApi, userId: string, fragment?: string) =>
    Object.fromEntries((await list(api, userId, fragment)).map(config => [config.key, config.value]));

test('Searching by different key fragments returns the channel disabled in the account page', {tag: notificationTags}, async ({fixture}) => {
    const view = await openNotifications(await fixture.account('Einstellungen', []));
    const {task, mail, api} = view;
    expect(task.defaultValue).toEqual(['mail', 'app']);
    await expect(mail).toBeChecked();
    expect(await toggle(view, task, 'E-Mail')).toEqual(['app']);
    await expect(mail).not.toBeChecked();

    await test.step('Compare the full list and searches by exact key, suffix, middle and mixed case', async () => {
        expect((await values(api, 'self'))[taskSetting]).toEqual(['app']);
        const last = taskSetting.split('.').at(-1)!;
        const mixed = taskSetting.replace(/[a-z]/g, (letter, index) => index % 2 ? letter.toUpperCase() : letter);
        for (const fragment of [taskSetting, last, last.toUpperCase(), taskSetting.slice(5, -3), mixed]) {
            expect((await values(api, 'self', fragment))[taskSetting], 'The saved preference is preserved').toEqual(['app']);
        }
    });
});

test('Partial searches keep saved notification preferences separate for each person', {tag: notificationTags}, async ({fixture}) => {
    const anna = await fixture.account('Anna', []);
    const bernd = await fixture.account('Bernd', []);
    const clara = await fixture.account('Clara', []);
    await test.step('Set task notifications to “In-App” for Anna and “E-Mail” for Bernd. Keep the defaults for Clara', async () => {
        await save(fixture.api, anna.id, ['app']);
        await save(fixture.api, bernd.id, ['mail']);
    });
    await test.step('As an authorized operator, search for task preferences for each person', async () => {
        for (const fragment of ['task-assigned', 'TASK', taskSetting]) {
            expect((await values(fixture.api, anna.id, fragment))[taskSetting]).toEqual(['app']);
            expect((await values(fixture.api, bernd.id, fragment))[taskSetting]).toEqual(['mail']);
            expect((await values(fixture.api, clara.id, fragment))[taskSetting]).toEqual(['mail', 'app']);
        }
    });
    await test.step('Sign in as Anna and verify that “task” returns only the saved “In-App” channel', async () => {
        const login = await anna.login();
        expect((await values(login.api, 'self', 'task'))[taskSetting]).toEqual(['app']);
    });
});

test('Partial searches expose only public preferences to staff without permission to read other accounts', {tag: notificationTags}, async ({fixture}) => {
    const anna = await fixture.account('Anna', []);
    const bernd = await fixture.account('Bernd', []);
    await test.step('Enable only “E-Mail” for Bernd’s task notifications', () => save(fixture.api, bernd.id, ['mail']));
    const login = await anna.login();
    await test.step('As Anna, search Bernd’s preferences without permission to read private settings', async () => {
        const publicKeys = (await definitions(login.api)).filter(entry => entry.publicConfig).map(entry => entry.key);
        expect(publicKeys).not.toContain(taskSetting);
        for (const fragment of [undefined, 'task-assigned', 'TASK', 'process', taskSetting]) {
            const found = Object.keys(await values(login.api, bernd.id, fragment));
            expect(found.every(key => publicKeys.includes(key))).toBe(true);
            expect(found).not.toContain(taskSetting);
        }
    });
    await test.step('As an authorized operator, verify that the same search returns “E-Mail” for Bernd', async () => {
        expect((await values(fixture.api, bernd.id, 'task-assigned'))[taskSetting]).toEqual(['mail']);
    });
});
