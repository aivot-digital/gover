import {test as base} from '@playwright/test';
import {environment} from './environment';

// Check tags before opening pages or setting up authenticated fixtures, including local drafts.
export const test = base.extend<{checkTarget: void}>({
    checkTarget: [async ({}, use, info) => {
        info.skip(info.tags.includes('@writes') && !environment.writesEnabled, 'Set E2E_WRITE_ORIGIN to the exact test origin.');
        info.skip(info.tags.includes('@requires-auth') && !environment.staff, 'Configure a dedicated staff account in .env.e2e.');
        await use();
    }, {auto: true}],
});
