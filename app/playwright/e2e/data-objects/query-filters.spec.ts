import {expect} from '@playwright/test';
import {test, type AssignmentFixture} from '../../fixtures/administration';
import type {DataModel} from '../../fixtures/data-objects';
import {cities} from '../../fixtures/data-object-scripts';

type Field = {path?: string; operator?: string; value?: string};
const query = (fields: Field[]) => fields.flatMap((field, index) => Object.entries(field)
    .map(([name, value]) => `${encodeURIComponent(`dataFields[${index}].${name}`)}=${encodeURIComponent(value)}`)).join('&');
const filtered = (fixture: AssignmentFixture, model: DataModel, fields: Field[]) =>
    fixture.api.response('GET', `/api/data-objects/${model.key}/items/?page=0&size=100&${query(fields)}`);
const idsOf = async (response: Awaited<ReturnType<typeof filtered>>) => {
    expect(response.status()).toBe(200);
    return (await response.json() as {content: {id: string}[]}).content.map(item => item.id).sort();
};

const withoutOperator = 'Der Feldfilter für „bezeichnung“ enthält keinen Vergleich. Unterstützt werden „eq“ und „ne“.';
const withoutValue = 'Der Feldfilter für „bezeichnung“ enthält keinen Vergleichswert. Eine Suche nach leeren Feldern wird nicht unterstützt.';

test('object queries distinguish equality and inequality and reject unknown comparisons', {tag: ['@requires-auth', '@writes']}, async ({fixture}) => {
    await test.step('Compare equal, unequal and unfiltered results and check the rejection of “equals”', async () => {
        const {model, muster, beispiel, all} = await cities(fixture);

        expect(await idsOf(await filtered(fixture, model, [{path: 'bezeichnung', operator: 'eq', value: 'Musterstadt'}]))).toEqual(muster);
        expect(await idsOf(await filtered(fixture, model, [{path: 'bezeichnung', operator: 'ne', value: 'Musterstadt'}]))).toEqual([beispiel]);
        expect(await idsOf(await fixture.api.response('GET', `/api/data-objects/${model.key}/items/?page=0&size=100`))).toEqual(all);

        // The typo of the finding: "equals" instead of "eq" used to return all data objects.
        const typo = await filtered(fixture, model, [{path: 'bezeichnung', operator: 'equals', value: 'Musterstadt'}]);
        expect(typo.status()).toBe(400);
        expect((await typo.json()).message).toBe('Der Feldfilter für „bezeichnung“ verwendet den unbekannten Vergleich „equals“. Unterstützt werden „eq“ und „ne“.');
    });
});

test('object queries reject missing fields and invalid comparisons even alongside valid filters', {tag: ['@requires-auth', '@writes']}, async ({fixture}) => {
    await test.step('Try incomplete and conflicting field filters and check the response for each one', async () => {
        const {model} = await cities(fixture);
        const rejected = async (fields: Field[], message: string | RegExp) => {
            const response = await filtered(fixture, model, fields);
            expect(response.status(), JSON.stringify(fields)).toBe(400);
            const body = await response.json() as {message: string};
            if (typeof message === 'string') expect(body.message).toBe(message);
            else expect(body.message).toMatch(message);
        };

        await rejected([{operator: 'eq', value: 'Musterstadt'}], 'Ein Feldfilter für Datenobjekte enthält keinen Feldpfad.');
        await rejected([{path: ' ', operator: 'eq', value: 'Musterstadt'}], 'Ein Feldfilter für Datenobjekte enthält keinen Feldpfad.');
        await rejected([{path: 'bezeichnung', operator: 'eq'}], withoutValue);
        await rejected([{path: 'bezeichnung', value: 'Musterstadt'}], withoutOperator);
        await rejected([{path: 'bezeichnung', operator: 'EQ', value: 'Musterstadt'}], /unbekannten Vergleich „EQ“/);
        // One valid filter does not make up for an invalid one next to it.
        await rejected([{path: 'bezeichnung', operator: 'eq', value: 'Musterstadt'}, {path: 'bezeichnung', operator: 'equals', value: 'Musterstadt'}], /unbekannten Vergleich „equals“/);
    });
});
