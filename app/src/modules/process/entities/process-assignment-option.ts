export interface ProcessAssignmentOption {
    id: string;
    name: string;
    email: string | null;
    /** Only task assignment options: whether the person belongs to the task's Personenkreis. */
    inAssignmentContext?: boolean;
}
