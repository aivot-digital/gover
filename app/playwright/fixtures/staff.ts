import type {Browser, BrowserContext, BrowserContextOptions} from '@playwright/test';
import {signIn} from '../pages/staff-login';
import {test} from './test';

type Session = Awaited<ReturnType<BrowserContext['storageState']>>;

async function saveSession(browser: Browser, baseURL: string, proxy: BrowserContextOptions['proxy']): Promise<Session> {
    // The worker can create this context before Playwright has installed the per-test proxy defaults.
    const context = await browser.newContext({
        baseURL, locale: 'de-DE', proxy, storageState: {cookies: [], origins: []},
    });
    try {
        await signIn(await context.newPage());
        return await context.storageState();
    } finally {
        await context.close();
    }
}

// Worker fixtures can start before per-test skips. Only sign in once a permitted test requests a session.
export const staffTest = test.extend<{}, {getStaffSession: (browser: Browser, baseURL: string) => Promise<Session>}>({
    getStaffSession: [async ({}, use, worker) => {
        let session: Session | undefined;
        await use(async (browser, baseURL) => {
            // Token refresh in one test context does not update the worker's saved cookies.
            const expires = session?.cookies.find(cookie => cookie.name === 'access' && cookie.path === '/api/')?.expires;
            if (!session || !expires || expires <= Date.now() / 1000 + 30) {
                session = await saveSession(browser, baseURL, worker.project.use.proxy);
            }
            return session;
        });
    }, {scope: 'worker'}],
    storageState: async ({checkTarget, getStaffSession, browser}, use, info) => {
        if (!info.tags.includes('@requires-auth')) throw new Error('Authenticated sessions require @requires-auth.');
        await use(await getStaffSession(browser, checkTarget));
    },
});
