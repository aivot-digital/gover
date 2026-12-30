import {orderFormSections} from '../data/element-type/form-section-order';
import {ElementType} from '../data/element-type/element-type';
import {type AnyElement} from '../models/elements/any-element';
import {type FormLayoutElement} from '../models/elements/form-layout-element';
import {isAnyElementWithChildren} from '../models/elements/any-element-with-children';
import {SelectFieldPresentation} from '../models/elements/form/input/select-field-presentation';

// Reserved persisted id. It is deliberately not a member of the active ElementType enum.
const LEGACY_RADIO_TYPE = 11;

// Jackson accepts the same persisted type IDs as numbers and as decimal strings.
function normalizeElementType<T extends AnyElement>(element: T): T {
    const rawType = element.type;
    if (typeof rawType !== 'string') return element;
    const type = Number(rawType);
    if (String(type) !== rawType || (type !== LEGACY_RADIO_TYPE && ElementType[type] == null)) return element;
    return {...element, type};
}

/** Normalize known element definitions, never arbitrary configuration or submitted data. */
export function normalizeElementDefinition<T extends AnyElement | null | undefined>(input: T): T {
    if (input == null) return input;
    const element = normalizeElementType(input);
    const type: number = element.type;
    if (type === LEGACY_RADIO_TYPE) {
        return {...element, type: ElementType.Select, presentation: SelectFieldPresentation.Radio} as T;
    }

    let normalized = element;
    if (element.type === ElementType.UiDefinitionInput && Number(element.elementType) === LEGACY_RADIO_TYPE) {
        normalized = {...element, elementType: ElementType.Select};
    }
    if (isAnyElementWithChildren(element) && element.children != null) {
        const children = element.children.map(normalizeElementDefinition);
        if (children.some((child, index) => child !== element.children![index])) {
            normalized = {...normalized, children};
        }
    }
    if (normalized.type === ElementType.FormLayout) {
        return normalizeFormSettings(normalized) as T;
    }
    return normalized;
}

function normalizeFormSettings(form: FormLayoutElement): FormLayoutElement {
    if (form.children == null) return form;
    const sections = orderFormSections(form.children);
    const normalized = {...form};
    const children = sections.map(step => moveLegacySectionSettings(step, normalized));
    return sections !== form.children || children.some((step, index) => step !== sections[index])
        ? {...normalized, children} : form;
}

// As on the server, the first explicit value wins, including a cleared setting.
export function moveLegacySectionSettings(section: AnyElement, settings: Partial<FormLayoutElement>): AnyElement {
    const step = normalizeElementType(section);
    if (step.type === ElementType.IntroductionStep && ('initiativeLogoLink' in step || 'initiativeName' in step)) {
        const {initiativeLogoLink, initiativeName, ...intro} = step as typeof step & {
            initiativeLogoLink?: string | null;
            initiativeName?: string | null;
        };
        if (settings.additionalLogoSrc === undefined && initiativeLogoLink !== undefined) settings.additionalLogoSrc = initiativeLogoLink;
        if (settings.additionalLogoAlt === undefined && initiativeName !== undefined) settings.additionalLogoAlt = initiativeName;
        return intro;
    }
    if (step.type === ElementType.SubmitStep && 'textPostSubmit' in step) {
        const {textPostSubmit, ...submit} = step;
        if (settings.textPostSubmit === undefined) {
            settings.textPostSubmit = typeof textPostSubmit === 'string' ? textPostSubmit : null;
        }
        return submit;
    }
    return step;
}
