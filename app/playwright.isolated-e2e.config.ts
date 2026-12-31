import {defineConfig} from '@playwright/test';
import live from './playwright.e2e.config';
import {localProxy} from './playwright/fixtures/isolation-policy';

const proxy = localProxy(process.env.PROSUNA_E2E_HTTP_PROXY);

export default defineConfig({
    ...live,
    testDir: './playwright/isolated-e2e',
    testIgnore: ['**/.local/**'],
    outputDir: './test-results/isolated-e2e',
    metadata: {isolatedE2E: true},
    timeout: 420_000,
    reporter: [
        ['list'],
        ['./playwright/reporting/qa-reporter.ts', {suite: 'isolated-e2e'}],
        ['html', {outputFolder: 'playwright-report/isolated-e2e', open: 'never'}],
    ],
    use: {...live.use, proxy, serviceWorkers: 'block'},
});
