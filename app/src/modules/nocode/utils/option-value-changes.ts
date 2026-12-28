import {ConditionOperator} from '../../../data/condition-operator';
import {ElementType} from '../../../data/element-type/element-type';
import {type AnyElement} from '../../../models/elements/any-element';
import {OptionsSourceType} from '../../../models/elements/form/input/options-source-type';
import {type NoCodeParameterOption} from '../../../models/dtos/no-code-operator-details-dto';
import {isNoCodeExpression, isNoCodeReference, isNoCodeStaticValue} from '../../../models/functions/no-code-expression';
import {type ConditionSet} from '../../../models/functions/conditions/condition-set';
import {flattenElements} from '../../../utils/flatten-elements';
import {isNoCodeDecimalLiteral} from './no-code-number-validation';
import {getReferencedElementOptions} from './no-code-options';

/** The new value for each changed option value, by the ID of the element with the options. */
export type OptionValueChanges = Map<string, Map<string, string>>;

/** Only manually entered options can be compared, because the values of a code list are not part of the elements. */
export function findOptionValueChanges(before: AnyElement, after: AnyElement): OptionValueChanges {
    const previousElements = new Map(flattenElements(before).map((element) => [element.id, element]));
    const result: OptionValueChanges = new Map();
    for (const element of flattenElements(after)) {
        const previous = previousElements.get(element.id);
        if (previous == null || previous === element) continue;
        const previousOptions = getReferencedElementOptions(previous, new Map());
        const options = getReferencedElementOptions(element, new Map());
        // Usages do not tell which of two options with the same value they mean, neither before nor after the change.
        const isUnique = (value: string, among: NoCodeParameterOption[]) => among.filter((option) => option.value === value).length === 1;
        const changes = matchOptions(previousOptions, options).filter(([from, to]) => from.value !== to.value &&
            from.value !== '' && to.value !== '' && isUnique(from.value, previousOptions) && isUnique(to.value, options));
        if (changes.length > 0) result.set(element.id, new Map(changes.map(([from, to]) => [from.value, to.value])));
    }
    return result;
}

/** Options have no ID, so each new option is matched to one old option. The most reliable signs of a match come first. */
function matchOptions(before: NoCodeParameterOption[], after: NoCodeParameterOption[]): [NoCodeParameterOption, NoCodeParameterOption][] {
    const sameLabel = (from: NoCodeParameterOption, to: NoCodeParameterOption) => from.label === to.label;
    const sameValue = (from: NoCodeParameterOption, to: NoCodeParameterOption) => from.value === to.value;
    const signs: ((from: NoCodeParameterOption, to: NoCodeParameterOption) => boolean)[] = [
        (from, to) => sameLabel(from, to) && sameValue(from, to),
        // The table appends new options, so the others keep their position unless one was deleted.
        (from, to) => after.length >= before.length && before.indexOf(from) === after.indexOf(to) && (sameLabel(from, to) || sameValue(from, to)),
        sameLabel,
        sameValue,
    ];
    const origins = new Map<NoCodeParameterOption, NoCodeParameterOption>();
    const matched = new Set<NoCodeParameterOption>();
    for (const isMatch of signs) {
        for (const option of after) {
            const origin = origins.has(option) ? undefined : before.find((candidate) => !matched.has(candidate) && isMatch(candidate, option));
            if (origin == null) continue;
            origins.set(option, origin);
            matched.add(origin);
        }
    }
    const pairs = [...origins].map(([option, origin]): [NoCodeParameterOption, NoCodeParameterOption] => [origin, option]);

    // With a new label and a new value, an option is recognized by the option before it.
    const added = groupByPrecedingOption(after, (option) => origins.get(option));
    for (const [preceding, removed] of groupByPrecedingOption(before, (option) => matched.has(option) ? option : undefined)) {
        // New options are appended, so the first ones took the places. With fewer new options, the pairs would be a guess.
        const replacements = added.get(preceding) ?? [];
        if (replacements.length >= removed.length) removed.forEach((option, index) => pairs.push([option, replacements[index]]));
    }
    return pairs;
}

function groupByPrecedingOption(options: NoCodeParameterOption[], findMatched: (option: NoCodeParameterOption) => NoCodeParameterOption | undefined) {
    const groups = new Map<NoCodeParameterOption | undefined, NoCodeParameterOption[]>();
    let preceding: NoCodeParameterOption | undefined;
    for (const option of options) {
        const matched = findMatched(option);
        if (matched != null) preceding = matched;
        else groups.set(preceding, [...groups.get(preceding) ?? [], option]);
    }
    return groups;
}

type FixedValueUpdate = (value: string, newValues: Map<string, string>) => string;

const updateValue: FixedValueUpdate = (value, newValues) => newValues.get(value) ?? value;

const updateValueIgnoringCase: FixedValueUpdate = (value, newValues) =>
    [...newValues].find(([optionValue]) => optionValue.toLowerCase() === value.toLowerCase())?.[1] ?? value;

/** Fixed lists are JSON text. */
const updateList = (isEqual: (entry: unknown, optionValue: string) => boolean): FixedValueUpdate => (value, newValues) => {
    if (!value.trim().startsWith('[')) return value;
    try {
        const list: unknown[] = JSON.parse(value);
        const updated = list.map((entry) => [...newValues].find(([optionValue]) => isEqual(entry, optionValue))?.[1] ?? entry);
        return updated.some((entry, index) => entry !== list[index]) ? JSON.stringify(updated) : value;
    } catch {
        return value;
    }
};

/** Mirrors isEqualToReference of the backend, where a number or boolean in a list also equals its text. */
const updateListEntries = updateList((entry, optionValue) => {
    if (typeof entry !== 'number') return entry === optionValue || typeof entry === 'boolean' && String(entry) === optionValue;
    const text = optionValue.trim().replace(/^([+-]?\d+),(\d+)$/, '$1.$2');
    return isNoCodeDecimalLiteral(text) && Number(text) === entry;
});

/** Whole lists are only equal if their entries have the same type. */
const updateValueOrList: FixedValueUpdate = (value, newValues) =>
    newValues.get(value) ?? updateList((entry, optionValue) => entry === optionValue)(value, newValues);

/**
 * The functions that check for a whole option value, with the kind of fixed value at each position. All other functions
 * are left out, because a fixed value there can also be a position, a number, a result or a part of a text.
 */
const VALUE_CHECKS: Record<string, [FixedValueUpdate, FixedValueUpdate]> = {
    'equals': [updateValueOrList, updateValueOrList],
    'not-equals': [updateValueOrList, updateValueOrList],
    'text-equals-ignore-case': [updateValueIgnoringCase, updateValueIgnoringCase],
    'list-contains': [updateListEntries, updateValue],
    'list-count': [updateListEntries, updateValue],
    'list-contains-all': [updateListEntries, updateListEntries],
    'list-overlaps': [updateListEntries, updateListEntries],
    'list-intersection': [updateListEntries, updateListEntries],
};

/** The conditions of legacy rules that compare with an option value. Select and list fields support no others with a value. */
const LEGACY_VALUE_CHECKS = [ConditionOperator.Equals, ConditionOperator.NotEquals, ConditionOperator.Includes, ConditionOperator.NotIncludes];

/** An element that still used the old values. */
export interface OptionValueUsage {
    element: AnyElement;
    inNoCode: boolean;
    inGroupValues: boolean;
}

/**
 * Replaces the values in No-Code and in the group values of dependent selects.
 * A fixed value in No-Code belongs to an option if a function compares it with a reference to the element of the option.
 */
export function replaceOptionValues<T extends AnyElement>(root: T, changes: OptionValueChanges): {tree: T; affected: OptionValueUsage[]} {
    const tree = structuredClone(root);
    const affected = flattenElements(tree)
        .map((element) => ({
            element,
            inNoCode: replaceInExpressions({...element, children: undefined}, changes),
            inGroupValues: replaceInGroupValues(element, changes),
        }))
        .filter(({inNoCode, inGroupValues}) => inNoCode || inGroupValues);
    return {tree, affected};
}

/** Changes the group values in place and returns whether one was replaced. Those of a code list are not part of the element. */
function replaceInGroupValues(element: AnyElement, changes: OptionValueChanges): boolean {
    if (element.type !== ElementType.Select || (element.optionsSource ?? OptionsSourceType.Manual) !== OptionsSourceType.Manual) return false;
    const newValues = changes.get(element.dependsOnSelectFieldId ?? '');
    let replaced = false;
    for (const option of element.options ?? []) {
        if (typeof option === 'string') continue;
        const group = newValues?.get(option.group ?? '');
        if (group == null) continue;
        option.group = group;
        replaced = true;
    }
    return replaced;
}

/** Changes the expressions in place and returns whether a value was replaced. */
function replaceInExpressions(node: unknown, changes: OptionValueChanges): boolean {
    if (node == null || typeof node !== 'object') return false;
    let replaced = false;
    const update = (target: {value?: string | null}, newValues: Map<string, string> | undefined, updateFixed: FixedValueUpdate) => {
        if (typeof target.value !== 'string' || newValues == null) return;
        const value = updateFixed(target.value, newValues);
        if (value === target.value) return;
        target.value = value;
        replaced = true;
    };
    if (isNoCodeExpression(node)) {
        const operands = node.operands ?? [];
        const newValues = new Map(operands.filter(isNoCodeReference).flatMap(({elementId}) => [...changes.get(elementId ?? '') ?? []]));
        VALUE_CHECKS[node.operatorIdentifier ?? '']?.forEach((updateFixed, position) => {
            const operand = operands[position];
            if (isNoCodeStaticValue(operand)) update(operand, newValues, updateFixed);
        });
    }
    // Legacy rules are still evaluated and can be published until Prosuna 5.1.
    (node as Partial<ConditionSet>).conditions?.forEach((condition) => {
        if (condition.target == null && condition.operator != null && LEGACY_VALUE_CHECKS.includes(condition.operator)) {
            update(condition, changes.get(condition.reference), updateValue);
        }
    });
    for (const child of Object.values(node)) {
        replaced = replaceInExpressions(child, changes) || replaced;
    }
    return replaced;
}
