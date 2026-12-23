import type {NoCodeParameter} from '../../../models/dtos/no-code-operator-details-dto';
import {type DomainAndUserSelectItemType, DomainAndUserSelectItemTypes} from '../../../models/elements/form/input/domain-user-select-field-element';
import type {NoCodeOperand} from '../../../models/functions/no-code-expression';

export const ASSIGNMENT_SELECTION_OPERATOR = 'assignment-selection';

export function getFixedAssignmentType(operand: NoCodeOperand | null | undefined): DomainAndUserSelectItemType | undefined {
    return operand?.type === 'NoCodeStaticValue'
        ? DomainAndUserSelectItemTypes.find(type => type === operand.value)
        : undefined;
}

/** The ID has type Runtime in the operator signature. A known domain type restores integer validation in the editor. */
export function withAssignmentIdConstraints(
    identifier: string | null | undefined,
    typeOperand: NoCodeOperand | null | undefined,
    parameters: NoCodeParameter[],
): NoCodeParameter[] {
    if (identifier !== ASSIGNMENT_SELECTION_OPERATOR) return parameters;
    const type = getFixedAssignmentType(typeOperand);
    if (type !== 'team' && type !== 'orgUnit') return parameters;
    return parameters.map((parameter, index) => index === 1 ? {
        ...parameter,
        numberConstraints: {integerOnly: true, minimum: 1, maximum: 2147483647},
    } : parameter);
}
