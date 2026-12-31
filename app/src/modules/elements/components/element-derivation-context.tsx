import {InputMode} from '../../../models/input-mode';
import {
    applyComputedErrors,
    AuthoredElementValues,
    clearDerivedErrorsRecursively,
    ComputedElementErrors,
    ComputedElementStates,
    ComputedElementValueSource,
    createComputedElementSubState,
    createDerivedRuntimeElementData,
    DerivedRuntimeElementData,
    EffectiveElementValues,
    type EffectiveReplicatingContainerElementValue,
    hasAnyErrorRecursively,
    type ReplicatingContainerElementValue,
    resolveComputedElementSubState,
    resolveComputedElementSubStateStates,
} from '../../../models/element-data';
import {AnyElement} from '../../../models/elements/any-element';
import React, {
    createContext,
    forwardRef,
    RefObject,
    useContext,
    useEffect,
    useImperativeHandle,
    useLayoutEffect,
    useMemo,
    useRef,
    useState,
} from 'react';
import {ElementWithParents, flattenElements, flattenElementsWithParents} from '../../../utils/flatten-elements';
import {isAnyInputElement} from '../../../models/elements/form/input/any-input-element';
import {isAnyElementWithChildren} from '../../../models/elements/any-element-with-children';
import {isReplicatingContainerLayout} from '../../../models/elements/form/layout/replicating-container-layout';
import {useAppDispatch} from '../../../hooks/use-app-dispatch';
import {type ElementDerivationOptions} from '../elements-api-service';
import {showErrorSnackbar} from '../../../slices/snackbar-slice';
import {isApiError} from '../../../models/api-error';
import {
    applyElementErrorSuppressions,
    applyReplacedInputs,
    collectChangedElementErrorSuppressionTargets,
    type ElementErrorSuppressionTarget,
    mergeElementErrorSuppressionTargets,
    normalizeReplicatingContainerValues,
    preserveDerivedErrors,
    resolveFixedRows,
} from '../../../utils/element-data-utils';
import {ViewDispatcherComponent} from '../../../components/view-dispatcher/view-dispatcher.component';
import {
    type TaskViewMode,
    ViewDispatcherContextProvider,
    ViewDispatcherMode,
} from '../../../components/view-dispatcher/view-dispatcher.context';
import {type ElementDisplayContext} from '../../../data/element-type/element-child-options';
import {withAsyncWrapper} from '../../../utils/with-async-wrapper';
import {deepEquals} from '../../../utils/equality-utils';
import {type InputVariableSuggestion} from '../../../models/input-mode';
import {ErrorAlert} from '../../../components/error-alert/error-alert';

interface ElementDerivationContextProps {
    element: AnyElement;
    scrollContainerRef?: RefObject<HTMLDivElement | null>;
    authoredElementValues: AuthoredElementValues;
    onAuthoredElementValuesChange: (newData: AuthoredElementValues) => void;
    derivedData?: DerivedRuntimeElementData;
    computedErrors?: ComputedElementErrors | null;
    onDerivedDataChange?: (newData: DerivedRuntimeElementData) => void;
    disabled?: boolean;
    readOnly?: boolean;
    onDerivationStarted?: (triggeringElementData: AuthoredElementValues) => void;
    onDerivationFinished?: (derivedElementData: DerivedRuntimeElementData) => void;
    suppressErrors?: boolean;
    /**
     * Derives the authored values through a dedicated, permission-checked backend endpoint of the use case.
     * Without it, the element tree is rendered without server-side derivation.
     */
    onDerive?: (
        authoredElementValues: AuthoredElementValues,
        derivationOptions: ElementDerivationOptions,
        abort?: AbortSignal,
    ) => Promise<DerivedRuntimeElementData>;
    /**
     * Handles an event of the form. The derived data belongs to exactly the given values, because they are derived
     * right before the event is handled.
     */
    onEvent?: (values: AuthoredElementValues, event: string, derivedData: DerivedRuntimeElementData) => Promise<boolean | void>;
    /** Task actions lock the page before deriving the submitted values. */
    onTaskEvent?: (values: AuthoredElementValues, event: string, validate: () => Promise<boolean>) => Promise<void>;
    mode?: ViewDispatcherMode;
    disableValidation?: boolean;
    disableVisibilities?: boolean;
    highlightedElementId?: string | null;
    taskViewMode?: TaskViewMode | null;
    displayContext?: ElementDisplayContext | null;
    inputModesEnabled?: boolean;
    inputModeVariables?: InputVariableSuggestion[];
    deriveOnMount?: boolean;
    showErrorSummary?: boolean;
}

export interface ElementDerivationContextHandle {
    /** The derived data that the form shows. */
    derivedData: DerivedRuntimeElementData;
    replaceAuthoredElementValues: (newData: AuthoredElementValues) => Promise<DerivedRuntimeElementData>;
    /**
     * Takes over the inputs that the server replaced when it rejected an event and shows the fields that they belong to.
     * If that fails, the form keeps its inputs, so that the server rejects the next event as well.
     */
    takeOverReplacedInputs: (replacedInputs: DerivedRuntimeElementData['replacedInputs']) => Promise<void>;
    validate: () => Promise<DerivedRuntimeElementData>;
}

interface ElementDerivationContextType {
    renderMode: ViewDispatcherMode;
    isEditable: boolean;
    showInvisible: boolean;
    showTechnical: boolean;
    scrollContainerRef: RefObject<HTMLDivElement | null> | null;

    rootElement: AnyElement;
    allElements: ElementWithParents[];

    authoredElementValues: AuthoredElementValues;
    derivedRuntimeElementData: DerivedRuntimeElementData | null;
    additionalComputedErrors: ComputedElementErrors | null;

    suppressErrors?: boolean;
}

const ElementDerivationContextObject = createContext<ElementDerivationContextType | null>(null);

const ElementDerivationContextProvider = ElementDerivationContextObject.Provider;

export function useElementDerivationContext(): ElementDerivationContextType {
    const context = useContext(ElementDerivationContextObject);
    if (context == null) {
        // throw new Error('useElementDerivationContext must be used within an ElementDerivationContext');
        return {
            additionalComputedErrors: null,
            allElements: [],
            authoredElementValues: {},
            derivedRuntimeElementData: null,
            isEditable: false,
            renderMode: ViewDispatcherMode.Viewer,
            rootElement: {} as AnyElement,
            scrollContainerRef: null,
            showInvisible: false,
            showTechnical: false,
            suppressErrors: false,
        };
    }
    return context;
}


export const ElementDerivationContext = forwardRef<
    ElementDerivationContextHandle,
    ElementDerivationContextProps
>(function ElementDerivationContext(props, ref) {
    const {
        element,
        scrollContainerRef,
        authoredElementValues,
        onAuthoredElementValuesChange,
        derivedData: controlledDerivedData,
        computedErrors,
        onDerivedDataChange,
        disabled,
        readOnly,
        onDerivationStarted,
        onDerivationFinished,
        suppressErrors,
        onDerive,
        onEvent,
        onTaskEvent,
        mode: renderMode = ViewDispatcherMode.Viewer,
        disableValidation = false,
        disableVisibilities = false,
        highlightedElementId,
        taskViewMode = null,
        displayContext = null,
        inputModesEnabled = false,
        inputModeVariables = [],
        deriveOnMount = true,
        showErrorSummary = false,
    } = props;

    const dispatch = useAppDispatch();

    const [mode, setMode] = useState<'deriving' | 'busy' | 'idle'>('idle');

    const [derivationTriggerIdQueue, setDerivationTriggerIdQueue] = useState<string[]>([]);

    const [internalDerivedData, setInternalDerivedData] = useState<DerivedRuntimeElementData>(
        controlledDerivedData ?? createDerivedRuntimeElementData(),
    );
    const [errorSuppressionTargets, setErrorSuppressionTargets] = useState<ElementErrorSuppressionTarget[]>([]);
    const deriveRequestIdRef = useRef(0);

    const allElements = useMemo(() => {
        return flattenElements(element, false);
    }, [element]);

    const baseDerivedData = useMemo(() => {
        return controlledDerivedData ?? internalDerivedData;
    }, [controlledDerivedData, internalDerivedData]);

    const derivedData = useMemo(() => {
        const derivedDataWithComputedErrors = computedErrors == null || Object.keys(computedErrors).length === 0 || suppressErrors ?
            baseDerivedData :
            {
                ...baseDerivedData,
                elementStates: applyComputedErrors(computedErrors, baseDerivedData.elementStates),
            };

        if (errorSuppressionTargets.length === 0) {
            return derivedDataWithComputedErrors;
        }

        return applyElementErrorSuppressions(derivedDataWithComputedErrors, errorSuppressionTargets);
    }, [computedErrors, baseDerivedData, suppressErrors, errorSuppressionTargets]);

    const contextValue = useMemo<ElementDerivationContextType>(() => {
        const allElements = flattenElementsWithParents(element, [], false);

        return {
            renderMode: renderMode,
            isEditable: !disabled && !readOnly,
            showInvisible: false,
            showTechnical: true,
            scrollContainerRef: scrollContainerRef ?? null,

            rootElement: element,
            allElements: allElements,

            authoredElementValues: authoredElementValues,
            derivedRuntimeElementData: derivedData,
            additionalComputedErrors: computedErrors ?? null,

            suppressErrors: suppressErrors,
        };
    }, [
        disabled,
        readOnly,
        element,
        authoredElementValues,
        derivedData,
        computedErrors,
        suppressErrors,
        renderMode,
        scrollContainerRef,
    ]);

    // Debounced fields report a change with the values of the render in which they were edited. Browser autofill edits
    // many fields at once, so each change is applied to the latest data, which may be newer than the rendered data.
    const latestDataRef = useRef({authoredElementValues, baseDerivedData});
    useLayoutEffect(() => {
        // Runs after every render, so that changes rejected by the parent are dropped here too.
        latestDataRef.current = {authoredElementValues, baseDerivedData};
    });

    useEffect(() => {
        if (controlledDerivedData != null) {
            setInternalDerivedData(controlledDerivedData);
        }
    }, [controlledDerivedData]);

    useEffect(() => {
        // New external validation errors should be shown even if the field suppressed older edit-time errors.
        setErrorSuppressionTargets([]);
    }, [computedErrors]);

    useEffect(() => {
        if (!deriveOnMount) {
            return;
        }

        const controller = new AbortController();
        let isActive = true;

        setMode('busy');
        setErrorSuppressionTargets([]);
        derive(authoredElementValues, undefined, controller.signal)
            .finally(() => {
                if (isActive) {
                    setMode('idle');
                }
            });

        return () => {
            isActive = false;
            controller.abort();
        };
    }, [element, disableValidation, disableVisibilities, renderMode, deriveOnMount]);

    const handleAuthoredElementValuesChange = async (newData: AuthoredElementValues, triggeringElementIds: string[]) => {
        const latestData = latestDataRef.current;
        const [changedElementId] = triggeringElementIds;
        const normalizedNewData = normalizeReplicatingContainerValues(element, {
            ...latestData.authoredElementValues,
            [changedElementId]: newData[changedElementId],
        });
        const changedDynamicElementIds = new Set<string>();
        const patchedDerivedData = patchDerivedDataWithAuthoredValues(
            element,
            normalizedNewData,
            latestData.authoredElementValues,
            latestData.baseDerivedData,
            changedDynamicElementIds,
        );
        latestDataRef.current = {authoredElementValues: normalizedNewData, baseDerivedData: patchedDerivedData};
        setInternalDerivedData(patchedDerivedData);
        onDerivedDataChange?.(patchedDerivedData);
        onAuthoredElementValuesChange(normalizedNewData);

        const changedErrorSuppressionTargets = collectChangedElementErrorSuppressionTargets(
            element,
            latestData.authoredElementValues,
            normalizedNewData,
            latestData.baseDerivedData,
        );

        if (changedErrorSuppressionTargets.length > 0) {
            setErrorSuppressionTargets((current) => mergeElementErrorSuppressionTargets(
                current,
                changedErrorSuppressionTargets,
            ));
        }

        // Input-mode expressions have no referencedIds contract. Their own edits still require backend derivation,
        // which remains responsible for deciding whether to evaluate them or defer them in authoring contexts.
        const relevantIds: string[] = [...changedDynamicElementIds];
        const knownElements = [...allElements, ...flattenDisplayedElements(element, patchedDerivedData.elementStates)];
        for (const id of triggeringElementIds) {
            for (const element of knownElements) {
                if (checkElementReferencesId(element, id)) {
                    if (!relevantIds.includes(element.id)) {
                        relevantIds.push(element.id);
                    }
                }
            }
        }

        if (relevantIds.length === 0) {
            return;
        }

        setDerivationTriggerIdQueue((current) => [
            ...current,
            ...relevantIds,
        ]);

        // Change-driven derivation updates dependent visibility/values without surfacing validation errors.
        await deriveWithMinimumVisibleDuration(normalizedNewData, ['ALL'], patchedDerivedData);
        setDerivationTriggerIdQueue((current) => {
            const updated = [...current];
            for (const id of relevantIds) {
                const index = updated.indexOf(id);
                if (index !== -1) {
                    updated.splice(index, 1);
                }
            }
            return updated;
        });
    };

    const derive = async (
        authoredElementValues: AuthoredElementValues,
        skipErrorsForElements: string[] = ['ALL'],
        abort?: AbortSignal,
        preserveErrorsFrom?: DerivedRuntimeElementData,
    ) => {
        if (onDerive == null) {
            // Derivation executes element functions on the server, so there is no generic fallback endpoint.
            return baseDerivedData;
        }

        const normalizedAuthoredElementValues = normalizeReplicatingContainerValues(element, authoredElementValues);

        try {
            if (onDerivationStarted != null) {
                onDerivationStarted(normalizedAuthoredElementValues);
            }

            const requestId = ++deriveRequestIdRef.current;
            let derivedRuntimeElementData = await onDerive(normalizedAuthoredElementValues, {
                skipErrorsForElementIds: disableValidation && renderMode === ViewDispatcherMode.Editor ? ['ALL'] : skipErrorsForElements,
                skipVisibilitiesForElementIds: disableVisibilities && renderMode === ViewDispatcherMode.Editor ? ['ALL'] : [],
                skipOverridesForElementIds: [],
                skipValuesForElementIds: [],
            }, abort);
            const {replacedInputs} = derivedRuntimeElementData;

            if (preserveErrorsFrom != null) {
                derivedRuntimeElementData = preserveDerivedErrors(preserveErrorsFrom, derivedRuntimeElementData);
            }

            if (requestId === deriveRequestIdRef.current) {
                if (replacedInputs != null && !abort?.aborted) {
                    const latestValues = latestDataRef.current.authoredElementValues;
                    if (Object.keys(replacedInputs).some((id) => !deepEquals(latestValues[id], authoredElementValues[id]))) {
                        // Someone edited a replaced input in the meantime, so the server has to decide again.
                        return await derive(latestValues, skipErrorsForElements, abort, preserveErrorsFrom);
                    }
                    const currentValues = applyReplacedInputs(latestValues, replacedInputs);
                    latestDataRef.current = {...latestDataRef.current, authoredElementValues: currentValues};
                    onAuthoredElementValuesChange(currentValues);
                }

                setInternalDerivedData(derivedRuntimeElementData);
                onDerivedDataChange?.(derivedRuntimeElementData);

                if (onDerivationFinished != null) {
                    onDerivationFinished(derivedRuntimeElementData);
                }
            }

            return derivedRuntimeElementData;
        } catch (error) {
            if (!abort?.aborted) {
                if (isApiError(error) && error.displayableToUser) {
                    dispatch(showErrorSnackbar(error.message));
                } else {
                    console.error(error);
                    dispatch(showErrorSnackbar('Beim Verarbeiten der Eingaben ist ein unbekannter Fehler aufgetreten'));
                }
            }
        }

        // A failed request must not be interpreted as a successful inline task validation.
        return undefined;
    };

    const deriveWithMinimumVisibleDuration = (
        authoredElementValues: AuthoredElementValues,
        skipErrorsForElements: string[] = ['ALL'],
        preserveErrorsFrom?: DerivedRuntimeElementData,
    ): Promise<DerivedRuntimeElementData> => {
        return withAsyncWrapper<undefined, DerivedRuntimeElementData>({
            desiredMinRuntime: 600,
            runtimeCallback: (isRunning) => {
                setMode(isRunning ? 'deriving' : 'idle');
            },
            main: async () => await derive(authoredElementValues, skipErrorsForElements, undefined, preserveErrorsFrom)
                ?? createDerivedRuntimeElementData(),
        });
    };

    const replaceAuthoredElementValues = async (newData: AuthoredElementValues) => {
        const normalizedNewData = normalizeReplicatingContainerValues(element, newData);
        const patchedDerivedData = clearDerivedErrorsRecursively(
            patchDerivedDataWithAuthoredValues(element, normalizedNewData, authoredElementValues, baseDerivedData, new Set()),
        );

        setErrorSuppressionTargets([]);
        setInternalDerivedData(patchedDerivedData);
        onDerivedDataChange?.(patchedDerivedData);
        onAuthoredElementValuesChange(normalizedNewData);

        return await deriveWithMinimumVisibleDuration(normalizedNewData, ['ALL']);
    };

    const takeOverReplacedInputs = async (replacedInputs: DerivedRuntimeElementData['replacedInputs']) => {
        const previousValues = latestDataRef.current.authoredElementValues;
        const currentValues = applyReplacedInputs(previousValues, replacedInputs);
        latestDataRef.current = {...latestDataRef.current, authoredElementValues: currentValues};
        onAuthoredElementValuesChange(currentValues);

        if (await derive(currentValues) == null) {
            onAuthoredElementValuesChange(previousValues);
        }
    };

    const resetErrorsBeforeValidation = () => {
        const clearedData = clearDerivedErrorsRecursively(baseDerivedData);
        setInternalDerivedData(clearedData);
        // Clear externally managed results too before lifting edit-time error suppression.
        onDerivedDataChange?.(clearedData);
        setErrorSuppressionTargets([]);
    };

    const handleValidationDerive = (
        validationAuthoredElementValues: AuthoredElementValues,
        skipErrorsForElements?: string[],
    ) => {
        resetErrorsBeforeValidation();
        return deriveWithMinimumVisibleDuration(validationAuthoredElementValues, skipErrorsForElements);
    };

    useImperativeHandle(ref, () => ({
        derivedData,
        replaceAuthoredElementValues,
        takeOverReplacedInputs,
        validate: () => handleValidationDerive(authoredElementValues, []),
    }));

    return (
        <ElementDerivationContextProvider
            value={contextValue}
        >
            <ViewDispatcherContextProvider
                value={{
                    scrollContainerRef,
                    rootElement: element,
                    allElements: allElements,
                    mode: renderMode,
                    rootAuthoredElementValues: authoredElementValues,
                    rootDerivedData: derivedData,
                    showInvisibleElements: disableVisibilities && renderMode === ViewDispatcherMode.Editor,
                    highlightedElementId: highlightedElementId,
                    taskViewMode,
                    displayContext,
                    inputModesEnabled,
                    inputModeVariables,
                    readOnly,
                    showErrorSummary,
                }}
            >
                <ViewDispatcherComponent
                    element={element}
                    isBusy={mode === 'busy' || (disabled ?? false)}
                    isDeriving={mode === 'deriving'}
                    authoredElementValues={authoredElementValues}
                    derivedData={derivedData}
                    onAuthoredElementValuesChange={handleAuthoredElementValuesChange}
                    derivationTriggerIdQueue={derivationTriggerIdQueue}
                    onDerive={(authoredValues, _, skipErrorsForElements) =>
                        handleValidationDerive(authoredValues, skipErrorsForElements)
                    }
                    onEvent={(data, event) => {
                        const normalizedData = normalizeReplicatingContainerValues(element, data);
                        if (onTaskEvent) {
                            return onTaskEvent(normalizedData, event, async () => {
                                const result = await derive(normalizedData);
                                return result != null && !hasAnyErrorRecursively(result.elementStates);
                            });
                        }

                        return deriveWithMinimumVisibleDuration(normalizedData)
                            .then((derived) => {
                                setInternalDerivedData(derived);
                                if (!hasAnyErrorRecursively(derived.elementStates) && onEvent != null) {
                                    return onEvent(normalizedData, event, derived);
                                }
                                return false;
                            });
                    }}
                    onResetErrors={() => {
                        setErrorSuppressionTargets([]);
                        setInternalDerivedData((current) => {
                            return clearDerivedErrorsRecursively(current);
                        });
                    }}
                    suppressErrors={suppressErrors ?? false}
                />
                {showErrorSummary && !suppressErrors && (
                    <ErrorAlert
                        element={element}
                        authoredElementValues={authoredElementValues}
                        derivedData={derivedData}
                        description={renderMode === ViewDispatcherMode.Editor
                            ? 'Bitte korrigieren Sie Ihre Angaben und klicken Sie erneut auf „Eingaben validieren“.'
                            : undefined}
                    />
                )}
            </ViewDispatcherContextProvider>
        </ElementDerivationContextProvider>
    );
});

/** The elements as displayed, because a dynamic structure can contain other elements than the definition. */
function flattenDisplayedElements(definedElement: AnyElement, elementStates: ComputedElementStates): AnyElement[] {
    const element = elementStates[definedElement.id]?.override ?? definedElement;
    const childStates = isReplicatingContainerLayout(element)
        // The server does not know a new row yet, so its elements have no states.
        ? [...(elementStates[element.id]?.subStates ?? []).map((row) => resolveComputedElementSubStateStates(row)), {}]
        : [elementStates];
    const children: AnyElement[] = isAnyElementWithChildren(element) ? element.children ?? [] : [];
    return [element, ...childStates.flatMap((states) => children.flatMap((child) => flattenDisplayedElements(child, states)))];
}

function checkElementReferencesId(element: AnyElement, id: string): boolean {
    if (element.visibility?.referencedIds?.includes(id)) {
        return true;
    }
    if (element.override?.referencedIds?.includes(id)) {
        return true;
    }
    if (isAnyInputElement(element)) {
        if (element.value?.referencedIds?.includes(id)) {
            return true;
        }
    }
    return false;
}

function patchDerivedDataWithAuthoredValues(
    rootElement: AnyElement,
    authoredElementValues: AuthoredElementValues,
    previousAuthoredElementValues: AuthoredElementValues,
    derivedData: DerivedRuntimeElementData,
    changedDynamicElementIds: Set<string>,
): DerivedRuntimeElementData {
    const effectiveValues = {
        ...derivedData.effectiveValues,
    };

    const elementStates = patchComputedElementStatesWithAuthoredValues(
        rootElement,
        authoredElementValues,
        previousAuthoredElementValues,
        derivedData.elementStates,
        effectiveValues,
        changedDynamicElementIds,
    );

    return createDerivedRuntimeElementData({
        ...derivedData,
        effectiveValues,
        elementStates,
    });
}

function patchComputedElementStatesWithAuthoredValues(
    definedElement: AnyElement,
    authoredElementValues: AuthoredElementValues,
    previousAuthoredElementValues: AuthoredElementValues,
    currentElementStates: ComputedElementStates,
    effectiveValues: EffectiveElementValues,
    changedDynamicElementIds: Set<string>,
): ComputedElementStates {
    // A dynamic structure can enable or lock an element and contain other children.
    const currentElement = currentElementStates[definedElement.id]?.override ?? definedElement;
    const hasAuthoredValue = Object.prototype.hasOwnProperty.call(authoredElementValues, currentElement.id);
    const authoredValue = authoredElementValues[currentElement.id];
    const previousAuthoredValue = previousAuthoredElementValues[currentElement.id];
    const currentElementState = currentElementStates[currentElement.id];
    let nextElementStates = currentElementStates;

    if (
        isAnyInputElement(currentElement) &&
        hasAuthoredValue &&
        !currentElement.disabled &&
        !currentElement.technical &&
        currentElementState?.valueSource !== ComputedElementValueSource.Identity &&
        currentElementState?.disabled !== true
    ) {
        if (authoredValue != null && authoredValue.type !== InputMode.Literal) {
            // Editing another field must not erase an existing result or the states of a dynamic container.
            if (deepEquals(authoredValue, previousAuthoredValue)) {
                return nextElementStates;
            }
            changedDynamicElementIds.add(currentElement.id);
        } else if (previousAuthoredValue != null && previousAuthoredValue.type !== InputMode.Literal) {
            // Re-derive mode switches too, so an in-flight expression result cannot replace the new literal.
            changedDynamicElementIds.add(currentElement.id);
        }
        nextElementStates = {
            ...nextElementStates,
            [currentElement.id]: {
                ...(currentElementState ?? {}),
                valueSource: ComputedElementValueSource.Authored,
            },
        };
        const optimisticEffectiveValue = authoredValue?.type === InputMode.Literal ? authoredValue.value : null;
        const previousEffectiveValue = effectiveValues[currentElement.id];
        effectiveValues[currentElement.id] = optimisticEffectiveValue;

        if (isReplicatingContainerLayout(currentElement)) {
            const previousRows: EffectiveReplicatingContainerElementValue[] = Array.isArray(previousEffectiveValue)
                ? previousEffectiveValue : [];
            const previousAuthoredRows: ReplicatingContainerElementValue[] =
                previousAuthoredValue?.type === InputMode.Literal && Array.isArray(previousAuthoredValue.value)
                    ? previousAuthoredValue.value : [];
            const authoredRows: ReplicatingContainerElementValue[] | null = Array.isArray(optimisticEffectiveValue)
                ? optimisticEffectiveValue : null;
            const rows = currentElementState?.rowsFixed
                ? resolveFixedRows(currentElement, previousEffectiveValue, authoredRows) : authoredRows;
            const projectedRows = rows?.map((row, index) => {
                const rowId = row.id;
                const previousRow = rowId != null
                    ? previousRows.find((candidate) => candidate.id === rowId)
                    : previousRows[index];
                const previousAuthoredRow = rowId != null
                    ? previousAuthoredRows.find((candidate) => candidate.id === rowId)
                    : previousAuthoredRows[index];
                const previousSubState = resolveComputedElementSubState(currentElementState?.subStates, rowId, index);
                const rowEffectiveValues = {...previousRow?.values};
                let rowStates = resolveComputedElementSubStateStates(previousSubState);

                // Only schema-defined child fields contain authored envelopes. Ordinary object payloads remain opaque.
                // Match prior values by row ID so reordering cannot move derived or identity values to another row.
                for (const child of currentElement.children ?? []) {
                    rowStates = patchComputedElementStatesWithAuthoredValues(
                        child,
                        row.values ?? {},
                        previousAuthoredRow?.values ?? {},
                        rowStates,
                        rowEffectiveValues,
                        changedDynamicElementIds,
                    );
                }

                return {
                    row: {id: rowId, values: rowEffectiveValues},
                    state: createComputedElementSubState(rowId, rowStates),
                };
            });
            effectiveValues[currentElement.id] = projectedRows?.map(({row}) => row) ?? optimisticEffectiveValue;
            nextElementStates[currentElement.id] = {
                ...nextElementStates[currentElement.id],
                subStates: projectedRows?.map(({state}) => state) ?? null,
            };
        }
    }

    if (isReplicatingContainerLayout(currentElement)) {
        return nextElementStates;
    }

    if (isAnyElementWithChildren(currentElement)) {
        for (const child of currentElement.children ?? []) {
            nextElementStates = patchComputedElementStatesWithAuthoredValues(
                child,
                authoredElementValues,
                previousAuthoredElementValues,
                nextElementStates,
                effectiveValues,
                changedDynamicElementIds,
            );
        }
    }

    return nextElementStates;
}
