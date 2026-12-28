import {ElementType} from '../../../data/element-type/element-type';
import {type AnyElement} from '../../../models/elements/any-element';
import {OptionsSourceType} from '../../../models/elements/form/input/options-source-type';
import {type NoCodeParameterOption} from '../../../models/dtos/no-code-operator-details-dto';
import {isNoCodeExpression, isNoCodeReference, isNoCodeStaticValue} from '../../../models/functions/no-code-expression';
import {type ConditionSet} from '../../../models/functions/conditions/condition-set';
import {flattenElements} from '../../../utils/flatten-elements';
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
        const pairs = matchOptions(getReferencedElementOptions(previous, new Map()), getReferencedElementOptions(element, new Map()));
        // After correcting a duplicate, the other option still has the value and its usages remain valid.
        const isKept = (value: string) => pairs.some(([from, to]) => from.value === value && to.value === value);
        const changes = pairs.filter(([from, to]) => from.value !== '' && to.value !== '' && !isKept(from.value));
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

/** An element that still used the old values. */
export interface OptionValueUsage {
    element: AnyElement;
    inNoCode: boolean;
    inGroupValues: boolean;
}

/**
 * Replaces the values in No-Code and in the group values of dependent selects.
 * A fixed value in No-Code belongs to an option if it stands next to a reference to its element.
 * shortcut: parameter types are ignored, so a list position "1" also counts as the option value "1". Check the operator
 * signatures as the suggestions of the editor do if that causes wrong offers.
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
    const update = (target: {value?: string | null}, newValues: Map<string, string> | undefined) => {
        const value = replaceFixedValue(target.value, newValues ?? new Map());
        if (value === target.value) return;
        target.value = value;
        replaced = true;
    };
    if (isNoCodeExpression(node)) {
        const operands = node.operands ?? [];
        const newValues = new Map(operands.filter(isNoCodeReference).flatMap(({elementId}) => [...changes.get(elementId ?? '') ?? []]));
        operands.filter(isNoCodeStaticValue).forEach((operand) => update(operand, newValues));
    }
    // Legacy rules are still evaluated and can be published until Prosuna 5.1.
    (node as Partial<ConditionSet>).conditions?.forEach((condition) => update(condition, changes.get(condition.reference)));
    for (const child of Object.values(node)) {
        replaced = replaceInExpressions(child, changes) || replaced;
    }
    return replaced;
}

function replaceFixedValue(value: string | null | undefined, newValues: Map<string, string>) {
    if (typeof value !== 'string') return value;
    const newValue = newValues.get(value);
    if (newValue != null || !value.trim().startsWith('[')) return newValue ?? value;
    // List functions take fixed lists as JSON text.
    try {
        const list: unknown[] = JSON.parse(value);
        return list.some((entry) => newValues.has(entry as string))
            ? JSON.stringify(list.map((entry) => newValues.get(entry as string) ?? entry))
            : value;
    } catch {
        return value;
    }
}
