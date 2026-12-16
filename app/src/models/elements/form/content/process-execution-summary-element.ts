import {ElementType} from '../../../../data/element-type/element-type';
import type {BaseFormElement} from '../base-form-element';

export interface ProcessExecutionSummaryElement extends BaseFormElement<ElementType.ProcessExecutionSummary> {
    title: string;
    markdown: string;
    historyHref?: string | null;
}
