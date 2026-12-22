import {type BaseInputElement} from '../base-input-element';
import {type ElementType} from '../../../../data/element-type/element-type';
import {OptionsSourceType} from './options-source-type';
import {SelectFieldPresentation} from './select-field-presentation';

export interface SelectFieldElementOption {
    value: string;
    label: string;
    subLabel?: string;
    group?: string | null | undefined;
}

export interface SelectFieldElement extends BaseInputElement<ElementType.Select> {
    displayInline?: boolean | null;
    toggleButtons?: boolean | null;
    autocomplete: string | null | undefined;
    placeholder: string | null | undefined;
    presentation: SelectFieldPresentation | null | undefined;
    dependsOnSelectFieldId: string | null | undefined;
    options: Array<SelectFieldElementOption | string> | null | undefined;
    optionsSource: OptionsSourceType | null | undefined;
    codeListKey: string | null | undefined;
    // Keys of the code list columns for the values, the labels and, with dependsOnSelectFieldId, the group values.
    codeListValueColumnKey?: string | null;
    codeListLabelColumnKey?: string | null;
    codeListGroupColumnKey?: string | null;
}
