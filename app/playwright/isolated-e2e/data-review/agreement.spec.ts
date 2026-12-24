import {type Route} from '@playwright/test';
import {expect} from '@playwright/test';
import {test} from '../../fixtures/data-review';
import {agreeName, change, feedback, rating, requestField, sendCorrection, textInput} from '../../pages/review';

/** Alter the real authenticated browser submission to exercise the backend authorization boundary. */
async function forgeSettledField(route: Route, event: string, actor: 'staff' | 'participant', onForged: () => void): Promise<void> {
    const request = route.request();
    if (request.method() !== 'PUT' || new URL(request.url()).searchParams.get('event') !== event) {
        await route.continue();
        return;
    }
    const headers = await request.allHeaders();
    const bytes = request.postDataBuffer();
    if (bytes == null) {
        throw new Error('Expected the browser to send multipart task input');
    }
    const inputsForm = await new Response(Uint8Array.from(bytes), {
        headers: {'content-type': headers['content-type']},
    }).formData();
    const inputs = JSON.parse(String(inputsForm.get('inputs')));
    inputs.name = {type: 'Literal', value: 'Unzulässige Änderung'};
    // Staff leave the agreed rating in place. Participants try to change a field outside the request.
    if (actor === 'participant') {
        inputs['data-review-choice-name'] = {type: 'Literal', value: 'changed'};
        inputs['data-review-note-name'] = {type: 'Literal', value: 'Erneute Änderung'};
    }
    inputsForm.set('inputs', JSON.stringify(inputs));
    const encoded = new Response(inputsForm);
    headers['content-type'] = encoded.headers.get('content-type')!;
    delete headers['content-length'];
    onForged();
    await route.continue({headers, postData: Buffer.from(await encoded.arrayBuffer())});
}

for (const actor of ['staff', 'participant'] as const) {
    test(`backend protects an agreed value in a ${actor} submission without permission to edit it`, {tag: ['@requires-auth', '@writes', '@isolated', '@fault-injection', '@mailpit']}, async ({review}) => {
        const run = await review.start({staffCorrections: 'agree', editableFields: 'marked'});
        await agreeName(run);
        await expect(rating(run.staff, 'Name', 'Geeint')).toBeVisible();
        await expect(textInput(run.staff, 'Name')).toBeDisabled();
        await requestField(run.staff, 'Ort', 'Bitte den Ort prüfen');
        const event = actor === 'staff' ? 'request-correction' : 'submit';
        const page = actor === 'staff' ? run.staff : await sendCorrection(run);
        if (actor === 'participant') {
            await expect(feedback(page, 'Name')).toHaveCount(0);
            await change(page, 'Ort', 'Neustadt');
        }
        const prior = await run.task();
        const pattern = /\/api\/(?:public\/)?processes\/[^/]+\/tasks\/[^/]+\//;
        let forged = false;
        await page.route(pattern, route => forgeSettledField(route, event, actor, () => {forged = true;}));
        const response = page.waitForResponse(candidate => candidate.request().method() === 'PUT' && new URL(candidate.url()).searchParams.get('event') === event);
        await page.getByRole('button', {name: actor === 'staff' ? 'Korrektur anfordern' : 'Korrektur übermitteln', exact: true}).click();
        const result = await response;
        expect(forged).toBe(true);
        if (result.ok()) {
            await run.waitForStatus(actor === 'staff' ? 'AwaitingCustomer' : 'AwaitingStaff');
        } else {
            expect([400, 403, 409, 422]).toContain(result.status());
        }
        const task = await run.task();
        expect(task.nodeData.unmapped).toMatchObject({name: 'Ida Beispiel'});
        const before = prior.nodeData.history as Array<{elementId: string}>;
        const after = task.nodeData.history as Array<{elementId: string}>;
        expect(after.filter(entry => entry.elementId === 'name')).toEqual(before.filter(entry => entry.elementId === 'name'));
        if (!result.ok()) {
            expect(task.status).toBe(prior.status);
            expect(task.nodeData.history).toEqual(prior.nodeData.history);
        }
    });
}
