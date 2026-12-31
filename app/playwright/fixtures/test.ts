import {test as base} from '@playwright/test';
import {environment, origin} from './environment';
import {verifyIsolation} from './isolation';
import {validateTags} from './isolation-policy';

// Resolve requirements before a fixture opens a page, signs in or changes application data.
export const test = base.extend<{checkPrerequisites: boolean; checkTarget: string}>({
    checkPrerequisites: [async ({baseURL, proxy}, use, info) => {
        const isolated = info.project.metadata.isolatedE2E === true;
        validateTags(info.tags, isolated);
        if (baseURL !== environment.baseURL) throw new Error('Unexpected base URL override.');
        info.skip(info.tags.includes('@writes') && !environment.writesEnabled, 'Set E2E_WRITE_ORIGIN to the exact test origin.');
        info.skip(info.tags.includes('@requires-auth') && !environment.staff, 'Configure a dedicated staff account in .env.e2e.');
        info.skip(info.tags.includes('@requires-denied-staff') && !environment.deniedStaff, 'Configure a second staff account with restricted access.');
        if (info.tags.includes('@mailpit')) {
            info.skip(!process.env.E2E_MAILPIT_URL, 'Configure a dedicated Mailpit inbox.');
            origin(process.env.E2E_MAILPIT_URL!, 'E2E_MAILPIT_URL');
        }
        if (info.tags.includes('@requires-oidc')) {
            info.skip(['PROVIDER_KEY', 'PROVIDER_NAME', 'PARTICIPANT_EMAIL', 'PARTICIPANT_PASSWORD', 'WRONG_EMAIL', 'WRONG_PASSWORD']
                .some(key => !process.env['E2E_OIDC_' + key]), 'Configure the dedicated identity provider and test accounts.');
        }
        if (info.tags.includes('@s3')) {
            info.skip(!process.env.E2E_S3_ACCESS_KEY || !process.env.E2E_S3_SECRET_KEY, 'Configure credentials for the disposable S3 service.');
            info.skip(info.tags.includes('@s3-admin') && process.env.E2E_S3_ADMIN_ENABLED !== '1',
                'The storage operator must explicitly approve temporary accounts and policies.');
        }
        if (info.tags.includes('@identity-admin')) {
            info.skip(['ORIGIN', 'REALM', 'CLIENT_ID', 'CLIENT_SECRET'].some(key => !process.env['E2E_KEYCLOAK_ADMIN_' + key]),
                'Configure a disposable identity provider with a test service account.');
        }
        if (isolated) {
            if (proxy?.server !== info.project.use.proxy?.server || proxy?.server !== process.env.PROSUNA_E2E_HTTP_PROXY ||
                proxy?.bypass || proxy?.username || proxy?.password) throw new Error('Unexpected isolated proxy override.');
            info.skip(!process.env.E2E_ISOLATED_ORIGIN, 'Explicit approval of a disposable test installation is missing.');
        }
        await use(isolated);
    }, {auto: true}],
    checkTarget: [async ({checkPrerequisites, browser}, use, info) => {
        if (checkPrerequisites) {
            await verifyIsolation(browser, info);
        }
        await use(environment.baseURL);
    }, {auto: true}],
});
