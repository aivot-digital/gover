import type {Browser, BrowserContext} from '@playwright/test';
import {signIn} from '../pages/staff-login';
import {environment} from './environment';
import {test} from './test';

type Session = Awaited<ReturnType<BrowserContext['storageState']>>;

async function saveSession(browser: Browser): Promise<Session> {
    const context = await browser.newContext({baseURL: environment.baseURL, locale: 'de-DE'});
    try {
        await signIn(await context.newPage());
        return await context.storageState();
    } finally {
        await context.close();
    }
}

// Worker fixtures can start before per-test skips. Only sign in once a permitted test requests a session.
export const staffTest = test.extend<{}, {getStaffSession: () => Promise<Session>}>({
    getStaffSession: [async ({browser}, use) => {
        let session: Promise<Session> | undefined;
        await use(() => session ??= saveSession(browser));
    }, {scope: 'worker'}],
    storageState: async ({getStaffSession, checkTarget}, use) => {
        await use(await getStaffSession());
    },
});
