import type {AnyElement} from './elements/any-element';
import {isAnyElementWithChildren} from './elements/any-element-with-children';
import {isReplicatingContainerLayout} from './elements/form/layout/replicating-container-layout';
import {
    type AuthoredInputValue,
    InputMode,
    isAuthoredInputValue,
} from './input-mode';

export type AuthoredElementValues = Partial<Record<string, AuthoredInputValue<unknown>>>;

export type EffectiveElementValues = Partial<Record<string, any>>;

export interface ReplicatingContainerElementValue {
    id?: string | null;
    values?: AuthoredElementValues | null;
}

export type ReplicatingContainerElementValues = ReplicatingContainerElementValue[];

export interface EffectiveReplicatingContainerElementValue {
    id?: string | null;
    values?: EffectiveElementValues | null;
}

export function literalAuthoredValue<T>(value: T | null): Extract<AuthoredInputValue<T>, {type: InputMode.Literal}> {
    return {type: InputMode.Literal, value};
}

export function getLiteralAuthoredValue<T = unknown>(value: AuthoredInputValue<unknown> | null | undefined): T | null | undefined {
    return value?.type === InputMode.Literal ? value.value as T | null : undefined;
}

export function getLiteralElementValue<T = unknown>(values: AuthoredElementValues, key: string): T | null | undefined {
    return getLiteralAuthoredValue<T>(values[key]);
}

export function toLiteralAuthoredElementValues(values: Record<string, unknown>, layout?: AnyElement | AnyElement[]): AuthoredElementValues {
    const authoredValues = Object.fromEntries(
        Object.entries(values).map(([key, value]) => [key, literalAuthoredValue(value)]),
    );

    function wrapRows(element: AnyElement): void {
        if (isReplicatingContainerLayout(element)) {
            const rows = values[element.id];
            if (Array.isArray(rows)) {
                // Only schema-declared containers contain authored child values; ordinary JSON stays opaque.
                authoredValues[element.id] = literalAuthoredValue(rows.map(row => row == null ? row : ({
                    ...row,
                    values: toLiteralAuthoredElementValues(row.values ?? {}, element.children ?? []),
                })));
            }
        } else if (isAnyElementWithChildren(element)) {
            element.children?.forEach(wrapRows);
        }
    }

    if (layout != null) {
        (Array.isArray(layout) ? layout : [layout]).forEach(wrapRows);
    }
    return authoredValues;
}

export function toLiteralElementValues(values: AuthoredElementValues): Record<string, unknown> {
    return Object.fromEntries(
        Object.entries(values).map(([key, value]) => {
            if (value?.type !== InputMode.Literal) {
                throw new Error(`Cannot read dynamic authored value '${key}' without derivation.`);
            }
            return [key, value.value];
        }),
    );
}

export enum ComputedElementValueSource {
    Authored = 'Authored',
    Derived = 'Derived',
    Identity = 'Identity',
}

export interface ComputedElementState {
    visible?: boolean | null;
    disabled?: boolean | null;
    error?: string | null;
    errorDetails?: Record<string, any> | null;
    /** The error comes from deriving the element, not from validation, and every derivation reports it again. */
    derivationFailed?: boolean | null;
    override?: AnyElement | null;
    valueSource?: ComputedElementValueSource | null;
    subStates?: ComputedElementSubState[] | null;
}

export type ComputedElementStates = Partial<Record<string, ComputedElementState>>;

export interface ComputedElementSubState {
    id?: string | null;
    states?: ComputedElementStates | null;
}

export type ComputedElementError = Pick<ComputedElementState, 'error' | 'errorDetails' | 'derivationFailed' | 'subStates'>;

export type ComputedElementErrors = Partial<Record<string, ComputedElementError>>;

export interface DerivedRuntimeElementData {
    effectiveValues: EffectiveElementValues;
    elementStates: ComputedElementStates;
}

export function createDerivedRuntimeElementData(data?: Partial<DerivedRuntimeElementData>): DerivedRuntimeElementData {
    return {
        effectiveValues: {},
        elementStates: {},
        ...data,
    };
}

export function isAuthoredElementValues(obj: any): obj is AuthoredElementValues {
    return obj != null &&
        typeof obj === 'object' &&
        !Array.isArray(obj) &&
        Object.values(obj).every(value => value === undefined || isAuthoredInputValue(value));
}

export function isReplicatingContainerElementValue(obj: any): obj is ReplicatingContainerElementValue {
    if (obj == null || typeof obj !== 'object' || Array.isArray(obj)) {
        return false;
    }

    const keys = Object.keys(obj);
    return keys.length > 0 &&
        keys.every((key) => key === 'id' || key === 'values') &&
        (obj.values == null || typeof obj.values === 'object' && !Array.isArray(obj.values));
}

export function resolveReplicatingContainerElementValues(row: any): AuthoredElementValues | null {
    if (isReplicatingContainerElementValue(row)) {
        return row.values ?? {};
    }

    return isAuthoredElementValues(row) ? row : null;
}

/**
 * Converts effective row values to literal authored values before an editable row is rendered. This keeps rows that
 * originate from a derived default from mixing raw values with authored envelopes after the first child edit.
 */
export function resolveAuthoredReplicatingContainerElementValues(row: any): AuthoredElementValues | null {
    const values = isReplicatingContainerElementValue(row) ? row.values : row;
    if (values == null || typeof values !== 'object' || Array.isArray(values)) {
        return null;
    }
    return isAuthoredElementValues(values) ? values : toLiteralAuthoredElementValues(values);
}

export function updateReplicatingContainerElementValues(row: any, values: AuthoredElementValues): ReplicatingContainerElementValue {
    return isReplicatingContainerElementValue(row) ?
        {...row, values} :
        {values};
}

export function resolveComputedElementSubStateStates(subState: ComputedElementSubState | ComputedElementStates | null | undefined): ComputedElementStates {
    if (subState == null) {
        return {};
    }

    if (isComputedElementSubState(subState)) {
        return subState.states ?? {};
    }

    return subState as ComputedElementStates;
}

export function resolveComputedElementSubState(
    subStates: Array<ComputedElementSubState | ComputedElementStates> | null | undefined,
    id: string | null | undefined,
    index: number,
): ComputedElementSubState | ComputedElementStates | null {
    if (subStates == null) {
        return null;
    }

    if (id != null) {
        const matchingSubState = subStates.find((subState) => (
            isComputedElementSubState(subState) &&
            subState.id === id
        ));
        if (matchingSubState != null) {
            return matchingSubState;
        }

        // Positional matching is only safe for legacy sub states that do not carry a row id.
        const indexedSubState = index >= 0 && index < subStates.length ? subStates[index] : null;
        if (indexedSubState == null || (isComputedElementSubState(indexedSubState) && indexedSubState.id != null)) {
            return null;
        }

        return indexedSubState;
    }

    return index >= 0 && index < subStates.length ? subStates[index] : null;
}

export function createComputedElementSubState(id: string | null | undefined, states: ComputedElementStates): ComputedElementSubState {
    return {
        id: id ?? null,
        states,
    };
}

export function isEffectiveValues(obj: any): obj is EffectiveElementValues {
    return obj != null && typeof obj === 'object' && !Array.isArray(obj);
}

export function isElementStates(obj: any): obj is ComputedElementStates {
    return obj != null && typeof obj === 'object' && !Array.isArray(obj);
}

export function isComputedElementSubState(obj: any): obj is ComputedElementSubState {
    return obj != null &&
        typeof obj === 'object' &&
        !Array.isArray(obj) &&
        (
            Object.prototype.hasOwnProperty.call(obj, 'states') ||
            Object.prototype.hasOwnProperty.call(obj, 'id')
        ) &&
        (obj.states == null || isElementStates(obj.states));
}

export function isDerivedRuntimeElementData(obj: any): obj is DerivedRuntimeElementData {
    return obj != null &&
        typeof obj === 'object' &&
        'effectiveValues' in obj &&
        'elementStates' in obj &&
        isEffectiveValues(obj.effectiveValues) &&
        isElementStates(obj.elementStates);
}

export interface ElementDerivationLogItem {
    timestamp: string;
    level: 'Debug' | 'Error';
    elementId: string;
    message: string;
    details: Record<string, any>;
}

export interface ElementDerivationResponse {
    elementData: DerivedRuntimeElementData;
    logItems: ElementDerivationLogItem[];
}

export function hasAuthoredElementValuesSomeInput(authoredElementValues: AuthoredElementValues | null | undefined): boolean {
    if (authoredElementValues == null) {
        return false;
    }

    for (const key of Object.keys(authoredElementValues)) {
        if (authoredElementValues[key] !== undefined) {
            return true;
        }
    }

    return false;
}

/**
 * Apply computed errors to a computed element state container.
 * The computed errors will be applied recursively to all sub-states of the computed element states.
 * A fresh submission overrides existing errors. After recalculation, only use its validation
 * messages to fill gaps, including fields for which the server returned no state.
 *
 * @param {ComputedElementErrors} computedErrors The computed errors.
 * @param {ComputedElementStates} computedElementStates The existing element states.
 * @param mode Whether the supplied errors are current or predate the latest derivation.
 * @return {ComputedElementStates} The updated element states.
 */
export function applyComputedErrors(
    computedErrors: ComputedElementErrors,
    computedElementStates: ComputedElementStates,
    mode: 'replace' | 'validationFallback' = 'replace',
): ComputedElementStates {
    const nextComputedElementStates: ComputedElementStates = {
        ...computedElementStates,
    };

    for (const [
        elementId,
        computedError,
    ] of Object.entries(computedErrors)) {
        if (computedError == null) {
            continue;
        }

        const previousState = computedElementStates[elementId];
        const applyError = mode === 'replace' ||
            (computedError.error != null && !computedError.derivationFailed && previousState?.error == null);
        const applyRows = mode === 'replace'
            ? Object.prototype.hasOwnProperty.call(computedError, 'subStates')
            : previousState?.subStates != null && computedError.subStates != null;
        if (!applyError && !applyRows) {
            continue;
        }

        const nextState: ComputedElementState = {
            ...(previousState ?? {}),
        };

        if (applyError && Object.prototype.hasOwnProperty.call(computedError, 'error')) {
            nextState.error = computedError.error ?? null;
            // Submission errors replace the previous error and its origin together.
            nextState.derivationFailed = computedError.derivationFailed;
        }

        if (applyError && Object.prototype.hasOwnProperty.call(computedError, 'errorDetails')) {
            nextState.errorDetails = computedError.errorDetails ?? null;
        }

        if (applyRows) {
            const computedSubStates = computedError.subStates;
            const previousSubStates = previousState?.subStates;
            // Error snapshots can lag behind authored row changes, so the current derived row structure wins.
            const sourceSubStates = previousSubStates ?? computedSubStates;

            nextState.subStates = sourceSubStates == null ?
                sourceSubStates ?? null :
                sourceSubStates.map((sourceSubState, index) => {
                    const previousSubState = previousSubStates?.[index] ?? null;
                    const previousSubStateId = isComputedElementSubState(previousSubState) ? previousSubState.id : null;
                    const computedSubState = previousSubStates == null ?
                        sourceSubState :
                        resolveComputedElementSubState(computedSubStates, previousSubStateId, index);

                    return createComputedElementSubState(
                        previousSubStateId ?? (isComputedElementSubState(computedSubState) ? computedSubState.id : null),
                        computedSubState == null ?
                            resolveComputedElementSubStateStates(previousSubState) :
                            applyComputedErrors(
                                resolveComputedElementSubStateStates(computedSubState),
                                resolveComputedElementSubStateStates(previousSubState),
                                mode,
                            ),
                    );
                });
        }

        nextComputedElementStates[elementId] = nextState;
    }

    return nextComputedElementStates;
}

export function clearDerivedErrorsRecursively(derivedData: DerivedRuntimeElementData): DerivedRuntimeElementData {
    return {
        ...derivedData,
        elementStates: Object.fromEntries(
            Object.entries(derivedData.elementStates).map(([
                elementId,
                state,
            ]) => [
                elementId,
                {
                    ...state,
                    error: null,
                    subStates: state?.subStates?.map((subState) => createComputedElementSubState(subState.id, clearDerivedErrorsRecursively({
                        effectiveValues: {},
                        elementStates: resolveComputedElementSubStateStates(subState),
                    }).elementStates)) ?? null,
                },
            ]),
        ),
    };
}

export function hasAnyErrorRecursively(elementStates: ComputedElementStates): boolean {
    return Object
        .keys(elementStates)
        .some((key) => {
            const state = elementStates[key];
            if (state == null) {
                return false;
            }

            if (state.error != null) {
                return true;
            }

            if (state.subStates != null) {
                return state.subStates.some((subState) => hasAnyErrorRecursively(resolveComputedElementSubStateStates(subState)));
            }

            return false;
        });
}

export function hasAnyErrorRecursivelyInParent(parent: AnyElement, allElementStates: ComputedElementStates): boolean {
    return hasAnyErrorRecursivelyInElement(parent, allElementStates);
}

function hasAnyErrorRecursivelyInElement(element: AnyElement, elementStates: ComputedElementStates): boolean {
    const state = elementStates[element.id];

    if (state?.error != null) {
        return true;
    }

    if (isReplicatingContainerLayout(element)) {
        return state?.subStates?.some((subState) => {
            const subStateStates = resolveComputedElementSubStateStates(subState);
            return element.children?.some((child) => hasAnyErrorRecursivelyInElement(child, subStateStates)) ?? false;
        }) ?? false;
    }

    if (isAnyElementWithChildren(element)) {
        return element.children?.some((child) => hasAnyErrorRecursivelyInElement(child, elementStates)) ?? false;
    }

    return false;
}
