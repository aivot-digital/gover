import {calculationReferencePrefix} from '../components/no-code-calculation-references-context';
import {validateNoCodeNodeDataPath} from './no-code-node-data-path';
import {AnyElement} from '../../../models/elements/any-element';
import {isAnyInputElement} from '../../../models/elements/form/input/any-input-element';
import {NoCodeOperand, NoCodeOperandError, NoCodeStaticValue} from '../../../models/functions/no-code-expression';
import {findMatchingNoCodeSignature, NoCodeOperatorDetailsDTO, NoCodeParameter, resolveNoCodeSignature} from '../../../models/dtos/no-code-operator-details-dto';
import {ASSIGNMENT_SELECTION_OPERATOR, getFixedAssignmentType, withAssignmentIdConstraints} from './assignment-selection';
import {getNoCodeNumberValidationError} from './no-code-number-validation';
import {ElementWithParents} from '../../../utils/flatten-elements';
import {isValidProcessDataPath} from '../../../utils/process-data-path';
import {getFormElementOptions, readsFormElementState} from './no-code-options';

const elementUnavailableError = 'Das ausgewählte Formularelement ist nicht verfügbar.';

/** Check structure and explicitly declared literal constraints; dynamic values remain the evaluator's responsibility. */
export function validateNoCode(
    operand: NoCodeOperand | null | undefined,
    operators: NoCodeOperatorDetailsDTO[],
    elements: ElementWithParents[],
    required = true,
    parameter?: NoCodeParameter,
): NoCodeOperandError {
    let error: string | null = null;
    let subErrors: NoCodeOperandError[] = [];
    if (operand == null) {
        error = required ? 'Legen Sie einen Ausdruck fest.' : null;
    } else {
        switch (operand.type) {
            case 'NoCodeStaticValue':
                // Unconstrained nodes still represent intentional values, including empty values, false or zero.
                error = getNoCodeNumberValidationError(operand.value, parameter?.label ?? 'Wert', parameter?.numberConstraints) ?? null;
                break;
            case 'NoCodeReference':
                if (!operand.elementId) error = 'Wählen Sie ein Formularelement aus.';
                else if (!elements.some(({element}) => element.id === operand.elementId)) {
                    error = operand.elementId.startsWith(calculationReferencePrefix)
                        ? 'Wählen Sie eine Berechnung weiter oben aus.'
                        : elementUnavailableError;
                }
                break;
            case 'NoCodeExpression': {
                const operator = operators.find((candidate) => candidate.identifier === operand.operatorIdentifier);
                if (!operand.operatorIdentifier) error = 'Wählen Sie eine Funktion aus.';
                else if (operator == null) error = 'Die ausgewählte Funktion ist nicht verfügbar.';
                const operands = operand.operands ?? [];
                if (operator != null && findMatchingNoCodeSignature(operator, operands.length) == null) {
                    error = 'Die Anzahl der Parameter passt nicht zur Funktion.';
                }
                const parameters = operator == null ? [] : withAssignmentIdConstraints(
                    operator.identifier, operands[0], resolveNoCodeSignature(operator, {operandCount: operands.length}).parameters,
                );
                subErrors = operands.map((child, index) => validateNoCode(child, operators, elements, true, parameters[index]));
                if (operator?.identifier === ASSIGNMENT_SELECTION_OPERATOR) {
                    const [type, id] = operands;
                    if (type?.type === 'NoCodeStaticValue' && getFixedAssignmentType(type) == null) {
                        subErrors[0] = {...subErrors[0], error: 'Wählen Sie als Typ „Person“, „Team“ oder „Organisationseinheit“ aus.', isValid: false};
                    }
                    if (id?.type === 'NoCodeStaticValue') {
                        if (id.value == null || String(id.value).trim() === '') {
                            subErrors[1] = {...subErrors[1], error: 'Geben Sie eine ID für den Personenkreis an.', isValid: false};
                        } else if (getFixedAssignmentType(type) === 'user' && typeof id.value !== 'string') {
                            subErrors[1] = {...subErrors[1], error: 'Geben Sie die Konto-ID als Text an.', isValid: false};
                        }
                    }
                }
                // An unknown element would always count as visible at runtime.
                const target = operands[0];
                const formElements = readsFormElementState(operand.operatorIdentifier) ? getFormElementOptions(elements) : null;
                if (formElements != null && subErrors[0] != null && target?.type === 'NoCodeStaticValue' && typeof target.value === 'string' &&
                    target.value.trim() !== '' && !formElements.some(({value}) => value === target.value)) {
                    subErrors[0] = {
                        ...subErrors[0],
                        error: elementUnavailableError,
                        isValid: false,
                    };
                }
                break;
            }
            case 'NoCodeNodeDataReference':
                error = validateNoCodeNodeDataPath(operand) ?? null;
                break;
            case 'NoCodeProcessDataReference':
            case 'NoCodeInstanceDataReference':
                if (!operand.path || !isValidProcessDataPath(operand.path, operand.type === 'NoCodeProcessDataReference')) {
                    error = operand.type === 'NoCodeProcessDataReference'
                        ? 'Geben Sie einen Datenpfad wie person.name, items[0].name oder items[*].name an.'
                        : 'Geben Sie einen Datenpfad wie person.name oder items[0].name an.';
                }
                break;
            default:
                error = 'Diese Ausdrucksart wird nicht unterstützt.';
        }
    }
    return {
        operand: operand ?? null,
        error,
        subErrors,
        isValid: error == null && subErrors.every((child) => child.isValid),
    };
}

/** The IDs of selected elements that have no value among the given elements, for example because they are in the rows of another list. */
export function findUnavailableElementIds(operand: NoCodeOperand | null | undefined, elements: ElementWithParents[]): unknown[] {
    const collect = ({operand, error, subErrors}: NoCodeOperandError): unknown[] => [
        ...(error !== elementUnavailableError ? [] : [operand?.type === 'NoCodeReference' ? operand.elementId : (operand as NoCodeStaticValue).value]),
        ...(subErrors ?? []).flatMap(collect),
    ];
    // Missing operators only add errors that are not collected.
    return collect(validateNoCode(operand, [], elements));
}

export interface ElementNoCodeFunction {
    section: 'visibility' | 'value' | 'validation';
    operand: NoCodeOperand | null | undefined;
}

/** Include selected-but-empty functions so switching tabs cannot bypass the apply check. */
export function elementNoCodeFunctions(element: AnyElement): ElementNoCodeFunction[] {
    const functions: ElementNoCodeFunction[] = [];
    if (element.visibility?.type === 'NoCode') {
        functions.push({
            section: 'visibility',
            operand: element.visibility.noCode,
        });
    }
    if (isAnyInputElement(element)) {
        if (element.value?.type === 'NoCode') functions.push({
            section: 'value',
            operand: element.value.noCode,
        });
        if (element.validation?.type === 'NoCode') {
            const validations = element.validation.noCodeList ?? [];
            if (validations.length === 0) functions.push({
                section: 'validation',
                operand: null,
            });
            else validations.forEach(({noCode}) => functions.push({
                section: 'validation',
                operand: noCode,
            }));
        }
    }
    return functions;
}
