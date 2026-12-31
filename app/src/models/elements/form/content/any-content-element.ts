import {AlertElement} from './alert-element';
import {HeadlineElement} from './headline-element';
import {RichtextElement} from './richtext-element';
import {SpacerElement} from './spacer-element';
import {ImageElement} from './image-element';
import {ProcessAttachmentDisplayElement} from './process-attachment-display-element';
import {ElementType} from '../../../../data/element-type/element-type';
import {LinkButtonElement} from './link-button-element';
import type {ProcessExecutionSummaryElement} from './process-execution-summary-element';
import {UiStructureReferenceElement} from './ui-structure-reference-element';

export type AnyContentElement =
    AlertElement |
    HeadlineElement |
    ImageElement |
    LinkButtonElement |
    ProcessAttachmentDisplayElement |
    ProcessExecutionSummaryElement |
    RichtextElement |
    SpacerElement |
    UiStructureReferenceElement;

export function isAnyContentElement(obj: any): obj is AnyContentElement {
    return obj != null && 'type' in obj && [
        ElementType.Alert,
        ElementType.Headline,
        ElementType.Image,
        ElementType.LinkButton,
        ElementType.ProcessAttachmentDisplay,
        ElementType.ProcessExecutionSummary,
        ElementType.RichText,
        ElementType.Spacer,
        ElementType.UiStructureReference,
    ].includes(obj.type);
}
