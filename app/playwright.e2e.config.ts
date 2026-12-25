import {defineConfig} from '@playwright/test';
import {environment} from './playwright/fixtures/environment';

const localOnly = process.env.E2E_LOCAL_ONLY === '1';

export default defineConfig({
    testDir: localOnly ? './playwright/e2e/.local' : './playwright/e2e',
    testIgnore: localOnly ? [] : ['**/.local/**'],
    testMatch: '**/*.spec.ts',
    outputDir: './test-results/e2e',
    reporter: [
        ['list'],
        ['./playwright/reporting/qa-reporter.ts', {suite: 'e2e'}],
        ['html', {outputFolder: 'playwright-report/e2e', open: 'never'}],
    ],
    forbidOnly: !!process.env.CI,
    workers: 1,
    retries: 0,
    timeout: 60_000,
    expect: {timeout: 15_000},
    use: {
        baseURL: environment.baseURL,
        browserName: 'chromium',
        locale: 'de-DE',
        viewport: {width: 1440, height: 900},
        navigationTimeout: 30_000,
        actionTimeout: 15_000,
        // Login pages and authenticated requests can contain credentials and tokens.
        trace: 'off',
        screenshot: 'off',
        video: 'off',
    },
});
