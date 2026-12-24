import {defineConfig} from '@playwright/test';

// Bare "playwright test" must never discover tests against a live installation.
export default defineConfig({
    testDir: './playwright/integration',
    testMatch: '**/*.spec.ts',
    outputDir: './test-results/integration',
    reporter: [
        ['list'],
        ['./playwright/reporting/qa-reporter.ts', {suite: 'integration'}],
        ['html', {outputFolder: 'playwright-report/integration', open: 'never'}],
    ],
    forbidOnly: !!process.env.CI,
    workers: process.env.CI ? 1 : 2,
    retries: process.env.CI ? 1 : 0,
    failOnFlakyTests: !!process.env.CI,
    use: {
        baseURL: 'https://prosuna.test',
        browserName: 'chromium',
        locale: 'de-DE',
        serviceWorkers: 'block',
        trace: 'retain-on-failure',
        screenshot: 'only-on-failure',
    },
    projects: [
        {name: 'desktop', use: {viewport: {width: 1440, height: 900}}},
        {name: 'mobile', use: {viewport: {width: 390, height: 844}, isMobile: true, hasTouch: true}},
    ],
});
