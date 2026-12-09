import {BaseInputElement} from '../base-input-element';
import {ElementType} from '../../../../data/element-type/element-type';
import {AnyElement} from '../../any-element';
import {type NoCodeTestData, type NoCodeTestSource} from '../../../functions/no-code-editor-metadata';

export interface HtmlTemplateInputElement extends BaseInputElement<ElementType.HtmlTemplateInput> {
}

export interface HtmlTemplateSlotOverrides {
    slots: Record<string, string | null> | null;
    clearedSlots?: string[] | null;
}

export interface HtmlTemplateInputValue extends HtmlTemplateSlotOverrides {
    assetKey: string | null;
    previewTestData?: HtmlTemplatePreviewTestData | null;
}

export type HtmlTemplatePreviewTestData = Pick<NoCodeTestData, 'version' | 'sourceValues'>;
export type HtmlTemplatePreviewTestValues = Partial<Record<NoCodeTestSource, Record<string, unknown> | null>>;

export function isHtmlTemplateInputElement(
    element: AnyElement
): element is HtmlTemplateInputElement {
    return element.type === ElementType.HtmlTemplateInput;
}
