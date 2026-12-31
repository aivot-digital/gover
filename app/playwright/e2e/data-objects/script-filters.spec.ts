import {expect} from '@playwright/test';
import {test} from '../../fixtures/administration';
import {cities, listInScript, type Outcome} from '../../fixtures/data-object-scripts';

// The messages of the rejections, as the interface and the script function word them.
const example = '[{path: "ort", operator: "eq", value: "Musterstadt"}]';
const noList = (received: string) => `Die Feldfilter müssen als Liste übergeben werden, zum Beispiel ${example}. Übergeben wurde: ${received}.`;
const noFieldFilter = (position: number) => `Der Feldfilter an Position ${position} muss ein Objekt mit „path“, „operator“ und „value“ sein.`;
const unknownOperator = (operator: string) => `Der Feldfilter für „bezeichnung“ verwendet den unbekannten Vergleich „${operator}“. Unterstützt werden „eq“ und „ne“.`;
const withoutOperator = 'Der Feldfilter für „bezeichnung“ enthält keinen Vergleich. Unterstützt werden „eq“ und „ne“.';
const withoutValue = 'Der Feldfilter für „bezeichnung“ enthält keinen Vergleichswert. Eine Suche nach leeren Feldern wird nicht unterstützt.';
const withoutPath = 'Ein Feldfilter für Datenobjekte enthält keinen Feldpfad.';

const rejectedWith = (result: Record<string, Outcome>) => Object.fromEntries(Object.entries(result).map(([name, outcome]) => {
    expect(outcome.treffer, `${name} returns no data objects`).toBeUndefined();
    return [name, outcome.abgelehnt];
}));

test('a script distinguishes an empty filter list from a search with no matches', {tag: ['@requires-auth', '@writes']}, async ({fixture}) => {
    await test.step('Compare equal, unequal, combined, empty and contradictory filters in the same script', async () => {
        const {model, muster, beispiel, all} = await cities(fixture);
        const key = JSON.stringify(model.key);

        const result = await listInScript(fixture, {
            gleich: `${key}, [{path: 'bezeichnung', operator: 'eq', value: 'Musterstadt'}]`,
            ungleich: `${key}, [{path: 'bezeichnung', operator: 'ne', value: 'Musterstadt'}]`,
            zweiFilter: `${key}, [{path: 'bezeichnung', operator: 'ne', value: 'Beispielstadt'}, {path: 'bezeichnung', operator: 'eq', value: 'Musterstadt'}]`,
            ohneFilter: `${key}, null`,
            leereListe: `${key}, []`,
            keinTreffer: `${key}, [{path: 'bezeichnung', operator: 'eq', value: 'Nirgendwo'}]`,
            widerspruch: `${key}, [{path: 'bezeichnung', operator: 'eq', value: 'Musterstadt'}, {path: 'bezeichnung', operator: 'eq', value: 'Beispielstadt'}]`,
        });

        expect(result.gleich).toEqual({treffer: muster});
        expect(result.ungleich).toEqual({treffer: [beispiel]});
        expect(result.zweiFilter).toEqual({treffer: muster});
        // Without a field filter the script asks for all data objects of the data model.
        expect(result.ohneFilter).toEqual({treffer: all});
        expect(result.leereListe).toEqual({treffer: all});
        // An empty list is the answer to a valid question without a match, not to a rejected one.
        expect(result.keinTreffer).toEqual({treffer: []});
        expect(result.widerspruch).toEqual({treffer: []});
    });
});

test('scripts reject incomplete or unknown comparisons instead of returning objects', {tag: ['@requires-auth', '@writes']}, async ({fixture}) => {
    await test.step('Compare the reasons for rejected comparisons, missing values and mixed filters', async () => {
        const {model} = await cities(fixture);
        const key = JSON.stringify(model.key);

        const result = await listInScript(fixture, {
            tippfehler: `${key}, [{path: 'bezeichnung', operator: 'equals', value: 'Musterstadt'}]`,
            grossgeschrieben: `${key}, [{path: 'bezeichnung', operator: 'EQ', value: 'Musterstadt'}]`,
            ohneVergleich: `${key}, [{path: 'bezeichnung', value: 'Musterstadt'}]`,
            ohneWert: `${key}, [{path: 'bezeichnung', operator: 'eq'}]`,
            // A value that is not filled in yet, for example from process data.
            wertFehlt: `${key}, [{path: 'bezeichnung', operator: 'eq', value: $.gibtEsNicht}]`,
            ohnePfad: `${key}, [{operator: 'eq', value: 'Musterstadt'}]`,
            gemischt: `${key}, [{path: 'bezeichnung', operator: 'eq', value: 'Musterstadt'}, {path: 'bezeichnung', operator: 'equals', value: 'Musterstadt'}]`,
        });

        // A rejected filter must not silently return all objects.
        expect(rejectedWith(result)).toEqual({
            tippfehler: unknownOperator('equals'),
            grossgeschrieben: unknownOperator('EQ'),
            ohneVergleich: withoutOperator,
            ohneWert: withoutValue,
            wertFehlt: withoutValue,
            ohnePfad: withoutPath,
            gemischt: unknownOperator('equals'),
        });
    });
});

test('scripts reject incorrectly structured filter arguments', {tag: ['@requires-auth', '@writes']}, async ({fixture}) => {
    await test.step('Pass a single object, other invalid types and entries with unexpected fields', async () => {
        const {model} = await cities(fixture);
        const key = JSON.stringify(model.key);
        const valid = "{path: 'bezeichnung', operator: 'eq', value: 'Musterstadt'}";

        const result = await listInScript(fixture, {
            einzelnerFilter: `${key}, ${valid}`,
            text: `${key}, 'bezeichnung=Musterstadt'`,
            zahl: `${key}, 5`,
            listeMitText: `${key}, ['bezeichnung']`,
            listeMitLeeremEintrag: `${key}, [${valid}, null]`,
            listeInListe: `${key}, [['bezeichnung', 'eq', 'Musterstadt']]`,
            andereNamen: `${key}, [{feld: 'bezeichnung', vergleich: 'eq', wert: 'Musterstadt'}]`,
            zusatzangabe: `${key}, [{path: 'bezeichnung', operator: 'eq', value: 'Musterstadt', ignoreCase: true}]`,
            pfadAlsZahl: `${key}, [{path: 5, operator: 'eq', value: 'Musterstadt'}]`,
            wertAlsListe: `${key}, [{path: 'bezeichnung', operator: 'eq', value: ['Musterstadt']}]`,
            wertAlsObjekt: `${key}, [{path: 'bezeichnung', operator: 'eq', value: {ort: 'Musterstadt'}}]`,
        });

        expect(rejectedWith(result)).toEqual({
            einzelnerFilter: noList('Object'),
            text: noList('Text'),
            zahl: noList('Zahl'),
            listeMitText: noFieldFilter(1),
            listeMitLeeremEintrag: noFieldFilter(2),
            listeInListe: noFieldFilter(1),
            andereNamen: 'Der Feldfilter an Position 1 enthält die unbekannte Angabe „feld“. Unterstützt werden „path“, „operator“ und „value“.',
            zusatzangabe: 'Der Feldfilter an Position 1 enthält die unbekannte Angabe „ignoreCase“. Unterstützt werden „path“, „operator“ und „value“.',
            pfadAlsZahl: 'Im Feldfilter an Position 1 muss „path“ ein Text sein.',
            wertAlsListe: 'Im Feldfilter an Position 1 muss „value“ ein Text, eine Zahl oder ein Wahrheitswert sein.',
            wertAlsObjekt: 'Im Feldfilter an Position 1 muss „value“ ein Text, eine Zahl oder ein Wahrheitswert sein.',
        });
    });
});

test('scripts reject missing and unknown data model keys', {tag: ['@requires-auth', '@writes']}, async ({fixture}) => {
    await test.step('Compare an existing model with unknown, empty and missing keys', async () => {
        const {model, all} = await cities(fixture);
        const key = JSON.stringify(model.key);
        const unknown = `${model.key}x`;
        const missingKey = 'Für die Abfrage von Datenobjekten muss der Schlüssel des Datenmodells übergeben werden.';

        const result = await listInScript(fixture, {
            vorhanden: `${key}, null`,
            tippfehler: `${JSON.stringify(unknown)}, null`,
            tippfehlerMitFilter: `${JSON.stringify(unknown)}, [{path: 'bezeichnung', operator: 'eq', value: 'Musterstadt'}]`,
            ohneSchluessel: 'null, null',
            leererSchluessel: "'', null",
            // A key that is read from process data which do not contain it.
            schluesselFehlt: '$.gibtEsNicht, null',
        });

        expect(result.vorhanden).toEqual({treffer: all});
        const {vorhanden: _, ...rejected} = result;
        expect(rejectedWith(rejected)).toEqual({
            tippfehler: `Es gibt kein Datenmodell mit dem Schlüssel „${unknown}“.`,
            tippfehlerMitFilter: `Es gibt kein Datenmodell mit dem Schlüssel „${unknown}“.`,
            ohneSchluessel: missingKey,
            leererSchluessel: missingKey,
            schluesselFehlt: missingKey,
        });
    });
});
