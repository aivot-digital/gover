package de.aivot.prosuna.backend.elements.uiPresets;

import de.aivot.prosuna.backend.department.entities.VDepartmentShadowedEntity;
import de.aivot.prosuna.backend.department.services.VDepartmentShadowedService;
import de.aivot.prosuna.backend.elements.annotations.ElementPOJOBindingProperty;
import de.aivot.prosuna.backend.elements.annotations.InputElementPOJOBinding;
import de.aivot.prosuna.backend.elements.annotations.LayoutElementPOJOBinding;
import de.aivot.prosuna.backend.elements.enums.InputMode;
import de.aivot.prosuna.backend.elements.models.elements.ElementVisibilityFunctions;
import de.aivot.prosuna.backend.elements.models.elements.form.input.*;
import de.aivot.prosuna.backend.elements.models.elements.layout.GroupLayoutElement;
import de.aivot.prosuna.backend.enums.ElementType;
import de.aivot.prosuna.backend.nocode.models.NoCodeExpression;
import de.aivot.prosuna.backend.nocode.models.NoCodeReference;
import de.aivot.prosuna.backend.nocode.models.NoCodeStaticValue;
import de.aivot.prosuna.backend.plugins.core.v1.operators.common.NoCodeEqualsOperator;
import de.aivot.prosuna.backend.process.enums.TemplateOutputFormat;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionInvalidConfiguration;
import de.aivot.prosuna.backend.process.permissions.ProcessPermissionProvider;
import de.aivot.prosuna.backend.utils.StringUtils;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import java.util.List;
import java.util.Optional;

public class SemiAutomaticMessageConfig {
    public static void initConfigurationLayout(@Nonnull final GroupLayoutElement layout,
                                               @Nonnull final Integer processId,
                                               @Nonnull final Integer processVersion) {
        layout
                .findChild(LayoutConfig.EXECUTION_TYPE_FIELD_ID, SelectInputElement.class)
                .ifPresent(executionType -> executionType.setOptions(List.of(
                        SelectInputElementOption.of(LayoutConfig.EXECUTION_TYPE_AUTOMATIC, "Automatisch versenden"),
                        SelectInputElementOption.of(LayoutConfig.EXECUTION_TYPE_MANUAL, "Vor Versand prüfen und bearbeiten")
                )));

        layout
                .findChild(AutomaticContent.GROUP_ID, GroupLayoutElement.class)
                .ifPresent(group -> group.setVisibility(createExecutionTypeVisibility(
                        LayoutConfig.EXECUTION_TYPE_AUTOMATIC
                )));

        layout
                .findChild(ManualContent.GROUP_ID, GroupLayoutElement.class)
                .ifPresent(group -> group.setVisibility(createExecutionTypeVisibility(
                        LayoutConfig.EXECUTION_TYPE_MANUAL
                )));

        layout
                .findChild(ManualContent.ASSIGNMENT_FIELD_ID, AssignmentContextInputElement.class)
                .ifPresent(assignment -> {
                    assignment.setAllowedTypes(List.of(
                            AssignmentContextInputElement.ALLOWED_TYPE_ORG_UNIT,
                            AssignmentContextInputElement.ALLOWED_TYPE_TEAM,
                            AssignmentContextInputElement.ALLOWED_TYPE_USER
                    ));
                    assignment.setProcessAccessConstraint(new DomainAndUserSelectProcessAccessConstraint()
                            .setProcessId(processId)
                            .setProcessVersion(processVersion)
                            .setRequiredPermissions(List.of(ProcessPermissionProvider.PROCESS_INSTANCE_EDIT_TASK)));
                });
    }

    public static boolean isAutomatic(@Nullable final LayoutConfig config) {
        if (config == null) {
            return false;
        }
        var executionType = StringUtils.toNullableTrimmedString(config.executionType);
        return LayoutConfig.EXECUTION_TYPE_AUTOMATIC.equals(executionType);
    }

    public static boolean isManual(@Nullable final LayoutConfig config) {
        if (config == null) {
            return false;
        }
        var executionType = StringUtils.toNullableTrimmedString(config.executionType);
        return LayoutConfig.EXECUTION_TYPE_MANUAL.equals(executionType);
    }

    /** The Personenkreis of the staff task, which only exists when the message is reviewed manually. */
    @Nonnull
    public static Optional<AssignmentContextInputElementValue> manualAssignmentContext(@Nullable final LayoutConfig config) {
        return isManual(config) && config.manualContent != null
                ? Optional.ofNullable(config.manualContent.assignmentContext)
                : Optional.empty();
    }

    @Nullable
    public static VDepartmentShadowedEntity resolveSignatureDepartment(
            @Nullable final LayoutConfig config,
            @Nonnull final VDepartmentShadowedService departmentService
    ) throws ProcessNodeExecutionExceptionInvalidConfiguration {
        if (config == null) {
            return null;
        }

        Integer departmentId;
        if (isAutomatic(config)) {
            departmentId = config.automaticContent == null ? null : config.automaticContent.signatureDepartmentId;
        } else {
            departmentId = config.manualContent == null ? null : config.manualContent.signatureDepartmentId;
        }

        if (departmentId == null) {
            return null;
        }

        return departmentService
                .retrieve(departmentId)
                .orElseThrow(() -> new ProcessNodeExecutionExceptionInvalidConfiguration(
                        "Die Organisationseinheit %d für die E-Mail-Signatur wurde nicht gefunden.",
                        departmentId
                ));
    }

    @Nonnull
    private static ElementVisibilityFunctions createExecutionTypeVisibility(@Nonnull String executionType) {
        return ElementVisibilityFunctions
                .of(NoCodeExpression.of(
                        NoCodeEqualsOperator.OPERATOR_ID,
                        new NoCodeReference(LayoutConfig.EXECUTION_TYPE_FIELD_ID),
                        new NoCodeStaticValue(executionType)
                ))
                .recalculateReferencedIds();
    }

    public static final String GROUP_ID = "semi_automatic_message_config";

    @LayoutElementPOJOBinding(id = GROUP_ID, type = ElementType.GroupLayout)
    public static class LayoutConfig {
        public static final String EXECUTION_TYPE_FIELD_ID = "execution_type";
        public static final String SIGNATURE_DEPARTMENT_FIELD_ID_1 = "signature_department_id_1";
        public static final String SIGNATURE_DEPARTMENT_FIELD_ID_2 = "signature_department_id_2";
        public static final String EXECUTION_TYPE_AUTOMATIC = "automatic";
        public static final String EXECUTION_TYPE_MANUAL = "manual";

        /**
         * Dispatch mode. Only {@link #EXECUTION_TYPE_AUTOMATIC} and {@link #EXECUTION_TYPE_MANUAL} are accepted;
         * missing or unknown values fail execution.
         */
        @InputElementPOJOBinding(
                id = EXECUTION_TYPE_FIELD_ID,
                type = ElementType.Select,
                properties = {
                        @ElementPOJOBindingProperty(key = "presentation", strValue = "radio"),
                        @ElementPOJOBindingProperty(key = "label", strValue = "Nachrichtenversand"),
                        @ElementPOJOBindingProperty(key = "hint", strValue = "Beim automatischen Versand wird die vorbereitete Nachricht ohne manuelle Bearbeitung versendet. Andernfalls erhält eine zuständige Person eine Mitarbeitendenaufgabe, prüft Betreff und Nachricht und kann sie vor dem Versand ändern."),
                        @ElementPOJOBindingProperty(key = "required", boolValue = true)
                }
        )
        public String executionType;

        /**
         * Configuration used only for automatic dispatch.
         */
        public AutomaticContent automaticContent;

        /**
         * Configuration used only when a staff member edits and dispatches the message.
         */
        public ManualContent manualContent;
    }

    /**
     * Message templates used for automatic dispatch.
     */
    @LayoutElementPOJOBinding(id = AutomaticContent.GROUP_ID, type = ElementType.GroupLayout)
    public static class AutomaticContent {
        public static final String GROUP_ID = "automatic_group";
        public static final String SUBJECT_FIELD_ID = "automatic_subject";
        public static final String CONTENT_FIELD_ID = "automatic_content";

        /**
         * Subject template rendered against the process data immediately before dispatch.
         */
        @InputElementPOJOBinding(
                id = SUBJECT_FIELD_ID,
                type = ElementType.Text,
                dynamicText = true,
                dynamicTextFormat = TemplateOutputFormat.SingleLineText,
                allowedInputModes = {
                        InputMode.Literal,
                        InputMode.Variable,
                        InputMode.NoCode,
                        InputMode.LowCode
                },
                properties = {
                        @ElementPOJOBindingProperty(key = "label", strValue = "Betreff der Nachricht"),
                        @ElementPOJOBindingProperty(key = "hint", strValue = "Formulieren Sie den Betreff der Nachricht. Angaben aus dem Vorgang können über Variablen eingefügt werden."),
                        @ElementPOJOBindingProperty(key = "required", boolValue = true)
                }
        )
        public String subject;

        /**
         * Rich-text template rendered against the process data immediately before dispatch.
         */
        @InputElementPOJOBinding(
                id = CONTENT_FIELD_ID,
                type = ElementType.RichTextInput,
                dynamicText = true,
                allowedInputModes = {
                        InputMode.Literal,
                        InputMode.Variable,
                        InputMode.NoCode,
                        InputMode.LowCode
                },
                properties = {
                        @ElementPOJOBindingProperty(key = "label", strValue = "Nachricht"),
                        @ElementPOJOBindingProperty(key = "hint", strValue = "Formulieren Sie die Nachricht. Angaben aus dem Vorgang können über Variablen eingefügt werden."),
                        @ElementPOJOBindingProperty(key = "required", boolValue = true)
                }
        )
        public String content;

        @InputElementPOJOBinding(
                id = LayoutConfig.SIGNATURE_DEPARTMENT_FIELD_ID_1,
                type = ElementType.DepartmentSelectInput,
                allowedInputModes = InputMode.Literal,
                properties = {
                        @ElementPOJOBindingProperty(key = "label", strValue = "Organisationseinheit für die Signatur"),
                        @ElementPOJOBindingProperty(key = "hint", strValue = "Wählen Sie die Organisationseinheit, deren Standard-E-Mail-Signatur beim Versand per E-Mail ergänzt wird."),
                        @ElementPOJOBindingProperty(key = "placeholder", strValue = "Keine Organisationseinheit ausgewählt"),
                        @ElementPOJOBindingProperty(key = "dialogTitle", strValue = "Organisationseinheit für die Signatur auswählen")
                }
        )
        public Integer signatureDepartmentId;
    }

    /**
     * Message templates and assignment used for staff-assisted dispatch.
     */
    @LayoutElementPOJOBinding(id = ManualContent.GROUP_ID, type = ElementType.GroupLayout)
    public static class ManualContent {
        public static final String GROUP_ID = "manual_group";
        public static final String SUBJECT_FIELD_ID = "manual_subject";
        public static final String CONTENT_FIELD_ID = "manual_content";
        public static final String ASSIGNMENT_FIELD_ID = "manual_assignment";

        /**
         * Required subject template rendered once to initialize the editable staff task.
         */
        @InputElementPOJOBinding(
                id = SUBJECT_FIELD_ID,
                type = ElementType.Text,
                dynamicText = true,
                dynamicTextFormat = TemplateOutputFormat.SingleLineText,
                allowedInputModes = {
                        InputMode.Literal,
                        InputMode.Variable,
                        InputMode.NoCode,
                        InputMode.LowCode
                },
                properties = {
                        @ElementPOJOBindingProperty(key = "label", strValue = "Vorbelegter Betreff"),
                        @ElementPOJOBindingProperty(key = "hint", strValue = "Dieser Betreff wird in der Mitarbeitendenaufgabe vorbereitet und kann dort geändert werden. Angaben aus dem Vorgang können über Variablen eingefügt werden."),
                        @ElementPOJOBindingProperty(key = "required", boolValue = true)
                }
        )
        public String subject;

        /**
         * Required rich-text template rendered once to initialize the editable staff task.
         */
        @InputElementPOJOBinding(
                id = CONTENT_FIELD_ID,
                type = ElementType.RichTextInput,
                dynamicText = true,
                allowedInputModes = {
                        InputMode.Literal,
                        InputMode.Variable,
                        InputMode.NoCode,
                        InputMode.LowCode
                },
                properties = {
                        @ElementPOJOBindingProperty(key = "label", strValue = "Vorbelegte Nachricht"),
                        @ElementPOJOBindingProperty(key = "hint", strValue = "Diese Nachricht wird in der Mitarbeitendenaufgabe vorbereitet und kann dort geändert werden. Angaben aus dem Vorgang können über Variablen eingefügt werden."),
                        @ElementPOJOBindingProperty(key = "required", boolValue = true)
                }
        )
        public String content;

        @InputElementPOJOBinding(
                id = LayoutConfig.SIGNATURE_DEPARTMENT_FIELD_ID_2,
                type = ElementType.DepartmentSelectInput,
                allowedInputModes = InputMode.Literal,
                properties = {
                        @ElementPOJOBindingProperty(key = "label", strValue = "Organisationseinheit für die Signatur"),
                        @ElementPOJOBindingProperty(key = "hint", strValue = "Wählen Sie die Organisationseinheit, deren Standard-E-Mail-Signatur beim Versand per E-Mail ergänzt wird."),
                        @ElementPOJOBindingProperty(key = "placeholder", strValue = "Keine Organisationseinheit ausgewählt"),
                        @ElementPOJOBindingProperty(key = "dialogTitle", strValue = "Organisationseinheit für die Signatur auswählen")
                }
        )
        public Integer signatureDepartmentId;

        /**
         * Staff assignment context used when the node enters manual mode; null or unresolved values fail assignment.
         */
        @InputElementPOJOBinding(id = ASSIGNMENT_FIELD_ID, type = ElementType.AssignmentContext, properties = {
                @ElementPOJOBindingProperty(key = "label", strValue = "Verantwortlicher Personenkreis"),
                @ElementPOJOBindingProperty(key = "text", strValue = "Wählen Sie Organisationseinheiten, Teams oder Mitarbeiter:innen aus. Prosuna weist die Aufgabe einer berechtigten Person aus diesem Personenkreis zu."),
                @ElementPOJOBindingProperty(key = "placeholder", strValue = "Organisationseinheit, Team oder Mitarbeiter:in suchen"),
                @ElementPOJOBindingProperty(key = "required", boolValue = true)
        })
        public AssignmentContextInputElementValue assignmentContext;
    }
}
