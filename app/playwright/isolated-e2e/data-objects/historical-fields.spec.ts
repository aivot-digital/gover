import {expect} from '@playwright/test';
import {test} from '../../fixtures/administration';
import {cities, listInScript} from '../../fixtures/data-object-scripts';
import {isolatedQuery as sql} from '../../fixtures/isolation';

test('scripts can still filter stored fields removed from the model', {tag: ['@requires-auth', '@writes', '@isolated', '@database']}, async ({fixture}) => {
    await test.step('Give one older object a previous field, then search for matching, absent and unknown values', async () => {
        const {model, muster} = await cities(fixture);
        const key = JSON.stringify(model.key);
        // A data object from an earlier state of the data model: it still carries a field the model no longer has.
        const [earlier] = muster;
        expect(fixture.prefix).toMatch(/^e2e-[a-f0-9]{12}$/);
        expect(model.key).toMatch(/^[a-z0-9]+$/);
        expect(earlier).toMatch(/^[a-f0-9-]{36}$/);
        expect(sql(`UPDATE data_object_items SET data = data || '{"frueher": "ja"}'::jsonb
                    WHERE schema_key = '${model.key}' AND id = '${earlier}'
                    AND EXISTS (SELECT 1 FROM data_object_schemas WHERE key = '${model.key}' AND name LIKE '${fixture.prefix} %')
                    RETURNING id`)).toBe(earlier);

        const result = await listInScript(fixture, {
            altesFeld: `${key}, [{path: 'frueher', operator: 'eq', value: 'ja'}]`,
            altesFeldOhneTreffer: `${key}, [{path: 'frueher', operator: 'eq', value: 'nein'}]`,
            unbekanntesFeld: `${key}, [{path: 'gibtesnicht', operator: 'eq', value: 'ja'}]`,
        });

        expect(result.altesFeld).toEqual({treffer: [earlier]});
        expect(result.altesFeldOhneTreffer).toEqual({treffer: []});
        // Field paths are not checked against the data model, so a path no data object carries matches nothing.
        expect(result.unbekanntesFeld).toEqual({treffer: []});
    });
});
