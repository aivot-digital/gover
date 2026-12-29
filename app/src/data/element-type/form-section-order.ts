import {ElementType} from './element-type';

const fixedPositions: Partial<Record<ElementType, number>> = {
    [ElementType.IntroductionStep]: -1,
    [ElementType.SummaryStep]: 1,
    [ElementType.SubmitStep]: 2,
};

export function isFixedFormSection(type: ElementType): boolean {
    return fixedPositions[type] != null;
}

function position(section: {type: ElementType}): number {
    return fixedPositions[section.type] ?? 0;
}

export function hasOrderedFormSections(sections: readonly {type: ElementType}[]): boolean {
    return sections.every((section, index) => index === 0 || position(sections[index - 1]) <= position(section));
}

// Stable sorting keeps authored standard sections in their relative order, including inserts and copies.
export function orderFormSections<T extends {type: ElementType}>(sections: T[]): T[] {
    return hasOrderedFormSections(sections) ? sections : [...sections].sort((a, b) => position(a) - position(b));
}

// The drop slot is indexed before removing the dragged standard section.
export function canDropFormSection(sections: readonly {type: ElementType}[], type: ElementType, index: number): boolean {
    return type === ElementType.Step &&
        (index === 0 || position(sections[index - 1]) <= 0) &&
        (index === sections.length || position(sections[index]) >= 0);
}
