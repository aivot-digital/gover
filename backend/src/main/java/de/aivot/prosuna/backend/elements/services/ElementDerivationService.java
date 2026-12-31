package de.aivot.prosuna.backend.elements.services;

import de.aivot.prosuna.backend.core.services.JsonMapperFactory;
import de.aivot.prosuna.backend.elements.enums.EffectiveValueSource;
import de.aivot.prosuna.backend.elements.enums.InputMode;
import de.aivot.prosuna.backend.elements.enums.InputModeEvaluationContext;
import de.aivot.prosuna.backend.elements.exceptions.DerivationException;
import de.aivot.prosuna.backend.elements.models.*;
import de.aivot.prosuna.backend.elements.models.elements.BaseElement;
import de.aivot.prosuna.backend.elements.models.elements.BaseInputElement;
import de.aivot.prosuna.backend.elements.models.elements.DynamicTextElement;
import de.aivot.prosuna.backend.elements.models.elements.InputElement;
import de.aivot.prosuna.backend.elements.models.elements.LayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.DomainAndUserSelectInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.SelectInputElement;
import de.aivot.prosuna.backend.elements.uiPresets.AssignmentContextPreset;
import de.aivot.prosuna.backend.elements.models.elements.form.input.TextInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.AssetSelectInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.CodeInputElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.ReplicatingContainerLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.ReplicatingContainerLayoutElementValue;
import de.aivot.prosuna.backend.elements.models.elements.layout.EffectiveReplicatingContainerLayoutElementValue;
import de.aivot.prosuna.backend.elements.models.elements.layout.SummaryLayoutElement;
import de.aivot.prosuna.backend.elements.models.input.AuthoredInputValue;
import de.aivot.prosuna.backend.elements.models.input.LiteralAuthoredInputValue;
import de.aivot.prosuna.backend.elements.models.input.LowCodeAuthoredInputValue;
import de.aivot.prosuna.backend.elements.models.input.NoCodeAuthoredInputValue;
import de.aivot.prosuna.backend.elements.models.input.VariableAuthoredInputValue;
import de.aivot.prosuna.backend.exceptions.ValidationException;
import de.aivot.prosuna.backend.identity.models.IdentityData;
import de.aivot.prosuna.backend.identity.models.IdentityDataMap;
import de.aivot.prosuna.backend.identity.enums.IdentityType;
import de.aivot.prosuna.backend.javascript.exceptions.ScriptChangeRejectedException;
import de.aivot.prosuna.backend.javascript.exceptions.JavascriptException;
import de.aivot.prosuna.backend.javascript.models.JavascriptResult;
import de.aivot.prosuna.backend.javascript.models.JavascriptCode;
import de.aivot.prosuna.backend.javascript.services.JavascriptEngine;
import de.aivot.prosuna.backend.javascript.services.JavascriptEngineFactoryService;
import de.aivot.prosuna.backend.markdown.utils.MarkdownRenderer;
import de.aivot.prosuna.backend.nocode.models.NoCodeResult;
import de.aivot.prosuna.backend.nocode.services.NoCodeEvaluationService;
import de.aivot.prosuna.backend.process.enums.TemplateOutputFormat;
import de.aivot.prosuna.backend.process.models.ProcessExecutionData;
import de.aivot.prosuna.backend.process.services.TemplateRenderService;
import de.aivot.prosuna.backend.process.utils.TemplateValueFormatter;
import de.aivot.prosuna.backend.submission.services.ElementDataTransformService;
import de.aivot.prosuna.backend.utils.ElementResolver;
import de.aivot.prosuna.backend.utils.StringUtils;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import tools.jackson.core.type.TypeReference;

import java.io.Serializable;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Collection;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Centralizes runtime derivation for form elements so the rest of the system can work with one consistent interpretation of a form definition.
 * <p>
 * Form rendering, validation, submission payload generation and process views all depend on the same questions being answered in the same order: whether an element is overridden,
 * whether it is visible, which value is effectively active and whether that value is valid. Keeping that pipeline in one service prevents callers from re-implementing partial
 * logic and accidentally observing different runtime states for the same form data.
 * <p>
 * The service also preserves contextual behavior for replicated containers. Child rows derive their own values and errors against row-local data, while still being able to
 * reference root-level state when expressions need it. Dependent selects read their referenced select from the row, a surrounding row or the form level, whichever contains it.
 */
@Service
public class ElementDerivationService {
    private final JavascriptEngineFactoryService javascriptEngineFactoryService;
    private final NoCodeEvaluationService noCodeEvaluationService;
    private final ElementDataTransformService elementDataTransformService;
    private final CodeListElementOptionsService codeListElementOptionsService;
    private final AuthoredInputValueService authoredInputValueService;
    private final InputVariableResolver inputVariableResolver;
    private final TemplateRenderService templateRenderService;
    private final AssetSelectionValidationService assetSelectionValidationService;

    @Nonnull
    public DerivedRuntimeElementData derive(@Nonnull BaseElement element, @Nonnull AuthoredElementValues authoredElementValues) {
        var edr = new ElementDerivationRequest(
                element,
                authoredElementValues
        );

        return derive(edr);
    }

    /**
     * Wires the collaborators that execute dynamic expressions and expose the derived runtime state in the payload shape expected by those expressions.
     *
     * @param javascriptEngineFactoryService supplies fresh JavaScript engines so derivations do not share mutable evaluator state across requests
     * @param noCodeEvaluationService        evaluates declarative expressions so the derivation pipeline can treat scripted and no-code rules uniformly
     * @param elementDataTransformService    builds the `$` payload view because dynamic rules should reason about destination-shaped data instead of internal element-id maps
     */
    @Autowired
    public ElementDerivationService(
            JavascriptEngineFactoryService javascriptEngineFactoryService,
            NoCodeEvaluationService noCodeEvaluationService,
            ElementDataTransformService elementDataTransformService,
            CodeListElementOptionsService codeListElementOptionsService,
            AuthoredInputValueService authoredInputValueService,
            InputVariableResolver inputVariableResolver,
            TemplateRenderService templateRenderService,
            @Nonnull AssetSelectionValidationService assetSelectionValidationService) {
        this.javascriptEngineFactoryService = javascriptEngineFactoryService;
        this.noCodeEvaluationService = noCodeEvaluationService;
        this.elementDataTransformService = elementDataTransformService;
        this.codeListElementOptionsService = codeListElementOptionsService;
        this.authoredInputValueService = authoredInputValueService;
        this.inputVariableResolver = inputVariableResolver;
        this.templateRenderService = templateRenderService;
        this.assetSelectionValidationService = assetSelectionValidationService;
    }

    /**
     * Convenience constructor for isolated consumers that already construct the derivation service manually.
     */
    public ElementDerivationService(
            JavascriptEngineFactoryService javascriptEngineFactoryService,
            NoCodeEvaluationService noCodeEvaluationService,
            ElementDataTransformService elementDataTransformService,
            CodeListElementOptionsService codeListElementOptionsService,
            AuthoredInputValueService authoredInputValueService,
            InputVariableResolver inputVariableResolver,
            @Nonnull AssetSelectionValidationService assetSelectionValidationService) {
        this(
                javascriptEngineFactoryService,
                noCodeEvaluationService,
                elementDataTransformService,
                codeListElementOptionsService,
                authoredInputValueService,
                inputVariableResolver,
                new TemplateRenderService(javascriptEngineFactoryService),
                assetSelectionValidationService
        );
    }

    @Nonnull
    public DerivedRuntimeElementData derive(@Nonnull ElementDerivationRequest request) {
        return derive(request, new IdentityDataMap(), new ElementDerivationLogger());
    }

    @Nonnull
    public DerivedRuntimeElementData derive(@Nonnull ElementDerivationRequest request,
                                            @Nonnull InputModeEvaluationContext inputModeContext) {
        return derive(request, new IdentityDataMap(), new ElementDerivationLogger(), inputModeContext);
    }

    /**
     * Produces the runtime view of a form tree for one authored data set.
     * <p>
     * A single entry point matters because callers need the effective values and the computed element states to come from the same derivation pass. Running visibility, value
     * derivation and validation separately would allow later stages to observe a different state than earlier ones, especially once overrides and replicated rows are involved.
     *
     * @param request bundles the form tree, authored values and derivation options so the pipeline operates on one coherent snapshot
     * @param logger  captures expression output and failures because derivation is dynamic and must remain diagnosable without changing the return type
     * @return the effective values and computed element states that describe the form at runtime
     */
    @Nonnull
    public DerivedRuntimeElementData derive(@Nonnull ElementDerivationRequest request,
                                            @Nonnull IdentityDataMap identities,
                                            @Nonnull ElementDerivationLogger logger) {
        return derive(request, identities, logger, InputModeEvaluationContext.LiteralOnly);
    }

    @Nonnull
    public DerivedRuntimeElementData derive(@Nonnull ElementDerivationRequest request,
                                            @Nonnull IdentityDataMap identities,
                                            @Nonnull ElementDerivationLogger logger,
                                            @Nonnull InputModeEvaluationContext inputModeContext) {
        var javascriptEngine = javascriptEngineFactoryService
                .getEngine();

        // Create the values container for the effective values.
        // Effective values are either the computed values or authored values.
        var effectiveElementValues = new EffectiveElementValues();

        // Create the container for the computed element states.
        // These contain metainformation about elements.
        var computedElementStates = new ComputedElementStates();

        var selectDependencies = SelectDependencies.of(request.element());

        derive(
                javascriptEngine,
                request.element(),
                request.element(),
                new ValueScope(null, null, effectiveElementValues, computedElementStates),
                selectDependencies,
                request.processExecutionData(),
                request.authoredElementValues(),
                effectiveElementValues,
                computedElementStates,
                request.derivationOptions(),
                true,
                identities,
                logger,
                inputModeContext,
                false
        );

        checkDeferredSelectDependencies(selectDependencies);

        var derivedData = new DerivedRuntimeElementData(
                effectiveElementValues,
                computedElementStates
        );
        checkRows(request, derivedData);
        return derivedData;
    }

    /** Rows of the process data would otherwise silently lose data or changes. */
    private void checkRows(@Nonnull ElementDerivationRequest request, @Nonnull DerivedRuntimeElementData derivedData) {
        var options = request.derivationOptions();
        if (options.getPrefilledValues() == null || options.containsSkipErrors(request.element().getId())) {
            return;
        }

        elementDataTransformService.findRowConflicts(
                List.of(request.element()),
                derivedData,
                request.processExecutionData().getProcessData(),
                options.getPrefilledValues(),
                List.of()
        ).forEach(conflict -> {
            if (conflict.state().getError() == null && !options.containsSkipErrors(conflict.list().getId())) {
                conflict.state().setError(conflict.decidingList() == null
                        ? "Die Datensätze dieser Liste lassen sich den vorhandenen Vorgangsdaten nicht eindeutig zuordnen. "
                                + "Damit keine Angaben verloren gehen, kann die Aufgabe nicht abgeschlossen werden. Die Liste oder ihre Berechnung muss im Prozess angepasst werden."
                        : "Diese Liste und " + (StringUtils.isNullOrEmpty(conflict.decidingList().getLabel())
                                ? "eine andere Liste" : "die Liste " + StringUtils.quote(conflict.decidingList().getLabel()))
                                + " enthalten Angaben zu denselben Datensätzen, wurden aber unterschiedlich geändert. Fügen Sie Datensätze in beiden Listen gleich hinzu "
                                + "und löschen oder verschieben Sie sie auch in beiden gleich, damit keine Änderungen verloren gehen.");
            }
        });
    }

    /**
     * Walks the element tree in the order required to keep later decisions dependent on earlier ones.
     * <p>
     * Overrides are derived first because they may change the element definition that visibility, value and validation rules should use. Visibility is derived before values so
     * hidden elements do not accumulate stale runtime data unnecessarily. Values are derived before errors because validation must run against the value the user or the derivation
     * logic will actually see.
     * <p>
     * The recursive shape also preserves row-local state for replicating containers. Each repeated item gets its own authored/effective maps and child state container so
     * row-specific rules do not bleed into siblings.
     */
    private void derive(
            @Nonnull JavascriptEngine javascriptEngine,
            @Nonnull BaseElement rootElement,
            @Nonnull BaseElement currentElement,
            @Nonnull ValueScope scope,
            @Nonnull SelectDependencies selectDependencies,
            @Nonnull ProcessExecutionData processExecutionData,
            @Nonnull AuthoredElementValues authoredElementValues,
            @Nonnull EffectiveElementValues effectiveElementValues,
            @Nonnull ComputedElementStates computedElementStates,
            @Nonnull ElementDerivationOptions options,
            @Nonnull Boolean isParentVisible,
            @Nonnull IdentityDataMap identities,
            @Nonnull ElementDerivationLogger logger,
            @Nonnull InputModeEvaluationContext inputModeContext,
            boolean valuesAlreadyResolved
    ) {
        var elementState = new ComputedElementState();
        computedElementStates.put(currentElement.getId(), elementState);

        var step = DerivationStep.Structure;
        try {
            var definedElement = options.findReplacedElement(currentElement.getId());
            if (definedElement == null) {
                definedElement = currentElement;
            } else if (!Objects.equals(definedElement.getId(), currentElement.getId())
                       || !Objects.equals(definedElement.getType(), currentElement.getType())) {
                throw new DerivationException(currentElement, "Das ersetzende Element hat eine andere ID oder einen anderen Typ als das ursprüngliche Element.");
            }

            BaseElement overrideElement;
            if (isParentVisible) {
                overrideElement = deriveOverride(
                        javascriptEngine,
                        rootElement,
                        definedElement,
                        authoredElementValues,
                        effectiveElementValues,
                        computedElementStates,
                        processExecutionData,
                        options,
                        logger
                );
                elementState.setOverride(overrideElement);
            } else {
                overrideElement = null;
            }

            var actualElement = overrideElement != null
                    ? overrideElement
                    : definedElement;
            // Overrides may alter presentation, but the dynamic-input policy is trusted backend configuration.
            if (actualElement instanceof BaseInputElement<?> actualInput && currentElement instanceof BaseInputElement<?> declaredInput) {
                actualInput.setInputModePolicy(declaredInput.getInputModePolicy());
            }
            if (actualElement instanceof DynamicTextElement actualText) {
                actualText.setDynamicTextPolicy(currentElement instanceof DynamicTextElement declaredText
                        ? declaredText.getDynamicTextPolicy() : null);
            }
            step = DerivationStep.Element;
            actualElement = codeListElementOptionsService.resolve(actualElement);
            if (actualElement != currentElement) {
                elementState.setOverride(actualElement);
            }

            var childOptions = options.copyForUseInChild(currentElement.getId());
            // Check if it's a SummaryLayout and prevent the error derivation for all children because they cannot be changed by the user and potential errors cannot be fixed.
            if (actualElement instanceof SummaryLayoutElement) {
                childOptions.getSkipErrorsForElementIds().add(ElementDerivationOptions.ALL_ELEMENTS);
            }

            step = DerivationStep.Visibility;
            var isVisible = isParentVisible && deriveVisibility(
                    javascriptEngine,
                    rootElement,
                    actualElement,
                    authoredElementValues,
                    effectiveElementValues,
                    computedElementStates,
                    processExecutionData,
                    options,
                    logger
            );
            elementState.setVisible(isVisible);

            var childRowValuesAlreadyResolved = valuesAlreadyResolved;
            Runnable deferredContainerValidation = null;
            if (isVisible && actualElement instanceof InputElement<?> inputElement) {
                // Customers cannot fill disabled or technical inputs. When their input is derived, values sent for such
                // inputs anyway are ignored. The input takes its value from trusted server data, such as the process data
                // a task is prefilled with, or else the computed value or no value, as if the input was untouched.
                // Rows a container computed on the server are no customer input, so their values are kept.
                // The same applies to inputs that the server has locked for the moment.
                var locked = options.containsLocked(currentElement.getId());
                elementState.setDisabled(locked);
                var protectedInput = !valuesAlreadyResolved
                        && (locked || options.isIgnoreAuthoredValuesOfNonEditableInputs() && isNonEditableInput(inputElement));
                var valueSource = protectedInput
                        ? options.getTrustedAuthoredValues()
                        : authoredElementValues;
                var hasAuthoredValue = valueSource != null && valueSource
                        .containsKey(currentElement.getId());
                var authoredValue = valueSource == null ? null : valueSource
                        .getOrDefault(currentElement.getId(), null);
                if (!valuesAlreadyResolved && !protectedInput
                        && inputElement instanceof ReplicatingContainerLayoutElement
                        && options.containsFixedRows(currentElement.getId())) {
                    elementState.setRowsFixed(true);
                    var trustedValues = options.getTrustedAuthoredValues();
                    // Without trusted rows, the container takes its computed rows or none, like a locked input.
                    hasAuthoredValue = trustedValues != null && trustedValues.containsKey(currentElement.getId());
                    authoredValue = !hasAuthoredValue ? null : new LiteralAuthoredInputValue(
                            ReplicatingContainerLayoutElement.keepKnownRows(
                                    trustedValues.getLiteral(currentElement.getId()),
                                    authoredElementValues.getLiteral(currentElement.getId())
                            ));
                }

                step = DerivationStep.Value;
                var resolvedValue = deriveEffectiveValue(
                        javascriptEngine,
                        rootElement,
                        inputElement,
                        scope,
                        selectDependencies,
                        authoredElementValues,
                        effectiveElementValues,
                        computedElementStates,
                        processExecutionData,
                        options,
                        hasAuthoredValue,
                        authoredValue,
                        elementState,
                        identities,
                        logger,
                        inputModeContext,
                        valuesAlreadyResolved
                );
                // Callers persist request data, such as uploaded files, only for inputs that take their authored value.
                elementState.setAuthoredValueAdopted(!protectedInput
                        && !valuesAlreadyResolved
                        && elementState.getValueSource() == EffectiveValueSource.Authored);
                var effectiveValue = resolvedValue.value();
                // Node-specific authoring validation receives null for dynamic values. Preserve why the value is
                // absent so it can defer only value-dependent checks instead of treating the field as empty.
                elementState.setInputValueDeferred(resolvedValue.skipValueValidation() && resolvedValue.dynamic());
                if (!resolvedValue.skipValueValidation()) {
                    if (resolvedValue.dynamic() && inputElement instanceof DomainAndUserSelectInputElement
                            && !DomainAndUserSelectInputElement.isValidSelectionList(effectiveValue)) {
                        effectiveElementValues.remove(currentElement.getId());
                        throw new DerivationException(actualElement,
                                "Geben Sie für den Personenkreis eine nicht leere Liste mit Typ und ID je Eintrag zurück.");
                    }
                    var hasEffectiveRows = resolvedValue.dynamic() || elementState.getValueSource() == EffectiveValueSource.Derived;
                    childRowValuesAlreadyResolved |= hasEffectiveRows;
                    effectiveValue = hasEffectiveRows && inputElement instanceof ReplicatingContainerLayoutElement
                            ? formatEffectiveReplicatingContainerValue(
                                    (ReplicatingContainerLayoutElement) inputElement,
                                    effectiveValue
                            )
                            : inputElement.formatValue(effectiveValue);
                    if (resolvedValue.dynamic() && resolvedValue.value() != null && effectiveValue == null) {
                        effectiveElementValues.remove(currentElement.getId());
                        throw new DerivationException(
                                (BaseElement) inputElement,
                                "Der dynamische Eingabewert kann nicht in den Typ des Feldes konvertiert werden."
                        );
                    }
                    if (effectiveValue instanceof String s
                            && !(inputElement instanceof CodeInputElement code && Boolean.TRUE.equals(code.getPreserveWhitespace()))) {
                        effectiveValue = s.trim();
                    }
                }
                effectiveElementValues.put(currentElement.getId(), effectiveValue);

                // A required expression may resolve to empty text. Missing inputs and blank literals
                // still need the ordinary required check, even when deriving an existing configuration.
                boolean emptyResolvedText = inputModeContext == InputModeEvaluationContext.Runtime
                        && currentElement instanceof TextInputElement text && text.allowsEmptyResolvedValue()
                        && (effectiveValue == null || "".equals(effectiveValue))
                        && (resolvedValue.dynamic() || text.getDynamicTextPolicy() != null
                                && authoredValue instanceof LiteralAuthoredInputValue(_, String template) && !template.isBlank());
                if (!resolvedValue.skipValueValidation() && !emptyResolvedText) {
                    var validatedValue = effectiveValue;
                    Runnable validation = () -> {
                        var err = deriveError(
                                javascriptEngine,
                                rootElement,
                                inputElement,
                                authoredElementValues,
                                effectiveElementValues,
                                computedElementStates,
                                processExecutionData,
                                options,
                                validatedValue,
                                elementState,
                                logger,
                                inputModeContext
                        );

                        if (err != null) {
                            elementState.setError(err.error);
                            elementState.setErrorDetails(err.errorDetails);
                        }
                    };

                    // Until its rows are derived, a container's value still holds the authored input-mode envelopes of
                    // their inputs. Its validation therefore runs after the rows, so it reads their effective values.
                    if (inputElement instanceof ReplicatingContainerLayoutElement) {
                        deferredContainerValidation = validation;
                    } else {
                        step = DerivationStep.Validation;
                        validation.run();
                    }
                }
            }

            step = DerivationStep.Element;
            if (actualElement instanceof ReplicatingContainerLayoutElement replicatingContainer) {
                // Extract the effective child data set list as a raw object to work with.
                var rawEffectiveChildDataSetList = effectiveElementValues
                        .get(replicatingContainer.getId());

                // Create a new container list to hold the computed element states for all child data sets.
                // Add this to the existing element state of the replicating list container.
                elementState.setSubStates(new LinkedList<>());

                // Test if the child data is a list of child data sets.
                if (rawEffectiveChildDataSetList instanceof List<?> effectiveChildDataSetList) {
                    // Expressions in rows only see the row's values, so "$" carries the values outside the rows, as it does outside
                    // the container. The container's own value still holds the authored rows until they are derived, so it stays out.
                    var valuesOutsideRows = new EffectiveElementValues();
                    valuesOutsideRows.putAll(effectiveElementValues);
                    valuesOutsideRows.remove(replicatingContainer.getId());
                    var rowProcessExecutionData = processExecutionData.patchWithElementData(
                            elementDataTransformService,
                            rootElement,
                            valuesOutsideRows,
                            computedElementStates,
                            options.getPrefilledValues()
                    );

                    var effectiveRows = new LinkedList<EffectiveReplicatingContainerLayoutElementValue>();
                    var claimedTrustedRowIds = new HashSet<String>();
                    // Computed rows often lack an ID, but views and callers match rows by it in later requests.
                    if (childRowValuesAlreadyResolved) {
                        AuthoredInputValueService.assignComputedRowIds(replicatingContainer.getId(), effectiveChildDataSetList);
                    }
                    // Iterate through the list of all child data sets.
                    for (var itemIndex = 0; itemIndex < effectiveChildDataSetList.size(); itemIndex++) {
                        var rawEffectiveChildDataSet = effectiveChildDataSetList.get(itemIndex);
                        if (rawEffectiveChildDataSet instanceof ReplicatingContainerLayoutElementValue effectiveChildDataSet) {
                            // Create a new container for the computed element states of the current child data set.
                            // Add this to the list of computed element states of the replicating list container.
                            var childItemElementStates = new ComputedElementStates();
                            elementState
                                    .getSubStates()
                                    .add(ComputedElementSubState.of(effectiveChildDataSet.getId(), childItemElementStates));

                            var childAuthoredElementValues = effectiveChildDataSet.getValues() == null
                                    ? new AuthoredElementValues()
                                    : effectiveChildDataSet.getValues();
                            // Row-local effective values must be rebuilt from visible descendants only.
                            var childEffectiveElementValues = new EffectiveElementValues();

                            var rowOptions = childOptions.copyForUseInRow(replicatingContainer.getId(), effectiveChildDataSet.getId());
                            if (childOptions.getTrustedAuthoredValues() != null) {
                                rowOptions.setTrustedAuthoredValues(findTrustedRowValues(
                                        childOptions.getTrustedAuthoredValues().getLiteral(replicatingContainer.getId()),
                                        effectiveChildDataSet.getId(),
                                        claimedTrustedRowIds
                                ));
                            }

                            for (var currentChildElement : replicatingContainer.getChildren()) {
                                derive(
                                        javascriptEngine,
                                        rootElement,
                                        currentChildElement,
                                        new ValueScope(scope, replicatingContainer.getId(), childEffectiveElementValues,
                                                childItemElementStates),
                                        selectDependencies,
                                        rowProcessExecutionData,
                                        childAuthoredElementValues,
                                        childEffectiveElementValues,
                                        childItemElementStates,
                                        rowOptions,
                                        isVisible,
                                        identities,
                                        logger,
                                        inputModeContext,
                                        childRowValuesAlreadyResolved
                                );
                            }

                            effectiveRows.add(new EffectiveReplicatingContainerLayoutElementValue()
                                    .setId(effectiveChildDataSet.getId())
                                    .setValues(childEffectiveElementValues));
                        }
                    }
                    effectiveElementValues.put(replicatingContainer.getId(), effectiveRows);

                    // Rows that do not come from the authored value, such as the trusted rows of a protected
                    // container, contain no authored value of their inputs either.
                    if (!elementState.isAuthoredValueAdopted()) {
                        clearAuthoredValueAdoption(elementState.getSubStates());
                    }
                }

                if (deferredContainerValidation != null) {
                    step = DerivationStep.Validation;
                    deferredContainerValidation.run();
                }
            } else if (actualElement instanceof LayoutElement<?> layoutElement) {
                var children = layoutElement.getChildren();
                var childValues = layoutElement instanceof AssignmentContextPreset assignment
                        ? assignment.childValues(authoredElementValues) : authoredElementValues;
                for (var child : children) {
                    derive(
                            javascriptEngine,
                            rootElement,
                            child,
                            scope,
                            selectDependencies,
                            processExecutionData,
                            childValues,
                            effectiveElementValues,
                            computedElementStates,
                            childOptions,
                            isVisible,
                            identities,
                            logger,
                            inputModeContext,
                            valuesAlreadyResolved
                    );
                }
                if (isVisible && layoutElement instanceof AssignmentContextPreset assignment
                        && assignment.hasUnsupportedRepeatPreference(childValues)) {
                    computedElementStates.get(AssignmentContextPreset.generalId(assignment.getId()))
                            .setError("Eine Bevorzugung bei erneuter Ausführung ist hier nicht zulässig.");
                }
            }
        } catch (Exception e) {
            logger.error(currentElement, e);
            elementState.setDerivationFailed(true).setErrorDetails(null);
            if (ScriptChangeRejectedException.isCauseOf(e)) {
                // Callers recognize a rejected change by this message, so it is the same for everybody.
                elementState.setError(ScriptChangeRejectedException.MESSAGE);
                return;
            }
            switch (options.getErrorContext()) {
                case Customer -> elementState.setError(currentElement instanceof InputElement<?>
                        ? "Bei der Berechnung dieses Feldes ist ein Fehler aufgetreten."
                        : "Bei der Berechnung des Formulars ist ein Fehler aufgetreten.");
                case Editor -> {
                    var diagnostic = new DerivationDiagnostic(step, Objects.requireNonNullElse(e.getMessage(), e.getClass().getName()));
                    elementState.setError(step.editorMessage).setErrorDetails(Map.of("derivation", diagnostic));
                }
                case Internal -> elementState.setError(Objects.requireNonNullElse(e.getMessage(), step.editorMessage));
            }
        }
    }

    private record DerivationDiagnostic(@Nonnull DerivationStep step, @Nonnull String message) implements Serializable {
    }

    private enum DerivationStep {
        Structure("Die Struktur konnte nicht berechnet werden. Prüfen Sie die Einstellungen unter „Dynamische Struktur“."),
        Visibility("Die Sichtbarkeit konnte nicht bestimmt werden. Prüfen Sie die Einstellungen unter „Sichtbarkeit“."),
        Value("Der Wert konnte nicht berechnet werden. Prüfen Sie die Einstellungen unter „Dynamischer Wert“."),
        Validation("Die Eingabe konnte nicht geprüft werden. Prüfen Sie die Einstellungen unter „Validierung“."),
        Element("Das Formularelement konnte nicht verarbeitet werden. Prüfen Sie die Einstellungen des Elements.");

        @Nonnull
        private final String editorMessage;

        DerivationStep(@Nonnull String editorMessage) {
            this.editorMessage = editorMessage;
        }
    }


    /**
     * Resolves a runtime override when the form definition allows the current element to mutate itself dynamically.
     * <p>
     * Overrides exist so authors can adapt labels, options or other element properties to the current runtime context without duplicating the surrounding form structure. The
     * method keeps that flexibility constrained by forbidding changes to id and type, because the rest of the derivation pipeline relies on stable identity and stable element
     * semantics.
     *
     * @return the derived replacement element, or {@code null} when the original element definition should stay in effect
     * @throws DerivationException when dynamic override logic produces an invalid or structurally incompatible element
     */
    @Nullable
    private BaseElement deriveOverride(
            @Nonnull JavascriptEngine javascriptEngine,
            @Nonnull BaseElement rootElement,
            @Nonnull BaseElement currentElement,
            @Nonnull AuthoredElementValues authoredElementValues,
            @Nonnull EffectiveElementValues effectiveElementValues,
            @Nonnull ComputedElementStates computedElementStates,
            @Nonnull ProcessExecutionData processExecutionData,
            @Nonnull ElementDerivationOptions options,
            @Nonnull ElementDerivationLogger logger
    ) throws DerivationException {
        if (options.containsSkipOverrides(currentElement.getId())) {
            return null;
        }

        var override = currentElement.getOverride();

        if (override == null || override.getType() == null) {
            return null; // No override to derive if the element has no override
        }

        // Determine if override generation should be done with JavaScript code
        if (override.getJavascriptCode() != null && override.getJavascriptCode().isNotEmpty()) {
            var accumulator = createRuntimeAccumulator(computedElementStates, effectiveElementValues);

            JavascriptResult res;
            try {
                res = javascriptEngine
                        .registerGlobalContextObject(accumulator)
                        .registerProcessExecutionData(
                                processExecutionData
                                        .patchWithElementData(
                                                elementDataTransformService,
                                                rootElement,
                                                effectiveElementValues,
                                                computedElementStates,
                                                options.getPrefilledValues()
                                        )
                        )
                        .registerElementObject(currentElement)
                        .evaluateCode(override.getJavascriptCode());
            } catch (JavascriptException e) {
                throw new DerivationException(currentElement, "Fehler bei der Ausführung des JavaScript-Codes für die Override-Ableitung: " + e.getMessage(), e);
            }

            // Check if the result is null, which indicates no override was generated
            if (res.isNull()) {
                return null;
            }

            // Log result output
            logger.log(currentElement, res);

            // Check if the result is a map, which indicates a valid override
            var resObject = res.asMap();

            // If the result is not a map, no valid override was generated
            if (resObject != null) {
                // Resolve the element from the map and check if a valid element was generated
                var resolvedElement = ElementResolver
                        .resolve(resObject);

                if (resolvedElement == null) {
                    throw new DerivationException(
                            currentElement,
                            "Der Datensatz für die dynamische Struktur des Elementes entspricht keinem bekannten Element."
                    );
                }

                // Overriding ids is not allowed, so we check if the ids match
                if (!Objects.equals(currentElement.getId(), resolvedElement.getId())) {
                    throw new DerivationException(
                            currentElement,
                            "Die ID (id) wird in der dynamischen Struktur des Elementes geändert. Dieses Verhalten wird nicht unterstützt."
                    );
                }

                // Overriding types is not allowed, so we check if the types match
                if (!Objects.equals(currentElement.getType(), resolvedElement.getType())) {
                    throw new DerivationException(
                            currentElement,
                            "Der Typ (type) wird in der dynamischen Struktur des Elementes geändert. Dieses Verhalten wird nicht unterstützt."
                    );
                }

                // Overriding destination keys is not allowed for input elements, so we check if the destination keys match when both the current and the resolved element are input elements
                if (currentElement instanceof BaseInputElement<?> i && resolvedElement instanceof BaseInputElement<?> r) {
                    if (!Objects.equals(i.getDestinationKey(), r.getDestinationKey())) {
                        throw new DerivationException(
                                currentElement,
                                "Der Datenschlüssel (destinationKey) wird in der dynamischen Struktur des Elementes geändert. Dieses Verhalten wird nicht unterstützt."
                        );
                    }
                }

                // Return the resolved element as the override
                return resolvedElement;
            } else {
                return null;
            }
        }

        // Determine if override generation should be done with a no code expression
        if (override.getFieldNoCodeMap() != null) {
            var elementMapToUpdate = JsonMapperFactory.getInstance()
                    .convertValue(currentElement, new TypeReference<Map<String, Object>>() {
                    });
            var patchedProcessExecutionData = processExecutionData.patchWithElementData(
                    elementDataTransformService,
                    rootElement,
                    effectiveElementValues,
                    computedElementStates,
                    options.getPrefilledValues()
            );

            for (var entry : override.getFieldNoCodeMap().entrySet()) {
                var accumulator = createRuntimeAccumulator(computedElementStates, effectiveElementValues);

                var fieldName = entry.getKey();
                var noCodeExpression = entry.getValue();

                NoCodeResult res = noCodeEvaluationService.evaluate(
                        noCodeExpression,
                        accumulator,
                        patchedProcessExecutionData
                );

                elementMapToUpdate.put(fieldName, res);
            }

            var resolvedElement = ElementResolver
                    .resolve(elementMapToUpdate);

            if (resolvedElement == null) {
                throw new DerivationException(currentElement, "Der erzeugte Datensatz entspricht keinem bekannten Elementtyp.");
            }

            // Overriding ids is not allowed, so we check if the ids match
            if (!Objects.equals(currentElement.getId(), resolvedElement.getId())) {
                throw new DerivationException(currentElement, "Das abgeleitete Element hat eine andere ID als das ursprüngliche Element");
            }

            // Overriding types is not allowed, so we check if the types match
            if (!Objects.equals(currentElement.getType(), resolvedElement.getType())) {
                throw new DerivationException(currentElement, "Das abgeleitete Element hat einen anderen Typ als das ursprüngliche Element");
            }

            // Return the resolved element as the override
            return resolvedElement;
        }

        return null;
    }

    /**
     * Determines visibility after overrides have been applied so downstream logic reasons about the element definition that is actually active.
     * <p>
     * Visibility is evaluated early because hiding an element is meant to short-circuit further runtime work for that branch. This keeps invisible subtrees from producing
     * misleading values or validation errors while still allowing skip options to force a stable visible state when a caller intentionally wants to bypass the dynamic rule.
     *
     * @throws DerivationException when a configured visibility rule cannot be evaluated reliably
     */
    private boolean deriveVisibility(
            @Nonnull JavascriptEngine javascriptEngine,
            @Nonnull BaseElement rootElement,
            @Nonnull BaseElement currentElement,
            @Nonnull AuthoredElementValues authoredElementValues,
            @Nonnull EffectiveElementValues effectiveElementValues,
            @Nonnull ComputedElementStates computedElementStates,
            @Nonnull ProcessExecutionData processExecutionData,
            @Nonnull ElementDerivationOptions options,
            @Nonnull ElementDerivationLogger logger
    ) throws DerivationException {
        if (options.containsSkipVisibilities(currentElement.getId())) {
            return true;
        }

        var vis = currentElement.getVisibility();

        if (vis == null || vis.getType() == null) {
            return true;
        }

        // Determine if visibility calculation should be done with JavaScript code
        if (vis.getJavascriptCode() != null && vis.getJavascriptCode().isNotEmpty()) {
            var accumulator = createRuntimeAccumulator(computedElementStates, effectiveElementValues);

            JavascriptResult res;
            try {
                res = javascriptEngine
                        .registerGlobalContextObject(accumulator)
                        .registerProcessExecutionData(
                                processExecutionData
                                        .patchWithElementData(
                                                elementDataTransformService,
                                                rootElement,
                                                effectiveElementValues,
                                                computedElementStates,
                                                options.getPrefilledValues()
                                        )
                        )
                        .registerElementObject(currentElement)
                        .evaluateCode(vis.getJavascriptCode());
            } catch (JavascriptException e) {
                throw new DerivationException(currentElement, "Fehler bei der Ausführung des JavaScript-Codes für die Sichtbarkeits-Ableitung: " + e.getMessage(), e);
            }

            logger.log(currentElement, res);

            return Boolean.TRUE.equals(res.asBoolean());
        }

        // Determine if visibility calculation should be done with a no code expression
        if (vis.getNoCode() != null) {
            var accumulator = createRuntimeAccumulator(computedElementStates, effectiveElementValues);
            var patchedProcessExecutionData = processExecutionData.patchWithElementData(
                    elementDataTransformService,
                    rootElement,
                    effectiveElementValues,
                    computedElementStates,
                    options.getPrefilledValues()
            );

            return noCodeEvaluationService
                    .evaluate(vis.getNoCode(), accumulator, patchedProcessExecutionData)
                    .getValueAsBoolean();
        }

        // Determine if visibility calculation should be done with a function
        if (vis.getConditionSet() != null) {
            if (rootElement instanceof LayoutElement<?> elementWithChildren) {
                var accumulator = createRuntimeAccumulator(computedElementStates, effectiveElementValues);

                var res = vis
                        .getConditionSet()
                        .evaluate(
                                elementWithChildren,
                                accumulator,
                                currentElement
                        );

                return res == null;
            } else {
                throw new DerivationException(currentElement, "Die Sichtbarkeits-Ableitung mit einer Bedingungsfunktion ist nur für Elemente innerhalb von Layout-Elementen möglich.");
            }
        }

        return true;
    }

    /**
     * Finds the trusted values of a replicating container row by its ID, so they stay with their row when the customer
     * removes or reorders rows. A row without a trusted counterpart, for example one the customer added, gets none.
     * Only the first row with an ID gets its trusted values. The browser never sends a row ID twice, so later rows with
     * the same ID are copies made to repeat protected values, such as an approved amount, and are treated as added rows.
     */
    @Nonnull
    private static AuthoredElementValues findTrustedRowValues(@Nullable Object trustedRows,
                                                              @Nullable String rowId,
                                                              @Nonnull Set<String> claimedRowIds) {
        if (rowId != null && trustedRows instanceof List<?> rows && claimedRowIds.add(rowId)) {
            for (var row : rows) {
                if (row instanceof ReplicatingContainerLayoutElementValue trustedRow
                        && rowId.equals(trustedRow.getId())
                        && trustedRow.getValues() != null) {
                    return trustedRow.getValues();
                }
            }
        }

        return new AuthoredElementValues();
    }

    private static void clearAuthoredValueAdoption(@Nullable List<ComputedElementSubState> subStates) {
        if (subStates == null) {
            return;
        }

        for (var subState : subStates) {
            for (var state : subState.getStates().values()) {
                state.setAuthoredValueAdopted(false);
                clearAuthoredValueAdoption(state.getSubStates());
            }
        }
    }

    private static boolean isNonEditableInput(@Nonnull InputElement<?> inputElement) {
        return Boolean.TRUE.equals(inputElement.getDisabled())
                || (inputElement instanceof BaseInputElement<?> baseInputElement
                && Boolean.TRUE.equals(baseInputElement.getTechnical()));
    }

    /**
     * Chooses the effective value that should drive rendering, submission and validation for one input element.
     * <p>
     * User-authored data wins whenever it is present on an enabled field because preserving explicit user intent is more important than re-computing a default. Derived values are
     * only used when the element is configured to supply one and authored input should not take precedence. The method also records the value source so downstream consumers can
     * distinguish a retained user answer from a system-generated one.
     * <p>
     * Select values are sanitized before being accepted because dependent option lists can change as other inputs change. Keeping a now-invalid selection would make the runtime
     * state internally inconsistent even if the authored data was valid earlier.
     *
     * @return the value that should be treated as authoritative for the current runtime state
     * @throws DerivationException when dynamic value logic is configured but cannot yield a usable result
     */
    @Nonnull
    private ResolvedInputValue deriveEffectiveValue(
            @Nonnull JavascriptEngine javascriptEngine,
            @Nonnull BaseElement rootElement,
            @Nonnull InputElement<?> inputElement,
            @Nonnull ValueScope scope,
            @Nonnull SelectDependencies selectDependencies,
            @Nonnull AuthoredElementValues authoredElementValues,
            @Nonnull EffectiveElementValues effectiveElementValues,
            @Nonnull ComputedElementStates computedElementStates,
            @Nonnull ProcessExecutionData processExecutionData,
            @Nonnull ElementDerivationOptions options,
            boolean hasAuthoredValue,
            @Nullable AuthoredInputValue authoredValue,
            @Nonnull ComputedElementState elementState,
            @Nonnull IdentityDataMap identities,
            @Nonnull ElementDerivationLogger logger,
            @Nonnull InputModeEvaluationContext inputModeContext,
            boolean valuesAlreadyResolved
    ) throws DerivationException {
        var baseElement = (BaseElement) inputElement;

        // Check if an identity mapping exists and assign the mapped value if possible and disable this field to prevent further changes.
        if (
                baseElement.getMetadata() != null &&
                        baseElement.getMetadata().getIdentitySourceId() != null &&
                        baseElement.getMetadata().getIdentityMappings() != null &&
                        !baseElement.getMetadata().getIdentityMappings().isEmpty() &&
                        identities.containsKey(baseElement.getMetadata().getIdentitySourceId())
        ) {
            IdentityData identityData = identities
                    .get(baseElement.getMetadata().getIdentitySourceId());

            if (identityData != null && identityData.type() == IdentityType.IdentityProvider) {
                String identityAttributeKey = baseElement
                        .getMetadata()
                        .getIdentityMappings()
                        .get(identityData.metadataIdentifier());

                if (StringUtils.isNotNullOrEmpty(identityAttributeKey)) {
                    Object attributeValue = identityData
                            .attributes()
                            .get(identityAttributeKey);
                    if (attributeValue != null) {
                        var formattedAttributeValue = inputElement.formatValue(attributeValue);

                        if (formattedAttributeValue != null) {
                            effectiveElementValues.put(inputElement.getId(), formattedAttributeValue);
                            elementState.setValueSource(EffectiveValueSource.Identity);
                            elementState.setDisabled(true);
                            return ResolvedInputValue.resolved(formattedAttributeValue);
                        }
                    }
                }
            }
        }

        if (options.containsSkipValues(inputElement.getId())) {
            var resolvedAuthoredValue = hasAuthoredValue
                    ? resolveAuthoredInputValue(
                            javascriptEngine,
                            inputElement,
                            authoredValue,
                            processExecutionData,
                            computedElementStates,
                            effectiveElementValues,
                            inputModeContext,
                            valuesAlreadyResolved
                    )
                    : null;
            var skippedValue = resolvedAuthoredValue == null ? null : resolvedAuthoredValue.value();
            effectiveElementValues.put(inputElement.getId(), skippedValue);
            elementState.setValueSource(EffectiveValueSource.Authored);
            return resolvedAuthoredValue == null ? ResolvedInputValue.resolved(null) : resolvedAuthoredValue;
        }

        var valueFunction = inputElement.getValue();

        // Key presence represents explicit user intent. A present null value is an authored clear,
        // while an absent key allows the dynamic value function to supply the effective value.
        if (valueFunction == null || valueFunction.getType() == null || (hasAuthoredValue && !Boolean.TRUE.equals(inputElement.getDisabled()))) {
            // Resolve only values that can win. Disabled fields with a value function deliberately ignore authored
            // input, so evaluating a stale dynamic reference here would create an error for an unused value.
            var resolvedAuthoredValue = hasAuthoredValue
                    ? resolveAuthoredInputValue(
                            javascriptEngine,
                            inputElement,
                            authoredValue,
                            processExecutionData,
                            computedElementStates,
                            effectiveElementValues,
                            inputModeContext,
                            valuesAlreadyResolved
                    )
                    : null;
            var authoredEffectiveValue = resolvedAuthoredValue == null ? authoredValue : resolvedAuthoredValue.value();
            if (resolvedAuthoredValue != null && resolvedAuthoredValue.skipValueValidation()) {
                effectiveElementValues.put(inputElement.getId(), authoredEffectiveValue);
                elementState.setValueSource(EffectiveValueSource.Authored);
                return resolvedAuthoredValue;
            }
            var sanitizedValue = sanitizeSelectEffectiveValue(
                    inputElement,
                    authoredEffectiveValue,
                    true,
                    scope,
                    selectDependencies,
                    elementState,
                    options
            );
            effectiveElementValues.put(inputElement.getId(), sanitizedValue);
            elementState.setValueSource(EffectiveValueSource.Authored);
            return resolvedAuthoredValue == null
                    ? ResolvedInputValue.resolved(sanitizedValue)
                    : resolvedAuthoredValue.withValue(sanitizedValue); // No value to derive if the element has no value setter
        }

        try {
            // Determine if the value computation should be done with JavaScript code
            if (valueFunction.getJavascriptCode() != null && valueFunction.getJavascriptCode().isNotEmpty()) {
                var accumulator = createRuntimeAccumulator(computedElementStates, effectiveElementValues);

                var res = javascriptEngine
                        .registerGlobalContextObject(accumulator)
                        .registerProcessExecutionData(
                                processExecutionData
                                        .patchWithElementData(
                                                elementDataTransformService,
                                                rootElement,
                                                effectiveElementValues,
                                                computedElementStates,
                                                options.getPrefilledValues()
                                        )
                        )
                        .registerElementObject(baseElement)
                        .evaluateCode(valueFunction.getJavascriptCode());

                logger.log(baseElement, res);

                var sanitizedValue = sanitizeSelectEffectiveValue(
                        inputElement,
                        res.asObject(),
                        false,
                        scope,
                        selectDependencies,
                        elementState,
                        options
                );
                effectiveElementValues.put(inputElement.getId(), sanitizedValue);
                elementState.setValueSource(EffectiveValueSource.Derived);
                return ResolvedInputValue.resolved(sanitizedValue); // No value to derive if the element has no value setter
            }

            // Determine if the value computation should be done with a value expression
            if (valueFunction.getNoCode() != null) {
                var accumulator = createRuntimeAccumulator(computedElementStates, effectiveElementValues);
                var patchedProcessExecutionData = processExecutionData.patchWithElementData(
                        elementDataTransformService,
                        rootElement,
                        effectiveElementValues,
                        computedElementStates,
                        options.getPrefilledValues()
                );

                var derivedValue = noCodeEvaluationService
                        .evaluate(valueFunction.getNoCode(), accumulator, patchedProcessExecutionData)
                        .getValue();

                var sanitizedValue = sanitizeSelectEffectiveValue(
                        inputElement,
                        derivedValue,
                        false,
                        scope,
                        selectDependencies,
                        elementState,
                        options
                );
                effectiveElementValues.put(inputElement.getId(), sanitizedValue);
                elementState.setValueSource(EffectiveValueSource.Derived);
                return ResolvedInputValue.resolved(sanitizedValue);
            }
        } catch (Exception e) {
            throw new DerivationException(baseElement, "Bei der Erzeugung des dynamischen Wertes ist ein Fehler aufgetreten: " + e.getMessage(), e);
        }

        throw new DerivationException(baseElement, "Der Wert konnte nicht abgeleitet werden, da die Definition des Werteableitungsmechanismus ungültig ist.");
    }

    @Nonnull
    private ResolvedInputValue resolveAuthoredInputValue(
            @Nonnull JavascriptEngine javascriptEngine,
            @Nonnull InputElement<?> inputElement,
            @Nullable AuthoredInputValue authoredValue,
            @Nonnull ProcessExecutionData processExecutionData,
            @Nonnull ComputedElementStates computedElementStates,
            @Nonnull EffectiveElementValues effectiveElementValues,
            @Nonnull InputModeEvaluationContext inputModeContext,
            boolean valuesAlreadyResolved
    ) throws DerivationException {
        var baseElement = (BaseElement) inputElement;
        var baseInputElement = inputElement instanceof BaseInputElement<?> input ? input : null;
        var inputModePolicy = baseInputElement == null ? null : baseInputElement.getInputModePolicy();
        if (authoredValue == null) {
            throw new DerivationException(baseElement, "Der Eingabewert besitzt keinen gültigen Eingabemodus.");
        }

        var mode = resolveInputMode(authoredValue);
        if (authoredValue instanceof LiteralAuthoredInputValue literal) {
            // Effective rows are wrapped only to reuse recursive formatting and validation. Their cells are data,
            // not new authored definitions: neither mode policies nor template interpolation may reinterpret them.
            if (valuesAlreadyResolved) {
                return ResolvedInputValue.resolved(literal.value());
            }
            if (inputModePolicy != null && !inputModePolicy.allowedModes().contains(InputMode.Literal)) {
                throw new DerivationException(baseElement, "Der gewählte Eingabemodus ist für dieses Feld nicht erlaubt.");
            }
            return ResolvedInputValue.resolved(resolveLiteralInputValue(
                    baseElement,
                    baseInputElement,
                    literal.value(),
                    processExecutionData,
                    inputModeContext
            ));
        }

        if (inputModePolicy == null) {
            throw new DerivationException(baseElement, "Dieses Feld unterstützt keine dynamischen Eingabemodi.");
        }
        if (inputModeContext == InputModeEvaluationContext.LiteralOnly) {
            throw new DerivationException(baseElement, "Dynamische Eingabemodi sind in diesem Kontext nicht freigegeben.");
        }
        if (!inputModePolicy.allowedModes().contains(mode)) {
            throw new DerivationException(baseElement, "Der gewählte Eingabemodus ist für dieses Feld nicht erlaubt.");
        }

        try {
            if (authoredValue instanceof VariableAuthoredInputValue variable) {
                if (variable.reference() == null) {
                    throw new IllegalArgumentException("Es wurde keine Variablenreferenz angegeben.");
                }
                if (!inputModePolicy.allowedVariableSources().contains(variable.reference().source())) {
                    throw new IllegalArgumentException("Die gewählte Variablenquelle ist für dieses Feld nicht erlaubt.");
                }
                inputVariableResolver.validate(variable.reference());
                if (inputModeContext == InputModeEvaluationContext.Authoring) {
                    return ResolvedInputValue.deferred();
                }

                var resolution = inputVariableResolver.resolve(variable.reference(), processExecutionData);
                if (!resolution.found()) {
                    throw new IllegalArgumentException("Die referenzierte Variable ist zur Laufzeit nicht verfügbar.");
                }
                return ResolvedInputValue.dynamic(formatDynamicTextValue(baseElement, resolution.value(), variable.reference().markdown()));
            }

            if (authoredValue instanceof NoCodeAuthoredInputValue noCode) {
                if (noCode.operand() == null) {
                    throw new IllegalArgumentException("Es wurde kein No-Code-Ausdruck angegeben.");
                }
                var validationError = noCode.operand().validate().firstError();
                if (validationError != null) {
                    throw new IllegalArgumentException(baseElement instanceof DomainAndUserSelectInputElement
                            ? validationError : "Der No-Code-Ausdruck ist strukturell ungültig.");
                }
                if (inputModeContext == InputModeEvaluationContext.Authoring) {
                    return ResolvedInputValue.deferred();
                }

                var result = noCodeEvaluationService.evaluate(
                        noCode.operand(),
                        createRuntimeAccumulator(computedElementStates, effectiveElementValues),
                        processExecutionData
                );
                return ResolvedInputValue.dynamic(formatDynamicTextValue(baseElement, result.getValue(), false));
            }

            if (authoredValue instanceof LowCodeAuthoredInputValue lowCode) {
                var code = JavascriptCode.of(lowCode.code());
                javascriptEngine.validateCode(code);
                if (inputModeContext == InputModeEvaluationContext.Authoring) {
                    return ResolvedInputValue.deferred();
                }

                var result = javascriptEngine
                        .registerGlobalContextObject(createRuntimeAccumulator(computedElementStates, effectiveElementValues))
                        .registerProcessExecutionData(processExecutionData)
                        .registerElementObject(baseElement)
                        .evaluateCode(code);
                return ResolvedInputValue.dynamic(formatDynamicTextValue(baseElement, result.asObject(), false));
            }
        } catch (Exception exception) {
            throw new DerivationException(baseElement, "Der dynamische Eingabewert ist ungültig: " + exception.getMessage(), exception);
        }

        throw new DerivationException(baseElement, "Der Eingabemodus konnte nicht verarbeitet werden.");
    }

    @Nullable
    private Object resolveLiteralInputValue(
            @Nonnull BaseElement element,
            @Nullable BaseInputElement<?> inputElement,
            @Nullable Object value,
            @Nonnull ProcessExecutionData processExecutionData,
            @Nonnull InputModeEvaluationContext inputModeContext
    ) throws DerivationException {
        if (!(inputElement instanceof DynamicTextElement dynamicTextElement) ||
                dynamicTextElement.getDynamicTextPolicy() == null || !(value instanceof String text)) {
            return value;
        }

        try {
            if (inputModeContext == InputModeEvaluationContext.Authoring) {
                var diagnostics = templateRenderService.validateInterpolationSyntax(text);
                if (!diagnostics.isEmpty()) {
                    var message = diagnostics.stream()
                            .map(diagnostic -> "Zeile %d: %s".formatted(diagnostic.lineNumber(), diagnostic.message()))
                            .reduce((left, right) -> left + " " + right)
                            .orElse("Unbekannter Syntaxfehler.");
                    throw new IllegalArgumentException(message);
                }
                return text;
            }

            if (inputModeContext == InputModeEvaluationContext.Runtime) {
                return templateRenderService.interpolate(
                        processExecutionData,
                        text,
                        dynamicTextElement.getDynamicTextPolicy().outputFormat()
                );
            }

            return text;
        } catch (RuntimeException exception) {
            throw new DerivationException(element, "Der dynamische Text ist ungültig: " + exception.getMessage(), exception);
        }
    }

    /**
     * A whole value from process data or code is inserted without a template, so it is formatted like a
     * {@code {! ... !}} tag. This keeps, for example, a customer's Markdown link from hiding its target in a message.
     * A value from a Markdown input becomes plain text where the field can only show text, as with
     * {@code _text_v1.fromMarkdown} in a template.
     */
    @Nullable
    private static Object formatDynamicTextValue(@Nonnull BaseElement element,
                                                 @Nullable Object value,
                                                 boolean markdownValue) {
        if (element instanceof DynamicTextElement dynamicTextElement
                && dynamicTextElement.getDynamicTextPolicy() != null
                && value instanceof String text) {
            var format = dynamicTextElement.getDynamicTextPolicy().outputFormat();
            var showsOnlyText = format == TemplateOutputFormat.PlainText || format == TemplateOutputFormat.SingleLineText;
            return TemplateValueFormatter.formatRaw(format, markdownValue && showsOnlyText
                    ? MarkdownRenderer.renderPlainText(text)
                    : text);
        }
        return value;
    }

    @Nonnull
    private InputMode resolveInputMode(@Nonnull AuthoredInputValue value) {
        return switch (value) {
            case LiteralAuthoredInputValue ignored -> InputMode.Literal;
            case VariableAuthoredInputValue ignored -> InputMode.Variable;
            case NoCodeAuthoredInputValue ignored -> InputMode.NoCode;
            case LowCodeAuthoredInputValue ignored -> InputMode.LowCode;
        };
    }

    /**
     * Input modes and existing value functions both return effective rows, not authored wrappers. Wrapping each cell as a literal
     * before recursive derivation prevents wrapper-shaped business data from being interpreted as executable input.
     */
    @Nullable
    private List<ReplicatingContainerLayoutElementValue> formatEffectiveReplicatingContainerValue(
            @Nonnull ReplicatingContainerLayoutElement element,
            @Nullable Object value
    ) {
        if (!(value instanceof Collection<?> rows)) {
            return null;
        }

        // An empty list is a valid conversion; required/minimum-row checks decide whether it is allowed.
        return authoredInputValueService.toLiteralReplicatingContainerRows(element, rows);
    }

    private record ResolvedInputValue(@Nullable Object value, boolean skipValueValidation, boolean dynamic) {
        private static ResolvedInputValue resolved(@Nullable Object value) {
            return new ResolvedInputValue(value, false, false);
        }

        private static ResolvedInputValue dynamic(@Nullable Object value) {
            return new ResolvedInputValue(value, false, true);
        }

        private static ResolvedInputValue deferred() {
            return new ResolvedInputValue(null, true, true);
        }

        private ResolvedInputValue withValue(@Nullable Object updatedValue) {
            return new ResolvedInputValue(updatedValue, skipValueValidation, dynamic);
        }
    }

    /**
     * Checks the values of dependent select elements before they enter the effective runtime state.
     * <p>
     * Dependent selects are valid only relative to the currently selected option of another select. A previously chosen option may stop belonging to the active group after the
     * referenced select changes. An authored value of such an option is kept and rejected with an error, so a stale or manipulated submission fails instead of silently losing the
     * selection. Derived values and inputs that report no errors, such as technical inputs, cannot be corrected by a person; returning {@code null} for them forces the runtime
     * state to reflect the currently available option set.
     * <p>
     * A referenced select that is placed after the dependent select is not derived yet. Its check runs once the whole tree is derived, see
     * {@link #checkDeferredSelectDependencies(SelectDependencies)}.
     */
    @Nullable
    private Object sanitizeSelectEffectiveValue(
            @Nonnull InputElement<?> inputElement,
            @Nullable Object effectiveValue,
            boolean authored,
            @Nonnull ValueScope scope,
            @Nonnull SelectDependencies selectDependencies,
            @Nonnull ComputedElementState elementState,
            @Nonnull ElementDerivationOptions options
    ) {
        if (!(inputElement instanceof SelectInputElement selectField)) {
            return effectiveValue;
        }

        if (StringUtils.isNullOrEmpty(selectField.getDependsOnSelectFieldId())) {
            return effectiveValue;
        }

        // String values are trimmed before they are validated. Check the trimmed value, so that a padded value of an option of another group does not skip the group check.
        var formattedValue = selectField.formatValue(effectiveValue);
        var selectedValue = formattedValue == null ? null : formattedValue.trim();
        if (selectedValue == null || !selectField.containsOptionValue(selectedValue)) {
            return effectiveValue;
        }

        var referencedSelectField = selectDependencies.selects().get(selectField.getDependsOnSelectFieldId());
        if (referencedSelectField == null) {
            return effectiveValue;
        }

        var referencedScope = selectDependencies.findScope(scope, referencedSelectField.getId());
        if (referencedScope != null && !referencedScope.elementStates().containsKey(referencedSelectField.getId())) {
            selectDependencies.deferredChecks().add(new DeferredSelectCheck(
                    selectField,
                    selectedValue,
                    referencedSelectField,
                    referencedScope,
                    elementState,
                    reportsErrors(inputElement, options)
            ));
            return selectedValue;
        }

        if (selectField.containsOptionValueForGroup(selectedValue, resolveReferencedSelectValue(referencedSelectField, referencedScope))) {
            return selectedValue;
        }

        if (!authored || !reportsErrors(inputElement, options)) {
            return null;
        }

        // The value is still one of the options, so the regular validation keeps this error.
        elementState.setError(formatDependentSelectMismatchError(referencedSelectField));
        return selectedValue;
    }

    /**
     * Reads the value of a referenced select from the scope that contains it: the current row, a surrounding row or the form level.
     * <p>
     * Only derived values count. A hidden select has none, and a protected disabled or technical select carries its trusted value. Values that a client submits for such a select,
     * or places into another scope under its ID, therefore cannot make an option of another group valid.
     */
    @Nullable
    private static String resolveReferencedSelectValue(@Nonnull SelectInputElement referencedSelectField,
                                                       @Nullable ValueScope referencedScope) {
        if (referencedScope == null) {
            return null;
        }

        return referencedSelectField.formatValue(referencedScope.effectiveValues().get(referencedSelectField.getId()));
    }

    /**
     * Checks dependent selects against referenced selects that are placed after them, once the whole tree is derived.
     * <p>
     * Elements after a dependent select may already have used its value, so a mismatch blocks the submission with an error instead of clearing the value afterwards.
     */
    private static void checkDeferredSelectDependencies(@Nonnull SelectDependencies selectDependencies) {
        for (var check : selectDependencies.deferredChecks()) {
            var referencedValue = resolveReferencedSelectValue(check.referencedSelect(), check.referencedScope());
            if (!check.reportErrors()
                    || check.dependentState().getError() != null
                    || check.dependentSelect().containsOptionValueForGroup(check.selectedValue(), referencedValue)) {
                continue;
            }

            check.dependentState().setError(formatDependentSelectMismatchError(check.referencedSelect()));
        }
    }

    @Nonnull
    private static String formatDependentSelectMismatchError(@Nonnull SelectInputElement referencedSelect) {
        var referencedLabel = referencedSelect.getLabel();
        return StringUtils.isNullOrEmpty(referencedLabel)
                ? "Die ausgewählte Option passt nicht zur Auswahl im übergeordneten Auswahlfeld. Wählen Sie eine passende Option aus."
                : "Die ausgewählte Option passt nicht zur Auswahl im Feld " + StringUtils.quote(referencedLabel.trim()) + ". Wählen Sie eine passende Option aus.";
    }

    /** Errors follow {@link #deriveError}: technical inputs are not shown to people, so they never report errors. */
    private static boolean reportsErrors(@Nonnull InputElement<?> inputElement, @Nonnull ElementDerivationOptions options) {
        return !options.containsSkipErrors(inputElement.getId())
                && !(inputElement instanceof BaseInputElement<?> baseInputElement && Boolean.TRUE.equals(baseInputElement.getTechnical()));
    }

    /**
     * The derived values and element states of the form level or of one replicating container row.
     *
     * @param parent      the scope that contains this one, or {@code null} for the form level
     * @param containerId the ID of the replicating container of the row, or {@code null} for the form level
     */
    private record ValueScope(@Nullable ValueScope parent,
                              @Nullable String containerId,
                              @Nonnull EffectiveElementValues effectiveValues,
                              @Nonnull ComputedElementStates elementStates) {
    }

    /**
     * The select dependencies of one derivation: the selects by ID, the replicating container whose rows contain each element ({@code null} for the form level) and the checks
     * that run once the whole tree is derived.
     */
    private record SelectDependencies(@Nonnull Map<String, SelectInputElement> selects,
                                      @Nonnull Map<String, String> containerIds,
                                      @Nonnull List<DeferredSelectCheck> deferredChecks) {
        @Nonnull
        private static SelectDependencies of(@Nonnull BaseElement rootElement) {
            var selectDependencies = new SelectDependencies(new HashMap<>(), new HashMap<>(), new LinkedList<>());
            selectDependencies.collect(rootElement, null);
            return selectDependencies;
        }

        private void collect(@Nonnull BaseElement element, @Nullable String containerId) {
            containerIds.putIfAbsent(element.getId(), containerId);
            if (element instanceof SelectInputElement select) {
                selects.putIfAbsent(select.getId(), select);
            }

            if (element instanceof LayoutElement<?> layoutElement) {
                // The children of a replicating container belong to its rows, not to the scope of the container.
                var childContainerId = element instanceof ReplicatingContainerLayoutElement ? element.getId() : containerId;
                for (var child : layoutElement.getChildren()) {
                    collect(child, childContainerId);
                }
            }
        }

        /** Finds the scope that contains the element among the given scope and its parents. Elements of other rows have none. */
        @Nullable
        private ValueScope findScope(@Nonnull ValueScope scope, @Nullable String elementId) {
            if (!containerIds.containsKey(elementId)) {
                return null;
            }

            var containerId = containerIds.get(elementId);
            for (var candidate = scope; candidate != null; candidate = candidate.parent()) {
                if (Objects.equals(candidate.containerId(), containerId)) {
                    return candidate;
                }
            }

            return null;
        }
    }

    private record DeferredSelectCheck(@Nonnull SelectInputElement dependentSelect,
                                       @Nonnull String selectedValue,
                                       @Nonnull SelectInputElement referencedSelect,
                                       @Nonnull ValueScope referencedScope,
                                       @Nonnull ComputedElementState dependentState,
                                       boolean reportErrors) {
    }

    /**
     * Derives the validation error that should be exposed for the current input element.
     * <p>
     * Built-in validation runs before custom rules so structural guarantees such as requiredness and type-specific constraints are enforced consistently even when authors also
     * configured dynamic validation. Custom validation then refines that baseline with runtime-specific business rules. Returning the first relevant error keeps the element state
     * focused on the reason that matters most for the current input.
     * <p>
     * Skip options and nullable non-required values are handled early because callers sometimes need a pure derivation pass without validation noise, and optional empty fields
     * should not enter the expensive dynamic validation path.
     */
    @Nullable
    private ErrorResult deriveError(
            @Nonnull JavascriptEngine javascriptEngine,
            @Nonnull BaseElement rootElement,
            @Nonnull InputElement<?> inputElement,
            @Nonnull AuthoredElementValues authoredElementValues,
            @Nonnull EffectiveElementValues effectiveElementValues,
            @Nonnull ComputedElementStates computedElementStates,
            @Nonnull ProcessExecutionData processExecutionData,
            @Nonnull ElementDerivationOptions options,
            @Nullable Object effectiveValue,
            @Nonnull ComputedElementState elementState,
            @Nonnull ElementDerivationLogger logger,
            @Nonnull InputModeEvaluationContext inputModeContext
    ) {
        if (options.containsSkipErrors(inputElement.getId())) {
            return null;
        }

        if (inputElement instanceof BaseInputElement<?> baseInputElement &&
            Boolean.TRUE.equals(baseInputElement.getTechnical())) {
            return null; // No error if the input is a technical field because it is not visible to users.
        }

        var baseElement = (BaseElement) inputElement;

        if (effectiveValue == null && !Boolean.TRUE.equals(inputElement.getRequired())) {
            return null; // No error if the input is not required and no value is provided
        }

        try {
            inputElement.validate(effectiveValue);
            if (inputModeContext == InputModeEvaluationContext.Authoring) {
                inputElement.validateAuthoring(effectiveValue);
            }
            if (inputElement instanceof AssetSelectInputElement assetSelect) {
                assetSelectionValidationService.validate(assetSelect, effectiveValue);
            }
        } catch (ValidationException e) {
            return ErrorResult.of(e);
        }

        var validation = inputElement
                .getValidation();

        if (validation == null || validation.getType() == null) {
            return null;
        }

        if (validation.getJavascriptCode() != null && validation.getJavascriptCode().isNotEmpty()) {
            var accumulator = createRuntimeAccumulator(computedElementStates, effectiveElementValues);

            JavascriptResult res;
            try {
                res = javascriptEngine
                        .registerGlobalContextObject(accumulator)
                        .registerProcessExecutionData(
                                processExecutionData
                                        .patchWithElementData(
                                                elementDataTransformService,
                                                rootElement,
                                                effectiveElementValues,
                                                computedElementStates,
                                                options.getPrefilledValues()
                                        )
                        )
                        .registerElementObject(baseElement)
                        .evaluateCode(validation.getJavascriptCode());
            } catch (JavascriptException e) {
                throw new RuntimeException(e);
            }

            logger.log(baseElement, res);

            var str = res.asString();
            if (StringUtils.isNotNullOrEmpty(str)) {
                return ErrorResult.of(str);
            }
            return null;
        }

        if (validation.getNoCodeList() != null && !validation.getNoCodeList().isEmpty()) {
            var accumulator = createRuntimeAccumulator(computedElementStates, effectiveElementValues);
            var patchedProcessExecutionData = processExecutionData.patchWithElementData(
                    elementDataTransformService,
                    rootElement,
                    effectiveElementValues,
                    computedElementStates,
                    options.getPrefilledValues()
            );

            for (var validationExpression : validation.getNoCodeList()) {
                var res = noCodeEvaluationService
                        .evaluate(validationExpression.getNoCode(), accumulator, patchedProcessExecutionData);
                if (!res.getValueAsBoolean()) {
                    return ErrorResult.of(Objects.requireNonNullElse(validationExpression.getMessage(), ""));
                }
            }
        }

        if (validation.getConditionSet() != null && rootElement instanceof LayoutElement<?> elementWithChildren) {
            var accumulator = createRuntimeAccumulator(computedElementStates, effectiveElementValues);

            var r = validation
                    .getConditionSet()
                    .evaluate(
                            elementWithChildren,
                            accumulator,
                            baseElement
                    );
            if (StringUtils.isNotNullOrEmpty(r)) {
                return ErrorResult.of(r);
            }
        }

        return null;
    }

    private record ErrorResult(
            @Nonnull
            String error,
            @Nullable
            Object errorDetails
    ) {
        public static ErrorResult of(String e) {
            return new ErrorResult(
                    e,
                    null
            );
        }

        public static ErrorResult of(ValidationException e) {
            return new ErrorResult(
                    e.getMessage(),
                    e.getErrorDetails()
            );
        }
    }

    /**
     * Creates the shared runtime snapshot that expression evaluators consume.
     * <p>
     * JavaScript and no-code rules should make decisions against the same in-flight derivation state that the service itself is building. Wrapping the current effective values and
     * computed states into one object ensures every evaluator sees the same snapshot and avoids ad-hoc argument lists that would drift apart over time.
     */
    private DerivedRuntimeElementData createRuntimeAccumulator(@Nonnull ComputedElementStates computedElementStates,
                                                               @Nonnull EffectiveElementValues effectiveElementValues) {
        return new DerivedRuntimeElementData(
                effectiveElementValues,
                computedElementStates
        );
    }

}
