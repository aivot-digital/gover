import type {AuthoredElementValues} from '../../../models/element-data';
import type {GroupLayout} from '../../../models/elements/form/layout/group-layout';
import type {IdentityProviderOption, IdentitySlot} from '../../identity/models/identity-slot';
import type {TaskViewEvent} from '../services/process-instance-task-api-service';

export interface CustomerTaskExistingIdentitySlot {
    id: string;
    title?: string | null;
    isReady: boolean;
    identityProvider: IdentityProviderOption;
}

interface CustomerTaskIdentityRequirements {
    newIdentitySlot: IdentitySlot | null;
    existingIdentitySlot: CustomerTaskExistingIdentitySlot | null;
}

export interface ReadyCustomerTaskView extends CustomerTaskIdentityRequirements {
    layout: GroupLayout;
    data: AuthoredElementValues;
    events: TaskViewEvent[];
    // The stored uploads of the task, which its upload fields may remove.
    removableAttachmentKeys: string[];
}

export interface BlockedCustomerTaskView extends CustomerTaskIdentityRequirements {
    layout: null;
    data: null;
    events: null;
    removableAttachmentKeys: null;
}

export type CustomerTaskViewResponse = (ReadyCustomerTaskView | BlockedCustomerTaskView) & {
    handoffReceipt?: boolean;
};

export function hasCustomerTaskViewContent(view: CustomerTaskViewResponse): view is ReadyCustomerTaskView {
    return view.layout != null && view.data != null && view.events != null;
}

export function hasCustomerTaskIdentityRequirements(view: CustomerTaskViewResponse): boolean {
    return view.newIdentitySlot != null || view.existingIdentitySlot != null;
}
