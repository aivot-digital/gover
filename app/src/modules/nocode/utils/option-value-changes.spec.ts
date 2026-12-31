import {describe, expect, it} from 'vitest';
import {ConditionOperator} from '../../../data/condition-operator';
import {ConditionSetOperator} from '../../../data/condition-set-operator';
import {ElementType} from '../../../data/element-type/element-type';
import {NoCodeDataType} from '../../../data/no-code-data-type';
import {type AnyElement} from '../../../models/elements/any-element';
import {type AnyFormElement} from '../../../models/elements/form/any-form-element';
import {OptionsSourceType} from '../../../models/elements/form/input/options-source-type';
import {type SelectFieldElement} from '../../../models/elements/form/input/select-field-element';
import {type NoCodeOperand} from '../../../models/functions/no-code-expression';
import {generateElementWithDefaultValues} from '../../../utils/generate-element-with-default-values';
import {findOptionValueChanges, type OptionValueChanges, replaceOptionValues} from './option-value-changes';

/** Options are written as "label|value". */
function select(options: string[], overrides: Partial<SelectFieldElement> = {}): SelectFieldElement {
    return {
        ...generateElementWithDefaultValues(ElementType.Select),
        id: 'breed',
        options: options.map((option) => {
            const [label, value] = option.split('|');
            return {label, value};
        }),
        ...overrides,
    };
}

const reference = (elementId: string): NoCodeOperand => ({type: 'NoCodeReference', elementId});
const fixed = (value: string): NoCodeOperand => ({type: 'NoCodeStaticValue', value});
const call = (operatorIdentifier: string, ...operands: NoCodeOperand[]): NoCodeOperand => ({
    type: 'NoCodeExpression',
    operatorIdentifier,
    operands,
});
const expression = (...operands: NoCodeOperand[]) => call('equals', ...operands);

describe('findOptionValueChanges', () => {
    it.each<[string, string[], string[], Record<string, string>]>([
        ['a changed value', ['Hund|hund', 'Sonstiges|sonstiges'], ['Hund|hund', 'Sonstiges|sonstige'], {sonstiges: 'sonstige'}],
        ['a changed label', ['Hund|hund'], ['Hunde|hund'], {}],
        ['a changed label and value before an added option', ['Hund|hund', 'Sonstiges|sonstiges'], ['Hund|hund', 'Sonstige|sonstige', 'Vogel|vogel'], {sonstiges: 'sonstige'}],
        ['a changed label and value after a deleted option', ['A|a', 'B|b', 'C|c'], ['B|b', 'D|d'], {c: 'd'}],
        ['shifted values', ['Klein|1', 'Mittel|2', 'Groß|3'], ['Klein|0', 'Mittel|1', 'Groß|2'], {1: '0', 2: '1', 3: '2'}],
        ['swapped values', ['A|1', 'B|2'], ['A|2', 'B|1'], {1: '2', 2: '1'}],
        ['shifted labels', ['2024|laufend', '2025|folgend'], ['2025|laufend', '2026|folgend'], {}],
        ['shifted labels with added options', ['2024|laufend', '2025|folgend'], ['2025|laufend', '2026|folgend', '2024|vergangen'], {}],
        ['changed values of options with the same label', ['A|1', 'A|2'], ['A|3', 'A|4'], {1: '3', 2: '4'}],
        ['reordered options', ['A|a', 'B|b'], ['B|b', 'A|a'], {}],
        ['a deleted and an added option', ['A|a', 'B|b', 'C|c'], ['B|b', 'C|c', 'D|d'], {}],
        ['an ambiguous replacement', ['A|a', 'B|b', 'C|c'], ['D|d', 'C|c'], {}],
        ['unchanged options with the same label', ['A|1', 'A|2'], ['A|1', 'A|2'], {}],
        ['a corrected duplicate value', ['A|a', 'B|a'], ['A|a', 'B|b'], {}],
        ['a value that another option already has', ['A|a', 'B|b'], ['A|a', 'B|a'], {}],
        ['the same new value for two options', ['A|a', 'B|b', 'C|c'], ['A|x', 'B|x', 'C|d'], {c: 'd'}],
        ['two new values for a duplicate value', ['A|a', 'B|a'], ['A|x', 'B|y'], {}],
        ['a duplicate value of a deleted option', ['A|a', 'B|a'], ['B|b'], {}],
        ['a value that another option gives up', ['A|a', 'B|b'], ['A|b', 'B|c'], {a: 'b', b: 'c'}],
        ['an emptied value', ['A|a'], ['A|'], {}],
        ['a value that differed only in case from another option', ['A|ja', 'B|Ja'], ['A|nein', 'B|Ja'], {}],
        ['a value that differs only in case from another option', ['A|a', 'B|Ja'], ['A|ja', 'B|Ja'], {}],
        ['a value with changed case', ['A|Ja'], ['A|ja'], {Ja: 'ja'}],
    ])('detects %s', (_, before, after, expected) => {
        const changes = findOptionValueChanges(select(before), select(after));

        expect(Object.fromEntries(changes.get('breed') ?? [])).toEqual(expected);
    });

    it('compares the suggestions of a chip input', () => {
        const chips = (suggestions: string[]) => ({
            ...generateElementWithDefaultValues(ElementType.ChipInput),
            id: 'chips',
            suggestions,
        } as AnyElement);

        expect(findOptionValueChanges(chips(['Hund', 'Kaze']), chips(['Hund', 'Katze'])).get('chips')).toEqual(new Map([['Kaze', 'Katze']]));
    });

    it('ignores options replaced by a code list', () => {
        const codeList = select(['A|a'], {optionsSource: OptionsSourceType.CodeList});

        expect(findOptionValueChanges(select(['A|a']), codeList).size).toBe(0);
    });
});

describe('replaceOptionValues', () => {
    const changes = new Map([['breed', new Map([['sonstiges', 'sonstige'], ['1', '2'], ['2', '3']])]]);

    function replace(noCode: NoCodeOperand, newValues?: Record<string, string>) {
        const element = {
            ...generateElementWithDefaultValues(ElementType.Text),
            id: 'details',
            visibility: {type: 'NoCode', noCode},
        } as AnyFormElement;
        const {tree, affected} = replaceOptionValues(element, newValues == null ? changes : new Map([['breed', new Map(Object.entries(newValues))]]));
        return {noCode: tree.visibility?.noCode, affected: affected.map(({element: {id}}) => id)};
    }

    it.each<[string, NoCodeOperand, NoCodeOperand]>([
        ['next to the reference', expression(reference('breed'), fixed('sonstiges')), expression(reference('breed'), fixed('sonstige'))],
        ['in a nested expression', call('not', expression(fixed('sonstiges'), reference('breed'))), call('not', expression(fixed('sonstige'), reference('breed')))],
        ['in a fixed list', expression(reference('breed'), fixed('["hund", "sonstiges"]')), expression(reference('breed'), fixed('["hund", "sonstige"]'))],
        ['only once for shifted values', call('list-overlaps', reference('breed'), fixed('["1","2"]')), call('list-overlaps', reference('breed'), fixed('["2","3"]'))],
    ])('replaces values %s', (_, noCode, expected) => {
        expect(replace(noCode)).toEqual({noCode: expected, affected: ['details']});
    });

    it.each<[string, string, string]>([
        ['equals', 'sonstiges', 'sonstige'],
        ['not-equals', 'sonstiges', 'sonstige'],
        ['text-equals-ignore-case', 'Sonstiges', 'sonstige'],
        ['list-contains', 'sonstiges', 'sonstige'],
        ['list-count', 'sonstiges', 'sonstige'],
        ['list-contains-all', '["sonstiges"]', '["sonstige"]'],
        ['list-overlaps', '["sonstiges"]', '["sonstige"]'],
        ['list-intersection', '["sonstiges"]', '["sonstige"]'],
    ])('replaces the value checked by %s', (operator, value, expected) => {
        expect(replace(call(operator, reference('breed'), fixed(value))).noCode).toEqual(call(operator, reference('breed'), fixed(expected)));
    });

    it.each<[string, NoCodeOperand]>([
        ['the position of a list entry', call('list-get', reference('breed'), fixed('1'))],
        ['the threshold of a number comparison', call('greater-than', reference('breed'), fixed('1'))],
        ['the number of matches', expression(call('list-count', reference('breed'), fixed('hund')), fixed('1'))],
        ['the length of a list', expression(call('list-length', reference('breed')), fixed('1'))],
        ['a factor', call('multiply', reference('breed'), fixed('1'))],
        ['a result', call('if', call('is-defined', reference('breed')), reference('breed'), fixed('1'))],
        ['a part of a text', call('text-contains', reference('breed'), fixed('1'))],
        ['a value added to a list', call('list-concat', reference('breed'), fixed('["1"]'))],
        ['the name of a field', call('list-select', reference('breed'), fixed('1'))],
        ['a list at the position of a single value', call('list-contains', reference('breed'), fixed('["1"]'))],
    ])('keeps %s that looks like an option value', (_, noCode) => {
        expect(replace(noCode)).toEqual({noCode, affected: []});
    });

    it.each(['equals', 'not-equals', 'list-contains', 'list-count', 'list-contains-all', 'list-overlaps', 'list-intersection'])('only changes the text of the replaced entries in a fixed list of %s', (operator) => {
        const list = (entry: string) => fixed(`[ ${entry},1234567890123456789, 1.0,1e3, null,"\\u0068und" ]`);

        expect(replace(call(operator, list('"sonstiges"'), reference('breed'))).noCode).toEqual(call(operator, list('"sonstige"'), reference('breed')));
    });

    it.each(['list-contains', 'list-count', 'list-contains-all', 'list-overlaps', 'list-intersection'])('keeps numbers and booleans in a fixed list of %s, because they can equal several options', (operator) => {
        // The number 1 also equals the option "01". Some of the functions also treat true like the option "wahr".
        const noCode = call(operator, fixed('[1,true]'), reference('breed'));

        expect(replace(noCode, {1: '20', true: 'ja'})).toEqual({noCode, affected: []});
    });

    it('replaces entries with special characters in a fixed list', () => {
        const noCode = (entry: string) => call('list-contains', fixed(`["a\\"b", ${entry}]`), reference('breed'));

        expect(replace(noCode('"C:\\\\"'), {'C:\\': '$& "neu"'}).noCode).toEqual(noCode('"$& \\"neu\\""'));
    });

    it.each<[string, NoCodeOperand]>([
        ['compared with another element', expression(reference('other'), fixed('sonstiges'))],
        ['outside the expression with the reference', expression(expression(reference('breed'), fixed('hund')), fixed('sonstiges'))],
        ['containing the value as part of a text', expression(reference('breed'), fixed('[sonstiges'))],
        ['in a nested list', call('list-overlaps', reference('breed'), fixed('[["sonstiges"]]'))],
        ['in an object', call('list-overlaps', reference('breed'), fixed('{"sonstiges":1}'))],
    ])('keeps values %s', (_, noCode) => {
        expect(replace(noCode)).toEqual({noCode, affected: []});
    });

    it('replaces values in legacy rules', () => {
        const conditionSet = (value: string) => ({
            operator: ConditionSetOperator.All,
            conditions: [{operator: ConditionOperator.Equals, reference: 'other', value: 'sonstiges'}],
            conditionsSets: [{
                operator: ConditionSetOperator.Any,
                conditions: [{operator: ConditionOperator.Equals, reference: 'breed', value}],
            }],
        });
        const element = {
            ...generateElementWithDefaultValues(ElementType.Text),
            id: 'details',
            visibility: {type: 'ConditionSet', conditionSet: conditionSet('sonstiges')},
        } as unknown as AnyFormElement;

        const {tree, affected} = replaceOptionValues(element, changes);

        expect(tree.visibility?.conditionSet).toEqual(conditionSet('sonstige'));
        expect(affected).toHaveLength(1);
    });

    it.each([
        ['of another kind of condition', {operator: ConditionOperator.ReplicatingListLengthEquals}],
        ['that are unused because two elements are compared', {operator: ConditionOperator.Equals, target: 'other'}],
    ])('keeps values in legacy rules %s', (_, condition) => {
        const element = {
            ...generateElementWithDefaultValues(ElementType.Text),
            visibility: {type: 'ConditionSet', conditionSet: {operator: ConditionSetOperator.All, conditions: [{...condition, reference: 'breed', value: '1'}]}},
        } as unknown as AnyFormElement;

        expect(replaceOptionValues(element, changes)).toEqual({tree: element, affected: []});
    });

    // Element IDs, metadata identifiers and data keys are chosen freely, so they can equal the name of a property.
    it.each<[string, OptionValueChanges]>([['unchanged', new Map()], ['changed', changes]])('leaves test data and identity mappings as they are when option values are %s', (_, currentChanges) => {
        const element = (value: string) => ({
            ...generateElementWithDefaultValues(ElementType.Text),
            id: 'details',
            metadata: {identityMappings: {conditions: 'givenName'}},
            visibility: {
                type: 'NoCode',
                noCode: {
                    ...expression(reference('breed'), fixed(value)),
                    editorMetadata: {
                        notes: 'Hinweis',
                        testData: {
                            version: 1,
                            elementValues: {conditions: {text: 'sonstiges', type: NoCodeDataType.String, mode: 'value'}},
                            sourceValues: {processData: {values: {conditions: {text: 'sonstiges', type: NoCodeDataType.String, mode: 'value'}}}},
                            visibility: {conditions: 'true'},
                        },
                    },
                },
            },
        } as unknown as AnyFormElement);

        const {tree, affected} = replaceOptionValues(element('sonstiges'), currentChanges);

        expect(tree).toEqual(element(currentChanges.size > 0 ? 'sonstige' : 'sonstiges'));
        expect(affected).toHaveLength(currentChanges.size);
    });

    it('covers all functions of nested elements without changing the original tree', () => {
        const rule = expression(reference('breed'), fixed('sonstiges'));
        const field = {
            ...generateElementWithDefaultValues(ElementType.Text),
            id: 'field',
            validation: {type: 'NoCode', noCodeList: [{message: 'Fehler', noCode: rule}]},
            value: {type: 'NoCode', noCode: rule},
        } as unknown as AnyFormElement;
        const group = {...generateElementWithDefaultValues(ElementType.GroupLayout), id: 'group', children: [field]};
        const original = structuredClone(group);

        const {tree, affected} = replaceOptionValues(group, changes);

        const expected = expression(reference('breed'), fixed('sonstige'));
        expect(tree.children[0]).toMatchObject({validation: {noCodeList: [{noCode: expected}]}, value: {noCode: expected}});
        expect(affected.map(({element}) => element.id)).toEqual(['field']);
        expect(group).toEqual(original);
    });

    describe('in group values', () => {
        /** Options are written as "label|value|group". */
        const dependent = (options: string[], overrides: Partial<SelectFieldElement> = {}) => ({
            ...generateElementWithDefaultValues(ElementType.Select),
            id: 'dependent',
            dependsOnSelectFieldId: 'breed',
            options: options.map((option) => {
                const [label, value, group] = option.split('|');
                return {label, value, group};
            }),
            ...overrides,
        } as SelectFieldElement);

        it('replaces the changed values of the controlling select', () => {
            const {tree, affected} = replaceOptionValues(dependent(['A|sonstiges|sonstiges', 'B|b|1', 'C|c|', 'D|d|hund']), changes);

            expect(tree).toEqual(dependent(['A|sonstiges|sonstige', 'B|b|2', 'C|c|', 'D|d|hund']));
            expect(affected).toEqual([{element: tree, inNoCode: false, inGroupValues: true}]);
        });

        it.each<[string, Partial<SelectFieldElement>]>([
            ['of a select that depends on another element', {dependsOnSelectFieldId: 'other'}],
            ['of a select without a controlling select', {dependsOnSelectFieldId: undefined}],
            ['that a code list replaces', {optionsSource: OptionsSourceType.CodeList}],
        ])('keeps values %s', (_, overrides) => {
            const element = dependent(['A|a|sonstiges'], overrides);

            expect(replaceOptionValues(element, changes)).toEqual({tree: element, affected: []});
        });
    });
});
