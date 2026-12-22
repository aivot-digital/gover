package de.aivot.prosuna.backend.plugins.core.v1.nodes.actions;

import com.fasterxml.jackson.annotation.JsonIgnore;
import de.aivot.prosuna.backend.communication.models.CommunicationMessage;
import de.aivot.prosuna.backend.communication.models.CommunicationMessageCallToAction;
import de.aivot.prosuna.backend.communication.utils.EmailAddressUtils;
import de.aivot.prosuna.backend.department.services.VDepartmentShadowedService;
import de.aivot.prosuna.backend.elements.annotations.ElementPOJOBindingProperty;
import de.aivot.prosuna.backend.elements.annotations.InputElementPOJOBinding;
import de.aivot.prosuna.backend.elements.annotations.LayoutElementPOJOBinding;
import de.aivot.prosuna.backend.elements.exceptions.ElementDataConversionException;
import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.ComputedElementState;
import de.aivot.prosuna.backend.elements.models.DerivedRuntimeElementData;
import de.aivot.prosuna.backend.elements.models.ElementDerivationOptions;
import de.aivot.prosuna.backend.elements.models.elements.ElementValueFunctions;
import de.aivot.prosuna.backend.elements.models.elements.ElementVisibilityFunctions;
import de.aivot.prosuna.backend.elements.models.elements.form.content.AlertContentElement;
import de.aivot.prosuna.backend.elements.models.elements.form.content.HeadlineContentElement;
import de.aivot.prosuna.backend.elements.models.elements.form.content.RichTextContentElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.AssignmentContextInputElementValue;
import de.aivot.prosuna.backend.elements.models.elements.form.input.FileUploadInputElementItem;
import de.aivot.prosuna.backend.elements.models.elements.form.input.IdentityConfigElementOption;
import de.aivot.prosuna.backend.elements.models.elements.form.input.IdentityConfigElementSlot;
import de.aivot.prosuna.backend.elements.models.elements.form.input.SelectInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.SelectInputElementOption;
import de.aivot.prosuna.backend.elements.models.elements.form.input.RichTextInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.TextInputElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.ConfigLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.GroupLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.ReplicatingContainerLayoutElementValue;
import de.aivot.prosuna.backend.elements.services.AuthoredInputValueService;
import de.aivot.prosuna.backend.elements.uiPresets.SemiAutomaticMessageConfig;
import de.aivot.prosuna.backend.elements.utils.ElementPOJOMapper;
import de.aivot.prosuna.backend.elements.enums.InputMode;
import de.aivot.prosuna.backend.elements.enums.ValueFunctionType;
import de.aivot.prosuna.backend.enums.ElementType;
import de.aivot.prosuna.backend.enums.AlertType;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.markdown.utils.MarkdownRenderer;
import de.aivot.prosuna.backend.models.config.ProsunaConfig;
import de.aivot.prosuna.backend.plugins.core.CorePlugin;
import de.aivot.prosuna.backend.plugins.core.v1.operators.common.NoCodeEqualsOperator;
import de.aivot.prosuna.backend.nocode.models.NoCodeExpression;
import de.aivot.prosuna.backend.nocode.models.NoCodeReference;
import de.aivot.prosuna.backend.nocode.models.NoCodeStaticValue;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceAttachmentEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceTaskEntity;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.process.enums.ProcessNodeExecutionLogLevel;
import de.aivot.prosuna.backend.process.enums.ProcessNodeExecutionType;
import de.aivot.prosuna.backend.process.enums.ProcessNodeType;
import de.aivot.prosuna.backend.process.enums.ProcessTaskStatus;
import de.aivot.prosuna.backend.process.exceptions.*;
import de.aivot.prosuna.backend.process.filters.ProcessInstanceAttachmentFilter;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionSummaryContext;
import de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown;
import de.aivot.prosuna.backend.process.models.*;
import de.aivot.prosuna.backend.process.models.executionResult.*;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeDefinitionConfigurationLayoutContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeConfigurationValidationContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionContextUICustomer;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionContextUIStaff;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionInitContext;
import de.aivot.prosuna.backend.process.permissions.ProcessPermissionProvider;
import de.aivot.prosuna.backend.process.services.AssignmentContextAssigneeResolverService;
import de.aivot.prosuna.backend.process.services.FileUploadMultipartInputService;
import de.aivot.prosuna.backend.process.services.ProcessInstanceAttachmentService;
import de.aivot.prosuna.backend.submission.services.ElementDataTransformService;
import de.aivot.prosuna.backend.user.entities.UserEntity;
import de.aivot.prosuna.backend.utils.StringUtils;
import de.aivot.prosuna.backend.process.utils.ProcessHistoryLabels;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.*;
import java.util.regex.Pattern;

import static de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown.section;

@Component
public class FormRequestActionNodeV1 implements ProcessNodeDefinition<FormRequestActionNodeV1.NodeConfig> {
    private static final ProcessNodeDeadlineDefinition MESSAGE_DISPATCH_DEADLINE = MessageDispatchDeadline.DEFINITION;
    private static final ProcessNodeDeadlineDefinition FORM_SUBMISSION_DEADLINE = new ProcessNodeDeadlineDefinition(
            "formSubmission", "Übermittlung der Angaben",
            "Zeit ab Versand der Nachricht, innerhalb derer die angeforderten Angaben übermittelt werden sollen.",
            new ProcessNodePort("form_submission_overdue", "Übermittlungsfrist überschritten",
                    "Der Vorgang wird hier fortgesetzt, wenn die Übermittlungsfrist überschritten und die Aufgabe automatisch beendet wurde."));

    public static final String NODE_KEY = "form_request";
    private static final String RECIPIENT_MODE_EXISTING = "existing";
    private static final String RECIPIENT_MODE_NEW = "new";
    private static final Pattern NEW_IDENTITY_ID_PATTERN = Pattern.compile("^[a-zA-Z0-9_]{1,32}$");

    private static final String PORT_SUBMITTED = "submitted";

    private static final String OUTPUT_RECIPIENT_IDENTITY_ID = "recipientIdentityId";
    private static final String OUTPUT_PAYLOAD = "payload";
    private static final String OUTPUT_UNMAPPED = "unmapped";
    private static final String OUTPUT_ATTACHMENTS = "attachments";
    private static final String OUTPUT_STARTED = "started";
    private static final String OUTPUT_ATTACHMENTS_TYPE_DEFINITION =
            "Array<{ key: string; fileName: string; originalFileName: string; group: string | null; " +
                    "storageProviderId: number; storagePathFromRoot: string; }>";

    private static final String STAFF_TASK_ROOT_ID = "root";
    private static final String STAFF_TASK_SUBJECT_FIELD_ID = "subject";
    private static final String STAFF_TASK_CONTENT_FIELD_ID = "body";
    private static final String STAFF_TASK_RECIPIENT_EMAIL_FIELD_ID = "recipientEmailAddress";
    private static final String STAFF_TASK_SEND_EVENT = "send";
    private static final String CUSTOMER_TASK_SUBMIT_EVENT = "submit";

    private final AssignmentContextAssigneeResolverService assignmentContextAssigneeResolverService;
    private final ProsunaConfig prosunaConfig;
    private final ElementDataTransformService elementDataTransformService;
    private final AuthoredInputValueService authoredInputValueService;
    private final ProcessInstanceAttachmentService processInstanceAttachmentService;
    private final VDepartmentShadowedService vDepartmentShadowedService;

    public FormRequestActionNodeV1(AssignmentContextAssigneeResolverService assignmentContextAssigneeResolverService,
                                   ProsunaConfig prosunaConfig,
                                   ElementDataTransformService elementDataTransformService,
                                   AuthoredInputValueService authoredInputValueService,
                                   ProcessInstanceAttachmentService processInstanceAttachmentService,
                                   VDepartmentShadowedService vDepartmentShadowedService) {
        this.assignmentContextAssigneeResolverService = assignmentContextAssigneeResolverService;
        this.prosunaConfig = prosunaConfig;
        this.elementDataTransformService = elementDataTransformService;
        this.authoredInputValueService = authoredInputValueService;
        this.processInstanceAttachmentService = processInstanceAttachmentService;
        this.vDepartmentShadowedService = vDepartmentShadowedService;
    }

    @Nonnull
    @Override
    public String generateExecutionSummary(@Nonnull ProcessNodeExecutionSummaryContext<FormRequestActionNodeV1.NodeConfig> context) {
        var summary = new ExecutionSummaryMarkdown(context);
        var recipient = summary.identity(summary.data(OUTPUT_RECIPIENT_IDENTITY_ID));
        return "Die Nachricht mit dem Formularlink wurde" + summary.at(summary.metadata(ExecutionSummaryMarkdown.SENT_AT))
                + summary.delivery() + " versendet."
                + " Die angeforderten Angaben wurden" + summary.eventAt("started") + " durch " + recipient + " übermittelt.";
    }

    @Nonnull
    @Override
    public String getComponentKey() {
        return NODE_KEY;
    }

    @Nonnull
    @Override
    public String getComponentVersion() {
        return "1.0.0";
    }

    @Nonnull
    @Override
    public String getParentPluginKey() {
        return CorePlugin.PLUGIN_KEY;
    }

    @Nonnull
    @Override
    public ProcessNodeType getType() {
        return ProcessNodeType.Action;
    }

    @Nonnull
    @Override
    public ProcessNodeExecutionType[] getExecutionTypes() {
        return new ProcessNodeExecutionType[]{
                ProcessNodeExecutionType.Automatic,
                ProcessNodeExecutionType.SemiAutomatic
        };
    }

    @Nonnull
    @Override
    public String getName() {
        return "Angaben anfordern";
    }

    @Nonnull
    @Override
    public String getAbstract() {
        return "Fordert Angaben von Beteiligten über ein Formular an und wartet auf deren Übermittlung.";
    }

    @Nonnull
    @Override
    public String getDescription() {
        return """
                # Wofür verwenden Sie dieses Prozesselement?

                Fordern Sie weitere Angaben oder Nachweise von Beteiligten für einen bestehenden Vorgang an. Die empfangende Person oder Organisation erhält eine Nachricht mit einem Link zum Formular. Der Vorgang wartet anschließend auf die Übermittlung.

                # Was richten Sie ein?

                Wählen Sie eine **„Vorhandene Identität“** des Vorgangs oder laden Sie eine **„Neue Person oder Organisation“** per E-Mail ein.

                Für neue Beteiligte hinterlegen Sie die **„E-Mail-Adresse für die Einladung“** und konfigurieren genau eine **„Erforderliche Identität“**. Legen Sie fest, wie diese beim Aufrufen der Aufgabe angegeben werden kann.

                Gestalten Sie unter **„Formular“** die benötigten Felder und Hinweise. Vorhandene Vorgangsdaten können über die Datenschlüssel der Felder vorbelegt werden.

                Richten Sie Betreff und Nachricht ein. Entscheiden Sie unter **„Nachrichtenversand“**, ob Prosuna die Nachricht automatisch versendet oder eine zuständige Person sie vorher in einer Mitarbeitendenaufgabe prüft und bearbeitet. Der Link zum Formular wird automatisch ergänzt.

                Optional legen Sie Fristen für den Nachrichtenversand und die anschließende Übermittlung fest. Die Versandfrist steht nur bei manueller Vorbereitung zur Verfügung.

                # Was passiert bei der Ausführung?

                Beim automatischen Versand wird die Nachricht aus den konfigurierten Angaben erstellt und versendet.

                Bei manueller Vorbereitung weist Prosuna die Mitarbeitendenaufgabe einer berechtigten Person aus dem konfigurierten Personenkreis zu. Diese prüft Betreff und Nachricht, ändert sie bei Bedarf und wählt **„Nachricht versenden“**.

                Eine vorhandene Identität wird über ihren hinterlegten Zustellweg benachrichtigt. Bei neuen Beteiligten geht die Einladung zunächst an die konfigurierte E-Mail-Adresse. Vor der Bearbeitung wird die erforderliche Identität angegeben.

                Danach können die Beteiligten das Formular ausfüllen und **„Angaben übermitteln“** wählen. Nach erfolgreicher Übermittlung folgt der Vorgang dem Ausgang **„Angaben übermittelt“**.

                # Welches Ergebnis steht danach bereit?

                Angaben aus Feldern mit Datenschlüssel werden in die Vorgangsdaten übernommen.

                In den Elementdaten stehen zusätzlich die Formulardaten mit Datenschlüssel, Feldwerte nach Element-ID, übermittelte Anlagen, die empfangende Identität und der Übermittlungszeitpunkt bereit. Über die Datenzuordnung können Sie einzelne Ergebnisse zusätzlich in den Vorgangsdaten bereitstellen.

                Im Vorgangsverlauf werden die Versandvorbereitung, der Versand und die Übergabe an Beteiligte sowie die Übermittlung festgehalten. Nach erfolgreicher Übermittlung nennt die Zusammenfassung auch den Versandzeitpunkt und, soweit verfügbar, den Zustellweg.

                # Wie sieht ein Beispiel aus?

                Für eine Veranstaltungsanmeldung fehlt ein Nachweis. Wählen Sie die Identität der anmeldenden Person und erstellen Sie ein Formular mit einem Uploadfeld sowie einem Feld für ergänzende Hinweise.

                Lassen Sie die zuständige Person die Nachricht vor dem Versand prüfen. Verbinden Sie **„Angaben übermittelt“** mit dem nächsten Bearbeitungsschritt. Sobald die Person den Nachweis und ihre Hinweise übermittelt hat, wird der Vorgang dort fortgesetzt.

                # Was ist zu beachten?

                Die E-Mail-Adresse für die Einladung dient der Zustellung der Nachricht. Sie wird nicht automatisch als Identität des Vorgangs übernommen. Die Beteiligten geben die konfigurierte Identität beim Aufrufen der Aufgabe gesondert an. Je nach Einstellung erfolgt dies über einen Identitätsanbieter oder durch direkte E-Mail-Eingabe.

                Ist die unter dem konfigurierten Schlüssel erwartete Identität bereits im Vorgang vorhanden, wird sie erneut verwendet. Dann erfolgt der Versand über ihren hinterlegten Zustellweg. Bei einer an ein Anbieterkonto gebundenen Identität ist für die Bearbeitung die Anmeldung mit dem passenden Konto erforderlich.

                Versand und Übermittlung haben getrennte Fristen. Ohne automatische Beendigung wird eine Überschreitung angezeigt und die Aufgabe bleibt bearbeitbar. Mit **„Aufgabe bei Fristüberschreitung beenden“** endet der Schritt und der Vorgang folgt dem zugehörigen Fristausgang. Ein Fristablauf gilt nicht als Übermittlung der angeforderten Angaben.

                Das Element fordert die von Ihnen gestalteten Angaben an. Es erstellt nicht automatisch ein Korrekturformular aus dem Ergebnis einer vorherigen Datenprüfung. Nach erfolgreicher Übermittlung zeigt der Link eine Bestätigung; eine erneute Einsicht in die Formularangaben wird darüber nicht angeboten.
                """;
    }

    @Nonnull
    @Override
    public Class<NodeConfig> getNodeConfigurationClass() {
        return NodeConfig.class;
    }

    @Nonnull
    @Override
    public AuthoredElementValues getInitialConfiguration() {
        return new AuthoredElementValues().putLiteral(NodeConfig.RECIPIENT_MODE_FIELD_ID, RECIPIENT_MODE_EXISTING);
    }

    @Nonnull
    @Override
    @JsonIgnore
    public ConfigLayoutElement getConfigurationLayout(@Nonnull ProcessNodeDefinitionConfigurationLayoutContext context) throws ResponseException {
        ConfigLayoutElement layout;
        try {
            layout = ElementPOJOMapper
                    .createFromPOJO(NodeConfig.class);
        } catch (ElementDataConversionException e) {
            throw ResponseException.internalServerError(e, "Die Konfiguration des Prozesselements konnte nicht geladen werden.");
        }

        layout.findChild(NodeConfig.RECIPIENT_MODE_FIELD_ID, SelectInputElement.class)
                .ifPresent(field -> {
                    field.setOptions(List.of(
                            SelectInputElementOption.of(RECIPIENT_MODE_EXISTING, "Vorhandene Identität"),
                            SelectInputElementOption.of(RECIPIENT_MODE_NEW, "Neue Person oder Organisation")
                    ));
                    field.setValue(new ElementValueFunctions()
                            .setType(ValueFunctionType.NoCode)
                            .setNoCode(NoCodeStaticValue.of(RECIPIENT_MODE_EXISTING)));
                });
        layout.findChild(NodeConfig.RECIPIENT_IDENTITY_ID_FIELD_ID, de.aivot.prosuna.backend.elements.models.elements.form.input.ProcessIdentityIdInputElement.class)
                .ifPresent(field -> field.setVisibility(recipientModeVisibility(RECIPIENT_MODE_EXISTING)));
        layout.findChild(NodeConfig.NEW_IDENTITIES_FIELD_ID, de.aivot.prosuna.backend.elements.models.elements.form.input.IdentityConfigElement.class)
                .ifPresent(field -> field.setVisibility(recipientModeVisibility(RECIPIENT_MODE_NEW)));
        layout.findChild(NodeConfig.RECIPIENT_EMAIL_ADDRESS_FIELD_ID, TextInputElement.class)
                .ifPresent(field -> {
                    field.setVisibility(recipientModeVisibility(RECIPIENT_MODE_NEW));
                    field.setMaxCharacters(254);
                    // validateConfiguration uses the transport rules, including local and internationalized domains.
                    // An additional Internet-only regex here would reject valid recipients before that check runs.
                });

        layout.findChild(SemiAutomaticMessageConfig.GROUP_ID, GroupLayoutElement.class)
                .ifPresent(group -> {
                    SemiAutomaticMessageConfig.initConfigurationLayout(
                            group,
                            context.thisNode().getProcessId(),
                            context.thisNode().getProcessVersion()
                    );
                    group.findChild(SemiAutomaticMessageConfig.AutomaticContent.CONTENT_FIELD_ID, RichTextInputElement.class)
                            .ifPresent(field -> field.setHint("Beschreiben Sie, welche Angaben benötigt werden. Der Link zum Formular wird automatisch ergänzt."));
                    group.findChild(SemiAutomaticMessageConfig.ManualContent.CONTENT_FIELD_ID, RichTextInputElement.class)
                            .ifPresent(field -> field.setHint("Beschreiben Sie, welche Angaben benötigt werden. Der Link zum Formular wird automatisch ergänzt."));
                });

        return layout;
    }

    @Nonnull
    @Override
    public List<ProcessNodeDeadlineDefinition> getDeadlines(@Nonnull NodeConfig configuration) {
        return SemiAutomaticMessageConfig.isManual(configuration.messageConfig)
                ? List.of(MESSAGE_DISPATCH_DEADLINE, FORM_SUBMISSION_DEADLINE) : List.of(FORM_SUBMISSION_DEADLINE);
    }

    @Nonnull
    @Override
    public Optional<AssignmentContextInputElementValue> getTaskAssignmentContext(@Nonnull NodeConfig configuration) {
        return SemiAutomaticMessageConfig.manualAssignmentContext(configuration.messageConfig);
    }

    @Nonnull
    @Override
    public List<ProcessNodePort> getPorts(@Nonnull NodeConfig configuration) {
        return List.of(
                new ProcessNodePort(
                        PORT_SUBMITTED,
                        "Angaben übermittelt",
                        "Der Vorgang wird fortgesetzt, nachdem die Angaben erfolgreich übermittelt wurden."
                )
        );
    }

    @Nonnull
    @Override
    public List<ProcessNodeOutput> getOutputs() {
        return List.of(
                new ProcessNodeOutput(
                        OUTPUT_RECIPIENT_IDENTITY_ID,
                        "Empfangende Identität",
                        "Die Kennung der Identität, unter der die angeforderten Angaben übermittelt wurden.",
                        "string"
                ),
                new ProcessNodeOutput(
                        OUTPUT_PAYLOAD,
                        "Formulardaten mit Datenschlüssel",
                        "Die übermittelten Angaben aus Formularfeldern mit Datenschlüssel, aufgebaut nach diesen Datenschlüsseln.",
                        "Record<string, unknown>"
                ),
                new ProcessNodeOutput(
                        OUTPUT_UNMAPPED,
                        "Feldwerte nach Element-ID",
                        "Die übermittelten Feldwerte unter ihrer jeweiligen Element-ID. Ein Datenschlüssel ist dafür nicht erforderlich.",
                        "Record<string, unknown>"
                ),
                new ProcessNodeOutput(
                        OUTPUT_ATTACHMENTS,
                        "Übermittelte Anlagen",
                        "Die mit den endgültigen Formularangaben übermittelten Anlagen dieser Aufgabe.",
                        OUTPUT_ATTACHMENTS_TYPE_DEFINITION
                ),
                new ProcessNodeOutput(
                        OUTPUT_STARTED,
                        "Übermittelt am",
                        "Der Zeitpunkt, zu dem die angeforderten Angaben übermittelt wurden.",
                        "string"
                )
        );
    }

    @Nullable
    @Override
    public Map<String, List<String>> validateConfiguration(
            @Nonnull ProcessNodeConfigurationValidationContext<NodeConfig> context
    ) {
        var configuration = context.configuration();
        var errors = new LinkedHashMap<String, List<String>>();
        var mode = StringUtils.toNullableTrimmedString(configuration.recipientMode);
        if (mode != null && !RECIPIENT_MODE_EXISTING.equals(mode) && !RECIPIENT_MODE_NEW.equals(mode)) {
            errors.put(NodeConfig.RECIPIENT_MODE_FIELD_ID, List.of("Wählen Sie eine vorhandene Identität oder eine neue Person oder Organisation aus."));
        }
        if (!RECIPIENT_MODE_NEW.equals(mode)) {
            return errors.isEmpty() ? null : errors;
        }

        var identities = configuration.newIdentities;
        if (identities == null || identities.size() != 1 || identities.getFirst() == null) {
            errors.put(NodeConfig.NEW_IDENTITIES_FIELD_ID, List.of("Konfigurieren Sie genau eine verpflichtende Identität für die eingeladenen Beteiligten."));
        } else {
            var slot = identities.getFirst();
            if (!isValidNewIdentityId(slot.getId()) || StringUtils.isNullOrEmpty(slot.getTitle())
                    || Boolean.TRUE.equals(slot.getIsOptional())) {
                errors.put(NodeConfig.NEW_IDENTITIES_FIELD_ID, List.of("Vergeben Sie einen Schlüssel mit 1 bis 32 Zeichen aus A–Z, a–z, 0–9 und Unterstrichen sowie einen Titel. Die Identität muss verpflichtend sein."));
            }
        }

        if (!context.isDeferred(NodeConfig.RECIPIENT_EMAIL_ADDRESS_FIELD_ID)
                && !EmailAddressUtils.isValidTransportAddress(configuration.recipientEmailAddress)) {
            errors.put(NodeConfig.RECIPIENT_EMAIL_ADDRESS_FIELD_ID, List.of("Geben Sie eine gültige E-Mail-Adresse für die Einladung an."));
        }
        return errors.isEmpty() ? null : errors;
    }

    @Nonnull
    @Override
    public ProcessNodeDefinitionMetadata getMetadata(@Nonnull ProcessNodeEntity processNodeEntity,
                                                     @Nonnull NodeConfig configuration,
                                                     @Nonnull ProcessNodeDefinitionMetadata previousMetadata) {
        var metadata = ProcessNodeDefinitionMetadata
                .reuse(previousMetadata)
                .withLayout(configuration.uiDefinition, processNodeEntity, NodeConfig.UI_DEFINITION_FIELD_ID);

        if (!RECIPIENT_MODE_NEW.equals(configuration.recipientMode)
                || configuration.newIdentities == null
                || configuration.newIdentities.size() != 1) {
            return metadata;
        }
        var identity = configuration.newIdentities.getFirst();
        if (identity == null || !isValidNewIdentityId(identity.getId()) || StringUtils.isNullOrEmpty(identity.getTitle())) {
            return metadata;
        }
        return metadata.addForwardedIdentity(
                identity.getId(),
                identity.getTitle().trim(),
                identity.getDescription(),
                Optional.ofNullable(identity.getOptions()).orElse(List.of()).stream()
                        .filter(Objects::nonNull)
                        .map(IdentityConfigElementOption::getIdentityProviderKey)
                        .filter(Objects::nonNull)
                        .distinct()
                        .toList(),
                processNodeEntity
        );
    }

    @Override
    public ProcessNodeExecutionResult init(@Nonnull ProcessNodeExecutionInitContext<NodeConfig> context) throws ProcessNodeExecutionException {
        var configuration = context.getConfigurationOfExecutingNode();
        if (RECIPIENT_MODE_NEW.equals(requireRecipientMode(configuration.recipientMode))) {
            requireNewRecipientConfiguration(configuration, context.getThisProcessInstance());
        }

        if (SemiAutomaticMessageConfig.isAutomatic(configuration.messageConfig)) {
            return initAutomatic(context, configuration);
        }
        if (SemiAutomaticMessageConfig.isManual(configuration.messageConfig)) {
            return initManual(context, configuration);
        }

        var executionType = configuration.messageConfig == null
                ? null
                : StringUtils.toNullableTrimmedString(configuration.messageConfig.executionType);
        throw new ProcessNodeExecutionExceptionInvalidConfiguration(
                "Wählen Sie aus, ob die Nachricht automatisch oder nach manueller Bearbeitung versendet werden soll. Konfigurierter Wert: %s.",
                StringUtils.quote(executionType)
        );
    }

    @Nonnull
    private ProcessNodeExecutionResult initAutomatic(
            @Nonnull ProcessNodeExecutionInitContext<NodeConfig> context,
            @Nonnull NodeConfig configuration
    ) throws ProcessNodeExecutionException {
        var automaticContent = requireAutomaticContent(configuration);
        var subject = automaticContent.subject.trim();
        var content = automaticContent.content.trim();

        var result = createCustomerAssignmentResult(
                context.getThisProcessInstance(),
                context.getThisTask(),
                configuration,
                subject,
                content
        );
        logDispatchRequested(
                context.getLogger(),
                context.getThisProcessInstance(),
                configuration,
                result.getCommunicationRequest(),
                null
        );
        return result;
    }

    @Nonnull
    private ProcessNodeExecutionResult initManual(
            @Nonnull ProcessNodeExecutionInitContext<NodeConfig> context,
            @Nonnull NodeConfig configuration
    ) throws ProcessNodeExecutionException {
        var manualContent = requireManualContent(configuration);

        var assigneeUserId = assignmentContextAssigneeResolverService
                .resolveAssignee(
                        context.getThisNode().getProcessId(),
                        context.getThisNode().getProcessVersion(),
                        context.getThisProcessInstance().getId(),
                        context.getThisNode().getId(),
                        context.getThisTask().getId(),
                        context.getThisTask().getPreviousProcessInstanceTaskId(),
                        context.getThisProcessInstance().getAssignedUserId(),
                        manualContent.assignmentContext,
                        List.of(ProcessPermissionProvider.PROCESS_INSTANCE_EDIT_TASK)
                )
                .orElseThrow(() -> new ProcessNodeExecutionExceptionInvalidAssignment(
                        "Für %s konnte keine zuständige Person ermittelt werden. Prüfen Sie den Personenkreis und die Berechtigungen zum Bearbeiten der Aufgabe.",
                        StringUtils.quote(context.getThisNode().resolveName(this))
                ));

        var runtimeData = new LinkedHashMap<>(context.getThisTask().getRuntimeData());

        return ProcessNodeExecutionResultTaskAssigned
                .of(assigneeUserId)
                .setNewDeadlineKey(MESSAGE_DISPATCH_DEADLINE.key())
                .setRuntimeData(runtimeData)
                .setProcessData(context.getCurrentProcessExecutionData().getProcessData());
    }

    @Nonnull
    @Override
    public ProcessNodeStaffView getStaffTaskView(
            @Nonnull ProcessNodeExecutionContextUIStaff<NodeConfig> context
    ) throws ResponseException {
        var configuration = context.getConfigurationOfExecutingNode();
        var subjectField = new TextInputElement();
        subjectField.setId(STAFF_TASK_SUBJECT_FIELD_ID);
        subjectField.setLabel("Betreff der Nachricht");
        subjectField.setRequired(true);

        var contentField = new RichTextInputElement();
        contentField.setId(STAFF_TASK_CONTENT_FIELD_ID);
        contentField.setLabel("Nachricht");
        contentField.setHint("Beschreiben Sie, welche Angaben benötigt werden. Der Link zum Formular wird automatisch ergänzt.");
        contentField.setRequired(true);

        var root = new GroupLayoutElement();
        root.setId(STAFF_TASK_ROOT_ID);
        root.setChildren(new LinkedList<>(List.of(subjectField, contentField)));

        var manualContent = requireManualContentForStaffView(configuration);
        var taskViewData = new AuthoredElementValues();

        taskViewData.putLiteral(STAFF_TASK_SUBJECT_FIELD_ID, manualContent.subject.trim());
        taskViewData.putLiteral(STAFF_TASK_CONTENT_FIELD_ID, manualContent.content.trim());

        if (RECIPIENT_MODE_NEW.equals(configuration.recipientMode)) {
            try {
                var recipientId = requireNewIdentitySlot(configuration).getId();
                if (!hasIdentity(context.getThisProcessInstance(), recipientId)) {
                    var recipientField = new TextInputElement();
                    recipientField.setId(STAFF_TASK_RECIPIENT_EMAIL_FIELD_ID);
                    recipientField.setLabel("E-Mail-Adresse für die Einladung");
                    recipientField.setDisabled(true);
                    root.getChildren().addFirst(recipientField);
                    taskViewData.putLiteral(STAFF_TASK_RECIPIENT_EMAIL_FIELD_ID, requireInvitationEmailForStaffView(configuration));
                }
            } catch (ProcessNodeExecutionExceptionInvalidConfiguration e) {
                throw ResponseException.internalServerError(e, e.getMessage());
            }
        }

        return ProcessNodeStaffView.of(
                context,
                root,
                List.of(new TaskViewEvent("Nachricht versenden", STAFF_TASK_SEND_EVENT)),
                taskViewData
        );
    }

    @Nonnull
    @Override
    public Optional<ProcessNodeExecutionResult> onEventFromStaffTaskView(
            @Nonnull ProcessNodeExecutionContextUIStaff<NodeConfig> context,
            @Nonnull AuthoredElementValues update,
            @Nonnull String event
    ) throws ResponseException, ProcessNodeExecutionException {
        if (!STAFF_TASK_SEND_EVENT.equals(event)) {
            throw new ProcessNodeExecutionExceptionUnknown(
                    "Das Ereignis %s wird von diesem Prozesselement nicht unterstützt.",
                    StringUtils.quote(event)
            );
        }

        var configuration = context.getConfigurationOfExecutingNode();
        if (!SemiAutomaticMessageConfig.isManual(configuration.messageConfig)) {
            throw new ProcessNodeExecutionExceptionInvalidConfiguration(
                    "Die Nachricht kann nur nach manueller Bearbeitung über eine Mitarbeitendenaufgabe versendet werden."
            );
        }

        var subject = StringUtils.toNullableTrimmedString(update.getLiteral(STAFF_TASK_SUBJECT_FIELD_ID));
        var content = StringUtils.toNullableTrimmedString(update.getLiteral(STAFF_TASK_CONTENT_FIELD_ID));
        validateStaffMessage(subject, content);

        var result = createCustomerAssignmentResult(
                context.getThisProcessInstance(),
                context.getThisTask(),
                configuration,
                subject,
                content
        );
        result.setClearCurrentlyAssignedUser(true);

        logDispatchRequested(
                context.getLogger(),
                context.getThisProcessInstance(),
                configuration,
                result.getCommunicationRequest(),
                context.getCallingUser()
        );

        return Optional.of(result);
    }

    private void logDispatchRequested(@Nonnull ProcessNodeExecutionLogger logger,
                                      @Nonnull ProcessInstanceEntity processInstance,
                                      @Nonnull NodeConfig configuration,
                                      @Nonnull ProcessNodeExecutionResultCommunicationRequest request,
                                      @Nullable UserEntity triggeringUser) throws ProcessNodeExecutionExceptionInvalidConfiguration {
        var recipientId = request.recipientIdentityId() != null
                ? request.recipientIdentityId()
                : requireNewIdentitySlot(configuration).getId();
        var recipientTitle = resolveRecipientIdentityTitle(processInstance, configuration, recipientId);
        var recipientDescription = request.recipientEmailAddress() != null
                ? "die E-Mail-Adresse " + StringUtils.quote(request.recipientEmailAddress())
                : "die Identität " + StringUtils.quote(ProcessHistoryLabels.nameOrId(recipientId, recipientTitle));

        logger.logf(
                ProcessNodeExecutionLogLevel.Info,
                false,
                true,
                true,
                triggeringUser != null ? triggeringUser.getId() : null,
                recipientId,
                recipientTitle,
                "Versand vorbereitet",
                Map.of(),
                "Der Versand der Nachricht mit dem Betreff %s an %s wurde %s vorbereitet.",
                StringUtils.quote(request.message().subject()),
                recipientDescription,
                triggeringUser != null ? "durch " + ProcessHistoryLabels.quotedUser(triggeringUser) : "automatisch"
        );
    }

    @Nullable
    private String resolveRecipientIdentityTitle(@Nonnull ProcessInstanceEntity processInstance,
                                                  @Nonnull NodeConfig configuration,
                                                  @Nonnull String recipientId) throws ProcessNodeExecutionExceptionInvalidConfiguration {
        var identity = processInstance.getIdentities() == null ? null : processInstance.getIdentities().get(recipientId);
        if (identity != null) {
            return StringUtils.toNullableTrimmedString(identity.title());
        }
        // New invitees are only persisted after submission; use the configured slot title until then.
        if (RECIPIENT_MODE_NEW.equals(requireRecipientMode(configuration.recipientMode))) {
            return StringUtils.toNullableTrimmedString(requireNewIdentitySlot(configuration).getTitle());
        }
        return null;
    }

    private ProcessNodeExecutionResult createCustomerAssignmentResult(ProcessInstanceEntity processInstance,
                                                                      ProcessInstanceTaskEntity task,
                                                                      NodeConfig configuration,
                                                                      String subject,
                                                                      String content) throws ProcessNodeExecutionExceptionInvalidConfiguration {
        var newRecipientMode = RECIPIENT_MODE_NEW.equals(requireRecipientMode(configuration.recipientMode));
        var recipientId = newRecipientMode
                ? requireNewRecipientConfiguration(configuration, processInstance).getId()
                : requireRecipientIdentity(configuration.recipientIdentityId);
        var newRecipient = newRecipientMode && !hasIdentity(processInstance, recipientId);

        var customerLink = prosunaConfig
                .createUrl("/process/", processInstance.getAccessKey(), "tasks", task.getAccessKey());

        var message = new CommunicationMessage.Builder()
                .subject(subject)
                .body(MarkdownRenderer.renderPlainText(content))
                .markdownBody(content)
                .callToActions(List.of(new CommunicationMessageCallToAction("Formular öffnen", customerLink)))
                .signatureDepartment(SemiAutomaticMessageConfig.resolveSignatureDepartment(
                        configuration.messageConfig,
                        vDepartmentShadowedService
                ))
                .build();

        var communicationRequest = newRecipient
                ? ProcessNodeExecutionResultCommunicationRequest.toEmail(requireInvitationEmail(configuration.recipientEmailAddress), message)
                : new ProcessNodeExecutionResultCommunicationRequest(recipientId, message);

        var assignmentResult = newRecipient
                ? ProcessNodeExecutionResultTaskAssignedCustomer.withoutIdentity()
                : ProcessNodeExecutionResultTaskAssignedCustomer.of(recipientId);
        return assignmentResult.setCommunicationRequest(communicationRequest)
                .setNewDeadlineKey(FORM_SUBMISSION_DEADLINE.key());
    }

    @Nonnull
    @Override
    public ProcessNodeCustomerView getCustomerTaskView(@Nonnull ProcessNodeExecutionContextUICustomer<NodeConfig> context) throws ResponseException {
        var configuration = context.getConfigurationOfExecutingNode();
        final String existingIdentityId;
        final IdentityConfigElementSlot newIdentitySlot;
        if (RECIPIENT_MODE_NEW.equals(configuration.recipientMode)) {
            try {
                var slot = requireNewIdentitySlot(configuration);
                if (hasIdentity(context.getThisProcessInstance(), slot.getId())) {
                    existingIdentityId = slot.getId();
                    newIdentitySlot = null;
                } else {
                    existingIdentityId = null;
                    newIdentitySlot = slot;
                }
            } catch (ProcessNodeExecutionExceptionInvalidConfiguration e) {
                throw ResponseException.internalServerError(e, e.getMessage());
            }
        } else {
            existingIdentityId = configuration.recipientIdentityId;
            newIdentitySlot = null;
        }
        var initialData = prefilledValues(context);
        var canSubmit = context.getThisTask().getStatus() == ProcessTaskStatus.AwaitingCustomer;
        var headline = new HeadlineContentElement();
        headline.setId("form-request-headline-" + context.getThisTask().getId());
        headline.setContent(canSubmit ? "Angaben übermitteln" : "Angeforderte Angaben");
        var introduction = new RichTextContentElement();
        introduction.setId("form-request-introduction-" + context.getThisTask().getId());
        introduction.setContent(canSubmit
                ? "Ergänzen Sie die angeforderten Angaben und übermitteln Sie diese anschließend."
                : "Hier sehen Sie die Angaben zu dieser Aufgabe.");
        var layout = new GroupLayoutElement();
        layout.setId("form-request-view-" + context.getThisTask().getId());
        // Add orientation without changing the authored UI definition or requiring another configuration field.
        layout.addChild(headline);
        layout.addChild(introduction);
        layout.addChild(configuration.uiDefinition);
        return ProcessNodeCustomerView.of(
                context,
                layout,
                canSubmit ? List.of(new TaskViewEvent("Angaben übermitteln", CUSTOMER_TASK_SUBMIT_EVENT)) : List.of(),
                initialData,
                existingIdentityId,
                newIdentitySlot
        );
    }

    /**
     * Rows have the same IDs each time. The values of their disabled and technical inputs are taken from this data by row
     * ID on submission, and submitted rows are matched with the process data by it.
     */
    @Nonnull
    private AuthoredElementValues prefilledValues(@Nonnull ProcessNodeExecutionContextUICustomer<NodeConfig> context) {
        var uiDefinition = context.getConfigurationOfExecutingNode().uiDefinition;
        return authoredInputValueService.toPrefilledValues(uiDefinition,
                elementDataTransformService.buildEffectiveValues(uiDefinition, context.getThisTask().getProcessData()));
    }

    @Override
    public void prepareCustomerTaskViewDerivation(@Nonnull ProcessNodeExecutionContextUICustomer<NodeConfig> context,
                                                  @Nonnull AuthoredElementValues inputs,
                                                  @Nonnull ElementDerivationOptions options) {
        options.setPrefilledValues(options.getTrustedAuthoredValues());
    }

    @Nonnull
    @Override
    public ProcessNodeCustomerView getCompletedCustomerTaskView(@Nonnull ProcessNodeExecutionContextUICustomer<NodeConfig> context) {
        // Completed views are available without another identity check, so only expose a receipt, not submitted data.
        var confirmation = new AlertContentElement()
                .setTitle("Angaben übermittelt")
                .setText("Die angeforderten Angaben wurden erfolgreich übermittelt.")
                .setAlertType(AlertType.Success);
        confirmation.setId("form-request-completed-" + context.getThisTask().getId());
        var layout = new GroupLayoutElement();
        layout.setId("form-request-completed-view-" + context.getThisTask().getId());
        layout.addChild(confirmation);
        return new ProcessNodeCustomerView(layout, List.of(), new AuthoredElementValues(), null);
    }

    @Nonnull
    @Override
    public Optional<ProcessNodeExecutionResult> onEventFromCustomerTaskView(@Nonnull ProcessNodeExecutionContextUICustomer<NodeConfig> context,
                                                                            @Nonnull AuthoredElementValues update,
                                                                            @Nonnull DerivedRuntimeElementData derived,
                                                                            @Nonnull String event) throws ResponseException, ProcessNodeExecutionException {
        if (!CUSTOMER_TASK_SUBMIT_EVENT.equals(event)) {
            throw new ProcessNodeExecutionExceptionUnknown(
                    "Das Ereignis %s wird von diesem Prozesselement nicht unterstützt.",
                    StringUtils.quote(event)
            );
        }

        var effectiveValues = derived.getEffectiveValues();
        var configuration = context.getConfigurationOfExecutingNode();
        var payload = elementDataTransformService.buildPayload(
                configuration.uiDefinition,
                effectiveValues,
                derived.getElementStates()
        );
        var updatedProcessData = elementDataTransformService.buildUpdatedProcessData(
                List.of(configuration.uiDefinition),
                derived,
                context.getThisTask().getProcessData(),
                prefilledValues(context)
        );
        var recipientId = RECIPIENT_MODE_NEW.equals(requireRecipientMode(configuration.recipientMode))
                ? requireNewIdentitySlot(configuration).getId()
                : requireRecipientIdentity(configuration.recipientIdentityId);
        var nodeData = new LinkedHashMap<String, Object>();
        nodeData.put(OUTPUT_RECIPIENT_IDENTITY_ID, recipientId);
        nodeData.put(OUTPUT_PAYLOAD, payload);
        nodeData.put(OUTPUT_UNMAPPED, effectiveValues);
        nodeData.put(OUTPUT_ATTACHMENTS, resolveSubmittedAttachments(context, effectiveValues));
        nodeData.put(OUTPUT_STARTED, Instant.now());

        var result = new ProcessNodeExecutionResultTaskCompleted()
                .setViaPort(PORT_SUBMITTED)
                .setNodeData(nodeData)
                .setProcessData(updatedProcessData);

        var recipientTitle = resolveRecipientIdentityTitle(context.getThisProcessInstance(), configuration, recipientId);
        context.getLogger().logf(
                ProcessNodeExecutionLogLevel.Info,
                false,
                true,
                true,
                null,
                recipientId,
                recipientTitle,
                "Angaben übermittelt",
                Map.of(),
                "Die angeforderten Angaben wurden durch die Identität %s übermittelt.",
                StringUtils.quote(ProcessHistoryLabels.nameOrId(recipientId, recipientTitle))
        );

        return Optional.of(result);
    }

    @Nonnull
    private List<Map<String, Object>> resolveSubmittedAttachments(
            @Nonnull ProcessNodeExecutionContextUICustomer<NodeConfig> context,
            @Nonnull Map<String, Object> effectiveValues
    ) throws ResponseException {
        var referencedAttachmentKeys = new LinkedHashSet<UUID>();
        collectReferencedAttachmentKeys(effectiveValues, referencedAttachmentKeys);
        if (referencedAttachmentKeys.isEmpty()) {
            return List.of();
        }

        var processInstanceId = context.getThisProcessInstance().getId();
        var processInstanceTaskId = context.getThisTask().getId();
        var attachmentsByKey = new HashMap<UUID, ProcessInstanceAttachmentEntity>();
        processInstanceAttachmentService
                .list(ProcessInstanceAttachmentFilter
                        .create()
                        .setProcessInstanceTaskId(processInstanceTaskId))
                .forEach(attachment -> {
                    if (Objects.equals(attachment.getProcessInstanceId(), processInstanceId)
                            && Objects.equals(attachment.getProcessInstanceTaskId(), processInstanceTaskId)) {
                        attachmentsByKey.put(attachment.getKey(), attachment);
                    }
                });

        return referencedAttachmentKeys
                .stream()
                .map(attachmentsByKey::get)
                .filter(Objects::nonNull)
                .map(FormRequestActionNodeV1::createAttachmentOutput)
                .toList();
    }

    private static void collectReferencedAttachmentKeys(
            @Nullable Object value,
            @Nonnull Set<UUID> attachmentKeys
    ) {
        if (value instanceof FileUploadInputElementItem fileItem) {
            addReferencedAttachmentKey(fileItem.getUri(), attachmentKeys);
            return;
        }

        if (value instanceof ReplicatingContainerLayoutElementValue replicatedValue) {
            collectReferencedAttachmentKeys(replicatedValue.getValues(), attachmentKeys);
            return;
        }

        if (value instanceof Map<?, ?> map) {
            var uri = map.get("uri");
            if (uri instanceof String stringUri) {
                addReferencedAttachmentKey(stringUri, attachmentKeys);
            }
            map.values().forEach(child -> collectReferencedAttachmentKeys(child, attachmentKeys));
            return;
        }

        if (value instanceof Iterable<?> iterable) {
            iterable.forEach(child -> collectReferencedAttachmentKeys(child, attachmentKeys));
        }
    }

    private static void addReferencedAttachmentKey(
            @Nullable String uri,
            @Nonnull Set<UUID> attachmentKeys
    ) {
        if (uri == null || !uri.startsWith(FileUploadMultipartInputService.PROCESS_INSTANCE_ATTACHMENT_URI_PREFIX)) {
            return;
        }

        var rawAttachmentKey = uri
                .substring(FileUploadMultipartInputService.PROCESS_INSTANCE_ATTACHMENT_URI_PREFIX.length())
                .trim();
        try {
            attachmentKeys.add(UUID.fromString(rawAttachmentKey));
        } catch (IllegalArgumentException ignored) {
            // Invalid or stale attachment references are not exposed as task outputs.
        }
    }

    @Nonnull
    private static Map<String, Object> createAttachmentOutput(@Nonnull ProcessInstanceAttachmentEntity attachment) {
        var attachmentOutput = new LinkedHashMap<String, Object>();
        attachmentOutput.put("key", attachment.getKey());
        attachmentOutput.put("fileName", attachment.getFileName());
        attachmentOutput.put("originalFileName", attachment.getOriginalFileName());
        attachmentOutput.put("group", attachment.getGroup());
        attachmentOutput.put("storageProviderId", attachment.getStorageProviderId());
        attachmentOutput.put("storagePathFromRoot", attachment.getStoragePathFromRoot());
        return attachmentOutput;
    }

    @Nonnull
    @Override
    public AuthoredElementValues cleanConfigurationForExport(@Nonnull AuthoredElementValues configuration) {
        configuration.remove(NodeConfig.RECIPIENT_IDENTITY_ID_FIELD_ID);
        configuration.remove(NodeConfig.RECIPIENT_EMAIL_ADDRESS_FIELD_ID);
        configuration.remove(NodeConfig.NEW_IDENTITIES_FIELD_ID);
        configuration.remove(SemiAutomaticMessageConfig.ManualContent.ASSIGNMENT_FIELD_ID);
        configuration.remove(SemiAutomaticMessageConfig.LayoutConfig.SIGNATURE_DEPARTMENT_FIELD_ID_1);
        configuration.remove(SemiAutomaticMessageConfig.LayoutConfig.SIGNATURE_DEPARTMENT_FIELD_ID_2);
        return configuration;
    }

    @Nonnull
    private String requireRecipientIdentity(@Nullable String recipientIdentity) throws ProcessNodeExecutionExceptionInvalidConfiguration {
        var normalizedIdentity = StringUtils.toNullableTrimmedString(recipientIdentity);
        if (normalizedIdentity == null) {
            throw new ProcessNodeExecutionExceptionInvalidConfiguration("Wählen Sie die empfangende Identität aus.");
        }
        return normalizedIdentity;
    }

    @Nonnull
    private static String requireRecipientMode(@Nullable String configuredMode)
            throws ProcessNodeExecutionExceptionInvalidConfiguration {
        var mode = StringUtils.toNullableTrimmedString(configuredMode);
        if (mode == null || RECIPIENT_MODE_EXISTING.equals(mode)) {
            return RECIPIENT_MODE_EXISTING;
        }
        if (RECIPIENT_MODE_NEW.equals(mode)) {
            return RECIPIENT_MODE_NEW;
        }
        throw new ProcessNodeExecutionExceptionInvalidConfiguration("Wählen Sie eine vorhandene Identität oder eine neue Person oder Organisation aus.");
    }

    @Nonnull
    private static IdentityConfigElementSlot requireNewIdentitySlot(@Nonnull NodeConfig configuration)
            throws ProcessNodeExecutionExceptionInvalidConfiguration {
        if (configuration.newIdentities == null || configuration.newIdentities.size() != 1
                || configuration.newIdentities.getFirst() == null) {
            throw new ProcessNodeExecutionExceptionInvalidConfiguration(
                    "Konfigurieren Sie genau eine verpflichtende Identität für die eingeladenen Beteiligten."
            );
        }
        var slot = configuration.newIdentities.getFirst();
        if (!isValidNewIdentityId(slot.getId()) || StringUtils.isNullOrEmpty(slot.getTitle())
                || Boolean.TRUE.equals(slot.getIsOptional())) {
            throw new ProcessNodeExecutionExceptionInvalidConfiguration(
                    "Vergeben Sie einen Schlüssel mit 1 bis 32 Zeichen aus A–Z, a–z, 0–9 und Unterstrichen sowie einen Titel. Die Identität muss verpflichtend sein."
            );
        }
        var hasProvider = Optional.ofNullable(slot.getOptions()).orElse(List.of()).stream()
                .anyMatch(option -> option != null && option.getIdentityProviderKey() != null);
        if (!Boolean.TRUE.equals(slot.getAllowsMail()) && !hasProvider) {
            throw new ProcessNodeExecutionExceptionInvalidConfiguration(
                    "Aktivieren Sie für die erforderliche Identität mindestens einen Identitätsanbieter oder die direkte E-Mail-Eingabe."
            );
        }
        return slot;
    }

    @Nonnull
    private static String requireInvitationEmail(@Nullable String emailAddress)
            throws ProcessNodeExecutionExceptionInvalidConfiguration {
        try {
            return EmailAddressUtils.normalizeTransportAddress(emailAddress);
        } catch (IllegalArgumentException e) {
            throw new ProcessNodeExecutionExceptionInvalidConfiguration(
                    "Geben Sie eine gültige E-Mail-Adresse für die Einladung an."
            );
        }
    }

    @Nonnull
    private static String requireInvitationEmailForStaffView(@Nonnull NodeConfig configuration) throws ResponseException {
        try {
            return requireInvitationEmail(configuration.recipientEmailAddress);
        } catch (ProcessNodeExecutionExceptionInvalidConfiguration e) {
            throw ResponseException.internalServerError(e, e.getMessage());
        }
    }

    @Nonnull
    private static IdentityConfigElementSlot requireNewRecipientConfiguration(
            @Nonnull NodeConfig configuration,
            @Nonnull ProcessInstanceEntity processInstance
    ) throws ProcessNodeExecutionExceptionInvalidConfiguration {
        var slot = requireNewIdentitySlot(configuration);
        if (!hasIdentity(processInstance, slot.getId())) {
            requireInvitationEmail(configuration.recipientEmailAddress);
        }
        return slot;
    }

    private static boolean hasIdentity(@Nonnull ProcessInstanceEntity processInstance, @Nonnull String identityId) {
        return processInstance.getIdentities() != null && processInstance.getIdentities().containsKey(identityId);
    }

    private static boolean isValidNewIdentityId(@Nullable String identityId) {
        return identityId != null && NEW_IDENTITY_ID_PATTERN.matcher(identityId).matches();
    }

    @Nonnull
    private static ElementVisibilityFunctions recipientModeVisibility(@Nonnull String expectedMode) {
        return ElementVisibilityFunctions.of(NoCodeExpression.of(
                NoCodeEqualsOperator.OPERATOR_ID,
                NoCodeReference.of(NodeConfig.RECIPIENT_MODE_FIELD_ID),
                NoCodeStaticValue.of(expectedMode)
        )).recalculateReferencedIds();
    }

    @Nonnull
    private SemiAutomaticMessageConfig.AutomaticContent requireAutomaticContent(
            @Nonnull NodeConfig configuration
    ) throws ProcessNodeExecutionExceptionInvalidConfiguration {
        var content = configuration.messageConfig == null ? null : configuration.messageConfig.automaticContent;
        if (content == null || StringUtils.isNullOrEmpty(content.subject) || StringUtils.isNullOrEmpty(content.content)) {
            throw new ProcessNodeExecutionExceptionInvalidConfiguration(
                    "Geben Sie einen Betreff und einen Nachrichtentext für den automatischen Versand ein."
            );
        }
        return content;
    }

    @Nonnull
    private SemiAutomaticMessageConfig.ManualContent requireManualContent(
            @Nonnull NodeConfig configuration
    ) throws ProcessNodeExecutionExceptionInvalidConfiguration {
        var content = configuration.messageConfig == null ? null : configuration.messageConfig.manualContent;
        if (content == null || StringUtils.isNullOrEmpty(content.subject) || StringUtils.isNullOrEmpty(content.content)) {
            throw new ProcessNodeExecutionExceptionInvalidConfiguration(
                    "Geben Sie einen vorbelegten Betreff und eine vorbelegte Nachricht für die manuelle Bearbeitung ein."
            );
        }
        return content;
    }

    @Nonnull
    private SemiAutomaticMessageConfig.ManualContent requireManualContentForStaffView(
            @Nonnull NodeConfig configuration
    ) throws ResponseException {
        try {
            return requireManualContent(configuration);
        } catch (ProcessNodeExecutionExceptionInvalidConfiguration e) {
            throw ResponseException.internalServerError(e, e.getMessage());
        }
    }

    private static void validateStaffMessage(
            @Nullable String subject,
            @Nullable String content
    ) throws ResponseException {
        var derivedRuntimeData = new DerivedRuntimeElementData();
        if (subject == null) {
            derivedRuntimeData.getElementStates().put(
                    STAFF_TASK_SUBJECT_FIELD_ID,
                    new ComputedElementState().setError("Geben Sie einen Betreff für die Nachricht ein.")
            );
        }
        if (content == null) {
            derivedRuntimeData.getElementStates().put(
                    STAFF_TASK_CONTENT_FIELD_ID,
                    new ComputedElementState().setError("Geben Sie einen Nachrichtentext ein.")
            );
        }
        if (derivedRuntimeData.hasAnyError()) {
            throw ResponseException.badRequest(derivedRuntimeData);
        }
    }

    /**
     * Configuration for sending a form request to an existing identity or inviting a new one.
     */
    @LayoutElementPOJOBinding(id = NODE_KEY, type = ElementType.ConfigLayout)
    public static class NodeConfig {
        public static final String RECIPIENT_MODE_FIELD_ID = "recipientMode";
        public static final String RECIPIENT_IDENTITY_ID_FIELD_ID = "recipientIdentityId";
        public static final String RECIPIENT_EMAIL_ADDRESS_FIELD_ID = "recipientEmailAddress";
        public static final String NEW_IDENTITIES_FIELD_ID = "newIdentities";
        public static final String UI_DEFINITION_FIELD_ID = "uiDefinition";

        /**
         * Missing mode in older process definitions retains the existing-identity behavior.
         */
        @InputElementPOJOBinding(id = RECIPIENT_MODE_FIELD_ID, type = ElementType.Select, properties = {
                @ElementPOJOBindingProperty(key = "presentation", strValue = "radio"),
                @ElementPOJOBindingProperty(key = "label", strValue = "Empfangende Person oder Organisation"),
                @ElementPOJOBindingProperty(key = "hint", strValue = "Wählen Sie eine im Vorgang vorhandene Identität oder laden Sie eine neue Person oder Organisation per E-Mail ein."),
                @ElementPOJOBindingProperty(key = "required", boolValue = true)
        })
        public String recipientMode;

        /**
         * Logical process identity receiving the form request in the existing-identity mode. A missing identity or
         * one that is not present in the process instance prevents dispatch.
         */
        @InputElementPOJOBinding(id = RECIPIENT_IDENTITY_ID_FIELD_ID, type = ElementType.ProcessIdentityIdInput, properties = {
                @ElementPOJOBindingProperty(key = "label", strValue = "Empfangende Identität"),
                @ElementPOJOBindingProperty(key = "hint", strValue = "Wählen Sie die Identität des Vorgangs, die die angeforderten Angaben übermitteln soll. Die Nachricht wird über deren hinterlegten Zustellweg versendet."),
                @ElementPOJOBindingProperty(key = "required", boolValue = true),
                @ElementPOJOBindingProperty(key = "requiresCommunication", boolValue = true)
        })
        public String recipientIdentityId;

        /**
         * Delivery address used only until the configured identity exists; it is never stored as a process identity.
         */
        @InputElementPOJOBinding(id = RECIPIENT_EMAIL_ADDRESS_FIELD_ID, type = ElementType.Text,
                dynamicText = true,
                allowedInputModes = {InputMode.Literal, InputMode.Variable, InputMode.NoCode, InputMode.LowCode},
                properties = {
                        @ElementPOJOBindingProperty(key = "label", strValue = "E-Mail-Adresse für die Einladung"),
                        @ElementPOJOBindingProperty(key = "hint", strValue = "An diese Adresse wird die Einladung mit dem Link zur Aufgabe gesendet. Die erforderliche Identität wird anschließend beim Aufrufen der Aufgabe angegeben."),
                        @ElementPOJOBindingProperty(key = "required", boolValue = true)
                })
        public String recipientEmailAddress;

        /**
         * Exactly one required identity is collected before the first submission and reused on later executions.
         */
        @InputElementPOJOBinding(id = NEW_IDENTITIES_FIELD_ID, type = ElementType.IdentityConfig, properties = {
                @ElementPOJOBindingProperty(key = "label", strValue = "Erforderliche Identität"),
                @ElementPOJOBindingProperty(key = "hint", strValue = "Legen Sie fest, welche Identität vor der Bearbeitung angegeben werden muss. Konfigurieren Sie genau eine verpflichtende Identität. Ist sie bei einer späteren Ausführung bereits im Vorgang vorhanden, wird sie erneut verwendet."),
                @ElementPOJOBindingProperty(key = "required", boolValue = true),
                @ElementPOJOBindingProperty(key = "maxSlots", intValue = 1),
                @ElementPOJOBindingProperty(key = "optionalSlotsAllowed", falseValue = true)
        })
        public List<IdentityConfigElementSlot> newIdentities;

        /**
         * UI-Definition for the form request. This is a required field and must be a valid UI definition element.
         */
        @InputElementPOJOBinding(id = UI_DEFINITION_FIELD_ID, type = ElementType.UiDefinitionInput, properties = {
                @ElementPOJOBindingProperty(key = "label", strValue = "Formular"),
                @ElementPOJOBindingProperty(key = "hint", strValue = "Gestalten Sie die Felder und Hinweise für die angeforderten Angaben. Felder mit Datenschlüssel werden aus den Vorgangsdaten vorbelegt und nach der Übermittlung dorthin übernommen."),
                @ElementPOJOBindingProperty(key = "required", boolValue = true)
        })
        public GroupLayoutElement uiDefinition;

        public SemiAutomaticMessageConfig.LayoutConfig messageConfig;
    }
}
