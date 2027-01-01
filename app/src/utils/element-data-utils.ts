import {InputMode} from '../models/input-mode';
import {
    AuthoredElementValues,
    ComputedElementState,
    ComputedElementSubState,
    ComputedElementStates,
    ComputedElementValueSource,
    createComputedElementSubState,
    createDerivedRuntimeElementData,
    DerivedRuntimeElementData,
    EffectiveElementValues,
    isAuthoredElementValues,
    isComputedElementSubState,
    isReplicatingContainerElementValue,
    resolveAuthoredReplicatingContainerElementValues,
    resolveReplicatingContainerElementValues,
    resolveComputedElementSubState,
    resolveComputedElementSubStateStates,
    type ReplicatingContainerElementValue,
    toLiteralAuthoredElementValues,
    updateReplicatingContainerElementValues,
} from '../models/element-data';
import {AnyElement} from '../models/elements/any-element';
import {isAnyElementWithChildren} from '../models/elements/any-element-with-children';
import {isAnyInputElement} from '../models/elements/form/input/any-input-element';
import {type FileUploadElementItem, isFileUploadElementItem} from '../models/elements/form/input/file-upload-element';
import {isReplicatingContainerLayout, type ReplicatingContainerLayout} from '../models/elements/form/layout/replicating-container-layout';
import {isReviewFrameLayout} from '../models/elements/form/layout/review-frame-layout';
import {IdentityCustomerInputKey} from '../modules/identity/constants/identity-customer-input-key';
import {ElementType} from '../data/element-type/element-type';
import {deepEquals} from './equality-utils';
import {flattenElements} from './flatten-elements';
import {getLiteralAuthoredValue} from '../models/element-data';

export function resolveElementState(element: AnyElement, derivedData: DerivedRuntimeElementData): ComputedElementState | undefined {
    return derivedData.elementStates[element.id];
}

export function resolveOverride(originalElement: AnyElement, derivedData: DerivedRuntimeElementData): AnyElement {
    return resolveElementState(originalElement, derivedData)?.override ?? originalElement;
}

export function resolveValue(
    originalElement: AnyElement,
    authoredElementValues: AuthoredElementValues,
    derivedData: DerivedRuntimeElementData,
): any | undefined | null {
    const element = resolveOverride(originalElement, derivedData);
    return resolveValueForResolvedOverride(element, authoredElementValues, derivedData);
}

export function resolveValueForResolvedOverride(
    element: AnyElement,
    authoredElementValues: AuthoredElementValues,
    derivedData: DerivedRuntimeElementData,
): any | undefined | null {
    const elementState = resolveElementState(element, derivedData);
    const effectiveValue = derivedData.effectiveValues[element.id];
    const authoredValue = authoredElementValues[element.id];
    const hasAuthoredValue = Object.prototype.hasOwnProperty.call(authoredElementValues, element.id);

    if (isAnyInputElement(element) && (element.disabled || element.technical)) {
        return effectiveValue;
    }

    // The server ignores what was entered in an input that it has locked in the meantime.
    if (elementState?.disabled || elementState?.valueSource === ComputedElementValueSource.Identity) {
        return effectiveValue;
    }

    if (elementState?.rowsFixed && isReplicatingContainerLayout(element)) {
        return resolveFixedRows(element, effectiveValue, getLiteralAuthoredValue(authoredValue));
    }

    if (hasAuthoredValue) {
        return authoredValue?.type === InputMode.Literal
            ? getLiteralAuthoredValue(authoredValue)
            : effectiveValue;
    }

    if (elementState?.valueSource === ComputedElementValueSource.Derived) {
        return effectiveValue;
    }

    return effectiveValue;
}

/**
 * The rows that the server keeps fixed, with what was entered in them. Rows that were added before are left out, and
 * rows that were removed before are shown again with their values from the server.
 */
export function resolveFixedRows(
    element: ReplicatingContainerLayout,
    fixedRows: unknown,
    authoredRows: unknown,
): ReplicatingContainerElementValue[] {
    const entered: ReplicatingContainerElementValue[] = Array.isArray(authoredRows) ? authoredRows : [];
    return (Array.isArray(fixedRows) ? fixedRows : []).map((fixedRow) => (
        entered.find((row) => row.id != null && row.id === fixedRow.id) ??
        {id: fixedRow.id, values: toLiteralAuthoredElementValues(fixedRow.values ?? {}, element.children ?? [])}
    ));
}

export function resolveDisabled(element: AnyElement, derivedData: DerivedRuntimeElementData): boolean {
    const disabled = resolveElementState(element, derivedData)?.disabled;
    return disabled ?? false;
}

export function resolveErrors(element: AnyElement, derivedData: DerivedRuntimeElementData): string[] | undefined | null {
    const error = resolveElementState(element, derivedData)?.error;
    if (error == null || error.length === 0) {
        return undefined;
    }

    return [error];
}

export function resolveErrorDetails(element: AnyElement, derivedData: DerivedRuntimeElementData): any | undefined | null {
    const errorDetails = resolveElementState(element, derivedData)?.errorDetails;
    if (errorDetails == null) {
        return undefined;
    }

    return errorDetails;
}

export function resolveVisibility(element: AnyElement, derivedData: DerivedRuntimeElementData): boolean {
    return resolveElementState(element, derivedData)?.visible ?? element.visibility?.type == null;
}

export function resolveReplicatingContainerItemDerivedData(
    element: AnyElement,
    derivedData: DerivedRuntimeElementData,
    index: number,
): DerivedRuntimeElementData {
    const rowEffectiveValues = derivedData.effectiveValues[element.id];
    const rowElementStates = resolveElementState(element, derivedData)?.subStates;
    const rowValue = Array.isArray(rowEffectiveValues) ? rowEffectiveValues[index] : null;
    const rowId = isReplicatingContainerElementValue(rowValue) ? rowValue.id : null;
    const rowValues = Array.isArray(rowEffectiveValues) ?
        resolveReplicatingContainerElementValues(rowValue) :
        null;
    const rowSubState = resolveComputedElementSubState(rowElementStates, rowId, index);

    return createDerivedRuntimeElementData({
        effectiveValues: rowValues != null ? rowValues as EffectiveElementValues : {},
        elementStates: resolveComputedElementSubStateStates(rowSubState),
    });
}

/** Takes over the inputs that the server replaced, see {@link DerivedRuntimeElementData.replacedInputs}. */
export function applyReplacedInputs(
    values: AuthoredElementValues,
    replacedInputs: DerivedRuntimeElementData['replacedInputs'],
): AuthoredElementValues {
    return Object.fromEntries(Object.entries({...values, ...replacedInputs}).filter(([, value]) => value != null)) as AuthoredElementValues;
}

/**
 * Preserve validation errors from a previous derived-data snapshot when a new derivation did not
 * evaluate them. All non-error data and the replicated-row structure of the new snapshot remain
 * authoritative.
 */
export function preserveDerivedErrors(
    previousDerivedData: DerivedRuntimeElementData,
    nextDerivedData: DerivedRuntimeElementData,
): DerivedRuntimeElementData {
    return {
        ...nextDerivedData,
        elementStates: preserveComputedElementStateErrors(
            previousDerivedData.elementStates,
            nextDerivedData.elementStates,
        ),
    };
}

function preserveComputedElementStateErrors(
    previousElementStates: ComputedElementStates,
    nextElementStates: ComputedElementStates,
): ComputedElementStates {
    return Object.fromEntries(
        Object.entries(nextElementStates).map(([elementId, nextElementState]) => {
            if (nextElementState == null) {
                return [elementId, nextElementState];
            }

            const previousElementState = previousElementStates[elementId];
            const nextSubStates = nextElementState.subStates == null ?
                nextElementState.subStates :
                nextElementState.subStates.map((nextSubState, index) => {
                    const previousSubState = resolvePreviousSubStateForErrorPreservation(
                        previousElementState?.subStates,
                        nextSubState,
                        index,
                    );

                    return createComputedElementSubState(
                        nextSubState.id,
                        preserveComputedElementStateErrors(
                            resolveComputedElementSubStateStates(previousSubState),
                            resolveComputedElementSubStateStates(nextSubState),
                        ),
                    );
                });

            // A derivation error was evaluated again, so its absence means that it is resolved.
            if (
                nextElementState.error != null ||
                previousElementState?.error == null ||
                previousElementState.derivationFailed === true
            ) {
                return [
                    elementId,
                    {
                        ...nextElementState,
                        subStates: nextSubStates,
                    },
                ];
            }

            return [
                elementId,
                {
                    ...nextElementState,
                    error: previousElementState.error,
                    errorDetails: previousElementState.errorDetails,
                    subStates: nextSubStates,
                },
            ];
        }),
    );
}

function resolvePreviousSubStateForErrorPreservation(
    previousSubStates: Array<ComputedElementSubState | ComputedElementStates> | null | undefined,
    nextSubState: ComputedElementSubState | ComputedElementStates,
    index: number,
): ComputedElementSubState | ComputedElementStates | null {
    if (previousSubStates == null) {
        return null;
    }

    if (isComputedElementSubState(nextSubState) && nextSubState.id != null) {
        return previousSubStates.find((previousSubState) => (
            isComputedElementSubState(previousSubState) && previousSubState.id === nextSubState.id
        )) ?? null;
    }

    return previousSubStates[index] ?? null;
}

export interface ElementErrorSuppressionRow {
    replicatingContainerElementId: string;
    rowId: string | null;
    rowIndex: number;
}

export interface ElementErrorSuppressionTarget {
    elementId: string;
    parentRows: ElementErrorSuppressionRow[];
}

/**
 * @param displayedData the derived data of the form before the change, because a dynamic structure can contain other
 *     children than the definition, also in each row, and because the previous values lack the rows that only the server
 *     computed so far
 * @param includeNewRows whether all values of rows that the form did not have before count as changed, e.g. because the
 *     server restored and changed a removed row
 */
export function collectChangedElementErrorSuppressionTargets(
    rootElement: AnyElement,
    previousAuthoredElementValues: AuthoredElementValues,
    nextAuthoredElementValues: AuthoredElementValues,
    displayedData: DerivedRuntimeElementData = createDerivedRuntimeElementData(),
    includeNewRows: boolean = false,
): ElementErrorSuppressionTarget[] {
    return collectChangedElementErrorSuppressionTargetsRecursively(
        rootElement,
        previousAuthoredElementValues,
        nextAuthoredElementValues,
        displayedData,
        [],
        includeNewRows,
    );
}

function collectChangedElementErrorSuppressionTargetsRecursively(
    definedElement: AnyElement,
    previousAuthoredElementValues: AuthoredElementValues,
    nextAuthoredElementValues: AuthoredElementValues,
    displayedData: DerivedRuntimeElementData,
    parentRows: ElementErrorSuppressionRow[],
    includeNewRows: boolean,
): ElementErrorSuppressionTarget[] {
    const currentElement = resolveOverride(definedElement, displayedData);
    const previousValue = previousAuthoredElementValues[currentElement.id];
    const nextValue = nextAuthoredElementValues[currentElement.id];
    const targets: ElementErrorSuppressionTarget[] = [];

    // Displayed rows contain null for an input that nobody has filled in, and authored ones can leave it out. An input
    // that was left out can also have shown a default, which an authored null removes.
    const isStillEmpty = showsNothing(displayedData.effectiveValues[currentElement.id]) &&
        [previousValue, nextValue].every((value) => value == null || value.type === InputMode.Literal && value.value == null);
    if (!isStillEmpty && !deepEquals(previousValue, nextValue)) {
        targets.push({
            elementId: currentElement.id,
            parentRows,
        });
    }

    if (isReplicatingContainerLayout(currentElement)) {
        const previousLiteralValue = getLiteralAuthoredValue<unknown[]>(previousValue);
        const nextLiteralValue = getLiteralAuthoredValue<unknown[]>(nextValue);
        const previousRows = Array.isArray(previousLiteralValue) ? previousLiteralValue : [];
        const nextRows = Array.isArray(nextLiteralValue) ? nextLiteralValue : [];
        const displayedValue = displayedData.effectiveValues[currentElement.id];
        const displayedRows = Array.isArray(displayedValue) ? displayedValue : [];

        for (let nextRowIndex = 0; nextRowIndex < nextRows.length; nextRowIndex++) {
            const nextRow = nextRows[nextRowIndex];
            const displayedRow = resolvePreviousReplicatingContainerRow(displayedRows, nextRow, nextRowIndex);
            const previousRow = resolvePreviousReplicatingContainerRow(previousRows, nextRow, nextRowIndex) ??
                displayedRow ?? (includeNewRows ? {} : undefined);
            if (previousRow === undefined) {
                continue;
            }

            const previousRowValues = resolveComparableRowValues(currentElement, previousRow);
            const nextRowValues = resolveComparableRowValues(currentElement, nextRow);
            if (previousRowValues == null || nextRowValues == null) {
                continue;
            }

            const rowId = isReplicatingContainerElementValue(nextRow) ? nextRow.id ?? null : null;
            const nextParentRows = [
                ...parentRows,
                {
                    replicatingContainerElementId: currentElement.id,
                    rowId,
                    rowIndex: nextRowIndex,
                },
            ];

            const displayedRowData = createDerivedRuntimeElementData({
                effectiveValues: resolveReplicatingContainerElementValues(displayedRow) ?? {},
                elementStates: resolveComputedElementSubStateStates(
                    resolveComputedElementSubState(displayedData.elementStates[currentElement.id]?.subStates, rowId, nextRowIndex),
                ),
            });
            for (const child of currentElement.children ?? []) {
                targets.push(...collectChangedElementErrorSuppressionTargetsRecursively(
                    child,
                    previousRowValues,
                    nextRowValues,
                    displayedRowData,
                    nextParentRows,
                    includeNewRows,
                ));
            }
        }

        return targets;
    }

    if (isAnyElementWithChildren(currentElement)) {
        const childTargets: ElementErrorSuppressionTarget[] = [];
        for (const child of currentElement.children ?? []) {
            childTargets.push(...collectChangedElementErrorSuppressionTargetsRecursively(
                child,
                previousAuthoredElementValues,
                nextAuthoredElementValues,
                displayedData,
                parentRows,
                includeNewRows,
            ));
        }

        // The error of a selected status can ask to change the framed value. A missing status stays an error.
        if (isReviewFrameLayout(currentElement) && targets.length === 0 && childTargets.length > 0 &&
            getLiteralAuthoredValue(nextValue) != null) {
            targets.push({
                elementId: currentElement.id,
                parentRows,
            });
        }
        targets.push(...childTargets);
    }

    return targets;
}

/** An empty text, an unchecked box and an empty list look the same as no value. */
function showsNothing(effectiveValue: unknown): boolean {
    return effectiveValue == null || effectiveValue === '' || effectiveValue === false ||
        Array.isArray(effectiveValue) && effectiveValue.length === 0;
}

/** Rows that only the server computed so far contain plain values, also in the lists of a row, unlike entered ones. */
function resolveComparableRowValues(container: ReplicatingContainerLayout, row: unknown): AuthoredElementValues | null {
    const values = resolveAuthoredReplicatingContainerElementValues(row);
    return values == null ? null : (container.children ?? []).reduce(
        (rowValues, child) => normalizeReplicatingContainerValues(child, rowValues),
        values,
    );
}

function resolvePreviousReplicatingContainerRow(previousRows: any[], nextRow: any, nextRowIndex: number): any | undefined {
    if (isReplicatingContainerElementValue(nextRow) && nextRow.id != null) {
        return previousRows.find((previousRow) => (
            isReplicatingContainerElementValue(previousRow) && previousRow.id === nextRow.id
        ));
    }

    return previousRows[nextRowIndex];
}

export function mergeElementErrorSuppressionTargets(
    currentTargets: ElementErrorSuppressionTarget[],
    additionalTargets: ElementErrorSuppressionTarget[],
): ElementErrorSuppressionTarget[] {
    const targetsByKey = new Map<string, ElementErrorSuppressionTarget>();

    for (const target of [...currentTargets, ...additionalTargets]) {
        targetsByKey.set(createElementErrorSuppressionTargetKey(target), target);
    }

    return Array.from(targetsByKey.values());
}

function createElementErrorSuppressionTargetKey(target: ElementErrorSuppressionTarget): string {
    return JSON.stringify([
        target.parentRows.map((row) => [
            row.replicatingContainerElementId,
            row.rowId == null ? ['index', row.rowIndex] : ['id', row.rowId],
        ]),
        target.elementId,
    ]);
}

export function applyElementErrorSuppressions(
    derivedData: DerivedRuntimeElementData,
    targets: ElementErrorSuppressionTarget[],
): DerivedRuntimeElementData {
    let elementStates = derivedData.elementStates;

    for (const target of targets) {
        elementStates = clearComputedElementStateErrorAtTarget(elementStates, target, 0);
    }

    return elementStates === derivedData.elementStates ?
        derivedData :
        {
            ...derivedData,
            elementStates,
        };
}

function clearComputedElementStateErrorAtTarget(
    elementStates: ComputedElementStates,
    target: ElementErrorSuppressionTarget,
    parentRowIndex: number,
): ComputedElementStates {
    if (parentRowIndex >= target.parentRows.length) {
        const elementState = elementStates[target.elementId];
        if (elementState == null || (elementState.error == null && elementState.errorDetails == null)) {
            return elementStates;
        }

        return {
            ...elementStates,
            [target.elementId]: {
                ...elementState,
                error: null,
                errorDetails: null,
            },
        };
    }

    const parentRow = target.parentRows[parentRowIndex];
    const containerState = elementStates[parentRow.replicatingContainerElementId];
    if (containerState?.subStates == null) {
        return elementStates;
    }

    const matchingSubStateIndex = parentRow.rowId == null ?
        parentRow.rowIndex :
        containerState.subStates.findIndex((subState) => subState.id === parentRow.rowId);
    if (matchingSubStateIndex < 0 || matchingSubStateIndex >= containerState.subStates.length) {
        return elementStates;
    }

    const currentSubState = containerState.subStates[matchingSubStateIndex];
    const currentSubStateStates = resolveComputedElementSubStateStates(currentSubState);
    const nextSubStateStates = clearComputedElementStateErrorAtTarget(
        currentSubStateStates,
        target,
        parentRowIndex + 1,
    );
    if (nextSubStateStates === currentSubStateStates) {
        return elementStates;
    }

    const nextSubStates = [...containerState.subStates];
    nextSubStates[matchingSubStateIndex] = createComputedElementSubState(currentSubState.id, nextSubStateStates);

    return {
        ...elementStates,
        [parentRow.replicatingContainerElementId]: {
            ...containerState,
            subStates: nextSubStates,
        },
    };
}

export function walkAuthoredElementValues(
    currentElement: AnyElement,
    currentElementValues: AuthoredElementValues,
    callback: (element: AnyElement, value: any | null | undefined) => void,
): void {
    const authoredValue = currentElementValues[currentElement.id];
    const value = getLiteralAuthoredValue(authoredValue);
    callback(currentElement, value);

    if (isReplicatingContainerLayout(currentElement)) {
        if (Array.isArray(value)) {
            for (const row of value) {
                const childElementValues = resolveReplicatingContainerElementValues(row);
                if (childElementValues == null) {
                    continue;
                }

                for (const child of currentElement.children || []) {
                    walkAuthoredElementValues(child, childElementValues, callback);
                }
            }
        }

        return;
    }

    if (isAnyElementWithChildren(currentElement)) {
        for (const child of currentElement.children || []) {
            walkAuthoredElementValues(child, currentElementValues, callback);
        }
    }
}

/** The rows of a table can have the same columns as a file item, so the URI must be one that upload fields store. */
function isUploadedFileItem(item: unknown): boolean {
    return isFileUploadElementItem(item) && /^(blob|process-instance-attachment):/.test(String(item.uri));
}

/**
 * Maps the file items of all upload fields, including those in rows. The values alone show where the files are, because
 * the layout does not contain the upload fields that a dynamic structure adds.
 *
 * @param callback receives the items of an upload field and its path, which contains the ID of each row, or the index of
 * a row without an ID of its own. Without a return value, the field is left out.
 */
export function mapFileUploadItems(
    authoredElementValues: AuthoredElementValues,
    callback: (items: unknown[], path: string) => unknown[] | undefined,
    parentPath = '',
): AuthoredElementValues {
    return Object.fromEntries(Object.entries(authoredElementValues).flatMap(([id, authoredValue]) => {
        const value = getLiteralAuthoredValue(authoredValue);
        if (!Array.isArray(value)) {
            return [[id, authoredValue]];
        }

        const path = parentPath + id;
        const mappedValue = value.some(isUploadedFileItem)
            ? callback(value, path)
            : value.map((row, index) => isReplicatingContainerElementValue(row) && row.values != null
                ? {...row, values: mapFileUploadItems(row.values, callback, `${path}/${resolveRowKey(value, row, index)}/`)}
                : row);
        return mappedValue === undefined ? [] : [[id, {type: InputMode.Literal, value: mappedValue}]];
    }));
}

/** Rows can share an ID, so only the first of them is known by it. */
function resolveRowKey(rows: unknown[], row: ReplicatingContainerElementValue, index: number): string | number {
    return row.id != null && rows.findIndex((candidate) => isReplicatingContainerElementValue(candidate) && candidate.id === row.id) === index
        ? row.id
        : index;
}

export function isTransientFileUploadItem(item: unknown): item is FileUploadElementItem {
    return isFileUploadElementItem(item) && item.uri.startsWith('blob:');
}

/**
 * Collects the file items of upload fields whose files a submission of the authored values must send, which are those
 * with a transient `blob:` URI.
 *
 * The backend stores files only for upload fields whose value its derivation takes and discards the others. With the
 * derived data of exactly these values, the files of hidden and locked upload fields and of rows that the server does
 * not retain are left out, and dynamic structures count with the upload fields that they contain. Fields with an unknown
 * state count as visible and unlocked, because the backend rejects a submission that lacks the file of an upload field
 * it takes. Without derived data, this applies to all files in the values.
 */
export function collectTransientFileUploadItems(
    element: AnyElement,
    authoredElementValues: AuthoredElementValues,
    derivedData?: DerivedRuntimeElementData | null,
): FileUploadElementItem[] {
    const items: FileUploadElementItem[] = [];
    if (derivedData == null) {
        // Used as a walk only.
        mapFileUploadItems(authoredElementValues, (fieldItems) => {
            items.push(...fieldItems.filter(isTransientFileUploadItem));
            return fieldItems;
        });
    } else {
        collectTransientFileUploadItemsOfElement(element, authoredElementValues, derivedData, items);
    }
    return items;
}

function collectTransientFileUploadItemsOfElement(
    originalElement: AnyElement,
    authoredElementValues: AuthoredElementValues,
    derivedData: DerivedRuntimeElementData,
    items: FileUploadElementItem[],
): void {
    const element = resolveOverride(originalElement, derivedData);
    const elementState = resolveElementState(element, derivedData);
    if (elementState?.visible === false) {
        return;
    }

    const authoredValue = resolveDisabled(element, derivedData)
        ? null
        : getLiteralAuthoredValue(authoredElementValues[element.id]);
    const value = elementState?.rowsFixed && isReplicatingContainerLayout(element)
        ? resolveFixedRows(element, derivedData.effectiveValues[element.id], authoredValue)
        : authoredValue;

    if (element.type === ElementType.FileUpload) {
        if (Array.isArray(value)) {
            items.push(...value.filter(isTransientFileUploadItem));
        }
        return;
    }

    if (isReplicatingContainerLayout(element)) {
        if (!Array.isArray(value)) {
            return;
        }

        value.forEach((row, index) => {
            const rowValues = resolveReplicatingContainerElementValues(row);
            if (rowValues == null) {
                return;
            }

            const rowDerivedData = {
                ...resolveReplicatingContainerItemDerivedData(element, derivedData, index),
                elementStates: resolveTransientFileUploadRowStates(elementState, row, index),
            };
            for (const child of element.children || []) {
                collectTransientFileUploadItemsOfElement(child, rowValues, rowDerivedData, items);
            }
        });
        return;
    }

    if (isAnyElementWithChildren(element)) {
        for (const child of element.children || []) {
            collectTransientFileUploadItemsOfElement(child, authoredElementValues, derivedData, items);
        }
    }
}

/**
 * Finds the states of a row by its position and checks its ID, as the backend does, so rows that share an ID stay
 * apart. Without a matching state, the fields of the row have an unknown state.
 */
function resolveTransientFileUploadRowStates(
    containerState: ComputedElementState | undefined,
    row: unknown,
    index: number,
): ComputedElementStates {
    const subState = containerState?.subStates?.[index];
    const rowId = isReplicatingContainerElementValue(row) ? row.id ?? null : null;
    if (subState == null || !isComputedElementSubState(subState) || (subState.id ?? null) !== rowId) {
        return {};
    }

    return subState.states ?? {};
}

export function mapAuthoredElementValues(
    currentElement: AnyElement,
    currentElementValues: AuthoredElementValues,
    callback: (element: AnyElement, value: any | null | undefined, path: Array<AnyElement | number>) => any | undefined,
    parents: Array<AnyElement | number> = [],
): AuthoredElementValues {
    const currentAuthoredValue = currentElementValues[currentElement.id];
    const currentValue = getLiteralAuthoredValue(currentAuthoredValue);
    const mappedValue = callback(currentElement, currentValue, parents);

    // Structural mappers operate on literal payloads. Dynamic values have no editable payload at authoring time and
    // must remain untouched instead of being mistaken for an absent value.
    if (currentAuthoredValue != null && currentAuthoredValue.type !== InputMode.Literal) {
        return currentElementValues;
    }

    let mappedElementValues: AuthoredElementValues = {
        ...currentElementValues,
    };

    if (mappedValue === undefined) {
        delete mappedElementValues[currentElement.id];
    } else {
        mappedElementValues[currentElement.id] = {type: InputMode.Literal, value: mappedValue};
    }

    const nextCurrentValue = mappedValue === undefined ? currentValue : mappedValue;

    if (isReplicatingContainerLayout(currentElement)) {
        if (Array.isArray(nextCurrentValue)) {
            const mappedChildValues = nextCurrentValue.map((row, index) => {
                const childValues = resolveAuthoredReplicatingContainerElementValues(row);
                if (childValues == null) {
                    return row;
                }

                let updatedChildValues = {
                    ...childValues,
                };

                for (const child of currentElement.children || []) {
                    updatedChildValues = mapAuthoredElementValues(child, updatedChildValues, callback, [...parents, currentElement, index]);
                }

                return updateReplicatingContainerElementValues(row, updatedChildValues);
            });

            mappedElementValues = {
                ...mappedElementValues,
                [currentElement.id]: {type: InputMode.Literal, value: mappedChildValues},
            };
        }

        return mappedElementValues;
    }

    if (isAnyElementWithChildren(currentElement)) {
        for (const child of currentElement.children || []) {
            mappedElementValues = mapAuthoredElementValues(child, mappedElementValues, callback, [...parents, currentElement]);
        }
    }

    return mappedElementValues;
}

export function filterAuthoredElementValues(
    currentElement: AnyElement,
    currentElementValues: AuthoredElementValues,
    callback: (element: AnyElement, value: any | null | undefined, path: Array<AnyElement | number>) => boolean,
    parents: Array<AnyElement | number> = [],
): AuthoredElementValues {
    const currentAuthoredValue = currentElementValues[currentElement.id];
    const currentValue = getLiteralAuthoredValue(currentAuthoredValue);
    const shouldKeepCurrentValue = callback(currentElement, currentValue, parents);

    let filteredValues: AuthoredElementValues = {};

    if (shouldKeepCurrentValue && currentAuthoredValue !== undefined) {
        filteredValues[currentElement.id] = currentAuthoredValue;
    }

    if (isReplicatingContainerLayout(currentElement)) {
        if (Array.isArray(currentValue)) {
            const filteredChildValues = currentValue
                .map((row, index) => {
                    const childValues = resolveReplicatingContainerElementValues(row);
                    if (!isAuthoredElementValues(childValues)) {
                        return undefined;
                    }

                    let filteredChildValue: AuthoredElementValues = {};
                    for (const child of currentElement.children || []) {
                        filteredChildValue = {
                            ...filteredChildValue,
                            ...filterAuthoredElementValues(child, childValues, callback, [...parents, currentElement, index]),
                        };
                    }

                    return Object.keys(filteredChildValue).length > 0 ?
                        updateReplicatingContainerElementValues(row, filteredChildValue) :
                        undefined;
                })
                .filter((childValues): childValues is ReplicatingContainerElementValue => childValues != null);

            if (filteredChildValues.length > 0) {
                filteredValues[currentElement.id] = {type: InputMode.Literal, value: filteredChildValues};
            } else {
                delete filteredValues[currentElement.id];
            }
        }

        return filteredValues;
    }

    if (isAnyElementWithChildren(currentElement)) {
        for (const child of currentElement.children || []) {
            filteredValues = {
                ...filteredValues,
                ...filterAuthoredElementValues(child, currentElementValues, callback, [...parents, currentElement]),
            };
        }
    }

    return filteredValues;
}

export function filterEffectiveElementValues(
    currentElement: AnyElement,
    currentElementValues: EffectiveElementValues,
    callback: (element: AnyElement, value: unknown, path: Array<AnyElement | number>) => boolean,
    parents: Array<AnyElement | number> = [],
): EffectiveElementValues {
    const currentValue = currentElementValues[currentElement.id];
    const filteredValues: EffectiveElementValues = {};

    if (callback(currentElement, currentValue, parents) && currentValue !== undefined) {
        filteredValues[currentElement.id] = currentValue;
    }

    if (isReplicatingContainerLayout(currentElement) && Array.isArray(currentValue)) {
        const rows = currentValue.map((row, index) => {
            const childValues = resolveReplicatingContainerElementValues(row) as EffectiveElementValues | null;
            if (childValues == null) return undefined;

            let filteredRow: EffectiveElementValues = {};
            for (const child of currentElement.children ?? []) {
                filteredRow = {
                    ...filteredRow,
                    ...filterEffectiveElementValues(child, childValues, callback, [...parents, currentElement, index]),
                };
            }
            return Object.keys(filteredRow).length === 0 ? undefined : {
                ...(isReplicatingContainerElementValue(row) ? row : {}),
                values: filteredRow,
            };
        }).filter(row => row != null);

        if (rows.length > 0) filteredValues[currentElement.id] = rows;
        return filteredValues;
    }

    if (isAnyElementWithChildren(currentElement)) {
        for (const child of currentElement.children ?? []) {
            Object.assign(filteredValues, filterEffectiveElementValues(child, currentElementValues, callback, [...parents, currentElement]));
        }
    }
    return filteredValues;
}

export function cleanAuthoredElementValues(rootElement: AnyElement, authoredElementValues: AuthoredElementValues): AuthoredElementValues {
    // The layout does not contain the upload fields that a dynamic structure adds, so the values show where files are.
    const elementTypes = new Map(flattenElements(rootElement).map((element) => [element.id, element.type]));
    const cleanedElementValues = mapFileUploadItems(authoredElementValues, (items, path) => {
        const type = elementTypes.get(path.slice(path.lastIndexOf('/') + 1));
        return type == null || type === ElementType.FileUpload ? undefined : items;
    });

    delete cleanedElementValues[IdentityCustomerInputKey];

    return mapAuthoredElementValues(rootElement, cleanedElementValues, (element, value) => {
        if (
            element.type === ElementType.FileUpload ||
            element.type === ElementType.IdentityConfigElement ||
            element.type === ElementType.PaymentConfigElement
        ) {
            return undefined;
        }

        return value;
    });
}

export function normalizeReplicatingContainerValues(rootElement: AnyElement, authoredElementValues: AuthoredElementValues): AuthoredElementValues {
    return mapAuthoredElementValues(rootElement, authoredElementValues, (_, value) => value);
}


export function filterComputedElementStates(
    currentElement: AnyElement,
    currentElementValues: ComputedElementStates,
    callback: (element: AnyElement, value: ComputedElementState | null | undefined, path: Array<AnyElement | number>) => boolean,
    parents: Array<AnyElement | number> = [],
): ComputedElementStates {
    const currentElementState = currentElementValues[currentElement.id];
    const shouldKeepCurrentValue = callback(currentElement, currentElementState, parents);

    let filteredValues: ComputedElementStates = {};

    if (shouldKeepCurrentValue && currentElementState !== undefined) {
        filteredValues[currentElement.id] = currentElementState;
    }

    if (isReplicatingContainerLayout(currentElement)) {
        const filteredSubStates = (currentElementState?.subStates ?? [])
            .map((subState, index) => {
                const childValues = resolveComputedElementSubStateStates(subState);
                let filteredChildValue: ComputedElementStates = {};

                for (const child of currentElement.children || []) {
                    filteredChildValue = {
                        ...filteredChildValue,
                        ...filterComputedElementStates(child, childValues, callback, [...parents, currentElement, index]),
                    };
                }

                return Object.keys(filteredChildValue).length > 0 ? createComputedElementSubState(subState.id, filteredChildValue) : undefined;
            })
            .filter((childValues): childValues is ComputedElementSubState => childValues != null);

        if (filteredSubStates.length > 0) {
            filteredValues[currentElement.id] = {
                ...currentElementState,
                subStates: filteredSubStates
            };
        } else {
            delete filteredValues[currentElement.id];
        }

        return filteredValues;
    }

    if (isAnyElementWithChildren(currentElement)) {
        for (const child of currentElement.children || []) {
            filteredValues = {
                ...filteredValues,
                ...filterComputedElementStates(child, currentElementValues, callback, [...parents, currentElement]),
            };
        }
    }

    return filteredValues;
}
