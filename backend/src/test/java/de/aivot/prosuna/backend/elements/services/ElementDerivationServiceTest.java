package de.aivot.prosuna.backend.elements.services;

import de.aivot.prosuna.backend.elements.enums.SelectInputPresentation;
import de.aivot.prosuna.backend.elements.models.elements.form.input.DomainAndUserSelectInputElementValue;
import de.aivot.prosuna.backend.elements.uiPresets.AssignmentContextPreset;
import de.aivot.prosuna.backend.elements.models.elements.layout.ConfigLayoutElement;
import de.aivot.prosuna.backend.elements.utils.ElementPOJOMapper;
import de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.ManualActionNodeV1Config;
import de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.InstanceAssignmentActionNodeV1;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceTaskEntity;
import de.aivot.prosuna.backend.process.models.TaskAssignmentSelection;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskAssigned;
import de.aivot.prosuna.backend.elements.models.elements.form.input.AssetSelectInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.CodeInputElement;
import de.aivot.prosuna.backend.asset.entities.AssetEntity;
import de.aivot.prosuna.backend.asset.repositories.AssetRepository;
import de.aivot.prosuna.backend.elements.models.elements.form.input.DurationInputElement;
import de.aivot.prosuna.backend.enums.DurationPrecision;

import de.aivot.prosuna.backend.core.jackson.JsonMapperTestUtils;
import de.aivot.prosuna.backend.core.services.BusinessTime;
import de.aivot.prosuna.backend.elements.models.elements.form.input.PaymentConfigElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.PaymentConfigElementValue;
import de.aivot.prosuna.backend.elements.models.elements.form.input.PaymentConfigElementValueItem;
import de.aivot.prosuna.backend.elements.enums.EffectiveValueSource;
import de.aivot.prosuna.backend.elements.enums.InputMode;
import de.aivot.prosuna.backend.elements.enums.InputModeEvaluationContext;
import de.aivot.prosuna.backend.elements.enums.InputVariableSource;
import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.ComputedElementStates;
import de.aivot.prosuna.backend.elements.models.ComputedElementSubState;
import de.aivot.prosuna.backend.elements.models.DerivedRuntimeElementData;
import de.aivot.prosuna.backend.elements.models.ElementConfigurationErrors;
import de.aivot.prosuna.backend.elements.models.ElementDerivationOptions;
import de.aivot.prosuna.backend.elements.models.ElementDerivationRequest;
import de.aivot.prosuna.backend.elements.models.elements.BaseFormElement;
import de.aivot.prosuna.backend.elements.models.elements.BaseInputElement;
import de.aivot.prosuna.backend.elements.models.elements.DynamicTextElement;
import de.aivot.prosuna.backend.elements.models.elements.ElementOverrideFunctions;
import de.aivot.prosuna.backend.elements.models.elements.ElementValidationFunctions;
import de.aivot.prosuna.backend.elements.models.elements.ElementValueFunctions;
import de.aivot.prosuna.backend.elements.models.elements.ElementVisibilityFunctions;
import de.aivot.prosuna.backend.elements.models.elements.ValidationNoCodeWrapper;
import de.aivot.prosuna.backend.elements.models.elements.form.input.SelectInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.SelectInputElementOption;
import de.aivot.prosuna.backend.elements.models.elements.form.input.TextInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.FileUploadInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.UiDefinitionInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.RichTextInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.NumberInputElement;
import de.aivot.prosuna.backend.elements.models.input.InputModePolicy;
import de.aivot.prosuna.backend.elements.models.input.DynamicTextPolicy;
import de.aivot.prosuna.backend.elements.models.input.InputVariableReference;
import de.aivot.prosuna.backend.elements.models.input.LiteralAuthoredInputValue;
import de.aivot.prosuna.backend.elements.models.input.LowCodeAuthoredInputValue;
import de.aivot.prosuna.backend.elements.models.input.NoCodeAuthoredInputValue;
import de.aivot.prosuna.backend.elements.models.input.VariableAuthoredInputValue;
import de.aivot.prosuna.backend.elements.models.elements.layout.FormLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.EffectiveReplicatingContainerLayoutElementValue;
import de.aivot.prosuna.backend.elements.models.elements.layout.GroupLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.ReplicatingContainerLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.ReplicatingContainerLayoutElementValue;
import de.aivot.prosuna.backend.elements.models.elements.layout.SummaryLayoutElement;
import de.aivot.prosuna.backend.elements.enums.ReviewFrameTone;
import de.aivot.prosuna.backend.elements.enums.ReviewFrameIcon;
import de.aivot.prosuna.backend.elements.models.elements.layout.ReviewFrameStatus;
import de.aivot.prosuna.backend.elements.models.elements.layout.ReviewFrameLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.steps.BaseStepElement;
import de.aivot.prosuna.backend.elements.models.elements.steps.GenericStepElement;
import de.aivot.prosuna.backend.elements.services.ElementDerivationLogger;
import de.aivot.prosuna.backend.elements.services.ElementDerivationService;
import de.aivot.prosuna.backend.identity.models.IdentityDataMap;
import de.aivot.prosuna.backend.javascript.exceptions.ScriptChangeRejectedException;
import de.aivot.prosuna.backend.javascript.models.JavascriptCode;
import de.aivot.prosuna.backend.javascript.providers.JavascriptFunctionProvider;
import de.aivot.prosuna.backend.javascript.services.JavascriptEngineFactoryService;
import de.aivot.prosuna.backend.javascript.services.ScriptChangeGuard;
import de.aivot.prosuna.backend.nocode.models.NoCodeExpression;
import de.aivot.prosuna.backend.nocode.models.NoCodeOperand;
import de.aivot.prosuna.backend.nocode.models.NoCodeProcessDataReference;
import de.aivot.prosuna.backend.nocode.models.NoCodeReference;
import de.aivot.prosuna.backend.nocode.models.NoCodeStaticValue;
import de.aivot.prosuna.backend.nocode.services.NoCodeEvaluationService;
import de.aivot.prosuna.backend.nocode.services.NoCodeOperatorProviderService;
import de.aivot.prosuna.backend.process.enums.TemplateOutputFormat;
import de.aivot.prosuna.backend.process.models.ProcessExecutionData;
import de.aivot.prosuna.backend.plugins.core.v1.javascript.ProcessAttachmentSetJavascriptV1;
import de.aivot.prosuna.backend.plugins.core.v1.operators.CommonOperatorsV1;
import de.aivot.prosuna.backend.submission.services.ElementDataTransformService;
import de.aivot.prosuna.backend.utils.SpringContext;
import org.mockito.Mockito;
import de.aivot.prosuna.backend.process.entities.ProcessEntity;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.process.entities.ProcessVersionEntity;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeDefinitionConfigurationLayoutContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.context.ApplicationContext;
import org.springframework.context.support.StaticApplicationContext;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ElementDerivationServiceTest {
    private static final String DEPENDENT_SELECT_MISMATCH_ERROR =
            "Die ausgewählte Option passt nicht zur Auswahl im übergeordneten Auswahlfeld. Wählen Sie eine passende Option aus.";

    @Test
    void assignmentBindingKeepsPreferencesLiteralAndDefersOnlyTheSelection() throws Exception {
        var previousContext = (ApplicationContext) ReflectionTestUtils.getField(SpringContext.class, "context");
        try (var context = new StaticApplicationContext()) {
            context.getBeanFactory().registerSingleton("noCodeOperatorProviderService",
                    new NoCodeOperatorProviderService(List.of(new CommonOperatorsV1(null, null, null))));
            new SpringContext().setApplicationContext(context);
            var preset = assignmentPreset();
            var root = createRoot(List.of(preset));
            var id = AssignmentContextPreset.selectionId(preset.getId());
            var processData = new ProcessExecutionData()
                    .addProcessData("group", List.of(Map.of("type", "team", "id", "17")))
                    .addProcessData("targetType", "team")
                    .addProcessData("targetId", 17);
            for (var mode : List.of(
                    new VariableAuthoredInputValue(new InputVariableReference(InputVariableSource.ProcessData, "group", null)),
                    new NoCodeAuthoredInputValue(NoCodeExpression.of("assignment-selection",
                            NoCodeStaticValue.of("team"), NoCodeStaticValue.of("17"))),
                    new NoCodeAuthoredInputValue(NoCodeExpression.of("assignment-selection",
                            new NoCodeProcessDataReference("targetType"), new NoCodeProcessDataReference("targetId"))),
                    new LowCodeAuthoredInputValue("[{type: 'team', id: '17'}]")
            )) {
                var values = new AuthoredElementValues().putLiteral(AssignmentContextPreset.generalId(preset.getId()), "uninvolvedUser");
                values.put(id, mode);
                var draft = derive(root, values, new ElementDerivationOptions(), processData, InputModeEvaluationContext.Authoring);
                assertFalse(draft.hasAnyError(), mode.toString());
                assertTrue(draft.getElementStates().get(id).isInputValueDeferred());
                assertNull(ElementPOJOMapper.mapToPOJO(draft.getEffectiveValues(), ManualActionNodeV1Config.class).assignmentContext);

                var runtime = derive(root, values, new ElementDerivationOptions(), processData, InputModeEvaluationContext.Runtime);
                assertFalse(runtime.hasAnyError(), mode + " " + runtime.getElementStates().get(id).getError());
                var assignment = ElementPOJOMapper.mapToPOJO(runtime.getEffectiveValues(), ManualActionNodeV1Config.class).assignmentContext;
                assertTrue(assignment.prefersUninvolvedUser());
                assertNull(assignment.getRepeatExecutionAssigneePreference());
                assertEquals(List.of(new DomainAndUserSelectInputElementValue("team", "17")), assignment.getDomainAndUserSelection());

                var result = ProcessNodeExecutionResultTaskAssigned.of("person");
                result.setRuntimeData(Map.of("other", "kept"));
                TaskAssignmentSelection.capture(values, assignment, result);
                var mapper = JsonMapperTestUtils.createMapper();
                var task = new ProcessInstanceTaskEntity().setRuntimeData(mapper.readValue(
                        mapper.writeValueAsString(result.getRuntimeData()), new tools.jackson.core.type.TypeReference<>() {}));
                assertEquals("kept", task.getRuntimeData().get("other"));
                assertEquals(assignment.getDomainAndUserSelection(), TaskAssignmentSelection.read(task).orElseThrow().getDomainAndUserSelection());
                var forView = values.clone();
                forView.put(id, new LowCodeAuthoredInputValue("missingFunction()"));
                TaskAssignmentSelection.apply(task, preset, forView);
                var view = derive(root, forView, new ElementDerivationOptions(), new ProcessExecutionData(), InputModeEvaluationContext.Runtime);
                assertFalse(view.hasAnyError());
                assertEquals(assignment, ElementPOJOMapper.mapToPOJO(view.getEffectiveValues(), ManualActionNodeV1Config.class).assignmentContext);
                assertSame(mode, values.get(id));
            }
        } finally {
            new SpringContext().setApplicationContext(previousContext);
        }
    }

    @Test
    void assignmentChecksKnownNoCodeArgumentsDuringAuthoringWithoutEvaluatingReferences() throws Exception {
        var previousContext = (ApplicationContext) ReflectionTestUtils.getField(SpringContext.class, "context");
        try (var context = new StaticApplicationContext()) {
            context.getBeanFactory().registerSingleton("noCodeOperatorProviderService",
                    new NoCodeOperatorProviderService(List.of(new CommonOperatorsV1(null, null, null))));
            new SpringContext().setApplicationContext(context);
            var preset = assignmentPreset();
            var root = createRoot(List.of(preset));
            var id = AssignmentContextPreset.selectionId(preset.getId());
            var type = new NoCodeProcessDataReference("targetType");
            var target = new NoCodeProcessDataReference("targetId");
            var team = NoCodeStaticValue.of("team");
            var invalidTeam = NoCodeExpression.of("assignment-selection", team, NoCodeStaticValue.of("0"));
            var dynamic = NoCodeExpression.of("assignment-selection", type, target);
            var values = new AuthoredElementValues();
            for (var invalid : List.of(
                    invalidTeam,
                    NoCodeExpression.of("list-concat", dynamic, invalidTeam),
                    NoCodeExpression.of("assignment-selection", NoCodeStaticValue.of("orgUnit"), NoCodeStaticValue.of("abc")),
                    NoCodeExpression.of("assignment-selection", NoCodeStaticValue.of("user"), NoCodeStaticValue.of(17)),
                    NoCodeExpression.of("assignment-selection", NoCodeStaticValue.of("unknown"), target),
                    NoCodeExpression.of("assignment-selection", type, NoCodeStaticValue.of(" ")),
                    NoCodeExpression.of("assignment-selection", type, NoCodeStaticValue.of(null)))) {
                values.put(id, new NoCodeAuthoredInputValue(invalid));
                var draft = derive(root, values, new ElementDerivationOptions(), new ProcessExecutionData(), InputModeEvaluationContext.Authoring);
                assertTrue(draft.hasAnyError(), invalid.toString());
                assertFalse(draft.getElementStates().get(id).isInputValueDeferred());
                assertTrue(draft.getElementStates().get(id).getError().contains("Personenkreis erstellen"));
            }
            for (var valid : List.of(dynamic, NoCodeExpression.of("assignment-selection", team, target),
                    NoCodeExpression.of("assignment-selection", type, NoCodeStaticValue.of("anna")))) {
                values.put(id, new NoCodeAuthoredInputValue(valid));
                var draft = derive(root, values, new ElementDerivationOptions(), new ProcessExecutionData(), InputModeEvaluationContext.Authoring);
                assertFalse(draft.hasAnyError());
                assertTrue(draft.getElementStates().get(id).isInputValueDeferred());
            }
        } finally {
            new SpringContext().setApplicationContext(previousContext);
        }
    }

    @Test
    void invalidDynamicAssignmentCannotSilentlyNarrowTheGroup() throws Exception {
        var preset = assignmentPreset();
        var id = AssignmentContextPreset.selectionId(preset.getId());
        var valid = Map.of("type", "user", "id", "anna");
        for (var invalid : List.of("anna", valid, List.of(), List.of(valid, "other"),
                List.of(valid, Map.of("type", "role", "id", "17")), List.of(Map.of("type", "team", "id", "-1")),
                List.of(Map.of("type", "team", "id", 1)), List.of(Map.of("type", "user", "id", " ")))) {
            var values = new AuthoredElementValues();
            values.put(id, new VariableAuthoredInputValue(new InputVariableReference(InputVariableSource.ProcessData, "group", null)));
            var runtime = derive(createRoot(List.of(preset)), values, new ElementDerivationOptions(),
                    new ProcessExecutionData().addProcessData("group", invalid), InputModeEvaluationContext.Runtime);
            assertTrue(runtime.hasAnyError(), invalid.toString());
            assertNull(runtime.getEffectiveValues().get(id));
        }
    }

    @Test
    void assignmentPreferencesRejectDynamicValuesAndRestrictedChoices() throws Exception {
        var preset = assignmentPreset();
        var values = new AuthoredElementValues().putLiteral(AssignmentContextPreset.selectionId(preset.getId()),
                List.of(Map.of("type", "team", "id", "3")));
        var general = AssignmentContextPreset.generalId(preset.getId());
        values.put(general, new LowCodeAuthoredInputValue("'uninvolvedUser'"));
        var data = derive(createRoot(List.of(preset)), values, new ElementDerivationOptions(),
                new ProcessExecutionData(), InputModeEvaluationContext.Runtime);
        assertNotNull(data.getElementStates().get(general).getError());

        ConfigLayoutElement layout = ElementPOJOMapper.createFromPOJO(InstanceAssignmentActionNodeV1.Config.class,
                new ProcessNodeDefinitionConfigurationLayoutContext(null, new ProcessEntity().setId(42),
                        new ProcessVersionEntity().setProcessVersion(3), new ProcessNodeEntity().setProcessId(42).setProcessVersion(3)));
        var id = InstanceAssignmentActionNodeV1.Config.MANUAL_CONTEXT_FIELD_ID;
        var restricted = layout.findChild(id, AssignmentContextPreset.class).orElseThrow();
        var stale = new AuthoredElementValues().putLiteral(id, Map.of(
                "domainAndUserSelection", List.of(Map.of("type", "team", "id", "3")),
                "repeatExecutionAssigneePreference", "previousIterationAssignee"));
        var result = derive(createRoot(List.of(restricted)), stale, new ElementDerivationOptions(),
                new ProcessExecutionData(), InputModeEvaluationContext.Authoring);
        assertNotNull(result.getElementStates().get(AssignmentContextPreset.generalId(id)).getError());
    }

    @Test
    void assignmentBindingReadsOldDraftsAndPreservesExplicitEdits() throws Exception {
        var preset = assignmentPreset();
        var json = JsonMapperTestUtils.createMapper().valueToTree(preset);
        assertEquals("StaffTask", json.get("assignmentPurpose").asString());
        assertEquals(3, json.get("children").size());
        var root = createRoot(List.of(preset));
        var values = new AuthoredElementValues().putLiteral(preset.getId(), Map.of(
                "domainAndUserSelection", List.of(Map.of("type", "orgUnit", "id", "23")),
                "generalAssigneePreference", "processInstanceAssignee",
                "repeatExecutionAssigneePreference", "previousIterationAssignee"));
        var data = derive(root, values, new ElementDerivationOptions(), new ProcessExecutionData(), InputModeEvaluationContext.Authoring);
        assertFalse(data.hasAnyError());
        assertEquals(1, values.size());
        var assignment = ElementPOJOMapper.mapToPOJO(data.getEffectiveValues(), ManualActionNodeV1Config.class).assignmentContext;
        assertTrue(assignment.prefersProcessInstanceAssignee());
        assertTrue(assignment.prefersPreviousIterationAssignee());
        assertEquals("23", assignment.getDomainAndUserSelection().getFirst().getId());
        var result = ProcessNodeExecutionResultTaskAssigned.of("person");
        TaskAssignmentSelection.capture(values, assignment, result);
        assertTrue(TaskAssignmentSelection.read(new ProcessInstanceTaskEntity().setRuntimeData(result.getRuntimeData())).isEmpty());

        var selectionId = AssignmentContextPreset.selectionId(preset.getId());
        values.putLiteral(selectionId, null);
        preset.expandLegacyValue(values);
        assertFalse(values.containsKey(preset.getId()));
        assertNull(values.getLiteral(selectionId));
        assertEquals("previousIterationAssignee", values.getLiteral(AssignmentContextPreset.repeatId(preset.getId())));
        assertTrue(derive(root, values, new ElementDerivationOptions()).hasAnyError());
        AssignmentContextPreset.removeForExport(values, preset.getId());
        assertTrue(values.isEmpty());
    }

    private static AssignmentContextPreset assignmentPreset() throws Exception {
        ConfigLayoutElement layout = ElementPOJOMapper.createFromPOJO(ManualActionNodeV1Config.class, new ProcessNodeDefinitionConfigurationLayoutContext(
                null, new ProcessEntity().setId(42), new ProcessVersionEntity().setProcessVersion(3),
                new ProcessNodeEntity().setProcessId(42).setProcessVersion(3)));
        return layout.findChild(ManualActionNodeV1Config.ASSIGNMENT_CONTEXT_FIELD_ID, AssignmentContextPreset.class).orElseThrow();
    }

    @Test
    void codeInputsPreserveSurroundingWhitespaceOnlyWhenConfigured() {
        var standard = new CodeInputElement();
        standard.setId("standard");
        var verbatim = new CodeInputElement().setPreserveWhitespace(true);
        verbatim.setId("verbatim");
        var text = "  erste Zeile\r\nzweite Zeile\r\n";
        var values = new AuthoredElementValues().putLiteral("standard", text).putLiteral("verbatim", text);

        var result = derive(createRoot(List.of(standard, verbatim)), values, new ElementDerivationOptions());

        assertEquals(text.trim(), result.getEffectiveValues().get("standard"));
        assertEquals(text, result.getEffectiveValues().get("verbatim"));
    }

    @Test
    void derivesDependentRadioPresentationFromAnotherRadioSelection() {
        var parent = new SelectInputElement().setPresentation(SelectInputPresentation.Radio);
        parent.setId("parent");
        parent.setOptions(List.of(SelectInputElementOption.of("a", "A")));
        var child = new SelectInputElement().setPresentation(SelectInputPresentation.Radio)
                .setDependsOnSelectFieldId("parent")
                .setOptions(List.of(new SelectInputElementOption().setValue("one").setLabel("One").setGroup("a"),
                        new SelectInputElementOption().setValue("two").setLabel("Two").setGroup("b")));
        child.setId("child");
        var authored = new AuthoredElementValues();
        authored.putLiteral("parent", "a");
        authored.putLiteral("child", "two");
        var result = derive(createRoot(List.of(parent, child)), authored, new ElementDerivationOptions());
        assertEquals("two", result.getEffectiveValues().get("child"));
        assertEquals(DEPENDENT_SELECT_MISMATCH_ERROR, result.getElementStates().get("child").getError());
        authored.putLiteral("child", "one");
        assertEquals("one", derive(createRoot(List.of(parent, child)), authored, new ElementDerivationOptions()).getEffectiveValues().get("child"));
    }

    @Test
    void checksAssetProviderForAuthoredAndDerivedValuesWithoutDiscardingTheKey() {
        var repository = Mockito.mock(AssetRepository.class);
        var key = java.util.UUID.randomUUID();
        Mockito.when(repository.findById(key)).thenReturn(java.util.Optional.of(
                new AssetEntity().setKey(key).setStorageProviderId(7)));
        var field = new AssetSelectInputElement()
                .setStorageProviderId(7);
        field.setId("asset");
        var root = createRoot(List.of(field));
        var values = new AuthoredElementValues().putLiteral("asset", key.toString());
        var service = createService(repository);

        assertFalse(service.derive(new ElementDerivationRequest(root, values, new ElementDerivationOptions())).hasAnyError());
        field.setStorageProviderId(8);
        var rejected = service.derive(new ElementDerivationRequest(root, values, new ElementDerivationOptions()));
        assertTrue(rejected.hasAnyError());
        assertEquals(key.toString(), rejected.getEffectiveValues().get("asset"));

        field.setValue(new ElementValueFunctions().setNoCode(NoCodeStaticValue.of(key.toString())));
        var derived = service.derive(new ElementDerivationRequest(root, new AuthoredElementValues(), new ElementDerivationOptions()));
        assertTrue(derived.hasAnyError());
        assertEquals(key.toString(), derived.getEffectiveValues().get("asset"));
    }

    @Test
    void durationFormattingSupportsAuthoringAndRuntimeInputModes() {
        var previousContext = (ApplicationContext) ReflectionTestUtils.getField(SpringContext.class, "context");
        try (var context = new StaticApplicationContext()) {
            context.getBeanFactory().registerSingleton("noCodeOperatorProviderService",
                    new NoCodeOperatorProviderService(List.of(new CommonOperatorsV1(null, null, null))));
            new SpringContext().setApplicationContext(context);
            var field = dynamicTextField();
            var root = createRoot(List.of(field));
            var values = new AuthoredElementValues();
            values.put("field", new NoCodeAuthoredInputValue(
                    NoCodeExpression.of("format-duration", NoCodeStaticValue.of(99000), NoCodeStaticValue.of("hours"))));

            var authoring = derive(root, values, new ElementDerivationOptions(),
                    new ProcessExecutionData(), InputModeEvaluationContext.Authoring);
            assertFalse(authoring.hasAnyError());
            assertTrue(authoring.getElementStates().get("field").isInputValueDeferred());

            var runtime = derive(root, values, new ElementDerivationOptions(),
                    new ProcessExecutionData(), InputModeEvaluationContext.Runtime);
            assertFalse(runtime.hasAnyError());
            assertEquals("27 Stunden 30 Minuten", runtime.getEffectiveValues().get("field"));
        } finally {
            new SpringContext().setApplicationContext(previousContext);
        }
    }

    @Test
    void contactFieldsNormalizeAndValidateBothAuthoredAndDerivedValues() {
        var email = new de.aivot.prosuna.backend.elements.models.elements.form.input.EmailInputElement();
        email.setId("email");
        var phone = new de.aivot.prosuna.backend.elements.models.elements.form.input.PhoneNumberInputElement();
        phone.setId("phone");
        var root = createRoot(List.of(email, phone));
        var result = derive(root, new AuthoredElementValues().putLiteral("email", " Person@büro.de ").putLiteral("phone", "+49 30 123456-78"), new ElementDerivationOptions());
        assertFalse(result.hasAnyError());
        assertEquals("Person@xn--bro-hoa.de", result.getEffectiveValues().get("email"));
        assertEquals("+493012345678", result.getEffectiveValues().get("phone"));
        email.setValue(new ElementValueFunctions().setNoCode(NoCodeStaticValue.of("name@verwaltung")));
        phone.setValue(new ElementValueFunctions().setNoCode(NoCodeStaticValue.of("+49 1234")));
        result = derive(root, new AuthoredElementValues(), new ElementDerivationOptions());
        assertTrue(result.hasAnyError());
        email.setAllowLocalDomains(true);
        result = derive(root, new AuthoredElementValues(), new ElementDerivationOptions());
        assertFalse(result.hasAnyError());
        assertEquals("name@verwaltung", result.getEffectiveValues().get("email"));
        assertEquals("+491234", result.getEffectiveValues().get("phone"));
        phone.setValidationMode(de.aivot.prosuna.backend.enums.PhoneNumberValidation.Strict);
        result = derive(root, new AuthoredElementValues(), new ElementDerivationOptions());
        assertTrue(result.hasAnyError());
    }

    @Test
    void durationFieldsValidateAuthoredAndDerivedSecondsWithoutRounding() {
        var field = new DurationInputElement().setMinDuration(60L).setMaxDuration(100000L);
        field.setId("duration");
        var root = createRoot(List.of(field));
        for (Object invalid : List.of("invalid", "", -1, 1.5, 75, 100020)) {
            var result = derive(root, new AuthoredElementValues().putLiteral("duration", invalid), new ElementDerivationOptions());
            assertTrue(result.hasAnyError(), String.valueOf(invalid));
        }
        var result = derive(root, new AuthoredElementValues().putLiteral("duration", 99000), new ElementDerivationOptions());
        assertFalse(result.hasAnyError());
        assertEquals(99000, ((Number) result.getEffectiveValues().get("duration")).intValue());
        field.setPrecision(DurationPrecision.Second);
        result = derive(root, new AuthoredElementValues().putLiteral("duration", 75), new ElementDerivationOptions());
        assertFalse(result.hasAnyError());
        assertEquals(75, ((Number) result.getEffectiveValues().get("duration")).intValue());
        field.setValue(new ElementValueFunctions().setNoCode(NoCodeStaticValue.of(1.5)));
        result = derive(root, new AuthoredElementValues(), new ElementDerivationOptions());
        assertTrue(result.hasAnyError());
        assertEquals(1.5, ((Number) result.getEffectiveValues().get("duration")).doubleValue());
    }

    @Test
    void shouldReturnFieldErrorsWhenClearingAPreviouslyValidPaymentPurpose() {
        var field = new PaymentConfigElement();
        field.setId("payment");
        field.setRequired(true);
        var item = new PaymentConfigElementValueItem(
                PaymentConfigElementValueItem.IdType.AutoGeneratedUUID, null, "Position", "Reference",
                PaymentConfigElementValueItem.CostType.FixedCosts, java.math.BigDecimal.TEN, null, null, null,
                PaymentConfigElementValueItem.QuantityType.FixedQuantity, 1L, null, null, null, java.math.BigDecimal.ZERO, null);
        var key = java.util.UUID.randomUUID();
        var values = new AuthoredElementValues().putLiteral("payment", new PaymentConfigElementValue(
                key, "Purpose", "Description", false, null, List.of(item), null, null));
        var root = createRoot(List.of(field));
        assertFalse(derive(root, values, new ElementDerivationOptions(), new ProcessExecutionData(), InputModeEvaluationContext.Authoring).hasAnyError());

        values.putLiteral("payment", new PaymentConfigElementValue(key, null, "Description", false, null, List.of(item), null, null));
        var result = derive(root, values, new ElementDerivationOptions(), new ProcessExecutionData(), InputModeEvaluationContext.Authoring);
        assertTrue(result.hasAnyError());
        assertEquals(Map.of("purpose", "Geben Sie einen Verwendungszweck an.", "messages", List.of("Geben Sie einen Verwendungszweck an.")),
                result.getElementStates().get("payment").getErrorDetails());
    }

    @Test
    void shouldReportUiDefinitionConfigurationErrorsOnlyWhileAuthoring() {
        var field = new UiDefinitionInputElement();
        field.setId("ui");
        var invalidText = new TextInputElement()
                .setMinCharacters(6)
                .setMaxCharacters(5);
        invalidText.setId("text");
        invalidText.setLabel("Vorname");
        var definition = new GroupLayoutElement();
        definition.setId("definition");
        definition.setChildren(new LinkedList<>(List.of(invalidText)));
        var values = new AuthoredElementValues().putLiteral("ui", definition);
        var root = createRoot(List.of(field));

        var authoring = derive(root, values, new ElementDerivationOptions(), new ProcessExecutionData(), InputModeEvaluationContext.Authoring);
        var runtime = derive(root, values, new ElementDerivationOptions(), new ProcessExecutionData(), InputModeEvaluationContext.Runtime);

        var message = "Element „Vorname“: Sie fordern mehr Zeichen, als Sie maximal zulassen.";
        var state = authoring.getElementStates().get("ui");
        assertEquals(message, state.getError());
        var details = assertInstanceOf(Map.class, state.getErrorDetails());
        assertEquals(List.of(message), details.get("messages"));
        var errors = assertInstanceOf(ElementConfigurationErrors.class, details.get("configurationErrors"));
        assertEquals(Map.of(), errors.properties());
        assertEquals(List.of("text"), List.copyOf(errors.children().keySet()));
        assertFalse(runtime.hasAnyError());
    }

    @Test
    void shouldReportUploadsWithoutSubmittedFileNameInUiDefinitionsWhileAuthoring() {
        // Process elements with their own form share this check; at runtime, uploads to such a field fail (OP#1221).
        var field = new UiDefinitionInputElement();
        field.setId("ui");
        var upload = new FileUploadInputElement().setExtensions(List.of("pdf")).setSubmittedFileName(null);
        upload.setId("upload");
        upload.setLabel("Nachweis");
        var definition = new GroupLayoutElement();
        definition.setId("definition");
        definition.setChildren(new LinkedList<>(List.of(upload)));
        var values = new AuthoredElementValues().putLiteral("ui", definition);
        var root = createRoot(List.of(field));

        var authoring = derive(root, values, new ElementDerivationOptions(), new ProcessExecutionData(), InputModeEvaluationContext.Authoring);

        assertEquals("Element „Nachweis“: Geben Sie einen Dateinamen bei Übermittlung an.", authoring.getElementStates().get("ui").getError());

        upload.setSubmittedFileName("Nachweis");
        values.putLiteral("ui", definition);
        assertFalse(derive(root, values, new ElementDerivationOptions(), new ProcessExecutionData(), InputModeEvaluationContext.Authoring).hasAnyError());
    }

    @Test
    void shouldResolveLiteralValuesForPolicyEnabledFields() {
        var field = dynamicNumberField();
        var authoredValues = new AuthoredElementValues();
        authoredValues.putLiteral("field", 3);

        var result = derive(createRoot(List.of(field)), authoredValues, new ElementDerivationOptions());

        assertEquals(3, ((Number) result.getEffectiveValues().get("field")).intValue());
        assertNull(result.getElementStates().get("field").getError());
    }

    @Test
    void shouldRejectDynamicValuesInTheLiteralOnlyContext() {
        var field = dynamicNumberField();
        var authoredValues = new AuthoredElementValues();
        authoredValues.put("field", new VariableAuthoredInputValue(
                new InputVariableReference(InputVariableSource.ProcessData, "order.amount", null)
        ));

        var result = derive(createRoot(List.of(field)), authoredValues, new ElementDerivationOptions());

        assertFalse(result.getEffectiveValues().containsKey("field"));
        assertTrue(result.getElementStates().get("field").getError().contains("nicht freigegeben"));
    }

    @Test
    void shouldRejectDynamicValuesForFieldsWithoutAPolicy() {
        var field = new NumberInputElement();
        field.setId("field");
        var authoredValues = new AuthoredElementValues();
        authoredValues.put("field", new VariableAuthoredInputValue(
                new InputVariableReference(InputVariableSource.ProcessData, "order.amount", null)
        ));

        var result = derive(
                createRoot(List.of(field)),
                authoredValues,
                new ElementDerivationOptions(),
                new ProcessExecutionData(),
                InputModeEvaluationContext.Runtime
        );

        assertFalse(result.getEffectiveValues().containsKey("field"));
        assertTrue(result.getElementStates().get("field").getError().contains("keine dynamischen Eingabemodi"));
    }

    @Test
    void shouldNeverCopyWrappersIntoSkippedEffectiveValues() {
        var field = dynamicNumberField();
        var authoredValues = new AuthoredElementValues();
        authoredValues.put("field", new LiteralAuthoredInputValue(3));
        var options = new ElementDerivationOptions().setSkipValuesForElementIds(List.of("field"));

        var result = derive(
                createRoot(List.of(field)),
                authoredValues,
                options,
                new ProcessExecutionData(),
                InputModeEvaluationContext.Authoring
        );

        assertEquals(3, ((Number) result.getEffectiveValues().get("field")).intValue());
        assertFalse(result.getEffectiveValues().get("field") instanceof LiteralAuthoredInputValue);
    }

    @Test
    void shouldValidateDynamicValuesWithoutResolvingThemDuringAuthoring() {
        var field = dynamicNumberField();
        field.setRequired(true);
        var authoredValues = new AuthoredElementValues();
        authoredValues.put("field", new VariableAuthoredInputValue(
                new InputVariableReference(InputVariableSource.ProcessData, "order.amount", null)
        ));

        var result = derive(
                createRoot(List.of(field)),
                authoredValues,
                new ElementDerivationOptions(),
                new ProcessExecutionData(),
                InputModeEvaluationContext.Authoring
        );

        assertTrue(result.getEffectiveValues().containsKey("field"));
        assertNull(result.getEffectiveValues().get("field"));
        assertNull(result.getElementStates().get("field").getError());
        assertTrue(result.getElementStates().get("field").isInputValueDeferred());
    }

    @Test
    void shouldResolveAllDynamicModesAtRuntime() {
        var variableField = dynamicNumberField();
        variableField.setId("variable");
        var noCodeField = dynamicNumberField();
        noCodeField.setId("noCode");
        var lowCodeField = dynamicNumberField();
        lowCodeField.setId("lowCode");
        var values = new AuthoredElementValues();
        values.put("variable", new VariableAuthoredInputValue(
                new InputVariableReference(InputVariableSource.ProcessData, "order.amount", null)
        ));
        values.put("noCode", new NoCodeAuthoredInputValue(NoCodeStaticValue.of(4)));
        values.put("lowCode", new LowCodeAuthoredInputValue("$.order.amount + 2"));
        var processData = new ProcessExecutionData().addProcessData("order", java.util.Map.of("amount", 5));

        var result = derive(
                createRoot(List.of(variableField, noCodeField, lowCodeField)),
                values,
                new ElementDerivationOptions(),
                processData,
                InputModeEvaluationContext.Runtime
        );

        assertEquals(5, ((Number) result.getEffectiveValues().get("variable")).intValue());
        assertEquals(4, ((Number) result.getEffectiveValues().get("noCode")).intValue());
        assertEquals(7, ((Number) result.getEffectiveValues().get("lowCode")).intValue());
        assertFalse(result.hasAnyError());
        assertFalse(result.getElementStates().get("variable").isInputValueDeferred());
        assertFalse(result.getElementStates().get("noCode").isInputValueDeferred());
        assertFalse(result.getElementStates().get("lowCode").isInputValueDeferred());
    }

    @Test
    void onlyOptedInTextFieldsAcceptEmptyExpressionResultsAtRuntime() {
        var data = new ProcessExecutionData().addProcessData("region", null);
        for (var input : List.of(
                new VariableAuthoredInputValue(new InputVariableReference(InputVariableSource.ProcessData, "region", null)),
                new NoCodeAuthoredInputValue(new NoCodeProcessDataReference("region")),
                new LowCodeAuthoredInputValue("$.region"),
                new LiteralAuthoredInputValue("{{ $.region ?? '' }}"))) {
            var field = dynamicTextField();
            field.setRequired(true);
            var values = new AuthoredElementValues();
            values.put("field", input);
            var root = createRoot(List.of(field));
            assertTrue(derive(root, values, new ElementDerivationOptions(), data, InputModeEvaluationContext.Runtime)
                    .hasAnyError(), input.type());
            field.setAllowEmptyResolvedValue(true);
            var result = derive(root, values, new ElementDerivationOptions(), data, InputModeEvaluationContext.Runtime);
            assertFalse(result.hasAnyError(), input.type());
            assertFalse(result.getElementStates().get("field").isInputValueDeferred());
            assertTrue(field.getRequired());
        }
    }

    @Test
    void shouldInterpolateDynamicLiteralTextOnlyAtRuntime() {
        var field = dynamicTextField();
        var authoredValues = new AuthoredElementValues();
        authoredValues.putLiteral("field", "Hello {{ $.person.name }}");
        var processData = new ProcessExecutionData().addProcessData("person", Map.of("name", "Ada"));

        var authoringResult = derive(
                createRoot(List.of(field)),
                authoredValues,
                new ElementDerivationOptions(),
                processData,
                InputModeEvaluationContext.Authoring
        );
        var runtimeResult = derive(
                createRoot(List.of(field)),
                authoredValues,
                new ElementDerivationOptions(),
                processData,
                InputModeEvaluationContext.Runtime
        );
        var literalOnlyResult = derive(
                createRoot(List.of(field)),
                authoredValues,
                new ElementDerivationOptions(),
                processData,
                InputModeEvaluationContext.LiteralOnly
        );

        assertEquals("Hello {{ $.person.name }}", authoringResult.getEffectiveValues().get("field"));
        assertEquals("Hello Ada", runtimeResult.getEffectiveValues().get("field"));
        assertEquals("Hello {{ $.person.name }}", literalOnlyResult.getEffectiveValues().get("field"));
    }

    @Test
    void shouldValidateDynamicLiteralTextDuringAuthoring() {
        var field = dynamicTextField();
        var authoredValues = new AuthoredElementValues();
        authoredValues.putLiteral("field", "{% if $.enabled %}missing end");

        var result = derive(
                createRoot(List.of(field)),
                authoredValues,
                new ElementDerivationOptions(),
                new ProcessExecutionData(),
                InputModeEvaluationContext.Authoring
        );

        assertFalse(result.getEffectiveValues().containsKey("field"));
        assertTrue(result.getElementStates().get("field").getError().contains("dynamische Text"));
    }

    @Test
    void shouldPreserveDeclaredDynamicTextPolicyAcrossOverrides() {
        for (var field : List.of(new TextInputElement(), new RichTextInputElement())) {
            field.setId("field");
            var policy = new DynamicTextPolicy(List.of(InputVariableSource.ProcessData));
            ((DynamicTextElement) field).setDynamicTextPolicy(policy);
            field.setOverride(new ElementOverrideFunctions().setJavascriptCode(
                    JavascriptCode.of("({ type: element.type, id: element.id, label: 'Overridden' })")
            ));
            var authoredValues = new AuthoredElementValues();
            authoredValues.putLiteral("field", "Hello {{ $.name }}");

            var result = derive(createRoot(List.of(field)), authoredValues, new ElementDerivationOptions(),
                    new ProcessExecutionData().addProcessData("name", "Ada"), InputModeEvaluationContext.Runtime);

            assertFalse(result.hasAnyError());
            assertEquals("Hello Ada", result.getEffectiveValues().get("field"));
            assertEquals(policy, assertInstanceOf(DynamicTextElement.class,
                    result.getElementStates().get("field").getOverride()).getDynamicTextPolicy());
        }
    }

    @Test
    void shouldNotEnableDynamicTextThroughOverrides() {
        for (var field : List.of(new TextInputElement(), new RichTextInputElement())) {
            field.setId("field");
            field.setOverride(new ElementOverrideFunctions().setJavascriptCode(JavascriptCode.of("""
                    ({
                        type: element.type,
                        id: element.id,
                        dynamicTextPolicy: { variableSuggestionSources: ['ProcessData'] }
                    })
                    """)));
            var authoredValues = new AuthoredElementValues();
            authoredValues.putLiteral("field", "Hello {{ $.name }}");

            var result = derive(createRoot(List.of(field)), authoredValues, new ElementDerivationOptions(),
                    new ProcessExecutionData().addProcessData("name", "Ada"), InputModeEvaluationContext.Runtime);

            assertFalse(result.hasAnyError());
            assertEquals("Hello {{ $.name }}", result.getEffectiveValues().get("field"));
            assertNull(assertInstanceOf(DynamicTextElement.class,
                    result.getElementStates().get("field").getOverride()).getDynamicTextPolicy());
        }
    }

    @Test
    void shouldNotInterpolateResultsOfNonLiteralInputModes() {
        var variableField = dynamicTextField();
        variableField.setId("variable");
        var noCodeField = dynamicTextField();
        noCodeField.setId("noCode");
        var lowCodeField = dynamicTextField();
        lowCodeField.setId("lowCode");
        var template = "{{ $.person.name }}";
        var authoredValues = new AuthoredElementValues();
        authoredValues.put("variable", new VariableAuthoredInputValue(
                new InputVariableReference(InputVariableSource.ProcessData, "template", null)
        ));
        authoredValues.put("noCode", new NoCodeAuthoredInputValue(NoCodeStaticValue.of(template)));
        authoredValues.put("lowCode", new LowCodeAuthoredInputValue("'{{ $.person.name }}'"));
        var processData = new ProcessExecutionData()
                .addProcessData("template", template)
                .addProcessData("person", Map.of("name", "Ada"));

        var result = derive(
                createRoot(List.of(variableField, noCodeField, lowCodeField)),
                authoredValues,
                new ElementDerivationOptions(),
                processData,
                InputModeEvaluationContext.Runtime
        );

        assertEquals(template, result.getEffectiveValues().get("variable"));
        assertEquals(template, result.getEffectiveValues().get("noCode"));
        assertEquals(template, result.getEffectiveValues().get("lowCode"));
    }

    @Test
    void shouldInsertPrintedValuesIntoMarkdownTemplatesAsLiteralText() {
        var field = dynamicTextField(new RichTextInputElement(), "message", TemplateOutputFormat.Markdown);
        var authoredValues = new AuthoredElementValues();
        authoredValues.putLiteral("message", "**Nachricht:** {{ $.message }}");

        var result = derive(createRoot(List.of(field)), authoredValues, new ElementDerivationOptions(),
                new ProcessExecutionData().addProcessData("message", "**Danke** für [Antrag](https://evil.example)"),
                InputModeEvaluationContext.Runtime);

        assertFalse(result.hasAnyError());
        assertEquals(
                "**Nachricht:** \\*\\*Danke\\*\\* für \\[Antrag\\](https://evil.example)",
                result.getEffectiveValues().get("message")
        );
    }

    @Test
    void shouldRevealLinkTargetsOfWholeMarkdownValuesFromProcessDataAndCode() {
        var markdown = "**Danke** für [Antrag](https://evil.example)";
        var authoredValues = new AuthoredElementValues();
        authoredValues.put("variable", new VariableAuthoredInputValue(
                new InputVariableReference(InputVariableSource.ProcessData, "message", null)
        ));
        authoredValues.put("noCode", new NoCodeAuthoredInputValue(NoCodeStaticValue.of(markdown)));
        authoredValues.put("lowCode", new LowCodeAuthoredInputValue("'" + markdown + "'"));

        var result = derive(
                createRoot(List.of(
                        dynamicTextField(new RichTextInputElement(), "variable", TemplateOutputFormat.Markdown),
                        dynamicTextField(new RichTextInputElement(), "noCode", TemplateOutputFormat.Markdown),
                        dynamicTextField(new RichTextInputElement(), "lowCode", TemplateOutputFormat.Markdown)
                )),
                authoredValues,
                new ElementDerivationOptions(),
                new ProcessExecutionData().addProcessData("message", markdown),
                InputModeEvaluationContext.Runtime
        );

        assertFalse(result.hasAnyError());
        for (var fieldId : List.of("variable", "noCode", "lowCode")) {
            assertEquals("**Danke** für Antrag ([https://evil.example](https://evil.example))", result.getEffectiveValues().get(fieldId));
        }
    }

    @Test
    void shouldKeepWholeSingleLineValuesFromProcessDataOnOneLine() {
        var authoredValues = new AuthoredElementValues();
        authoredValues.put("subject", new VariableAuthoredInputValue(
                new InputVariableReference(InputVariableSource.ProcessData, "subject", null)
        ));

        var result = derive(
                createRoot(List.of(dynamicTextField(new TextInputElement(), "subject", TemplateOutputFormat.SingleLineText))),
                authoredValues,
                new ElementDerivationOptions(),
                new ProcessExecutionData().addProcessData("subject", "Antrag\r\nBcc: someone@example.org"),
                InputModeEvaluationContext.Runtime
        );

        assertFalse(result.hasAnyError());
        assertEquals("Antrag Bcc: someone@example.org", result.getEffectiveValues().get("subject"));
    }

    @Test
    void shouldInsertWholeMarkdownValuesAsTextWhereFieldsOnlyShowText() {
        // As the rich text editor stores what a customer typed, plus a link from other process data.
        var stored = "**Danke** für [Antrag](https://evil.example)\n\n5 \\* 3 \\< 4";
        var authoredValues = new AuthoredElementValues();
        for (var fieldId : List.of("prompt", "subject", "message", "unmarked")) {
            authoredValues.put(fieldId, new VariableAuthoredInputValue(
                    new InputVariableReference(InputVariableSource.ProcessData, "message", null, !fieldId.equals("unmarked"))
            ));
        }

        var result = derive(
                createRoot(List.of(
                        dynamicTextField(new TextInputElement(), "prompt", TemplateOutputFormat.PlainText),
                        dynamicTextField(new TextInputElement(), "subject", TemplateOutputFormat.SingleLineText),
                        dynamicTextField(new RichTextInputElement(), "message", TemplateOutputFormat.Markdown),
                        dynamicTextField(new TextInputElement(), "unmarked", TemplateOutputFormat.PlainText)
                )),
                authoredValues,
                new ElementDerivationOptions(),
                new ProcessExecutionData().addProcessData("message", stored),
                InputModeEvaluationContext.Runtime
        );

        assertFalse(result.hasAnyError());
        assertEquals("Danke für Antrag (https://evil.example)\n\n5 * 3 < 4", result.getEffectiveValues().get("prompt"));
        assertEquals("Danke für Antrag (https://evil.example) 5 * 3 < 4", result.getEffectiveValues().get("subject"));
        // Markdown fields keep the formatting and only reveal link targets, as with {! !}.
        var message = (String) result.getEffectiveValues().get("message");
        assertTrue(message.startsWith("**Danke** für Antrag ([https://evil.example](https://evil.example))"), message);
        // A reference without the Markdown flag inserts the value as it is stored.
        assertEquals(stored, result.getEffectiveValues().get("unmarked"));
    }

    @Test
    void shouldInterpolateDynamicLiteralTextInsideReplicatingRows() {
        var child = dynamicTextField();
        child.setId("message");
        var rows = new ReplicatingContainerLayoutElement();
        rows.setId("rows");
        rows.setChildren(List.of(child));
        var rowValues = new AuthoredElementValues();
        rowValues.putLiteral("message", "Hello {{ $.name }}");
        var authoredValues = new AuthoredElementValues();
        authoredValues.putLiteral("rows", List.of(
                new ReplicatingContainerLayoutElementValue().setId("row-1").setValues(rowValues)
        ));

        var result = derive(
                createRoot(List.of(rows)),
                authoredValues,
                new ElementDerivationOptions(),
                new ProcessExecutionData().addProcessData("name", "Ada"),
                InputModeEvaluationContext.Runtime
        );

        var effectiveRows = assertInstanceOf(List.class, result.getEffectiveValues().get("rows"));
        var effectiveRow = assertInstanceOf(EffectiveReplicatingContainerLayoutElementValue.class, effectiveRows.getFirst());
        assertEquals("Hello Ada", effectiveRow.getValues().get("message"));
    }

    @Test
    void shouldGiveExpressionsInRowsTheValuesOutsideTheRowsAsProcessData() {
        var name = new TextInputElement();
        name.setId("name");
        name.setDestinationKey("uploaderName");
        var date = new TextInputElement();
        date.setId("date");
        var upload = new FileUploadInputElement();
        upload.setId("invoice");
        upload.setSubmittedFileName("Rechnung");
        // A data key of the container exposes its authored rows unless they stay out of "$" while the rows are derived.
        upload.setOverride(new ElementOverrideFunctions().setJavascriptCode(JavascriptCode.of(
                "({...element, submittedFileName: $.uploaderName + '-' + ctx.effectiveValues.date + ($.invoices === undefined ? '' : '-rows')})"
        )));
        var rows = new ReplicatingContainerLayoutElement();
        rows.setId("rows");
        rows.setDestinationKey("invoices");
        rows.setChildren(List.of(date, upload));
        var rowValues = new AuthoredElementValues();
        rowValues.putLiteral("date", "2026-12-17");
        var authoredValues = new AuthoredElementValues();
        authoredValues.putLiteral("name", "Mustermann");
        authoredValues.putLiteral("rows", List.of(
                new ReplicatingContainerLayoutElementValue().setId("row-1").setValues(rowValues)
        ));

        var result = derive(
                createRoot(List.of(name, rows)),
                authoredValues,
                new ElementDerivationOptions(),
                new ProcessExecutionData(),
                InputModeEvaluationContext.Runtime
        );

        var uploadState = result.getElementStates().get("rows").getSubStates().getFirst().getStates().get("invoice");
        assertNull(uploadState.getError());
        var override = assertInstanceOf(FileUploadInputElement.class, uploadState.getOverride());
        assertEquals("Mustermann-2026-12-17", override.getSubmittedFileName());
    }

    @Test
    void shouldValidateReplicatingContainerAgainstTheEffectiveValuesOfItsRows() {
        var child = new TextInputElement();
        child.setId("name");
        var rows = new ReplicatingContainerLayoutElement();
        rows.setId("rows");
        rows.setChildren(List.of(child));
        rows.setValidation(new ElementValidationFunctions().setJavascriptCode(JavascriptCode.of(
                "'Datensatz: ' + JSON.stringify(ctx.effectiveValues.rows[0].values) + ', Zustände: ' + ctx.elementStates.rows.subStates.length"
        )));
        var rowValues = new AuthoredElementValues();
        rowValues.putLiteral("name", "Ada");
        var authoredValues = new AuthoredElementValues();
        authoredValues.putLiteral("rows", List.of(
                new ReplicatingContainerLayoutElementValue().setId("row-1").setValues(rowValues)
        ));

        var result = derive(createRoot(List.of(rows)), authoredValues, new ElementDerivationOptions());

        assertEquals("Datensatz: {\"name\":\"Ada\"}, Zustände: 1", result.getElementStates().get("rows").getError());
    }

    @Test
    void shouldPreserveDeferredStateInsideReplicatingContainerRows() {
        var amount = dynamicNumberField();
        amount.setId("amount");
        var rows = new ReplicatingContainerLayoutElement();
        rows.setId("rows");
        rows.setChildren(List.of(amount));

        var rowValues = new AuthoredElementValues();
        rowValues.put("amount", new VariableAuthoredInputValue(
                new InputVariableReference(InputVariableSource.ProcessData, "order.amount", null)
        ));
        var authoredValues = new AuthoredElementValues();
        authoredValues.putLiteral("rows", List.of(
                new ReplicatingContainerLayoutElementValue().setId("row-1").setValues(rowValues)
        ));

        var result = derive(
                createRoot(List.of(rows)),
                authoredValues,
                new ElementDerivationOptions(),
                new ProcessExecutionData(),
                InputModeEvaluationContext.Authoring
        );

        var rowState = result.getElementStates().get("rows").getSubStates().getFirst();
        assertTrue(rowState.getStates().get("amount").isInputValueDeferred());
    }

    @Test
    void shouldReportUnavailableRuntimeVariablesInsteadOfFallingBack() {
        var field = dynamicNumberField();
        field.setValue(new ElementValueFunctions().setNoCode(NoCodeStaticValue.of(99)));
        var authoredValues = new AuthoredElementValues();
        authoredValues.put("field", new VariableAuthoredInputValue(
                new InputVariableReference(InputVariableSource.ProcessData, "missing.value", null)
        ));

        var result = derive(
                createRoot(List.of(field)),
                authoredValues,
                new ElementDerivationOptions(),
                new ProcessExecutionData(),
                InputModeEvaluationContext.Runtime
        );

        assertTrue(result.getElementStates().get("field").getError().contains("nicht verfügbar"));
        assertFalse(result.getEffectiveValues().containsKey("field"));
    }

    @Test
    void shouldNotResolveAnAuthoredDynamicValueWhenADisabledFieldDerivesItsValue() {
        var field = dynamicNumberField();
        field.setDisabled(true);
        field.setValue(new ElementValueFunctions().setNoCode(NoCodeStaticValue.of(99)));
        var authoredValues = new AuthoredElementValues();
        authoredValues.put("field", new VariableAuthoredInputValue(
                new InputVariableReference(InputVariableSource.ProcessData, "missing.value", null)
        ));

        var result = derive(
                createRoot(List.of(field)),
                authoredValues,
                new ElementDerivationOptions(),
                new ProcessExecutionData(),
                InputModeEvaluationContext.Runtime
        );

        assertEquals(99, ((Number) result.getEffectiveValues().get("field")).intValue());
        assertEquals(EffectiveValueSource.Derived, result.getElementStates().get("field").getValueSource());
        assertNull(result.getElementStates().get("field").getError());
    }

    @Test
    void shouldValidateAnExplicitlyResolvedNullAsAFieldValue() {
        var field = dynamicNumberField();
        field.setRequired(true);
        var authoredValues = new AuthoredElementValues();
        authoredValues.put("field", new VariableAuthoredInputValue(
                new InputVariableReference(InputVariableSource.ProcessData, "optional", null)
        ));
        var processData = new ProcessExecutionData().addProcessData("optional", null);

        var result = derive(
                createRoot(List.of(field)),
                authoredValues,
                new ElementDerivationOptions(),
                processData,
                InputModeEvaluationContext.Runtime
        );

        assertTrue(result.getEffectiveValues().containsKey("field"));
        assertNull(result.getEffectiveValues().get("field"));
        assertNotNull(result.getElementStates().get("field").getError());
    }

    @Test
    void shouldReportIncompatibleDynamicValuesAtRuntime() {
        var field = dynamicNumberField();
        var authoredValues = new AuthoredElementValues();
        authoredValues.put("field", new VariableAuthoredInputValue(
                new InputVariableReference(InputVariableSource.ProcessData, "person", null)
        ));
        var processData = new ProcessExecutionData().addProcessData("person", java.util.Map.of("name", "Ada"));

        var result = derive(
                createRoot(List.of(field)),
                authoredValues,
                new ElementDerivationOptions(),
                processData,
                InputModeEvaluationContext.Runtime
        );

        assertFalse(result.getEffectiveValues().containsKey("field"));
        assertTrue(result.getElementStates().get("field").getError().contains("nicht in den Typ"));
    }

    @Test
    void shouldDeriveNestedReplicatingContainersFromADynamicValue() {
        var detail = new TextInputElement();
        detail.setId("detail");
        var details = new ReplicatingContainerLayoutElement();
        details.setId("details");
        details.setChildren(List.of(detail));
        var name = new TextInputElement();
        name.setId("name");
        var rows = new ReplicatingContainerLayoutElement();
        rows.setId("rows");
        rows.setChildren(List.of(name, details));
        rows.setInputModePolicy(new InputModePolicy(
                List.of(InputMode.Literal, InputMode.NoCode),
                InputMode.Literal,
                List.of()
        ));
        var authoredValues = new AuthoredElementValues();
        authoredValues.put("rows", new NoCodeAuthoredInputValue(NoCodeStaticValue.of(List.of(Map.of(
                "id", "row-1",
                "values", Map.of(
                        "name", "Ada",
                        "details", List.of(Map.of(
                                "id", "detail-row-1",
                                "values", Map.of("detail", "nested")
                        ))
                )
        )))));

        var result = derive(
                createRoot(List.of(rows)),
                authoredValues,
                new ElementDerivationOptions(),
                new ProcessExecutionData(),
                InputModeEvaluationContext.Runtime
        );

        assertFalse(result.hasAnyError());
        var effectiveRows = assertInstanceOf(List.class, result.getEffectiveValues().get("rows"));
        var firstRow = assertInstanceOf(EffectiveReplicatingContainerLayoutElementValue.class, effectiveRows.getFirst());
        assertEquals("Ada", firstRow.getValues().get("name"));
        var effectiveDetails = assertInstanceOf(List.class, firstRow.getValues().get("details"));
        var firstDetail = assertInstanceOf(EffectiveReplicatingContainerLayoutElementValue.class, effectiveDetails.getFirst());
        assertEquals("nested", firstDetail.getValues().get("detail"));
    }

    @Test
    void shouldNotInterpolateTextReturnedInsideDynamicRows() {
        var message = dynamicTextField();
        message.setId("message");
        var details = new ReplicatingContainerLayoutElement();
        details.setId("details");
        details.setChildren(List.of(message));
        var rows = new ReplicatingContainerLayoutElement();
        rows.setId("rows");
        rows.setChildren(List.of(details));
        rows.setInputModePolicy(new InputModePolicy(List.of(InputMode.Literal, InputMode.Variable, InputMode.NoCode, InputMode.LowCode), null));
        var template = "{{ $.name }}";
        var rawRows = List.of(Map.of("details", List.of(Map.of("message", template))));
        var processData = new ProcessExecutionData().addProcessData("rows", rawRows).addProcessData("name", "Ada");

        for (var mode : List.of(
                new VariableAuthoredInputValue(new InputVariableReference(InputVariableSource.ProcessData, "rows", null)),
                new NoCodeAuthoredInputValue(NoCodeStaticValue.of(rawRows)),
                new LowCodeAuthoredInputValue("$.rows")
        )) {
            var values = new AuthoredElementValues();
            values.put("rows", mode);
            var result = derive(createRoot(List.of(rows)), values, new ElementDerivationOptions(), processData,
                    InputModeEvaluationContext.Runtime);

            assertFalse(result.hasAnyError());
            var effectiveRows = assertInstanceOf(List.class, result.getEffectiveValues().get("rows"));
            var row = assertInstanceOf(EffectiveReplicatingContainerLayoutElementValue.class, effectiveRows.getFirst());
            var effectiveDetails = assertInstanceOf(List.class, row.getValues().get("details"));
            var detail = assertInstanceOf(EffectiveReplicatingContainerLayoutElementValue.class, effectiveDetails.getFirst());
            assertEquals(template, detail.getValues().get("message"));
        }
    }

    @Test
    void shouldValidateEmptyDynamicRowsAsAnEmptyListRatherThanATypeMismatch() {
        var rows = new ReplicatingContainerLayoutElement();
        rows.setId("rows");
        rows.setMinimumRequiredSets(3);
        rows.setChildren(List.of());
        rows.setInputModePolicy(new InputModePolicy(List.of(InputMode.Literal, InputMode.NoCode), null));
        var values = new AuthoredElementValues();
        values.put("rows", new NoCodeAuthoredInputValue(NoCodeStaticValue.of(List.of())));

        var optional = derive(createRoot(List.of(rows)), values, new ElementDerivationOptions(),
                new ProcessExecutionData(), InputModeEvaluationContext.Runtime);
        assertFalse(optional.hasAnyError());
        assertEquals(List.of(), optional.getEffectiveValues().get("rows"));

        rows.setRequired(true);
        var required = derive(createRoot(List.of(rows)), values, new ElementDerivationOptions(),
                new ProcessExecutionData(), InputModeEvaluationContext.Runtime);
        assertTrue(required.hasAnyError());
        assertFalse(required.getElementStates().get("rows").getError().contains("nicht in den Typ"));
    }

    @Test
    void validatesMinimumCountsForAuthoredAndComputedOptionalCollections() {
        var table = new de.aivot.prosuna.backend.elements.models.elements.form.input.TableInputElement()
                .setMinimumRequiredRows(3).setFields(List.of());
        var rows = new ReplicatingContainerLayoutElement().setMinimumRequiredSets(3);
        for (var field : List.of(table, rows)) {
            field.setId("entries");
            var root = createRoot(List.of(field));
            for (int count : new int[]{0, 1, 3}) {
                var entries = java.util.stream.IntStream.range(0, count)
                        .mapToObj(i -> Map.of("id", "row-" + i, "values", Map.of())).toList();
                field.setValue(null);
                var authored = derive(root, new AuthoredElementValues().putLiteral("entries", entries), new ElementDerivationOptions());
                assertEquals(count == 1, authored.hasAnyError());
                field.setValue(new ElementValueFunctions().setNoCode(NoCodeStaticValue.of(entries)));
                var computed = derive(root, new AuthoredElementValues(), new ElementDerivationOptions());
                assertEquals(count == 1, computed.hasAnyError());
            }
        }
    }

    @Test
    void shouldWrapRowsReturnedByExistingValueFunctionsBeforeDerivingChildren() {
        var name = new TextInputElement();
        name.setId("name");
        var rows = new ReplicatingContainerLayoutElement();
        rows.setId("rows");
        rows.setChildren(List.of(name));
        var rowData = List.of(Map.of("id", "row-1", "values", Map.of("name", "Ada")));

        for (var function : List.of(
                new ElementValueFunctions().setNoCode(NoCodeStaticValue.of(rowData)),
                new ElementValueFunctions().setJavascriptCode(JavascriptCode.of(
                        "[{id: 'row-1', values: {name: 'Ada'}}]"))
        )) {
            rows.setValue(function);
            var result = derive(createRoot(List.of(rows)), new AuthoredElementValues(), new ElementDerivationOptions());

            assertFalse(result.hasAnyError());
            var effectiveRows = assertInstanceOf(List.class, result.getEffectiveValues().get("rows"));
            var row = assertInstanceOf(EffectiveReplicatingContainerLayoutElementValue.class, effectiveRows.getFirst());
            assertEquals("row-1", row.getId());
            assertEquals("Ada", row.getValues().get("name"));
        }
    }

    @Test
    void shouldParseLowCodeWithoutExecutingItDuringAuthoring() {
        var field = dynamicNumberField();
        var authoredValues = new AuthoredElementValues();
        authoredValues.put("field", new LowCodeAuthoredInputValue("throw new Error('must not run')"));

        var result = derive(
                createRoot(List.of(field)),
                authoredValues,
                new ElementDerivationOptions(),
                new ProcessExecutionData(),
                InputModeEvaluationContext.Authoring
        );

        assertNull(result.getElementStates().get("field").getError());
        assertNull(result.getEffectiveValues().get("field"));
    }

    @Test
    void shouldProjectAuthoredValuesIntoRuntimeData() {
        var field = new TextInputElement();
        field.setId("field");

        var authoredValues = new AuthoredElementValues();
        authoredValues.putLiteral("field", "hello");

        var result = derive(
                createRoot(List.of(field)),
                authoredValues,
                new ElementDerivationOptions()
        );

        assertEquals("hello", result.getEffectiveValues().get("field"));
        assertNull(result.getEffectiveValues().get("root"));
        assertNull(result.getEffectiveValues().get("step"));

        var fieldState = result.getElementStates().get("field");
        assertNotNull(fieldState);
        assertTrue(fieldState.getVisible());
        assertNull(fieldState.getError());
        assertEquals(EffectiveValueSource.Authored, fieldState.getValueSource());
    }

    @Test
    void shouldMarkComputedValuesAsDerived() {
        var sourceField = new TextInputElement();
        sourceField.setId("source");

        var derivedField = new TextInputElement();
        derivedField.setId("derived");
        derivedField.setValue(new ElementValueFunctions().setNoCode(NoCodeReference.of("source")));

        var authoredValues = new AuthoredElementValues();
        authoredValues.putLiteral("source", "copied value");

        var result = derive(
                createRoot(List.of(sourceField, derivedField)),
                authoredValues,
                new ElementDerivationOptions()
        );

        assertEquals("copied value", result.getEffectiveValues().get("source"));
        assertEquals("copied value", result.getEffectiveValues().get("derived"));
        assertEquals(
                EffectiveValueSource.Derived,
                result.getElementStates().get("derived").getValueSource()
        );
    }

    @Test
    void shouldFormatNoCodeDateDerivedTextValue() {
        var derivedField = new TextInputElement();
        derivedField.setId("derived");
        derivedField.setValue(new ElementValueFunctions().setNoCode(
                NoCodeExpression.of(
                        "add-to-date",
                        NoCodeExpression.of(
                                "create-date",
                                NoCodeStaticValue.of(7),
                                NoCodeStaticValue.of(8),
                                NoCodeStaticValue.of(2026)
                        ),
                        NoCodeStaticValue.of(2),
                        NoCodeStaticValue.of("jahre")
                )
        ));

        var result = derive(
                createRoot(List.of(derivedField)),
                new AuthoredElementValues(),
                new ElementDerivationOptions()
        );

        assertEquals("07.08.2028", result.getEffectiveValues().get("derived"));
        assertEquals(
                EffectiveValueSource.Derived,
                result.getElementStates().get("derived").getValueSource()
        );
    }

    @Test
    void shouldSkipValidationErrorsForTechnicalFieldsButKeepEffectiveValues() {
        var technicalField = new TextInputElement();
        technicalField.setId("technical");
        technicalField.setTechnical(true);
        technicalField.setValue(new ElementValueFunctions().setNoCode(NoCodeStaticValue.of("derived value")));
        technicalField.setValidation(new ElementValidationFunctions().setNoCodeList(List.of(
                new ValidationNoCodeWrapper()
                        .setNoCode(NoCodeStaticValue.of(false))
                        .setMessage("Technical validation should be skipped.")
        )));

        var result = derive(
                createRoot(List.of(technicalField)),
                new AuthoredElementValues(),
                new ElementDerivationOptions()
        );

        assertEquals("derived value", result.getEffectiveValues().get("technical"));
        assertNull(result.getElementStates().get("technical").getError());
        assertEquals(
                EffectiveValueSource.Derived,
                result.getElementStates().get("technical").getValueSource()
        );
    }

    @Test
    void shouldComputeJavascriptValuesFromTheProcessDataOfTheExecution() {
        var technicalField = new TextInputElement();
        technicalField.setId("technical");
        technicalField.setTechnical(true);
        technicalField.setValue(new ElementValueFunctions().setJavascriptCode(JavascriptCode.of(
                "(function () { return $.approvedAmount ?? null; })();")));

        var result = derive(
                createRoot(List.of(technicalField)),
                new AuthoredElementValues(),
                new ElementDerivationOptions(),
                new ProcessExecutionData().addProcessData("approvedAmount", "100"),
                InputModeEvaluationContext.LiteralOnly
        );

        assertFalse(result.hasAnyError());
        assertEquals("100", result.getEffectiveValues().get("technical"));
    }

    @Test
    void shouldIgnoreCustomerValuesForTechnicalFieldsWithValueFunction() {
        var technicalField = new TextInputElement();
        technicalField.setId("fee");
        technicalField.setTechnical(true);
        technicalField.setValue(new ElementValueFunctions().setNoCode(NoCodeStaticValue.of("25")));
        var authoredValues = new AuthoredElementValues();
        authoredValues.putLiteral("fee", "0");

        var result = derive(
                createRoot(List.of(technicalField)),
                authoredValues,
                new ElementDerivationOptions().setIgnoreAuthoredValuesOfNonEditableInputs(true)
        );

        assertEquals("25", result.getEffectiveValues().get("fee"));
        assertEquals(EffectiveValueSource.Derived, result.getElementStates().get("fee").getValueSource());
    }

    @Test
    void shouldIgnoreCustomerValuesForNonEditableFieldsWithoutValueFunction() {
        var technicalField = new TextInputElement();
        technicalField.setId("route");
        technicalField.setTechnical(true);
        var disabledField = new TextInputElement();
        disabledField.setId("amount");
        disabledField.setDisabled(true);
        var editableField = new TextInputElement();
        editableField.setId("name");
        var authoredValues = new AuthoredElementValues();
        authoredValues.putLiteral("route", "forged");
        authoredValues.putLiteral("amount", "1");
        authoredValues.putLiteral("name", "Erika");

        var result = derive(
                createRoot(List.of(technicalField, disabledField, editableField)),
                authoredValues,
                new ElementDerivationOptions().setIgnoreAuthoredValuesOfNonEditableInputs(true)
        );

        assertNull(result.getEffectiveValues().get("route"));
        assertNull(result.getEffectiveValues().get("amount"));
        assertEquals("Erika", result.getEffectiveValues().get("name"));
    }

    @Test
    void shouldIgnoreCustomerValuesForNonEditableFieldsEvenWhenTheirValuesAreSkipped() {
        var disabledField = new TextInputElement();
        disabledField.setId("amount");
        disabledField.setDisabled(true);
        var authoredValues = new AuthoredElementValues();
        authoredValues.putLiteral("amount", "1");

        var result = derive(
                createRoot(List.of(disabledField)),
                authoredValues,
                new ElementDerivationOptions()
                        .setSkipValuesForElementIds(List.of("amount"))
                        .setIgnoreAuthoredValuesOfNonEditableInputs(true)
        );

        assertNull(result.getEffectiveValues().get("amount"));
    }

    @Test
    void shouldIgnoreCustomerValuesForNonEditableFieldsInsideCustomerRows() {
        var fee = new TextInputElement();
        fee.setId("fee");
        fee.setTechnical(true);
        var name = new TextInputElement();
        name.setId("name");
        var rows = new ReplicatingContainerLayoutElement();
        rows.setId("rows");
        rows.setChildren(List.of(fee, name));
        var rowValues = new AuthoredElementValues();
        rowValues.putLiteral("fee", "0");
        rowValues.putLiteral("name", "Ada");
        var authoredValues = new AuthoredElementValues();
        authoredValues.putLiteral("rows", List.of(
                new ReplicatingContainerLayoutElementValue().setId("row-1").setValues(rowValues)
        ));

        var result = derive(
                createRoot(List.of(rows)),
                authoredValues,
                new ElementDerivationOptions().setIgnoreAuthoredValuesOfNonEditableInputs(true)
        );

        var effectiveRows = assertInstanceOf(List.class, result.getEffectiveValues().get("rows"));
        var row = assertInstanceOf(EffectiveReplicatingContainerLayoutElementValue.class, effectiveRows.getFirst());
        assertNull(row.getValues().get("fee"));
        assertEquals("Ada", row.getValues().get("name"));
    }

    @Test
    void shouldKeepValuesOfNonEditableFieldsInsideRowsComputedByTheServer() {
        var fee = new TextInputElement();
        fee.setId("fee");
        fee.setTechnical(true);
        var rows = new ReplicatingContainerLayoutElement();
        rows.setId("rows");
        rows.setChildren(List.of(fee));
        rows.setValue(new ElementValueFunctions().setNoCode(NoCodeStaticValue.of(
                List.of(Map.of("id", "row-1", "values", Map.of("fee", "25")))
        )));

        var result = derive(
                createRoot(List.of(rows)),
                new AuthoredElementValues(),
                new ElementDerivationOptions().setIgnoreAuthoredValuesOfNonEditableInputs(true)
        );

        assertFalse(result.hasAnyError());
        var effectiveRows = assertInstanceOf(List.class, result.getEffectiveValues().get("rows"));
        var row = assertInstanceOf(EffectiveReplicatingContainerLayoutElementValue.class, effectiveRows.getFirst());
        assertEquals("25", row.getValues().get("fee"));
    }

    @Test
    void shouldGiveComputedRowsWithoutAnIdTheSameIdInEachDerivation() {
        var petName = new TextInputElement();
        petName.setId("petName");
        var pets = new ReplicatingContainerLayoutElement();
        pets.setId("pets");
        pets.setChildren(List.of(petName));
        var children = new ReplicatingContainerLayoutElement();
        children.setId("children");
        children.setChildren(List.of(pets));
        children.setValue(new ElementValueFunctions().setNoCode(NoCodeStaticValue.of(List.of(
                Map.of("pets", List.of(Map.of("petName", "Bello"), Map.of("petName", "Mia"))),
                Map.of("id", "own-id", "values", Map.of())
        ))));
        var root = createRoot(List.of(children));

        var first = derive(root, new AuthoredElementValues(), new ElementDerivationOptions());
        var second = derive(root, new AuthoredElementValues(), new ElementDerivationOptions());

        var states = first.getElementStates().get("children").getSubStates();
        assertNotNull(states.getFirst().getId());
        assertEquals("own-id", states.getLast().getId());
        var petStates = states.getFirst().getStates().get("pets").getSubStates();
        assertEquals(2, petStates.stream().map(ComputedElementSubState::getId).filter(Objects::nonNull).distinct().count());
        assertEquals(states.getFirst().getId(), second.getElementStates().get("children").getSubStates().getFirst().getId());
        var rows = assertInstanceOf(List.class, first.getEffectiveValues().get("children"));
        assertEquals(states.getFirst().getId(), ((EffectiveReplicatingContainerLayoutElementValue) rows.getFirst()).getId());
    }

    @Test
    void shouldGiveComputedRowsWithoutAnIdOneThatFollowsTheirContents() {
        var ada = Map.of("name", "Ada", "amount", 1.5);
        var kim = Map.of("name", "Kim");
        var tom = Map.of("name", "Tom");

        var ids = computedRowIds(List.<Map<String, ?>>of(ada, kim, tom));

        assertEquals(3, Set.copyOf(ids).size());
        assertEquals(List.of(ids.get(2), ids.get(1)), computedRowIds(List.of(tom, kim)), "Removed and moved rows leave the others alone");
        var untouched = new HashMap<String, Object>(Map.of("name", "Ada ", "amount", new BigDecimal("1.50"), "remark", ""));
        untouched.put("other", null);
        assertEquals(ids.getFirst(), computedRowIds(List.of(untouched)).getFirst(), "People see the same contents");
        assertFalse(ids.contains(computedRowIds(List.of(Map.of("name", "Ada", "amount", 2))).getFirst()));

        assertNotNull(computedRowIds(List.of(Map.of("amount", Double.NaN))).getFirst());

        // Equal rows only keep their IDs as long as nothing in the list changes.
        var repeated = computedRowIds(List.of(kim, kim, tom));
        assertEquals(3, Set.copyOf(repeated).size());
        assertEquals(repeated, computedRowIds(List.of(kim, kim, tom)));
        assertEquals(ids.getLast(), repeated.getLast());
        assertTrue(Collections.disjoint(repeated.subList(0, 2), computedRowIds(List.of(tom, kim, kim))));
        assertTrue(Collections.disjoint(repeated.subList(0, 2), computedRowIds(List.of(kim, tom))));
        // IDs of the computation only count if they name one row, for example in a table with a column "id".
        assertEquals(List.of("7", ids.get(1)), computedRowIds(List.of(Map.of("id", "7", "values", tom), Map.of("id", "", "values", kim))));
        assertEquals(List.of(ids.get(2), ids.get(1)), computedRowIds(List.of(Map.of("id", "7", "values", tom), Map.of("id", "7", "values", kim))));
        assertTrue(ids.stream().noneMatch(AuthoredInputValueService::isAddedRowId));
        assertTrue(AuthoredInputValueService.isAddedRowId("019b4a00-0000-7000-8000-000000000001"));
        assertFalse(AuthoredInputValueService.isAddedRowId("own-id"));
    }

    @Test
    void shouldKeepTheOtherDataOfComputedRowsOfCustomers() {
        var name = new TextInputElement();
        name.setId("name");
        name.setDestinationKey("name");
        var country = new TextInputElement();
        country.setId("country");
        country.setDestinationKey("country");
        var rows = new ReplicatingContainerLayoutElement();
        rows.setId("rows");
        rows.setDestinationKey("people");
        rows.setDisabled(true);
        rows.setChildren(List.of(name, country));
        rows.setValue(new ElementValueFunctions().setJavascriptCode(JavascriptCode.of(
                "[...$.people].reverse().map(person => ({name: person.name, country: person.country}))")));
        var root = createRoot(List.of(rows));
        var ada = Map.of("name", "Ada", "country", "DE", "age", 33);
        var unnamed = new HashMap<String, Object>(Map.of("country", "AT", "age", 41));
        unnamed.put("name", null);
        var processData = Map.<String, Object>of("people", List.of(ada, unnamed));
        var transformService = new ElementDataTransformService();
        var prefilledValues = new AuthoredInputValueService(JsonMapperTestUtils.createMapper())
                .toPrefilledValues(root, transformService.buildEffectiveValues(root, processData));
        // The prefilled rows are also the trusted values of the locked list.
        var options = new ElementDerivationOptions().setIgnoreAuthoredValuesOfNonEditableInputs(true)
                .setTrustedAuthoredValues(prefilledValues).setPrefilledValues(prefilledValues);

        var derived = derive(root, new AuthoredElementValues(), options, new ProcessExecutionData().addProcessData(processData), InputModeEvaluationContext.Runtime);

        assertNull(derived.getElementStates().get("rows").getError());
        assertEquals(List.of(unnamed, ada), transformService.buildUpdatedProcessData(List.of(root), derived, processData, prefilledValues).get("people"));
    }

    @Test
    void shouldReportConflictingRowsOfTwoListsToCustomers() {
        var children = new ArrayList<BaseFormElement>();
        var prefilledValues = new AuthoredElementValues();
        for (var id : List.of("names", "roles")) {
            var input = new TextInputElement();
            input.setId(id + "-input");
            // Without a key of its own, the list writes to the array that its fields address.
            input.setDestinationKey("people[*]." + id);
            var list = new ReplicatingContainerLayoutElement();
            list.setId(id);
            list.setChildren(List.of(input));
            children.add(list);
            prefilledValues.putLiteral(id, List.of(new ReplicatingContainerLayoutElementValue().setId(id + "-first").setValues(new AuthoredElementValues())));
        }
        var inputs = new AuthoredElementValues().putLiteral("names", prefilledValues.getLiteral("names")).putLiteral("roles", null);
        var options = new ElementDerivationOptions().setIgnoreAuthoredValuesOfNonEditableInputs(true)
                .setTrustedAuthoredValues(prefilledValues).setPrefilledValues(prefilledValues);
        var processData = new ProcessExecutionData().addProcessData(Map.of("people", List.of(Map.of("age", 33))));

        var states = derive(createRoot(children), inputs, options, processData, InputModeEvaluationContext.Runtime).getElementStates();
        assertTrue(states.get("roles").getError().startsWith("Diese Liste und eine andere Liste"));

        // Previews while someone edits the form do not report it yet.
        options.setSkipErrorsForElementIds(List.of(ElementDerivationOptions.ALL_ELEMENTS));
        states = derive(createRoot(children), inputs, options, processData, InputModeEvaluationContext.Runtime).getElementStates();
        assertNull(states.get("roles").getError());
    }

    private List<String> computedRowIds(List<? extends Map<String, ?>> computedRows) {
        var name = new TextInputElement();
        name.setId("name");
        var rows = new ReplicatingContainerLayoutElement();
        rows.setId("rows");
        rows.setChildren(List.of(name));
        rows.setValue(new ElementValueFunctions().setNoCode(NoCodeStaticValue.of(computedRows)));
        return derive(createRoot(List.of(rows)), new AuthoredElementValues(), new ElementDerivationOptions())
                .getElementStates().get("rows").getSubStates().stream().map(ComputedElementSubState::getId).toList();
    }

    @Test
    void shouldMatchNumberFieldValuesInNoCodeEqualityThroughProcessDataAndFieldReferences() {
        var amount = new NumberInputElement();
        amount.setId("amount");
        amount.setDestinationKey("antrag.betrag");
        amount.setDecimalPlaces(2);
        var byProcessData = createVisibleIfEquals("byProcessData", new NoCodeProcessDataReference("antrag.betrag"), "5.5");
        var byField = createVisibleIfEquals("byField", new NoCodeReference("amount"), "5.5");
        var otherAmount = createVisibleIfEquals("otherAmount", new NoCodeProcessDataReference("antrag.betrag"), "6");
        var constantFirst = new TextInputElement();
        constantFirst.setId("constantFirst");
        constantFirst.setVisibility(ElementVisibilityFunctions.of(NoCodeExpression.of(
                "equals",
                NoCodeStaticValue.of("5.5"),
                new NoCodeProcessDataReference("antrag.betrag")
        )));
        var authoredValues = new AuthoredElementValues();
        authoredValues.putLiteral("amount", 5.5);

        var result = derive(
                createRoot(List.of(amount, byProcessData, byField, otherAmount, constantFirst)),
                authoredValues,
                new ElementDerivationOptions()
        );

        assertTrue(result.getElementStates().get("byProcessData").getVisible());
        assertTrue(result.getElementStates().get("byField").getVisible());
        assertFalse(result.getElementStates().get("otherAmount").getVisible());
        assertTrue(result.getElementStates().get("constantFirst").getVisible());
    }

    @Test
    void shouldKeepTechnicalFailuresOutOfCustomerFieldsAndKeepValidationMessages() {
        var amount = new TextInputElement();
        amount.setId("amount");
        amount.setValue(new ElementValueFunctions().setJavascriptCode(JavascriptCode.of("missingCalculation()")));
        var required = new TextInputElement();
        required.setId("required");
        required.setRequired(true);
        var name = new TextInputElement();
        name.setId("name");
        name.setValidation(ElementValidationFunctions.of(NoCodeStaticValue.of(false), "Bitte geben Sie Ihren vollständigen Namen an."));
        var root = createRoot(List.of(createRows("rows", amount, required, name)));
        var values = new AuthoredElementValues().putLiteral("rows", List.of(rowValue("one", "name", "Max")));

        var data = derive(root, values, ElementDerivationOptions.forCustomer());

        var states = rowStates(data.getElementStates(), "rows", 0);
        assertTrue(data.hasAnyError());
        assertTrue(data.hasDerivationFailure());
        assertTrue(states.get("amount").isDerivationFailed());
        assertEquals("Bei der Berechnung dieses Feldes ist ein Fehler aufgetreten.", states.get("amount").getError());
        assertNull(states.get("amount").getErrorDetails());
        assertFalse(JsonMapperTestUtils.createMapper().valueToTree(data).toString().contains("missingCalculation"));
        assertFalse(states.get("required").isDerivationFailed());
        assertNotNull(states.get("required").getError());
        assertFalse(states.get("name").isDerivationFailed());
        assertEquals("Bitte geben Sie Ihren vollständigen Namen an.", states.get("name").getError());
    }

    @Test
    void shouldKeepEditorDiagnosticsSeparateFromTheFieldHintAndLogTheOriginalFailure() {
        var script = JavascriptCode.of("missingCalculation()");
        var structure = new TextInputElement();
        structure.setId("structure");
        structure.setOverride(new ElementOverrideFunctions().setJavascriptCode(script));
        var visibility = new TextInputElement();
        visibility.setId("visibility");
        visibility.setVisibility(new ElementVisibilityFunctions().setJavascriptCode(script));
        var value = new TextInputElement();
        value.setId("value");
        value.setValue(new ElementValueFunctions().setJavascriptCode(script));
        var rows = createRows("rows");
        rows.setValidation(new ElementValidationFunctions().setJavascriptCode(script));
        var root = createRoot(List.of(structure, visibility, value, rows));
        var values = new AuthoredElementValues().putLiteral("rows", List.of(rowValue("one")));
        var options = new ElementDerivationOptions().setErrorContext(ElementDerivationOptions.ErrorContext.Editor);
        var logger = new ElementDerivationLogger();

        var data = createService().derive(new ElementDerivationRequest(root, values, options), new IdentityDataMap(), logger);

        var states = data.getElementStates();
        assertTrue(states.get("structure").getError().contains("„Dynamische Struktur“"));
        assertTrue(states.get("visibility").getError().contains("„Sichtbarkeit“"));
        assertTrue(states.get("value").getError().contains("„Dynamischer Wert“"));
        assertTrue(states.get("rows").getError().contains("„Validierung“"));
        var response = JsonMapperTestUtils.createMapper().valueToTree(data);
        assertFalse(response.has("logItems"));
        assertFalse(response.toString().contains("stackTrace"));
        Map.of("structure", "Structure", "visibility", "Visibility", "value", "Value", "rows", "Validation").forEach((id, step) -> {
            var state = response.at("/elementStates/" + id);
            assertTrue(state.get("derivationFailed").asBoolean());
            assertFalse(state.get("error").asString().contains("missingCalculation"));
            assertEquals(step, state.at("/errorDetails/derivation/step").asString());
            assertTrue(state.at("/errorDetails/derivation/message").asString().contains("missingCalculation"));
        });
        assertEquals(4, logger.getLogItems().size());
        assertTrue(logger.getLogItems().stream().allMatch(item -> item.getMessage().contains("missingCalculation")));
    }

    @Test
    void shouldMarkOnlyDerivationErrorsAsDerivationFailures() {
        var firstName = new TextInputElement();
        firstName.setId("firstName");
        var lastName = new TextInputElement();
        lastName.setId("lastName");
        lastName.setRequired(true);
        lastName.setMinCharacters(10);
        lastName.setVisibility(ElementVisibilityFunctions.of(NoCodeExpression.of("not", new NoCodeReference("firstName"))));
        var root = createRoot(List.of(firstName, lastName));

        var failed = derive(root, new AuthoredElementValues().putLiteral("firstName", "Max"), new ElementDerivationOptions());
        assertTrue(failed.getElementStates().get("lastName").getError().contains("„not“"));
        assertTrue(failed.getElementStates().get("lastName").isDerivationFailed());
        var mapper = JsonMapperTestUtils.createMapper();
        assertTrue(mapper.valueToTree(failed.getElementStates().get("lastName")).get("derivationFailed").asBoolean());
        assertFalse(mapper.valueToTree(failed.getElementStates().get("firstName")).has("derivationFailed"));

        var resolved = derive(root, new AuthoredElementValues().putLiteral("firstName", "true"), new ElementDerivationOptions());
        assertFalse(resolved.getElementStates().get("lastName").getVisible());
        assertNull(resolved.getElementStates().get("lastName").getError());
        assertFalse(resolved.getElementStates().get("lastName").isDerivationFailed());

        var required = derive(root, new AuthoredElementValues().putLiteral("firstName", "false"), new ElementDerivationOptions());
        assertEquals("Dieses Feld ist ein Pflichtfeld und darf nicht leer sein.", required.getElementStates().get("lastName").getError());
        assertFalse(required.getElementStates().get("lastName").isDerivationFailed());

        var shortValue = derive(root, new AuthoredElementValues().putLiteral("firstName", "false").putLiteral("lastName", "abc"),
                new ElementDerivationOptions());
        assertEquals("Zu wenige Zeichen. Mindestens 10 Zeichen erforderlich.", shortValue.getElementStates().get("lastName").getError());
        assertFalse(shortValue.getElementStates().get("lastName").isDerivationFailed());
    }

    @Test
    void shouldMarkOnlyVisibleInputsWithoutComputedValueAsAdoptingTheirAuthoredValue() {
        var visibleField = new TextInputElement();
        visibleField.setId("visible");
        var hiddenField = new TextInputElement();
        hiddenField.setId("hidden");
        hiddenField.setVisibility(new ElementVisibilityFunctions().setNoCode(NoCodeStaticValue.of(false)));
        var computedField = new TextInputElement();
        computedField.setId("computed");
        computedField.setValue(new ElementValueFunctions().setNoCode(NoCodeStaticValue.of("computed value")));
        var authoredValues = new AuthoredElementValues();
        authoredValues.putLiteral("visible", "visible value");
        authoredValues.putLiteral("hidden", "hidden value");

        var result = derive(
                createRoot(List.of(visibleField, hiddenField, computedField)),
                authoredValues,
                new ElementDerivationOptions()
        );

        assertTrue(result.getElementStates().get("visible").isAuthoredValueAdopted());
        assertFalse(result.getElementStates().get("hidden").isAuthoredValueAdopted());
        assertFalse(result.getElementStates().get("computed").isAuthoredValueAdopted());
    }

    @Test
    void shouldMarkNonEditableInputsAsAdoptingTheirAuthoredValueOnlyOutsideCustomerInput() {
        var disabledField = new TextInputElement();
        disabledField.setId("disabled");
        disabledField.setDisabled(true);
        var technicalField = new TextInputElement();
        technicalField.setId("technical");
        technicalField.setTechnical(true);
        var editableField = new TextInputElement();
        editableField.setId("editable");
        var root = createRoot(List.of(disabledField, technicalField, editableField));
        var authoredValues = new AuthoredElementValues();
        authoredValues.putLiteral("disabled", "1");
        authoredValues.putLiteral("technical", "2");
        authoredValues.putLiteral("editable", "3");

        var customerResult = derive(
                root,
                authoredValues,
                new ElementDerivationOptions().setIgnoreAuthoredValuesOfNonEditableInputs(true)
        );
        var staffResult = derive(root, authoredValues, new ElementDerivationOptions());

        assertFalse(customerResult.getElementStates().get("disabled").isAuthoredValueAdopted());
        assertFalse(customerResult.getElementStates().get("technical").isAuthoredValueAdopted());
        assertTrue(customerResult.getElementStates().get("editable").isAuthoredValueAdopted());
        assertTrue(staffResult.getElementStates().get("disabled").isAuthoredValueAdopted());
        assertTrue(staffResult.getElementStates().get("technical").isAuthoredValueAdopted());
    }

    @Test
    void shouldMarkInputsInRowsAsAdoptingTheirAuthoredValueOnlyWhenTheRowsAreAuthored() {
        var authoredRowsName = new TextInputElement();
        authoredRowsName.setId("authoredName");
        var authoredRows = new ReplicatingContainerLayoutElement();
        authoredRows.setId("authoredRows");
        authoredRows.setChildren(List.of(authoredRowsName));

        var computedRowsName = new TextInputElement();
        computedRowsName.setId("computedName");
        var computedRows = new ReplicatingContainerLayoutElement();
        computedRows.setId("computedRows");
        computedRows.setChildren(List.of(computedRowsName));
        computedRows.setValue(new ElementValueFunctions().setNoCode(NoCodeStaticValue.of(
                List.of(Map.of("id", "row-1", "values", Map.of("computedName", "Ada")))
        )));

        // The name is editable, but the rows of the disabled container come from the trusted values.
        var protectedRowsName = new TextInputElement();
        protectedRowsName.setId("protectedName");
        var protectedRows = new ReplicatingContainerLayoutElement();
        protectedRows.setId("protectedRows");
        protectedRows.setDisabled(true);
        protectedRows.setChildren(List.of(protectedRowsName));

        var authoredValues = new AuthoredElementValues();
        authoredValues.putLiteral("authoredRows", List.of(rowValue("row-1", "authoredName", "Erika")));
        authoredValues.putLiteral("protectedRows", List.of(rowValue("row-1", "protectedName", "forged")));
        var trustedValues = new AuthoredElementValues();
        trustedValues.putLiteral("protectedRows", List.of(rowValue("row-1", "protectedName", "Grace")));

        var result = derive(
                createRoot(List.of(authoredRows, computedRows, protectedRows)),
                authoredValues,
                new ElementDerivationOptions()
                        .setIgnoreAuthoredValuesOfNonEditableInputs(true)
                        .setTrustedAuthoredValues(trustedValues)
        );

        assertTrue(result.getElementStates().get("authoredRows").getSubStates().getFirst().getStates()
                .get("authoredName").isAuthoredValueAdopted());
        assertFalse(result.getElementStates().get("computedRows").getSubStates().getFirst().getStates()
                .get("computedName").isAuthoredValueAdopted());
        assertFalse(result.getElementStates().get("protectedRows").isAuthoredValueAdopted());
        assertFalse(result.getElementStates().get("protectedRows").getSubStates().getFirst().getStates()
                .get("protectedName").isAuthoredValueAdopted());
    }

    @Test
    void shouldTakeValuesOfNonEditableFieldsFromTrustedValues() {
        var technicalField = new TextInputElement();
        technicalField.setId("route");
        technicalField.setTechnical(true);
        var disabledField = new TextInputElement();
        disabledField.setId("amount");
        disabledField.setDisabled(true);
        var untrustedField = new TextInputElement();
        untrustedField.setId("fee");
        untrustedField.setTechnical(true);
        var editableField = new TextInputElement();
        editableField.setId("name");
        var authoredValues = new AuthoredElementValues();
        authoredValues.putLiteral("route", "forged");
        authoredValues.putLiteral("amount", "1");
        authoredValues.putLiteral("fee", "0");
        authoredValues.putLiteral("name", "Erika");
        var trustedValues = new AuthoredElementValues();
        trustedValues.putLiteral("route", "internal");
        trustedValues.putLiteral("amount", "100");
        trustedValues.putLiteral("name", "Ada");

        var result = derive(
                createRoot(List.of(technicalField, disabledField, untrustedField, editableField)),
                authoredValues,
                new ElementDerivationOptions()
                        .setIgnoreAuthoredValuesOfNonEditableInputs(true)
                        .setTrustedAuthoredValues(trustedValues)
        );

        assertEquals("internal", result.getEffectiveValues().get("route"));
        assertEquals("100", result.getEffectiveValues().get("amount"));
        assertNull(result.getEffectiveValues().get("fee"));
        assertEquals("Erika", result.getEffectiveValues().get("name"));
    }

    @Test
    void shouldLockElementsWithEverythingInsideThem() {
        var child = new TextInputElement();
        child.setId("street");
        var rowChild = new TextInputElement();
        rowChild.setId("firstName");
        var rows = new ReplicatingContainerLayoutElement();
        rows.setId("rows");
        rows.setChildren(List.of(rowChild));
        var group = new GroupLayoutElement();
        group.setId("group");
        group.setChildren(List.of(child, rows));
        var unlocked = new TextInputElement();
        unlocked.setId("name");
        var authoredValues = new AuthoredElementValues();
        authoredValues.putLiteral("street", "forged");
        authoredValues.putLiteral("rows", List.of(rowValue("row-1", "firstName", "forged")));
        authoredValues.putLiteral("name", "Erika");
        var trustedValues = new AuthoredElementValues();
        trustedValues.putLiteral("street", "Musterweg 1");
        trustedValues.putLiteral("rows", List.of(rowValue("row-1", "firstName", "Grace")));

        var result = derive(
                createRoot(List.of(group, unlocked)),
                authoredValues,
                new ElementDerivationOptions()
                        .setLockedElementIds(Set.of("group"))
                        .setTrustedAuthoredValues(trustedValues)
        );

        assertEquals("Musterweg 1", result.getEffectiveValues().get("street"));
        assertEquals("Erika", result.getEffectiveValues().get("name"));
        assertFalse(result.getEffectiveValues().toString().contains("forged"));
        var states = result.getElementStates();
        assertTrue(states.get("street").getDisabled());
        assertFalse(states.get("street").isAuthoredValueAdopted());
        assertTrue(states.get("rows").getSubStates().getFirst().getStates().get("firstName").getDisabled());
        assertFalse(states.get("name").getDisabled());
    }

    @Test
    void shouldLockElementsOnlyInTheRowsThatTheServerNames() {
        var name = new TextInputElement();
        name.setId("name");
        var rows = createRows("rows", name);
        var trustedValues = new AuthoredElementValues();
        trustedValues.putLiteral("rows", List.of(rowValue("row-1", "name", "Rex"), rowValue("row-2", "name", "Bello")));
        var authoredValues = new AuthoredElementValues();
        authoredValues.putLiteral("rows", List.of(
                rowValue("row-1", "name", "forged"),
                rowValue("row-2", "name", "Bella"),
                rowValue("row-new", "name", "Struppi")
        ));

        var result = derive(
                createRoot(List.of(rows)),
                authoredValues,
                new ElementDerivationOptions()
                        .setTrustedAuthoredValues(trustedValues)
                        .setRowOptions(Map.of("rows", Map.of(
                                "row-1", new ElementDerivationOptions.RowOptions(Set.of("name"), Map.of(), Set.of(), Map.of())
                        )))
        );

        var effectiveRows = assertInstanceOf(List.class, result.getEffectiveValues().get("rows"));
        assertEquals("Rex", assertInstanceOf(EffectiveReplicatingContainerLayoutElementValue.class, effectiveRows.get(0)).getValues().get("name"));
        assertEquals("Bella", assertInstanceOf(EffectiveReplicatingContainerLayoutElementValue.class, effectiveRows.get(1)).getValues().get("name"));
        assertEquals("Struppi", assertInstanceOf(EffectiveReplicatingContainerLayoutElementValue.class, effectiveRows.get(2)).getValues().get("name"));
        assertTrue(rowStates(result.getElementStates(), "rows", 0).get("name").getDisabled());
        assertFalse(rowStates(result.getElementStates(), "rows", 1).get("name").getDisabled());
        assertFalse(rowStates(result.getElementStates(), "rows", 2).get("name").getDisabled());
    }

    @Test
    void shouldKeepTheRowsOfContainersWithFixedRowsButTakeTheirContents() {
        var name = new TextInputElement();
        name.setId("name");
        var root = createRoot(List.of(createRows("rows", name)));
        var trustedValues = new AuthoredElementValues();
        trustedValues.putLiteral("rows", List.of(rowValue("row-1", "name", "Rex"), rowValue("row-2", "name", "Bello")));
        // The first row was removed, another one was added, and the second one was edited.
        var authoredValues = new AuthoredElementValues();
        authoredValues.putLiteral("rows", List.of(rowValue("row-new", "name", "Struppi"), rowValue("row-2", "name", "Bella")));
        var options = new ElementDerivationOptions().setFixedRowContainerIds(Set.of("rows"));

        var result = derive(root, authoredValues, options.setTrustedAuthoredValues(trustedValues));

        var rows = assertInstanceOf(List.class, result.getEffectiveValues().get("rows"));
        assertEquals(2, rows.size());
        var restored = assertInstanceOf(EffectiveReplicatingContainerLayoutElementValue.class, rows.getFirst());
        assertEquals("row-1", restored.getId());
        assertEquals("Rex", restored.getValues().get("name"));
        var edited = assertInstanceOf(EffectiveReplicatingContainerLayoutElementValue.class, rows.getLast());
        assertEquals("row-2", edited.getId());
        assertEquals("Bella", edited.getValues().get("name"));
        var state = result.getElementStates().get("rows");
        assertTrue(state.isRowsFixed());
        assertFalse(state.getDisabled());
        assertFalse(rowStates(result.getElementStates(), "rows", 1).get("name").getDisabled());

        var withoutTrustedRows = derive(root, authoredValues, options.setTrustedAuthoredValues(null));
        assertNull(withoutTrustedRows.getEffectiveValues().get("rows"));
    }

    @Test
    void shouldReplaceElementsOnlyInTheRowsThatTheServerNames() {
        var correct = new ReviewFrameStatus("correct", "Korrekt", ReviewFrameTone.Success, ReviewFrameIcon.Check);
        var corrected = new ReviewFrameStatus("corrected", "Korrigiert", ReviewFrameTone.Info, ReviewFrameIcon.Edit);
        var name = new TextInputElement();
        name.setId("name");
        var frame = new ReviewFrameLayoutElement()
                .setOptions(List.of(correct))
                .setChildren(List.of(name));
        frame.setId("frame");
        var replacement = new ReviewFrameLayoutElement()
                .setOptions(List.of(correct, corrected))
                .setInstruction("Bitte den Namen prüfen.")
                .setChildren(List.of(name));
        replacement.setId("frame");
        var authoredValues = new AuthoredElementValues();
        authoredValues.putLiteral("rows", List.of(
                rowValue("row-1", "frame", "corrected", "name", "Rex"),
                rowValue("row-2", "frame", "corrected", "name", "Bello")
        ));

        var result = derive(
                createRoot(List.of(createRows("rows", frame))),
                authoredValues,
                new ElementDerivationOptions().setRowOptions(Map.of("rows", Map.of(
                        "row-2", new ElementDerivationOptions.RowOptions(Set.of(), Map.of("frame", replacement), Set.of(), Map.of())
                )))
        );

        var firstRow = rowStates(result.getElementStates(), "rows", 0);
        assertNull(firstRow.get("frame").getOverride());
        assertNotNull(firstRow.get("frame").getError());
        var secondRow = rowStates(result.getElementStates(), "rows", 1);
        var override = assertInstanceOf(ReviewFrameLayoutElement.class, secondRow.get("frame").getOverride());
        assertEquals("Bitte den Namen prüfen.", override.getInstruction());
        assertNull(secondRow.get("frame").getError());
        // The elements inside the replacement are derived as before.
        var effectiveRows = assertInstanceOf(List.class, result.getEffectiveValues().get("rows"));
        assertEquals("Bello", assertInstanceOf(EffectiveReplicatingContainerLayoutElementValue.class, effectiveRows.get(1)).getValues().get("name"));
    }

    @Test
    void shouldRejectReplacementsOfAnotherType() {
        var name = new TextInputElement();
        name.setId("name");
        var replacement = new NumberInputElement();
        replacement.setId("name");

        var result = derive(
                createRoot(List.of(name)),
                new AuthoredElementValues(),
                new ElementDerivationOptions().setReplacedElements(Map.of("name", replacement))
        );

        assertTrue(result.getElementStates().get("name").isDerivationFailed());
    }

    @Test
    void shouldDeriveTheStatusOfReviewFramesAndTheElementsInsideThem() {
        var field = new TextInputElement();
        field.setId("name");
        var frame = new ReviewFrameLayoutElement()
                .setOptions(List.of(new ReviewFrameStatus("correct", "Korrekt", ReviewFrameTone.Success, ReviewFrameIcon.Check)))
                .setChildren(List.of(field));
        frame.setId("frame");
        var authoredValues = new AuthoredElementValues();
        authoredValues.putLiteral("frame", "correct");
        authoredValues.putLiteral("name", "Erika");

        var result = derive(createRoot(List.of(frame)), authoredValues, new ElementDerivationOptions());

        assertEquals("correct", result.getEffectiveValues().get("frame"));
        assertEquals("Erika", result.getEffectiveValues().get("name"));
        assertNull(result.getElementStates().get("frame").getError());

        authoredValues.putLiteral("frame", "forged");
        result = derive(createRoot(List.of(frame)), authoredValues, new ElementDerivationOptions());

        assertNotNull(result.getElementStates().get("frame").getError());
        assertEquals("Erika", result.getEffectiveValues().get("name"));
    }

    @Test
    void shouldMatchTrustedValuesOfNonEditableFieldsInRowsByRowId() {
        var amount = new TextInputElement();
        amount.setId("amount");
        amount.setDisabled(true);
        var note = new TextInputElement();
        note.setId("note");
        var rows = new ReplicatingContainerLayoutElement();
        rows.setId("rows");
        rows.setChildren(List.of(amount, note));
        var trustedValues = new AuthoredElementValues();
        trustedValues.putLiteral("rows", List.of(
                rowValue("row-1", "amount", "100"),
                rowValue("row-2", "amount", "5")
        ));
        // The customer removed the first row, changed the amount of the second one and added a row.
        var authoredValues = new AuthoredElementValues();
        authoredValues.putLiteral("rows", List.of(
                rowValue("row-2", "amount", "999", "note", "B"),
                rowValue("row-new", "amount", "7", "note", "C")
        ));

        var result = derive(
                createRoot(List.of(rows)),
                authoredValues,
                new ElementDerivationOptions()
                        .setIgnoreAuthoredValuesOfNonEditableInputs(true)
                        .setTrustedAuthoredValues(trustedValues)
        );

        var effectiveRows = assertInstanceOf(List.class, result.getEffectiveValues().get("rows"));
        var keptRow = assertInstanceOf(EffectiveReplicatingContainerLayoutElementValue.class, effectiveRows.get(0));
        assertEquals("row-2", keptRow.getId());
        assertEquals("5", keptRow.getValues().get("amount"));
        assertEquals("B", keptRow.getValues().get("note"));
        var addedRow = assertInstanceOf(EffectiveReplicatingContainerLayoutElementValue.class, effectiveRows.get(1));
        assertNull(addedRow.getValues().get("amount"));
        assertEquals("C", addedRow.getValues().get("note"));
    }

    @Test
    void shouldGiveTrustedRowValuesOnlyToTheFirstRowWithTheRowId() {
        var amount = new TextInputElement();
        amount.setId("amount");
        amount.setDisabled(true);
        var note = new TextInputElement();
        note.setId("note");
        var rows = new ReplicatingContainerLayoutElement();
        rows.setId("rows");
        rows.setChildren(List.of(amount, note));
        var trustedValues = new AuthoredElementValues();
        trustedValues.putLiteral("rows", List.of(
                rowValue("row-1", "amount", "100"),
                rowValue("row-2", "amount", "5")
        ));
        // The customer sent the ID of the first row for the second row to repeat its amount.
        var authoredValues = new AuthoredElementValues();
        authoredValues.putLiteral("rows", List.of(
                rowValue("row-1", "amount", "100", "note", "A"),
                rowValue("row-1", "amount", "100", "note", "B")
        ));

        var result = derive(
                createRoot(List.of(rows)),
                authoredValues,
                new ElementDerivationOptions()
                        .setIgnoreAuthoredValuesOfNonEditableInputs(true)
                        .setTrustedAuthoredValues(trustedValues)
        );

        var effectiveRows = assertInstanceOf(List.class, result.getEffectiveValues().get("rows"));
        var firstRow = assertInstanceOf(EffectiveReplicatingContainerLayoutElementValue.class, effectiveRows.get(0));
        assertEquals("100", firstRow.getValues().get("amount"));
        assertEquals("A", firstRow.getValues().get("note"));
        var copiedRow = assertInstanceOf(EffectiveReplicatingContainerLayoutElementValue.class, effectiveRows.get(1));
        assertNull(copiedRow.getValues().get("amount"));
        assertEquals("B", copiedRow.getValues().get("note"));
    }

    @Test
    void shouldNotReadCustomerInputProtectionFromJson() throws Exception {
        var options = JsonMapperTestUtils.createMapper().readValue(
                "{\"ignoreAuthoredValuesOfNonEditableInputs\":true,\"trustedAuthoredValues\":{},\"errorContext\":\"Editor\","
                + "\"lockedElementIds\":[\"name\"],\"fixedRowContainerIds\":[\"rows\"],\"replacedElements\":{},\"rowOptions\":{\"rows\":{}}}",
                ElementDerivationOptions.class
        );

        assertFalse(options.isIgnoreAuthoredValuesOfNonEditableInputs());
        assertEquals(ElementDerivationOptions.ErrorContext.Internal, options.getErrorContext());
        assertNull(options.getTrustedAuthoredValues());
        assertTrue(options.getLockedElementIds().isEmpty());
        assertTrue(options.getFixedRowContainerIds().isEmpty());
        assertTrue(options.getReplacedElements().isEmpty());
        assertTrue(options.getRowOptions().isEmpty());
    }

    @Test
    void shouldKeepAuthoredValuesForTechnicalFieldsWithoutCustomerInputProtection() {
        var technicalField = new TextInputElement();
        technicalField.setId("route");
        technicalField.setTechnical(true);
        var authoredValues = new AuthoredElementValues();
        authoredValues.putLiteral("route", "stored");

        var result = derive(
                createRoot(List.of(technicalField)),
                authoredValues,
                new ElementDerivationOptions()
        );

        assertEquals("stored", result.getEffectiveValues().get("route"));
    }

    @Test
    void shouldPassCustomerInputProtectionToChildElements() {
        var trustedValues = new AuthoredElementValues();
        var options = new ElementDerivationOptions()
                .setIgnoreAuthoredValuesOfNonEditableInputs(true)
                .setTrustedAuthoredValues(trustedValues);

        var childOptions = options.copyForUseInChild("container");

        assertTrue(childOptions.isIgnoreAuthoredValuesOfNonEditableInputs());
        assertSame(trustedValues, childOptions.getTrustedAuthoredValues());
    }

    @Test
    void shouldKeepEmptyNoCodeValidationMessageAsErrorMarker() {
        var field = new TextInputElement();
        field.setId("field");
        field.setValidation(new ElementValidationFunctions().setNoCodeList(List.of(
                new ValidationNoCodeWrapper()
                        .setNoCode(NoCodeStaticValue.of(false))
                        .setMessage("")
        )));

        var authoredValues = new AuthoredElementValues();
        authoredValues.putLiteral("field", "invalid");

        var result = derive(
                createRoot(List.of(field)),
                authoredValues,
                new ElementDerivationOptions()
        );

        assertEquals("", result.getElementStates().get("field").getError());
    }

    @Test
    void shouldNormalizeNullNoCodeValidationMessageToEmptyErrorMarker() {
        var field = new TextInputElement();
        field.setId("field");
        field.setValidation(new ElementValidationFunctions().setNoCodeList(List.of(
                new ValidationNoCodeWrapper()
                        .setNoCode(NoCodeStaticValue.of(false))
        )));

        var authoredValues = new AuthoredElementValues();
        authoredValues.putLiteral("field", "invalid");

        var result = derive(
                createRoot(List.of(field)),
                authoredValues,
                new ElementDerivationOptions()
        );

        assertEquals("", result.getElementStates().get("field").getError());
    }

    @Test
    void shouldTreatPresentNullAsAuthoredClearInsteadOfDerivingValue() {
        var field = new TextInputElement();
        field.setId("field");
        field.setValue(new ElementValueFunctions().setNoCode(NoCodeStaticValue.of("derived value")));

        var authoredValues = new AuthoredElementValues();
        authoredValues.putLiteral("field", null);

        var result = derive(
                createRoot(List.of(field)),
                authoredValues,
                new ElementDerivationOptions()
        );

        assertTrue(result.getEffectiveValues().containsKey("field"));
        assertNull(result.getEffectiveValues().get("field"));
        assertEquals(
                EffectiveValueSource.Authored,
                result.getElementStates().get("field").getValueSource()
        );
    }

    @Test
    void shouldSkipVisibilitiesForSkippedElementsAndChildren() {
        var child = new TextInputElement();
        child.setId("child");
        child.setVisibility(new ElementVisibilityFunctions().setNoCode(NoCodeStaticValue.of(false)));

        var group = new GroupLayoutElement();
        group.setId("group");
        group.setVisibility(new ElementVisibilityFunctions().setNoCode(NoCodeStaticValue.of(false)));
        group.setChildren(new LinkedList<>(List.of(child)));

        var baselineResult = derive(
                createRoot(List.of(group)),
                new AuthoredElementValues(),
                new ElementDerivationOptions()
        );
        assertFalse(baselineResult.getElementStates().get("group").getVisible());
        assertFalse(baselineResult.getElementStates().get("child").getVisible());

        var skippedResult = derive(
                createRoot(List.of(group)),
                new AuthoredElementValues(),
                new ElementDerivationOptions().setSkipVisibilitiesForElementIds(List.of("group"))
        );

        assertTrue(skippedResult.getElementStates().get("group").getVisible());
        assertTrue(skippedResult.getElementStates().get("child").getVisible());
    }

    @Test
    void shouldSkipOverridesForChildrenOfSkippedElements() {
        var child = new TextInputElement();
        child.setId("child");
        child.setLabel("original");
        child.setOverride(new ElementOverrideFunctions().setJavascriptCode(
                JavascriptCode.of("({ type: element.type, id: element.id, label: 'overridden child' })")
        ));

        var group = new GroupLayoutElement();
        group.setId("group");
        group.setChildren(new LinkedList<>(List.of(child)));

        var baselineResult = derive(
                createRoot(List.of(group)),
                new AuthoredElementValues(),
                new ElementDerivationOptions()
        );
        var overrideElement = assertInstanceOf(
                TextInputElement.class,
                baselineResult.getElementStates().get("child").getOverride()
        );
        assertEquals("overridden child", overrideElement.getLabel());

        var skippedResult = derive(
                createRoot(List.of(group)),
                new AuthoredElementValues(),
                new ElementDerivationOptions().setSkipOverridesForElementIds(List.of("group"))
        );

        assertNull(skippedResult.getElementStates().get("child").getOverride());
    }

    @Test
    void shouldSkipValuesForChildrenOfSkippedElements() {
        var child = new TextInputElement();
        child.setId("child");
        child.setDisabled(true);
        child.setValue(new ElementValueFunctions().setNoCode(NoCodeStaticValue.of("derived value")));

        var group = new GroupLayoutElement();
        group.setId("group");
        group.setChildren(new LinkedList<>(List.of(child)));

        var authoredValues = new AuthoredElementValues();
        authoredValues.putLiteral("child", "authored value");

        var baselineResult = derive(
                createRoot(List.of(group)),
                authoredValues,
                new ElementDerivationOptions()
        );
        assertEquals("derived value", baselineResult.getEffectiveValues().get("child"));

        var skippedResult = derive(
                createRoot(List.of(group)),
                authoredValues,
                new ElementDerivationOptions().setSkipValuesForElementIds(List.of("group"))
        );

        assertEquals("authored value", skippedResult.getEffectiveValues().get("child"));
        assertEquals(
                EffectiveValueSource.Authored,
                skippedResult.getElementStates().get("child").getValueSource()
        );
    }

    @Test
    void shouldSkipErrorsForChildrenOfSkippedElements() {
        var child = new TextInputElement();
        child.setId("child");
        child.setRequired(true);

        var group = new GroupLayoutElement();
        group.setId("group");
        group.setChildren(new LinkedList<>(List.of(child)));

        var baselineResult = derive(
                createRoot(List.of(group)),
                new AuthoredElementValues(),
                new ElementDerivationOptions()
        );
        assertEquals(
                "Dieses Feld ist ein Pflichtfeld und darf nicht leer sein.",
                baselineResult.getElementStates().get("child").getError()
        );

        var skippedResult = derive(
                createRoot(List.of(group)),
                new AuthoredElementValues(),
                new ElementDerivationOptions().setSkipErrorsForElementIds(List.of("group"))
        );

        assertNull(skippedResult.getElementStates().get("child").getError());
    }

    @Test
    void shouldSkipErrorsForChildrenInsideSummaryLayout() {
        var summaryChild = new TextInputElement();
        summaryChild.setId("summaryChild");
        summaryChild.setRequired(true);

        var summary = new SummaryLayoutElement();
        summary.setId("summary");
        summary.setChildren(List.of(summaryChild));

        var regularChild = new TextInputElement();
        regularChild.setId("regularChild");
        regularChild.setRequired(true);

        var result = derive(
                createRoot(List.of(summary, regularChild)),
                new AuthoredElementValues(),
                new ElementDerivationOptions()
        );

        assertNull(result.getElementStates().get("summaryChild").getError());
        assertEquals(
                "Dieses Feld ist ein Pflichtfeld und darf nicht leer sein.",
                result.getElementStates().get("regularChild").getError()
        );
    }

    @Test
    void shouldSkipErrorsForNestedSummaryLayoutDescendants() {
        var nestedChild = new TextInputElement();
        nestedChild.setId("nestedChild");
        nestedChild.setRequired(true);

        var group = new GroupLayoutElement();
        group.setId("group");
        group.setChildren(new LinkedList<>(List.of(nestedChild)));

        var summary = new SummaryLayoutElement();
        summary.setId("summary");
        summary.setChildren(List.of(group));

        var result = derive(
                createRoot(List.of(summary)),
                new AuthoredElementValues(),
                new ElementDerivationOptions()
        );

        assertNull(result.getElementStates().get("nestedChild").getError());
    }

    @Test
    void shouldRejectDependentSelectValueWhenParentSelectIsInOuterScope() {
        var parent = createGroupedSelect("parent", null, List.of(
                SelectInputElementOption.of("group_a", "Gruppe A"),
                SelectInputElementOption.of("group_b", "Gruppe B")
        ));

        var child = createGroupedSelect("child", "parent", List.of(
                SelectInputElementOption.of("option_a", "Option A", "group_a"),
                SelectInputElementOption.of("option_b", "Option B", "group_b")
        ));

        var rows = new ReplicatingContainerLayoutElement();
        rows.setId("rows");
        rows.setChildren(new LinkedList<>(List.of(child)));

        var rowValues = new AuthoredElementValues();
        rowValues.putLiteral("child", "option_a");

        var authoredValues = new AuthoredElementValues();
        authoredValues.putLiteral("parent", "group_b");
        authoredValues.putLiteral("rows", List.of(new ReplicatingContainerLayoutElementValue().setId("row-1").setValues(rowValues)));

        var result = derive(
                createRoot(List.of(parent, rows)),
                authoredValues,
                new ElementDerivationOptions()
        );

        var effectiveRows = assertInstanceOf(List.class, result.getEffectiveValues().get("rows"));
        var firstRow = assertInstanceOf(EffectiveReplicatingContainerLayoutElementValue.class, effectiveRows.get(0));

        assertEquals("group_b", result.getEffectiveValues().get("parent"));
        assertEquals("row-1", firstRow.getId());
        assertEquals("option_a", firstRow.getValues().get("child"));
        assertEquals("row-1", result.getElementStates().get("rows").getSubStates().getFirst().getId());
        assertEquals(DEPENDENT_SELECT_MISMATCH_ERROR, rowStates(result.getElementStates(), "rows", 0).get("child").getError());
    }

    @Test
    void shouldRejectDependentSelectValueWhenParentSelectIsInCurrentReplicatingRow() {
        var rowParent = createGroupedSelect("row_parent", null, List.of(
                SelectInputElementOption.of("group_a", "Gruppe A"),
                SelectInputElementOption.of("group_b", "Gruppe B")
        ));

        var rowChild = createGroupedSelect("row_child", "row_parent", List.of(
                SelectInputElementOption.of("option_a", "Option A", "group_a"),
                SelectInputElementOption.of("option_b", "Option B", "group_b")
        ));

        var rows = new ReplicatingContainerLayoutElement();
        rows.setId("rows");
        rows.setChildren(new LinkedList<>(List.of(rowParent, rowChild)));

        var rowValues = new AuthoredElementValues();
        rowValues.putLiteral("row_parent", "group_b");
        rowValues.putLiteral("row_child", "option_a");

        var authoredValues = new AuthoredElementValues();
        authoredValues.putLiteral("rows", List.of(new ReplicatingContainerLayoutElementValue().setValues(rowValues)));

        var result = derive(
                createRoot(List.of(rows)),
                authoredValues,
                new ElementDerivationOptions()
        );

        var effectiveRows = assertInstanceOf(List.class, result.getEffectiveValues().get("rows"));
        var firstRow = assertInstanceOf(EffectiveReplicatingContainerLayoutElementValue.class, effectiveRows.get(0));

        assertEquals("group_b", firstRow.getValues().get("row_parent"));
        assertEquals("option_a", firstRow.getValues().get("row_child"));
        assertEquals(DEPENDENT_SELECT_MISMATCH_ERROR, rowStates(result.getElementStates(), "rows", 0).get("row_child").getError());
    }

    @Test
    void shouldNotFallBackToRootValueWhenReplicatingRowParentIsExplicitlyCleared() {
        var rowParent = createGroupedSelect("row_parent", null, List.of(
                SelectInputElementOption.of("group_a", "Gruppe A")
        ));

        var rowChild = createGroupedSelect("row_child", "row_parent", List.of(
                SelectInputElementOption.of("option_a", "Option A", "group_a")
        ));

        var rows = new ReplicatingContainerLayoutElement();
        rows.setId("rows");
        rows.setChildren(new LinkedList<>(List.of(rowParent, rowChild)));

        var rowValues = new AuthoredElementValues();
        rowValues.putLiteral("row_parent", null);
        rowValues.putLiteral("row_child", "option_a");

        var authoredValues = new AuthoredElementValues();
        authoredValues.putLiteral("row_parent", "group_a");
        authoredValues.putLiteral("rows", List.of(new ReplicatingContainerLayoutElementValue().setValues(rowValues)));

        var result = derive(
                createRoot(List.of(rows)),
                authoredValues,
                new ElementDerivationOptions()
        );

        var effectiveRows = assertInstanceOf(List.class, result.getEffectiveValues().get("rows"));
        var firstRow = assertInstanceOf(EffectiveReplicatingContainerLayoutElementValue.class, effectiveRows.get(0));

        assertNull(firstRow.getValues().get("row_parent"));
        assertEquals(DEPENDENT_SELECT_MISMATCH_ERROR, rowStates(result.getElementStates(), "rows", 0).get("row_child").getError());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldIgnoreRowValuesUnderTheIdOfAReferencedSelectOutsideTheRow(boolean protectedParent) {
        var parent = createGroupSelect("parent");
        parent.setDisabled(protectedParent);
        var rows = createRows("rows", createGroupOptionSelect("child", "parent"));
        var authoredValues = new AuthoredElementValues();
        authoredValues.putLiteral("parent", "group_b");
        // The row claims a value for the select on the form level to make the option of group A valid.
        authoredValues.putLiteral("rows", List.of(rowValue("row-1", "child", "option_a", "parent", "group_a")));
        var trustedValues = new AuthoredElementValues();
        trustedValues.putLiteral("parent", "group_b");

        var result = derive(
                createRoot(List.of(parent, rows)),
                authoredValues,
                new ElementDerivationOptions()
                        .setIgnoreAuthoredValuesOfNonEditableInputs(true)
                        .setTrustedAuthoredValues(trustedValues)
        );

        assertEquals("group_b", result.getEffectiveValues().get("parent"));
        assertEquals(DEPENDENT_SELECT_MISMATCH_ERROR, rowStates(result.getElementStates(), "rows", 0).get("child").getError());
    }

    @Test
    void shouldCheckDependentSelectsInNestedRowsAgainstTheParentRowAndTheFormLevel() {
        var parent = createGroupSelect("parent");
        var innerRows = createRows("inner_rows",
                createGroupOptionSelect("row_child", "row_parent"),
                createGroupOptionSelect("form_child", "parent"));
        var outerRows = createRows("outer_rows", createGroupSelect("row_parent"), innerRows);
        var authoredValues = new AuthoredElementValues();
        authoredValues.putLiteral("parent", "group_b");
        authoredValues.putLiteral("outer_rows", List.of(
                outerRowValue("outer-1", "group_a", rowValue("inner-1", "row_child", "option_a", "form_child", "option_b")),
                outerRowValue("outer-2", "group_b", rowValue("inner-2", "row_child", "option_a", "form_child", "option_a"))
        ));

        var result = derive(createRoot(List.of(parent, outerRows)), authoredValues, new ElementDerivationOptions());

        var matchingRow = effectiveRow(effectiveRow(result.getEffectiveValues(), "outer_rows", 0).getValues(), "inner_rows", 0);
        assertEquals("option_a", matchingRow.getValues().get("row_child"));
        assertEquals("option_b", matchingRow.getValues().get("form_child"));
        var matchingStates = rowStates(rowStates(result.getElementStates(), "outer_rows", 0), "inner_rows", 0);
        assertNull(matchingStates.get("row_child").getError());
        assertNull(matchingStates.get("form_child").getError());
        var mismatchingStates = rowStates(rowStates(result.getElementStates(), "outer_rows", 1), "inner_rows", 0);
        assertEquals(DEPENDENT_SELECT_MISMATCH_ERROR, mismatchingStates.get("row_child").getError());
        assertEquals(DEPENDENT_SELECT_MISMATCH_ERROR, mismatchingStates.get("form_child").getError());
    }

    @Test
    void shouldNotResolveReferencedSelectsInRowsOfAnotherContainer() {
        var otherRows = createRows("other_rows", createGroupSelect("parent"));
        var rows = createRows("rows", createGroupOptionSelect("child", "parent"));
        var authoredValues = new AuthoredElementValues();
        authoredValues.putLiteral("parent", "group_a");
        authoredValues.putLiteral("other_rows", List.of(rowValue("other-1", "parent", "group_a")));
        authoredValues.putLiteral("rows", List.of(rowValue("row-1", "child", "option_a")));

        var result = derive(createRoot(List.of(otherRows, rows)), authoredValues, new ElementDerivationOptions());

        assertEquals(DEPENDENT_SELECT_MISMATCH_ERROR, rowStates(result.getElementStates(), "rows", 0).get("child").getError());
    }

    @Test
    void shouldIgnoreSubmittedValuesOfHiddenReferencedSelects() {
        var parent = createGroupSelect("parent");
        parent.setVisibility(ElementVisibilityFunctions.of(NoCodeStaticValue.of(false)));
        var authoredValues = new AuthoredElementValues();
        authoredValues.putLiteral("parent", "group_a");
        authoredValues.putLiteral("child", "option_a");

        var result = derive(
                createRoot(List.of(parent, createGroupOptionSelect("child", "parent"))),
                authoredValues,
                new ElementDerivationOptions()
        );

        assertEquals(DEPENDENT_SELECT_MISMATCH_ERROR, result.getElementStates().get("child").getError());
    }

    @Test
    void shouldClearMismatchingDependentSelectValuesThatReportNoErrors() {
        var technicalChild = createGroupOptionSelect("technical_child", "parent");
        technicalChild.setTechnical(true);
        var authoredValues = new AuthoredElementValues();
        authoredValues.putLiteral("parent", "group_b");
        authoredValues.putLiteral("child", "option_a");
        authoredValues.putLiteral("technical_child", "option_a");
        var root = createRoot(List.of(createGroupSelect("parent"), createGroupOptionSelect("child", "parent"), technicalChild));

        var result = derive(root, authoredValues, new ElementDerivationOptions().setSkipErrorsForElementIds(List.of("child")));

        // Nobody can correct these inputs, so a stale value is dropped instead of blocking the submission.
        assertNull(result.getEffectiveValues().get("child"));
        assertNull(result.getEffectiveValues().get("technical_child"));
        assertFalse(result.hasAnyError());
    }

    @Test
    void shouldClearMismatchingDerivedDependentSelectValues() {
        var child = createGroupOptionSelect("child", "parent");
        child.setValue(new ElementValueFunctions().setNoCode(NoCodeStaticValue.of("option_a")));
        var authoredValues = new AuthoredElementValues();
        authoredValues.putLiteral("parent", "group_b");

        var result = derive(createRoot(List.of(createGroupSelect("parent"), child)), authoredValues, new ElementDerivationOptions());

        assertNull(result.getEffectiveValues().get("child"));
        assertNull(result.getElementStates().get("child").getError());
    }

    @ParameterizedTest
    @ValueSource(strings = {"disabled", "technical"})
    void shouldCheckAgainstTheTrustedValueOfAProtectedReferencedSelectPlacedLater(String protection) {
        var parent = createGroupSelect("parent");
        parent.setLabel("Gruppe");
        parent.setDisabled("disabled".equals(protection));
        parent.setTechnical("technical".equals(protection));
        var authoredValues = new AuthoredElementValues();
        authoredValues.putLiteral("parent", "group_a");
        authoredValues.putLiteral("child", "option_a");
        var trustedValues = new AuthoredElementValues();
        trustedValues.putLiteral("parent", "group_b");

        var result = derive(
                createRoot(List.of(createGroupOptionSelect("child", "parent"), parent)),
                authoredValues,
                new ElementDerivationOptions()
                        .setIgnoreAuthoredValuesOfNonEditableInputs(true)
                        .setTrustedAuthoredValues(trustedValues)
        );

        assertEquals("group_b", result.getEffectiveValues().get("parent"));
        assertEquals(
                "Die ausgewählte Option passt nicht zur Auswahl im Feld „Gruppe“. Wählen Sie eine passende Option aus.",
                result.getElementStates().get("child").getError()
        );
    }

    @Test
    void shouldCheckDependentSelectsAgainstReferencedSelectsPlacedLaterOnceTheyAreDerived() {
        var matchingValues = new AuthoredElementValues();
        matchingValues.putLiteral("child", "option_a");
        matchingValues.putLiteral("parent", "group_a");
        var mismatchingValues = new AuthoredElementValues();
        mismatchingValues.putLiteral("child", "option_a");
        mismatchingValues.putLiteral("parent", "group_b");
        var root = createRoot(List.of(createGroupOptionSelect("child", "parent"), createGroupSelect("parent")));

        var matching = derive(root, matchingValues, new ElementDerivationOptions());
        var mismatching = derive(root, mismatchingValues, new ElementDerivationOptions());
        var mismatchingWithoutErrors = derive(root, mismatchingValues,
                new ElementDerivationOptions().setSkipErrorsForElementIds(List.of("child")));

        assertFalse(matching.hasAnyError());
        assertEquals("option_a", matching.getEffectiveValues().get("child"));
        // Later elements may already have used the value, so it stays and the error blocks the submission.
        assertEquals("option_a", mismatching.getEffectiveValues().get("child"));
        assertEquals(
                "Die ausgewählte Option passt nicht zur Auswahl im übergeordneten Auswahlfeld. Wählen Sie eine passende Option aus.",
                mismatching.getElementStates().get("child").getError()
        );
        assertFalse(mismatchingWithoutErrors.hasAnyError());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldCheckTheTrimmedValueOfADependentSelectAgainstTheGroup(boolean parentPlacedLater) {
        var parent = createGroupSelect("parent");
        parent.setLabel("Gruppe");
        parent.setDisabled(true);
        var child = createGroupOptionSelect("child", "parent");
        var authoredValues = new AuthoredElementValues();
        // Padded, the value is no option of the select. Before validation, it is trimmed to the option of group A.
        authoredValues.putLiteral("child", " option_a ");
        var trustedValues = new AuthoredElementValues();
        trustedValues.putLiteral("parent", "group_b");

        var result = derive(
                createRoot(parentPlacedLater ? List.of(child, parent) : List.of(parent, child)),
                authoredValues,
                new ElementDerivationOptions()
                        .setIgnoreAuthoredValuesOfNonEditableInputs(true)
                        .setTrustedAuthoredValues(trustedValues)
        );

        if (parentPlacedLater) {
            assertEquals("option_a", result.getEffectiveValues().get("child"));
            assertEquals(
                    "Die ausgewählte Option passt nicht zur Auswahl im Feld „Gruppe“. Wählen Sie eine passende Option aus.",
                    result.getElementStates().get("child").getError()
            );
        } else {
            assertEquals("option_a", result.getEffectiveValues().get("child"));
            assertEquals(
                    "Die ausgewählte Option passt nicht zur Auswahl im Feld „Gruppe“. Wählen Sie eine passende Option aus.",
                    result.getElementStates().get("child").getError()
            );
        }
    }

    @Test
    void shouldOmitHiddenReplicatingRowChildFromEffectiveValues() {
        var visibleChild = new TextInputElement();
        visibleChild.setId("visible_child");

        var hiddenChild = new TextInputElement();
        hiddenChild.setId("hidden_child");
        hiddenChild.setVisibility(new ElementVisibilityFunctions().setNoCode(NoCodeStaticValue.of(false)));

        var rows = new ReplicatingContainerLayoutElement();
        rows.setId("rows");
        rows.setChildren(new LinkedList<>(List.of(visibleChild, hiddenChild)));

        var rowValues = new AuthoredElementValues();
        rowValues.putLiteral("visible_child", "visible value");
        rowValues.putLiteral("hidden_child", "hidden value");

        var authoredValues = new AuthoredElementValues();
        authoredValues.putLiteral("rows", List.of(new ReplicatingContainerLayoutElementValue().setValues(rowValues)));

        var result = derive(
                createRoot(List.of(rows)),
                authoredValues,
                new ElementDerivationOptions()
        );

        var effectiveRows = assertInstanceOf(List.class, result.getEffectiveValues().get("rows"));
        var firstRow = assertInstanceOf(EffectiveReplicatingContainerLayoutElementValue.class, effectiveRows.get(0));

        assertEquals("visible value", firstRow.getValues().get("visible_child"));
        assertFalse(firstRow.getValues().containsKey("hidden_child"));
        assertFalse(result.getElementStates().get("rows").getSubStates().getFirst().getStates().get("hidden_child").getVisible());
    }

    /** Template errors do not repeat the script error, and script errors name internal classes. */
    @Test
    void namesTheReasonWhenAScriptMayNotChangeData() {
        var service = createService(Mockito.mock(AssetRepository.class), List.of(new ProcessAttachmentSetJavascriptV1(null, null, null, null)));
        var script = "_attachments_v1.create('belege', 'Belege', 42, 9)";

        for (var value : List.of(new LowCodeAuthoredInputValue(script), new LiteralAuthoredInputValue("{{ " + script + " }}"))) {
            var values = new AuthoredElementValues();
            values.put("field", value);

            DerivedRuntimeElementData result;
            try (var ignored = ScriptChangeGuard.readOnly()) {
                result = service.derive(
                        new ElementDerivationRequest(createRoot(List.of(dynamicTextField())), values, new ElementDerivationOptions(), new ProcessExecutionData()),
                        new IdentityDataMap(),
                        new ElementDerivationLogger(),
                        InputModeEvaluationContext.Runtime
                );
            }

            assertEquals(ScriptChangeRejectedException.MESSAGE, result.getElementStates().get("field").getError());
            assertTrue(result.hasError(ScriptChangeRejectedException.MESSAGE));
        }
    }

    private static DerivedRuntimeElementData derive(
            FormLayoutElement root,
            AuthoredElementValues authoredValues,
            ElementDerivationOptions options
    ) {
        return createService().derive(
                new ElementDerivationRequest(root, authoredValues, options),
                new IdentityDataMap(),
                new ElementDerivationLogger()
        );
    }

    private static DerivedRuntimeElementData derive(
            FormLayoutElement root,
            AuthoredElementValues authoredValues,
            ElementDerivationOptions options,
            ProcessExecutionData processExecutionData,
            InputModeEvaluationContext inputModeContext
    ) {
        return createService().derive(
                new ElementDerivationRequest(root, authoredValues, options, processExecutionData),
                new IdentityDataMap(),
                new ElementDerivationLogger(),
                inputModeContext
        );
    }

    private static NumberInputElement dynamicNumberField() {
        var field = new NumberInputElement();
        field.setId("field");
        field.setInputModePolicy(new InputModePolicy(
                List.of(InputMode.Literal, InputMode.Variable, InputMode.NoCode, InputMode.LowCode),
                InputMode.Literal,
                List.of(InputVariableSource.ProcessData)
        ));
        return field;
    }

    private static BaseInputElement<?> dynamicTextField(BaseInputElement<?> field,
                                                        String id,
                                                        TemplateOutputFormat outputFormat) {
        field.setId(id);
        field.setInputModePolicy(new InputModePolicy(
                List.of(InputMode.Literal, InputMode.Variable, InputMode.NoCode, InputMode.LowCode),
                InputMode.Literal,
                List.of(InputVariableSource.ProcessData)
        ));
        ((DynamicTextElement) field).setDynamicTextPolicy(
                new DynamicTextPolicy(List.of(InputVariableSource.values()), outputFormat)
        );
        return field;
    }

    private static TextInputElement dynamicTextField() {
        var field = new TextInputElement();
        field.setId("field");
        field.setInputModePolicy(new InputModePolicy(
                List.of(InputMode.Literal, InputMode.Variable, InputMode.NoCode, InputMode.LowCode),
                InputMode.Literal,
                List.of(InputVariableSource.ProcessData)
        ));
        field.setDynamicTextPolicy(new DynamicTextPolicy());
        return field;
    }

    private static ElementDerivationService createService() {
        return createService(Mockito.mock(AssetRepository.class));
    }

    private static ElementDerivationService createService(AssetRepository assetRepository) {
        return createService(assetRepository, List.of());
    }

    private static ElementDerivationService createService(AssetRepository assetRepository, List<JavascriptFunctionProvider> functionProviders) {
        return new ElementDerivationService(
                new JavascriptEngineFactoryService(functionProviders),
                new NoCodeEvaluationService(List.of(new CommonOperatorsV1(
                        null,
                        null,
                        new BusinessTime(
                                ZoneId.of("Europe/Berlin"),
                                Clock.fixed(Instant.parse("2026-08-07T10:00:00Z"), ZoneOffset.UTC)
                        )
                ))),
                new ElementDataTransformService(),
                new CodeListElementOptionsService(null, null),
                new AuthoredInputValueService(JsonMapperTestUtils.createMapper()),
                new InputVariableResolver(),
                new AssetSelectionValidationService(assetRepository)
        );
    }

    private static SelectInputElement createGroupedSelect(
            String id,
            String dependsOnSelectFieldId,
            List<SelectInputElementOption> options
    ) {
        var field = new SelectInputElement();
        field.setId(id);
        field.setOptions(options);
        field.setDependsOnSelectFieldId(dependsOnSelectFieldId);
        return field;
    }

    private static TextInputElement createVisibleIfEquals(String id, NoCodeOperand reference, String value) {
        var field = new TextInputElement();
        field.setId(id);
        field.setVisibility(ElementVisibilityFunctions.of(NoCodeExpression.of(
                "equals",
                reference,
                NoCodeStaticValue.of(value)
        )));
        return field;
    }

    private static FormLayoutElement createRoot(List<BaseFormElement> stepChildren) {
        var step = new GenericStepElement();
        step.setId("step");
        step.setChildren(new LinkedList<>(stepChildren));

        var root = new FormLayoutElement();
        root.setId("root");
        root.setChildren(new LinkedList<BaseStepElement>(List.of(step)));
        return root;
    }

    private static SelectInputElement createGroupSelect(String id) {
        return createGroupedSelect(id, null, List.of(
                SelectInputElementOption.of("group_a", "Gruppe A"),
                SelectInputElementOption.of("group_b", "Gruppe B")
        ));
    }

    private static SelectInputElement createGroupOptionSelect(String id, String dependsOnSelectFieldId) {
        return createGroupedSelect(id, dependsOnSelectFieldId, List.of(
                SelectInputElementOption.of("option_a", "Option A", "group_a"),
                SelectInputElementOption.of("option_b", "Option B", "group_b")
        ));
    }

    private static ReplicatingContainerLayoutElement createRows(String id, BaseFormElement... children) {
        var rows = new ReplicatingContainerLayoutElement();
        rows.setId(id);
        rows.setChildren(new LinkedList<>(List.of(children)));
        return rows;
    }

    private static ReplicatingContainerLayoutElementValue outerRowValue(String id, String rowParent,
                                                                        ReplicatingContainerLayoutElementValue innerRow) {
        var values = new AuthoredElementValues();
        values.putLiteral("row_parent", rowParent);
        values.putLiteral("inner_rows", List.of(innerRow));
        return new ReplicatingContainerLayoutElementValue().setId(id).setValues(values);
    }

    private static EffectiveReplicatingContainerLayoutElementValue effectiveRow(Map<String, Object> values, String containerId, int index) {
        var rows = assertInstanceOf(List.class, values.get(containerId));
        return assertInstanceOf(EffectiveReplicatingContainerLayoutElementValue.class, rows.get(index));
    }

    private static ComputedElementStates rowStates(ComputedElementStates states, String containerId, int index) {
        return states.get(containerId).getSubStates().get(index).getStates();
    }

    private static ReplicatingContainerLayoutElementValue rowValue(String id, String... keysAndValues) {
        var values = new AuthoredElementValues();
        for (var index = 0; index < keysAndValues.length; index += 2) {
            values.putLiteral(keysAndValues[index], keysAndValues[index + 1]);
        }
        return new ReplicatingContainerLayoutElementValue().setId(id).setValues(values);
    }
}
