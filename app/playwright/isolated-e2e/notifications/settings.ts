import {expect, type Page} from '@playwright/test';
import {openStaff, snackbar, test, type TestAccount} from '../../fixtures/administration';
import {type StaffApi} from '../../fixtures/assignment';
import {requireIsolated} from '../../fixtures/isolation';
import {checkStep} from '../../reporting/scenario';

export const notificationTags = ['@requires-auth', '@writes', '@isolated', '@external-service', '@identity-admin'];
export const failureTags = [...notificationTags, '@fault-injection'];
export const taskSetting = 'mail.notification.process.task-assigned';

export interface Definition {
    key: string;
    label: string;
    category: string;
    options: {label: string; value: string}[];
    defaultValue: string[];
    publicConfig: boolean;
}

interface Saved {key: string; value: string[] | null}

export const definitions = (api: StaffApi) => api.get<Definition[]>('/api/user-configs/definitions/');

export const list = (api: StaffApi, userId = 'self', key?: string) =>
    api.all<Saved>(`/api/user-configs/${userId}/${key == null ? '' : `?key=${encodeURIComponent(key)}`}`);

export const stored = async (api: StaffApi, key: string) => (await list(api)).find(config => config.key === key)?.value;

export function channel(page: Page, definition: Definition, name: string) {
    // The label and the switches are in two sibling cells of the same setting.
    const row = page.getByText(definition.label, {exact: true}).locator('xpath=../..');
    return row.getByRole('switch', {name, exact: true});
}

export async function openNotifications(account: TestAccount) {
    const {page, api} = await account.login();
    const settings = (await definitions(api)).filter(entry => entry.category === 'Benachrichtigungen');
    const task = settings.find(entry => entry.key === taskSetting);
    if (!task) throw new Error('Missing task assignment notification setting.');
    const mail = channel(page, task, 'E-Mail');
    const app = channel(page, task, 'In-App');
    const saves: Saved[] = [];
    const origin = new URL(page.url()).origin;
    const prefix = `/api/user-configs/${account.id}/`;
    const matches = (url: URL) => url.origin === origin && url.pathname.startsWith(prefix) && url.pathname !== prefix;
    page.on('request', request => {
        const url = new URL(request.url());
        if (request.method() !== 'PUT' || !matches(url)) return;
        const key = decodeURIComponent(url.pathname.slice(prefix.length, -1));
        saves.push({key, value: request.postDataJSON().value});
    });
    await test.step('Open “Mein Konto” and “Benachrichtigungen”, then locate “Aufgabenzuweisung geändert”', async () => {
        await openStaff(page, '/account/notifications');
        await expect(mail).toBeVisible({timeout: 60_000});
    });
    return {page, api, settings, task, mail, app, saves, matches};
}

export type NotificationView = Awaited<ReturnType<typeof openNotifications>>;

export async function toggle(view: NotificationView, definition: Definition, name: string, keyboard = false) {
    const {page, saves, matches} = view;
    const control = channel(page, definition, name);
    const before = saves.length;
    const checked = await control.isChecked();
    const action = keyboard ? 'Press Space on' : 'Toggle';
    const title = `${action} “${name}” for “${definition.label}”`;
    await checkStep(page, title, control, async () => {
        const [response] = await Promise.all([
            page.waitForResponse(response => {
                const url = new URL(response.url());
                return response.request().method() === 'PUT' && matches(url) && url.pathname.endsWith(`/${definition.key}/`);
            }),
            keyboard ? page.keyboard.press('Space') : control.click(),
        ]);
        expect(response.ok(), 'Save the selected channel').toBe(true);
        expect(saves).toHaveLength(before + 1);
        expect(saves[before].key).toBe(definition.key);
        await expect(control).toBeChecked({checked: !checked});
        await expect(control).toBeEnabled();
        const text = `Benachrichtigung "${definition.label}" (${name}) ${checked ? 'deaktiviert' : 'aktiviert'}.`;
        await expect.poll(() => snackbar(page, text).filter({visible: true}).count()).toBeGreaterThan(0);
    });
    return saves[before].value;
}

export async function expectError(page: Page, definition: Definition) {
    const text = `Fehler beim Speichern der Benachrichtigungseinstellung: "${definition.label}".`;
    await expect.poll(() => snackbar(page, text).filter({visible: true}).count()).toBeGreaterThan(0);
}

export async function failSaves(view: NotificationView, fault: 'status' | 'abort') {
    requireIsolated('@fault-injection');
    const {page, matches} = view;
    let failed = 0;
    await page.route(matches, route => {
        if (route.request().method() !== 'PUT') return route.fallback();
        failed++;
        return fault === 'abort'
            ? route.abort('connectionfailed')
            : route.fulfill({status: 500, json: {status: 500}});
    });
    return {count: () => failed, restore: () => page.unroute(matches)};
}
