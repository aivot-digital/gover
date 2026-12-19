import {ElementType} from '../../../../data/element-type/element-type';
import {type BaseInputElement} from '../base-input-element';
import {type AnyFormElement} from '../any-form-element';
import {type AnyElement} from '../../any-element';

export enum ReviewFrameTone {
    Neutral = 'neutral',
    Info = 'info',
    Success = 'success',
    Warning = 'warning',
}

export enum ReviewFrameIcon {
    Pending = 'pending',
    Check = 'check',
    Edit = 'edit',
    Request = 'request',
    Attention = 'attention',
}

export interface ReviewFrameStatus {
    // Null for the status without a selection.
    value: string | null;
    label: string;
    tone: ReviewFrameTone;
    icon: ReviewFrameIcon;
}

/**
 * Frames reviewed elements and takes the review status as its value. Only process nodes create it.
 */
export interface ReviewFrameLayout extends BaseInputElement<ElementType.ReviewFrame> {
    options: ReviewFrameStatus[] | null | undefined;
    pending: ReviewFrameStatus | null | undefined;
    showStatusLabel: boolean | null | undefined;
    instruction: string | null | undefined;
    details: string | null | undefined;
    detailsTitle: string | null | undefined;
    children: AnyFormElement[] | null | undefined;
}

export function isReviewFrameLayout(element: AnyElement): element is ReviewFrameLayout {
    return element.type === ElementType.ReviewFrame;
}
