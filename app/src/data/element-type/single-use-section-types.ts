import {ElementType} from './element-type';
import {getElementNameForType} from './element-names';
import {type AnyElement} from '../../models/elements/any-element';
import {isFixedFormSection} from './form-section-order';

export function getSingleUseSectionAddDisabledReason(parentElement: AnyElement | undefined, type: ElementType): string | undefined {
    if (parentElement?.type !== ElementType.FormLayout || !isFixedFormSection(type)) {
        return undefined;
    }

    const alreadyExists = parentElement.children?.some((child) => child.type === type) === true;
    return alreadyExists ?
        `Der Abschnitt "${getElementNameForType(type)}" kann nur einmal hinzugefügt werden.` :
        undefined;
}
