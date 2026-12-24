import {expect, type Page} from '@playwright/test';
import {literal, type InterventionRun} from './intervention';
import {formRequest, identity, mailLink} from './participant';

export const input = (page: Page) => page.getByRole('textbox', {name: /^Ergänzende Angabe/});
export const submit = (page: Page) => page.getByRole('button', {name: 'Angaben übermitteln', exact: true});
export const note = 'Interner Vermerk – nicht für Beteiligte bestimmt';

export async function openForm(run: InterventionRun, recipient: string, key = 'nachforderung', page = run.participant) {
    const link = await mailLink(run, key, recipient);
    await page.goto(link, {waitUntil: 'domcontentloaded', timeout: 90_000});
    await expect(input(page)).toBeEditable();
    await expect(submit(page)).toBeVisible();
    return link;
}

export async function submitForm(run: InterventionRun, page: Page, key = 'nachforderung', value = 'Neue fachliche Angabe') {
    await input(page).fill(value);
    await submit(page).click();
    const completed = await run.waitForTask(key, 'Completed');
    expect(completed.processData.ergaenzung).toBe(value);
}

export function formOptions(recipient: string) {
    return {uploads: false, identityEmail: recipient, waitFor: {dataKey: 'nachforderung', status: 'AwaitingCustomer'},
        model: (model: Parameters<typeof formRequest>[0]) => {
            model.nodes.find(node => node.dataKey === 'eingang')!.configuration.identities = literal([identity()]);
            formRequest(model);
        }};
}
