import {press} from '../../reporting/scenario';
import {expect} from '@playwright/test';
import {authenticateIdentity, participantAccounts} from '../../pages/identity';
import {test} from '../../fixtures/data-review';
import {accept, bulkCorrect, change, rate, rating, requestField, textInput} from '../../pages/review';

test.describe.configure({timeout: 180_000});

test('an authenticated different OIDC account cannot view or correct the assigned task', {tag: ['@requires-auth', '@writes', '@requires-oidc', '@mailpit']}, async ({review, browser, baseURL}) => {
    const {providerName, providerKey, account, wrongAccount} = participantAccounts();
    const provider = {key: providerKey, name: providerName, account};
    const run = await review.start({oidc: provider});
    await requestField(run.staff, 'Ort', 'Bitte den Ort aktualisieren.');
    await bulkCorrect(run.staff);
    await expect(rating(run.staff, 'Name', 'Korrekt')).toBeVisible();
    await press(run.staff, 'Korrektur anfordern');
    await run.waitForStatus('AwaitingCustomer');
    const mail = await run.latestMail();

    const wrongContext = await browser.newContext({storageState: {cookies: [], origins: []}, baseURL, locale: 'de-DE'});
    const correctContext = await browser.newContext({storageState: {cookies: [], origins: []}, baseURL, locale: 'de-DE'});
    for (const context of [wrongContext, correctContext]) {
        context.setDefaultTimeout(15_000);
        context.setDefaultNavigationTimeout(30_000);
    }
    try {
        const wrong = await wrongContext.newPage();
        await wrong.goto(mail.link);
        await authenticateIdentity(wrong, provider.name, wrongAccount);
        await expect(wrong.getByText('Anderes Konto erforderlich', {exact: true})).toBeVisible();
        await expect(wrong.getByText(/Das verwendete Konto gehört nicht zu/)).toBeVisible();
        await expect(textInput(wrong, 'Ort')).toHaveCount(0);
        await expect(wrong.getByRole('button', {name: 'Korrektur übermitteln', exact: true})).toHaveCount(0);
        expect((await run.task()).status).toBe('AwaitingCustomer');

        const correct = await correctContext.newPage();
        await correct.goto(mail.link);
        await authenticateIdentity(correct, provider.name, provider.account);
        await expect(correct.getByText('Ihre Identität ist bestätigt.', {exact: false})).toBeVisible();
        await press(correct, 'Fortfahren');
        await change(correct, 'Ort', 'Neustadt');
        await press(correct, 'Korrektur übermitteln');
        await run.waitForStatus('AwaitingStaff');
        await run.openStaff();
        await rate(run.staff, 'Ort', 'Korrekt');
        await accept(run);
        expect((await run.task()).processData.city).toBe('Neustadt');
    } finally {
        await wrongContext.close();
        await correctContext.close();
    }
});
