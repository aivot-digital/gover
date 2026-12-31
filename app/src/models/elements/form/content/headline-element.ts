import {ElementType} from '../../../../data/element-type/element-type';
import {BaseFormElement} from '../base-form-element';

export enum HeadlineOrigin {
    ReviewArea = 'ReviewArea',
    FormSection = 'FormSection',
}

export interface HeadlineElement extends BaseFormElement<ElementType.Headline> {
    origin?: HeadlineOrigin | null;
    content: string | null | undefined;
    small: boolean | null | undefined;
    uppercase: boolean | null | undefined;
}
