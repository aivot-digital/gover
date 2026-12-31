package de.aivot.prosuna.backend.process.models;

import de.aivot.prosuna.backend.elements.enums.InputMode;
import de.aivot.prosuna.backend.elements.enums.InputVariableSource;
import de.aivot.prosuna.backend.elements.models.elements.BaseInputElement;
import de.aivot.prosuna.backend.elements.models.elements.DynamicTextElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.CodeInputElement;
import de.aivot.prosuna.backend.elements.utils.ElementPOJOMapper;
import de.aivot.prosuna.backend.plugins.ai.v1.nodes.AiCompletionActionNodeV1Config;
import de.aivot.prosuna.backend.plugins.ai.v1.nodes.AiProcessDataTransformationActionNodeV1Config;
import de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.ApprovalActionNodeV1Config;
import de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.CommunicationMessageActionNodeV1;
import de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.CounterActionNodeV1Config;
import de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.DataChangeActionNodeV1Config;
import de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.DataMappingActionNodeV1Config;
import de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.DataReviewActionNodeV1Config;
import de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.EMailActionNodeV1;
import de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.ExportProcessInstanceActionNodeV1Config;
import de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.FileNumberAssignmentActionNodeV1Config;
import de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.FormRequestActionNodeV1;
import de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.InstanceAssignmentActionNodeV1;
import de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.LowCodeActionNodeV1;
import de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.ManualActionNodeV1Config;
import de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.NoCodeActionNodeV1Config;
import de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.PaymentRequestActionNodeV1;
import de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.PdfActionNodeV1Config;
import de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.SimpleSignatureActionNodeV1Config;
import de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.SimpleSignatureRequestActionNodeV1Config;
import de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.WriteExternalStorageActionNodeV1;
import de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.attachmediafiles.AttachMediaFilesActionNodeV1Config;
import de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.createtextfile.CreateTextFileActionNodeV1Config;
import de.aivot.prosuna.backend.plugins.core.v1.nodes.flow.DataTypeValidationControlNodeV1;
import de.aivot.prosuna.backend.plugins.core.v1.nodes.flow.IfFlowControlNodeV1Config;
import de.aivot.prosuna.backend.plugins.core.v1.nodes.flow.SwitchFlowControlNodeV1Config;
import de.aivot.prosuna.backend.plugins.core.v1.nodes.terminators.DefaultTerminationNodeV1;
import de.aivot.prosuna.backend.plugins.core.v1.nodes.triggers.manual.ManualTriggerConfigV1;
import de.aivot.prosuna.backend.plugins.core.v1.nodes.triggers.webhook.WebhookTriggerConfigV1;
import de.aivot.prosuna.backend.plugins.form.v1.nodes.FormTriggerConfigV1;
import de.aivot.prosuna.backend.process.entities.ProcessEntity;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.process.entities.ProcessVersionEntity;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeDefinitionConfigurationLayoutContext;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;

class ProcessNodeInputModePolicyTest {
    private static final List<InputMode> ALL_INPUT_MODES = List.of(
            InputMode.Literal,
            InputMode.Variable,
            InputMode.NoCode,
            InputMode.LowCode
    );
    private static final String[] SHARED_MESSAGE_FIELDS = {
            "manual_subject",
            "manual_content",
            "automatic_subject",
            "automatic_content"
    };

    @Test
    void aiInputsRestrictVariableSourcesAndKeepTheRecipientAndStructureFixed() throws Exception {
        var sources = List.of(InputVariableSource.ProcessData, InputVariableSource.ElementData);
        for (var type : List.of(AiCompletionActionNodeV1Config.class, AiProcessDataTransformationActionNodeV1Config.class)) {
            var layout = configurationLayout(type);
            assertLiteralOnlyFields(type, "endpointUrl", "apiKeySecret", "systemPrompt", "contextMode", "contextName",
                    "attachmentSetDataKeys", "attachmentMode", "maxTokens", "reasoningEffort", "temperature", "topP");
            for (var field : List.of("model", "prompt", "contextValue")) {
                var input = assertInstanceOf(BaseInputElement.class, layout.findChild(field).orElseThrow());
                assertEquals(ALL_INPUT_MODES, input.getInputModePolicy().allowedModes());
                assertEquals(field.equals("contextValue") ? InputMode.Variable : InputMode.Literal,
                        input.getInputModePolicy().effectiveDefaultMode());
                assertEquals(sources, input.getInputModePolicy().allowedVariableSources());
                if (!field.equals("model")) {
                    var dynamic = assertInstanceOf(DynamicTextElement.class, input);
                    assertEquals(sources, dynamic.getDynamicTextPolicy().variableSuggestionSources());
                }
            }
        }
        assertLiteralOnlyFields(AiProcessDataTransformationActionNodeV1Config.class, "resultKey", "resultType", "resultDescription", "resultOptions");
    }

    @Test
    void runtimeValueFields_ShouldExposeAllInputModesAndVariableSources() throws Exception {
        assertDynamicFields(ApprovalActionNodeV1Config.class, "criteria", "customContent", "assignmentContext_selection");
        assertDynamicFields(DataReviewActionNodeV1Config.class, "reviewGoal", "assignmentContext_selection", "recipientEmailAddress");
        assertDynamicFields(DataReviewActionNodeV1Config.class, SHARED_MESSAGE_FIELDS);
        assertDynamicFields(EMailActionNodeV1.EMailActionNodeConfig.class, "to", "bcc", "manual_assignment_selection");
        assertDynamicFields(EMailActionNodeV1.EMailActionNodeConfig.class, SHARED_MESSAGE_FIELDS);
        assertDynamicFields(CommunicationMessageActionNodeV1.Configuration.class, SHARED_MESSAGE_FIELDS);
        assertDynamicFields(CommunicationMessageActionNodeV1.Configuration.class, "manual_assignment_selection");
        assertDynamicFields(FormRequestActionNodeV1.NodeConfig.class, SHARED_MESSAGE_FIELDS);
        assertDynamicFields(FormRequestActionNodeV1.NodeConfig.class, "manual_assignment_selection", "recipientEmailAddress");
        assertDynamicFields(SimpleSignatureActionNodeV1Config.class, "assignmentContext_selection");
        assertDynamicFields(SimpleSignatureRequestActionNodeV1Config.class, SHARED_MESSAGE_FIELDS);
        assertDynamicFields(SimpleSignatureRequestActionNodeV1Config.class, "manual_assignment_selection", "recipientEmailAddress");
        assertDynamicFields(PaymentRequestActionNodeV1.PaymentRequestActionNodeConfig.class, SHARED_MESSAGE_FIELDS);
        assertDynamicFields(PaymentRequestActionNodeV1.PaymentRequestActionNodeConfig.class, "manual_assignment_selection", "recipientEmailAddress");
        assertDynamicFields(InstanceAssignmentActionNodeV1.Config.class, "automaticAssignmentContext_selection", "manualAssignmentContext_selection");
        assertDynamicFields(ManualActionNodeV1Config.class, "task_description", "assignment_context_selection");
        assertDynamicFields(DataChangeActionNodeV1Config.class, "assignment_context_selection");
        assertDynamicFields(CounterActionNodeV1Config.class, "increment");
        assertDynamicFields(ExportProcessInstanceActionNodeV1Config.class, "fileName");
        assertDynamicFields(FileNumberAssignmentActionNodeV1Config.class, "existingFileNumber", "assignmentContext_selection");
        assertDynamicFields(
                CreateTextFileActionNodeV1Config.class,
                CreateTextFileActionNodeV1Config.FILE_NAME_FIELD_ID,
                CreateTextFileActionNodeV1Config.TEXT_TEMPLATE_FIELD_ID
        );
        assertDynamicFields(
                WriteExternalStorageActionNodeV1.WriteExternalStorageActionNodeConfig.class,
                "file_name"
        );
    }

    @Test
    void structuralAndSecurityFields_ShouldRemainLiteralOnly() throws Exception {
        // These values influence editor structure, metadata, credentials, assignments or durable data destinations.
        assertLiteralOnlyFields(ApprovalActionNodeV1Config.class, "contentMode", "dataContent", "assignmentContext_general_preference", "assignmentContext_repeat_preference", "previousNodes");
        assertLiteralOnlyFields(DataReviewActionNodeV1Config.class, "assignmentContext_general_preference", "assignmentContext_repeat_preference",
                "dataDefinition", "internalInformation", "recipientMode", "participantIdentityId", "newIdentities", "editableFields", "staffCorrections", "execution_type");
        assertLiteralOnlyFields(
                AttachMediaFilesActionNodeV1Config.class,
                AttachMediaFilesActionNodeV1Config.SET_NAME_FIELD_ID,
                AttachMediaFilesActionNodeV1Config.FILES_FIELD_ID,
                AttachMediaFilesActionNodeV1Config.MediaFile.ASSET_KEY_FIELD_ID
        );
        assertLiteralOnlyFields(
                EMailActionNodeV1.EMailActionNodeConfig.class,
                "attachment_file_names",
                "execution_type",
                "manual_assignment_general_preference", "manual_assignment_repeat_preference"
        );
        assertLiteralOnlyFields(
                CommunicationMessageActionNodeV1.Configuration.class,
                "execution_type",
                "manual_assignment_general_preference", "manual_assignment_repeat_preference"
        );
        assertLiteralOnlyFields(
                FormRequestActionNodeV1.NodeConfig.class,
                "execution_type",
                "manual_assignment_general_preference", "manual_assignment_repeat_preference"
        );
        assertLiteralOnlyFields(
                PaymentRequestActionNodeV1.PaymentRequestActionNodeConfig.class,
                "execution_type",
                "manual_assignment_general_preference", "manual_assignment_repeat_preference"
        );
        assertLiteralOnlyFields(InstanceAssignmentActionNodeV1.Config.class, "automaticAssignmentContext_general_preference", "manualAssignmentContext_general_preference");
        assertLiteralOnlyFields(ManualActionNodeV1Config.class, "ui_definition", "assignment_context_general_preference", "assignment_context_repeat_preference");
        assertLiteralOnlyFields(SimpleSignatureActionNodeV1Config.class, "attachmentSetDataKeys",
                "assignmentContext_general_preference", "assignmentContext_repeat_preference");
        assertLiteralOnlyFields(SimpleSignatureRequestActionNodeV1Config.class, "attachmentSetDataKeys", "recipientMode", "identityId", "newIdentities",
                "successHint", "execution_type", "manual_assignment_general_preference", "manual_assignment_repeat_preference");
        assertLiteralOnlyFields(PaymentRequestActionNodeV1.PaymentRequestActionNodeConfig.class, "payment", "recipientMode", "recipientIdentityId", "newIdentities");
        assertLiteralOnlyFields(CounterActionNodeV1Config.class, "variable");
        assertLiteralOnlyFields(ExportProcessInstanceActionNodeV1Config.class, "scope", "firstDataKey");
        assertLiteralOnlyFields(FileNumberAssignmentActionNodeV1Config.class, "mode", "generation", "template",
                "assignmentContext_general_preference", "assignmentContext_repeat_preference", "taskView", "uiDefinition", "fileNumberDataKey");
        assertLiteralOnlyFields(
                CreateTextFileActionNodeV1Config.class,
                CreateTextFileActionNodeV1Config.MODE_FIELD_ID,
                CreateTextFileActionNodeV1Config.TEXT_ENCODING_FIELD_ID,
                CreateTextFileActionNodeV1Config.JSON_SOURCE_FIELD_ID,
                CreateTextFileActionNodeV1Config.JSON_PATH_FIELD_ID,
                CreateTextFileActionNodeV1Config.JSON_LOW_CODE_FIELD_ID,
                CreateTextFileActionNodeV1Config.JSON_MINIFY_FIELD_ID
        );
        assertLiteralOnlyFields(
                WriteExternalStorageActionNodeV1.WriteExternalStorageActionNodeConfig.class,
                "attachment_sets",
                "attachment_set_data_keys",
                "storage_path"
        );
        assertLiteralOnlyFields(
                PdfActionNodeV1Config.class,
                "file_name",
                "content_html_source",
                "content_html_code",
                "content_html_asset_key"
        );

        // Data destinations and rule definitions describe the process data shape available to later nodes.
        assertLiteralOnlyFields(
                DataTypeValidationControlNodeV1.DataTypeValidationControlNodeConfig.class,
                "rules",
                "path",
                "expectedType"
        );
        assertLiteralOnlyFields(
                DataMappingActionNodeV1Config.class,
                DataMappingActionNodeV1Config.CLEANUP_EMPTY_CONTAINERS_FIELD_ID,
                DataMappingActionNodeV1Config.RULES_FIELD_ID,
                DataMappingActionNodeV1Config.CLEANUP_SOURCE_FIELD_ID,
                DataMappingActionNodeV1Config.DELETE_ONLY_FIELD_ID,
                DataMappingActionNodeV1Config.OPERATION_FIELD_ID,
                DataMappingActionNodeV1Config.SOURCE_FIELD_ID,
                DataMappingActionNodeV1Config.TARGET_FIELD_ID
        );
        assertLiteralOnlyFields(
                NoCodeActionNodeV1Config.class,
                "variables",
                "resultName",
                "name",
                "targetType",
                "expression"
        );

        // Dedicated expression nodes already model their dynamic behavior and must not be wrapped in another mode.
        assertLiteralOnlyFields(LowCodeActionNodeV1.LowCodeActionNodeConfig.class, "js_code");
        assertLiteralOnlyFields(
                IfFlowControlNodeV1Config.class,
                "conditionType",
                "condition",
                "conditionNoCode"
        );
        assertLiteralOnlyFields(
                SwitchFlowControlNodeV1Config.class,
                "cases",
                "caseLabel",
                "conditionType",
                "condition",
                "conditionNoCode",
                "defaultPortLabel"
        );

        // Trigger routing and retention are operational configuration, not values derived from running process data.
        assertLiteralOnlyFields(
                WebhookTriggerConfigV1.class,
                "request_method",
                "slug",
                "auth_required",
                "auth_method",
                "auth_username",
                "auth_password",
                "auth_password_secret_key",
                "auth_token",
                "auth_token_secret_key",
                "request_body_type",
                "copy_to_process_data"
        );
        assertLiteralOnlyFields(ManualTriggerConfigV1.class, "icon", "ui_definition");
        assertLiteralOnlyFields(FormTriggerConfigV1.class, "formSlug", "formLayout", "identities", "payment");
        assertLiteralOnlyFields(
                DefaultTerminationNodeV1.DefaultTerminationNodeV1Config.class,
                "retention_value",
                "retention_unit"
        );
        assertLiteralOnlyFields(
                DataChangeActionNodeV1Config.class,
                "data_definition",
                "assignment_context_general_preference", "assignment_context_repeat_preference"
        );
    }

    @Test
    void textTemplates_ShouldExposeDynamicTextIndependentlyFromInputModes() throws Exception {
        assertDynamicTextFields(ApprovalActionNodeV1Config.class, "criteria", "customContent");
        assertDynamicTextFields(DataReviewActionNodeV1Config.class, "reviewGoal");
        assertDynamicTextFields(DataReviewActionNodeV1Config.class, SHARED_MESSAGE_FIELDS);
        assertDynamicTextFields(EMailActionNodeV1.EMailActionNodeConfig.class, "to", "bcc");
        assertDynamicTextFields(EMailActionNodeV1.EMailActionNodeConfig.class, SHARED_MESSAGE_FIELDS);
        assertDynamicTextFields(CommunicationMessageActionNodeV1.Configuration.class, SHARED_MESSAGE_FIELDS);
        assertDynamicTextFields(FormRequestActionNodeV1.NodeConfig.class, SHARED_MESSAGE_FIELDS);
        assertDynamicTextFields(SimpleSignatureRequestActionNodeV1Config.class, SHARED_MESSAGE_FIELDS);
        assertDynamicTextFields(PaymentRequestActionNodeV1.PaymentRequestActionNodeConfig.class, SHARED_MESSAGE_FIELDS);
        assertDynamicTextFields(ManualActionNodeV1Config.class, "task_description");
        assertDynamicTextFields(PdfActionNodeV1Config.class, "file_name");
        assertDynamicTextFields(ExportProcessInstanceActionNodeV1Config.class, "fileName");
        assertDynamicTextFields(WriteExternalStorageActionNodeV1.WriteExternalStorageActionNodeConfig.class, "file_name");
    }

    @Test
    void pdfHtmlOffersVariableInsertionAndKeepsRenderingInThePdfAction() throws Exception {
        var layout = configurationLayout(PdfActionNodeV1Config.class);
        var html = assertInstanceOf(
                CodeInputElement.class,
                layout.findChild(PdfActionNodeV1Config.CONTENT_HTML_CODE_FIELD_ID).orElseThrow()
        );
        assertEquals(Boolean.TRUE, html.getTemplateVariables());
        assertNull(html.getInputModePolicy());
    }

    private static de.aivot.prosuna.backend.elements.models.elements.layout.ConfigLayoutElement configurationLayout(Class<?> configurationClass) throws Exception {
        return ElementPOJOMapper.createFromPOJO(configurationClass, new ProcessNodeDefinitionConfigurationLayoutContext(
                null, new ProcessEntity().setId(42), new ProcessVersionEntity().setProcessVersion(3),
                new ProcessNodeEntity().setProcessId(42).setProcessVersion(3)));
    }

    private static void assertDynamicFields(Class<?> configurationClass, String... fieldIds) throws Exception {
        var layout = configurationLayout(configurationClass);

        for (var fieldId : fieldIds) {
            var input = assertInstanceOf(BaseInputElement.class, layout.findChild(fieldId).orElseThrow());
            assertEquals(ALL_INPUT_MODES, input.getInputModePolicy().allowedModes(), fieldId);
            assertEquals(InputMode.Literal, input.getInputModePolicy().effectiveDefaultMode(), fieldId);
            assertEquals(List.of(InputVariableSource.values()), input.getInputModePolicy().allowedVariableSources(), fieldId);
        }
    }

    private static void assertLiteralOnlyFields(Class<?> configurationClass, String... fieldIds) throws Exception {
        var layout = configurationLayout(configurationClass);

        for (var fieldId : fieldIds) {
            var input = assertInstanceOf(BaseInputElement.class, layout.findChild(fieldId).orElseThrow());
            assertNull(input.getInputModePolicy(), fieldId);
        }
    }

    private static void assertDynamicTextFields(Class<?> configurationClass, String... fieldIds) throws Exception {
        var layout = configurationLayout(configurationClass);

        for (var fieldId : fieldIds) {
            var input = assertInstanceOf(DynamicTextElement.class, layout.findChild(fieldId).orElseThrow());
            assertEquals(
                    List.of(InputVariableSource.values()),
                    input.getDynamicTextPolicy().variableSuggestionSources(),
                    fieldId
            );
        }
    }
}
