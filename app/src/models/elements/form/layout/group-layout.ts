import {type BaseFormElement} from '../base-form-element';
import {ElementType} from '../../../../data/element-type/element-type';
import {type AnyFormElement} from '../any-form-element';

export enum AssignmentPurpose {
    StaffTask = 'StaffTask',
    Approval = 'Approval',
    ProcessInstance = 'ProcessInstance',
    ProcessInstanceAssignmentTask = 'ProcessInstanceAssignmentTask',
}

export interface GroupLayout extends BaseFormElement<ElementType.GroupLayout> {
    assignmentPurpose?: AssignmentPurpose;
    text?: string;
    children: AnyFormElement[];
    marketplaceLink: GroupLayoutMarketplaceLink | null;
    reviewInstructions?: ReviewInstructions | null;
}

export interface ReviewInstructions {
    round: number;
    text: string;
    notice?: string | null;
}

export interface GroupLayoutMarketplaceLink {
    marketplaceId: string;
    marketplaceVersion: string;
}

export function isGroupLayout(obj: any): obj is GroupLayout {
    return obj != null && obj.type === ElementType.GroupLayout;
}

export function isPresetGroupLayout(obj: any): boolean {
    return isGroupLayout(obj) && obj.marketplaceLink != null;
}
