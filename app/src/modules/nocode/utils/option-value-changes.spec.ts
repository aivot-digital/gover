import {describe, expect, it} from 'vitest';
import {ConditionOperator} from '../../../data/condition-operator';
import {ConditionSetOperator} from '../../../data/condition-set-operator';
import {ElementType} from '../../../data/element-type/element-type';
import {type AnyElement} from '../../../models/elements/any-element';
import {type AnyFormElement} from '../../../models/elements/form/any-form-element';
import {OptionsSourceType} from '../../../models/elements/form/input/options-source-type';
import {type SelectFieldElement} from '../../../models/elements/form/input/select-field-element';
import {type NoCodeOperand} from '../../../models/functions/no-code-expression';
import {generateElementWithDefaultValues} from '../../../utils/generate-element-with-default-values';
import {findOptionValueChanges, replaceOptionValues} from './option-value-changes';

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
const expression = (...operands: NoCodeOperand[]): NoCodeOperand => ({
    type: 'NoCodeExpression',
    operatorIdentifier: 'equals',
    operands,
});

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
        ['an emptied value', ['A|a'], ['A|'], {}],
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

    function replace(noCode: NoCodeOperand) {
        const element = {
            ...generateElementWithDefaultValues(ElementType.Text),
            id: 'details',
            visibility: {type: 'NoCode', noCode},
        } as AnyFormElement;
        const {tree, affected} = replaceOptionValues(element, changes);
        return {noCode: tree.visibility?.noCode, affected: affected.map(({element: {id}}) => id)};
    }

    it.each<[string, NoCodeOperand, NoCodeOperand]>([
        ['next to the reference', expression(reference('breed'), fixed('sonstiges')), expression(reference('breed'), fixed('sonstige'))],
        ['in a nested expression', expression(expression(fixed('sonstiges'), reference('breed'))), expression(expression(fixed('sonstige'), reference('breed')))],
        ['in a fixed list', expression(reference('breed'), fixed('["hund", "sonstiges"]')), expression(reference('breed'), fixed('["hund","sonstige"]'))],
        ['only once for shifted values', expression(reference('breed'), fixed('1'), fixed('2')), expression(reference('breed'), fixed('2'), fixed('3'))],
    ])('replaces values %s', (_, noCode, expected) => {
        expect(replace(noCode)).toEqual({noCode: expected, affected: ['details']});
    });

    it.each<[string, NoCodeOperand]>([
        ['compared with another element', expression(reference('other'), fixed('sonstiges'))],
        ['outside the expression with the reference', expression(expression(reference('breed'), fixed('hund')), fixed('sonstiges'))],
        ['containing the value as part of a text', expression(reference('breed'), fixed('[sonstiges'))],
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
