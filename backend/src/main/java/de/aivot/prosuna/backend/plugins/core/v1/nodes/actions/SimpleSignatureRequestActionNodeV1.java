package de.aivot.prosuna.backend.plugins.core.v1.nodes.actions;

import com.fasterxml.jackson.annotation.JsonIgnore;
import de.aivot.prosuna.backend.communication.models.CommunicationMessage;
import de.aivot.prosuna.backend.elements.exceptions.ElementDataConversionException;
import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.DerivedRuntimeElementData;
import de.aivot.prosuna.backend.elements.models.elements.form.content.RichTextContentElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.AssignmentContextInputElementValue;
import de.aivot.prosuna.backend.elements.models.elements.form.input.IdentityConfigElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.IdentityConfigElementSlot;
import de.aivot.prosuna.backend.elements.models.elements.form.input.RichTextInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.TextInputElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.ConfigLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.GroupLayoutElement;
import de.aivot.prosuna.backend.elements.uiPresets.AssignmentContextPreset;
import de.aivot.prosuna.backend.elements.uiPresets.RecipientIdentityConfig;
import de.aivot.prosuna.backend.elements.uiPresets.RecipientIdentityConfig.NewRecipient;
import de.aivot.prosuna.backend.elements.uiPresets.SemiAutomaticMessageConfig;
import de.aivot.prosuna.backend.elements.utils.ElementPOJOMapper;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.markdown.utils.MarkdownRenderer;
import de.aivot.prosuna.backend.plugins.core.CorePlugin;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceTaskEntity;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.process.enums.ProcessNodeExecutionLogLevel;
import de.aivot.prosuna.backend.process.enums.ProcessNodeExecutionType;
import de.aivot.prosuna.backend.process.enums.ProcessNodeType;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionException;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionInvalidAssignment;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionInvalidConfiguration;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionTaskConflict;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionUnknown;
import de.aivot.prosuna.backend.process.models.ProcessNodeCustomerView;
import de.aivot.prosuna.backend.process.models.ProcessNodeCustomerReceipt;
import de.aivot.prosuna.backend.process.models.ProcessNodeDeadlineDefinition;
import de.aivot.prosuna.backend.process.models.ProcessNodeDefinition;
import de.aivot.prosuna.backend.process.models.ProcessNodeDefinitionMetadata;
import de.aivot.prosuna.backend.process.models.ProcessNodeOutput;
import de.aivot.prosuna.backend.process.models.ProcessNodePort;
import de.aivot.prosuna.backend.process.models.ProcessNodeStaffView;
import de.aivot.prosuna.backend.process.models.TaskViewEvent;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResult;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultCommunicationRequest;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskAssigned;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskAssignedCustomer;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskCompleted;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeConfigurationValidationContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeDefinitionConfigurationLayoutContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionContextUICustomer;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionContextUIStaff;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionInitContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionSummaryContext;
import de.aivot.prosuna.backend.process.permissions.ProcessPermissionProvider;
import de.aivot.prosuna.backend.process.services.AssignmentContextAssigneeResolverService;
import de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown;
import de.aivot.prosuna.backend.process.utils.ProcessHistoryLabels;
import de.aivot.prosuna.backend.utils.StringUtils;
import de.aivot.prosuna.backend.department.services.VDepartmentShadowedService;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.springframework.stereotype.Component;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import java.util.stream.Collectors;

import static de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.SimpleSignatureRequestActionNodeV1Config.RECIPIENTS_FIELD_ID;
import static de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.SimpleSignatureRequestActionNodeV1Config.Recipient;
import static de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.SimpleSignatureSupport.*;
import static de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown.detail;
import static de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown.section;
import static de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown.text;

/** Requests explicit signatures over the same file versions from the configured process identities in order. */
@Component
public class SimpleSignatureRequestActionNodeV1 implements ProcessNodeDefinition<SimpleSignatureRequestActionNodeV1Config> {
    public static final String NODE_KEY = "simple_signature_request";

    private static final String SEND_EVENT = "send";
    private static final String SUBJECT_FIELD_ID = "invitation-subject";
    private static final String BODY_FIELD_ID = "invitation-body";
    private static final String SIGNER_NAME_FIELD_ID = "signer-name";
    private static final String IDENTITY_ID = "identityId";
    private static final String TASK_LINK_LABEL = "Dokumente zur Unterzeichnung öffnen";
    private static final int MAX_SIGNER_NAME_LENGTH = 255;
    private static final String WRONG_SIGNER = "Diese Signaturaufgabe ist der erwarteten Identität nicht zugewiesen.";
    private static final String UNCONFIRMED_MAIL = "Aktivieren Sie „E-Mail-Adresse bestätigen lassen“. Für eine Unterzeichnung muss eine angegebene E-Mail-Adresse bestätigt sein.";

    private static final ProcessNodeDeadlineDefinition SIGNATURE_DEADLINE = new ProcessNodeDeadlineDefinition(
            "signing", "Unterzeichnung", "Die Frist für alle Signaturen beginnt mit dem Versand der ersten Anfrage.",
            new ProcessNodePort("signing_overdue", "Fristüberschreitung: Unterzeichnung", "Die Frist ist abgelaufen, bevor alle Signaturen erfasst wurden.")
    );

    private final VDepartmentShadowedService departments;
    private final AssignmentContextAssigneeResolverService assigneeResolver;
    private final SimpleSignatureSupport signatures;

    public SimpleSignatureRequestActionNodeV1(VDepartmentShadowedService departments,
                                              AssignmentContextAssigneeResolverService assigneeResolver, SimpleSignatureSupport signatures) {
        this.departments = departments;
        this.assigneeResolver = assigneeResolver;
        this.signatures = signatures;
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
        return new ProcessNodeExecutionType[]{ProcessNodeExecutionType.Automatic, ProcessNodeExecutionType.SemiAutomatic};
    }

    @Nonnull
    @Override
    public String getName() {
        return "Einfache elektronische Signatur anfordern";
    }

    @Nonnull
    @Override
    public String getAbstract() {
        return "Fordern Sie Beteiligte auf, Dokumente einfach elektronisch zu unterzeichnen.";
    }

    @Nonnull
    @Override
    public String getDescription() {
        return """
                # Wofür verwenden Sie dieses Prozesselement?

                Lassen Sie Dokumente eines Vorgangs durch Beteiligte einfach elektronisch unterzeichnen.

                # Was richten Sie ein?

                Wählen Sie unter **„Anlagensätze“** die Sammlungen mit den Dokumenten aus. Legen Sie unter **„Identitäten der Unterzeichnenden“** fest, welche Beteiligten unterzeichnen sollen. Unter **„Nachrichtenversand“** bestimmen Sie, ob Prosuna die Einladung automatisch versendet oder eine mitarbeitende Person sie vorher prüft. Bei Bedarf können Sie Fristen für den Versand und die Unterzeichnung einrichten.

                Für jede Unterzeichnung wählen Sie eine **„Vorhandene Identität“** des Vorgangs oder laden eine **„Neue Person oder Organisation“** per E-Mail ein. Für neue Beteiligte geben Sie die E-Mail-Adresse für die Einladung an und legen die erforderliche Identität fest. Wenn Sie dabei E-Mail-Adressen zulassen, aktivieren Sie auch **„E-Mail-Adresse bestätigen lassen“**.

                Unter **„Hinweis nach erfolgreicher Signatur“** können Sie die Bestätigung um eigene Informationen ergänzen, etwa zu den nächsten Schritten. Jede Person sieht den Hinweis nach ihrer Signatur.

                # Was passiert bei der Ausführung?

                Prosuna lädt die Beteiligten der Reihe nach über den jeweils hinterlegten Zustellweg ein. Jede Person erhält einen eigenen Link, prüft die Dokumente, gibt ihren Namen an und unterzeichnet. Neue Beteiligte erhalten die Einladung per E-Mail und geben zuerst ihre Identität an. Mit ihrer Signatur übernimmt Prosuna diese Identität in den Vorgang. Mit jeder Signatur kann Prosuna die nächste Einladung versenden. Nach der letzten Signatur wird der Vorgang über „Dokumente unterzeichnet“ fortgesetzt. Bei Ablauf einer strikten Frist wird der entsprechende Ausgang für die Fristüberschreitung verwendet.

                # Welches Ergebnis steht danach bereit?

                Im Verlauf stehen der Nachrichtenversand, die erfassten Signaturen und Links zu den Dokumenten. Die Elementdaten enthalten die Namen, Identitätskennungen, Zeitpunkte und Erklärungen sowie die Prüfwerte der unterzeichneten Dateifassungen. Neu angegebene Identitäten können Sie in den folgenden Prozesselementen auswählen.

                # Wie sieht ein Beispiel aus?

                Zwei Beteiligte sollen ein Dokument unterzeichnen. Wählen Sie beide Identitäten aus. Nach der ersten Unterzeichnung erhält die zweite Person ihre Einladung.

                # Was ist zu beachten?

                Die Signatur wird im Vorgang erfasst. Verwenden Sie das Prozesselement für Erklärungen, für die eine einfache elektronische Signatur ausreicht. Bei einer Anbieteridentität ist die Anmeldung mit dem zugehörigen Konto erforderlich. Bei einer E-Mail-Identität ermöglicht der zugestellte Link den Zugang. Der beim Unterzeichnen eingegebene Name ist eine Angabe der handelnden Person.

                Die E-Mail-Adresse für die Einladung dient nur der Zustellung. Enthält der Vorgang unter dem festgelegten Schlüssel bereits eine Identität, etwa bei einer wiederholten Ausführung, verwendet Prosuna sie erneut und versendet die Einladung über ihren Zustellweg.
                """;
    }

    @Nonnull
    @Override
    public Class<SimpleSignatureRequestActionNodeV1Config> getNodeConfigurationClass() {
        return SimpleSignatureRequestActionNodeV1Config.class;
    }

    @Nonnull
    @Override
    @JsonIgnore
    public ConfigLayoutElement getConfigurationLayout(@Nonnull ProcessNodeDefinitionConfigurationLayoutContext context) throws ResponseException {
        try {
            ConfigLayoutElement layout = ElementPOJOMapper.createFromPOJO(getNodeConfigurationClass(), context);
            layout.findChild(SemiAutomaticMessageConfig.GROUP_ID, GroupLayoutElement.class)
                    .ifPresent(SemiAutomaticMessageConfig::initConfigurationLayout);
            RecipientIdentityConfig.initConfigurationLayout(layout, Recipient.IDENTITY_ID_FIELD_ID);
            layout.findChild(NewRecipient.IDENTITIES_FIELD_ID, IdentityConfigElement.class).ifPresent(field -> field.setHint(
                    "Legen Sie fest, welche Identität vor der Unterzeichnung angegeben werden muss. Konfigurieren Sie genau eine verpflichtende Identität. "
                            + "Wenn Sie E-Mail-Adressen zulassen, müssen diese bestätigt werden. "
                            + "Ist die Identität bei einer späteren Ausführung bereits im Vorgang vorhanden, wird sie erneut verwendet."));
            return layout;
        } catch (ElementDataConversionException e) {
            throw ResponseException.internalServerError(e, "Die Einstellungen für die Signaturanforderung konnten nicht geladen werden.");
        }
    }

    @Nonnull
    @Override
    public List<ProcessNodePort> getPorts(@Nonnull SimpleSignatureRequestActionNodeV1Config configuration) {
        return ports();
    }

    @Nonnull
    @Override
    public List<ProcessNodeDeadlineDefinition> getDeadlines(@Nonnull SimpleSignatureRequestActionNodeV1Config configuration) {
        return SemiAutomaticMessageConfig.isManual(configuration.messageConfig)
                ? List.of(MessageDispatchDeadline.DEFINITION, SIGNATURE_DEADLINE) : List.of(SIGNATURE_DEADLINE);
    }

    @Nonnull
    @Override
    public List<ProcessNodeOutput> getOutputs() {
        return outputs("identityId: string; identityType: string; name: string");
    }

    @Nonnull
    @Override
    public Optional<AssignmentContextInputElementValue> getTaskAssignmentContext(@Nonnull SimpleSignatureRequestActionNodeV1Config configuration) {
        return SemiAutomaticMessageConfig.manualAssignmentContext(configuration.messageConfig);
    }

    @Nullable
    @Override
    public Map<String, List<String>> validateConfiguration(@Nonnull ProcessNodeConfigurationValidationContext<SimpleSignatureRequestActionNodeV1Config> context) {
        var recipients = context.configuration().recipients;
        if (recipients == null) {
            return null;
        }
        var seen = new HashSet<String>();
        for (var index = 0; index < recipients.size(); index++) {
            var recipient = recipients.get(index);
            var identityId = StringUtils.toNullableTrimmedString(recipient.identityId);
            if (RecipientIdentityConfig.isNew(recipient.recipientMode)) {
                var errors = RecipientIdentityConfig.validate(recipient.recipientMode, recipient.newRecipient,
                        context.isDeferred(RECIPIENTS_FIELD_ID, index, NewRecipient.EMAIL_ADDRESS_FIELD_ID));
                if (!errors.isEmpty()) {
                    return recipientError(index, errors.values().iterator().next().getFirst());
                }
                var slot = recipient.newRecipient.identities.getFirst();
                if (allowsUnconfirmedMail(slot)) {
                    return recipientError(index, UNCONFIRMED_MAIL);
                }
                identityId = slot.getId();
            }
            if (identityId != null && !seen.add(identityId)) {
                return Map.of(RECIPIENTS_FIELD_ID, List.of("Verwenden Sie jede unterzeichnende Identität und jeden Schlüssel nur einmal."));
            }
        }
        return null;
    }

    @Nonnull
    private static Map<String, List<String>> recipientError(int index, @Nonnull String message) {
        return Map.of(RECIPIENTS_FIELD_ID, List.of("Eintrag %d: %s".formatted(index + 1, message)));
    }

    /** A signature needs a person behind it, so an address that anybody could have entered is not enough. */
    private static boolean allowsUnconfirmedMail(@Nonnull IdentityConfigElementSlot slot) {
        return Boolean.TRUE.equals(slot.getAllowsMail()) && !slot.requiresConfirmedMail();
    }

    @Nonnull
    @Override
    public ProcessNodeDefinitionMetadata getMetadata(@Nonnull ProcessNodeEntity processNodeEntity,
                                                     @Nonnull SimpleSignatureRequestActionNodeV1Config configuration,
                                                     @Nonnull ProcessNodeDefinitionMetadata previousMetadata) {
        if (configuration.recipients == null) {
            return previousMetadata;
        }
        var metadata = ProcessNodeDefinitionMetadata.reuse(previousMetadata);
        for (var recipient : configuration.recipients) {
            RecipientIdentityConfig.addForwardedIdentity(metadata, recipient.recipientMode, recipient.newRecipient, processNodeEntity);
        }
        return metadata;
    }

    @Override
    public ProcessNodeExecutionResult init(@Nonnull ProcessNodeExecutionInitContext<SimpleSignatureRequestActionNodeV1Config> context)
            throws ProcessNodeExecutionException {
        var configuration = context.getConfigurationOfExecutingNode();
        var instance = context.getThisProcessInstance();
        var recipients = requireRecipients(instance, configuration);
        var task = context.getThisTask();
        var node = context.getThisNode();
        var data = signatures.prepare(instance.getId(), configuration.attachmentSetDataKeys);
        ProcessNodeExecutionResult result;

        if (SemiAutomaticMessageConfig.isAutomatic(configuration.messageConfig)) {
            var template = configuration.messageConfig.automaticContent;
            var invitation = requireInvitation(template == null ? null : template.subject, template == null ? null : template.content);
            result = ProcessNodeExecutionResultTaskAssignedCustomer
                    .invite(recipients.getFirst().communicationRequest(invitationMessage(configuration, invitation)), TASK_LINK_LABEL)
                    .setRuntimeData(invitation.runtimeData())
                    .setNewDeadlineKey(SIGNATURE_DEADLINE.key());
        } else if (SemiAutomaticMessageConfig.isManual(configuration.messageConfig)) {
            var assignment = getTaskAssignmentContext(configuration).orElseThrow(() ->
                    new ProcessNodeExecutionExceptionInvalidConfiguration("Richten Sie den verantwortlichen Personenkreis für den Versand ein."));
            var assignee = assigneeResolver.resolveAssignee(node.getProcessId(), node.getProcessVersion(), instance.getId(),
                    node.getId(), task.getId(), task.getPreviousProcessInstanceTaskId(), instance.getAssignedUserId(),
                    assignment, List.of(ProcessPermissionProvider.PROCESS_INSTANCE_EDIT_TASK)
            ).orElseThrow(() -> new ProcessNodeExecutionExceptionInvalidAssignment(
                    "Im verantwortlichen Personenkreis wurde keine berechtigte Person für den Versand gefunden."));
            result = ProcessNodeExecutionResultTaskAssigned.of(assignee)
                    .setNewDeadlineKey(MessageDispatchDeadline.DEFINITION.key()).setRuntimeData(Map.of());
        } else {
            throw new ProcessNodeExecutionExceptionInvalidConfiguration("Wählen Sie aus, wie die Signaturanforderung versendet wird.");
        }

        return result.setNodeData(data).setProcessData(context.getCurrentProcessExecutionData().getProcessData());
    }

    @Nonnull
    @Override
    public ProcessNodeStaffView getStaffTaskView(@Nonnull ProcessNodeExecutionContextUIStaff<SimpleSignatureRequestActionNodeV1Config> context)
            throws ResponseException {
        var configuration = context.getConfigurationOfExecutingNode();
        if (!SemiAutomaticMessageConfig.isManual(configuration.messageConfig) || isInvitationSent(context.getThisTask())) {
            return ProcessNodeDefinition.super.getStaffTaskView(context);
        }

        var layout = new GroupLayoutElement();
        layout.setId("signature-invitation");
        var subject = new TextInputElement();
        subject.setId(SUBJECT_FIELD_ID);
        subject.setLabel("Betreff der Nachricht");
        subject.setRequired(true);
        var body = new RichTextInputElement();
        body.setId(BODY_FIELD_ID);
        body.setLabel("Nachricht");
        body.setHint("Prosuna ergänzt für jede Identität den Link zur Unterzeichnung.");
        body.setRequired(true);
        var nodeData = context.getThisTask().getNodeData();
        layout.addChild(recipientList(context.getThisProcessInstance(), configuration));
        layout.addChild(documentsField(nodeData));
        layout.addChild(subject);
        layout.addChild(body);

        var data = new AuthoredElementValues();
        var template = configuration.messageConfig.manualContent;
        if (template != null) {
            data.putLiteral(SUBJECT_FIELD_ID, template.subject);
            data.putLiteral(BODY_FIELD_ID, template.content);
        }
        return ProcessNodeStaffView.of(context, layout, List.of(new TaskViewEvent("Signaturanforderung versenden", SEND_EVENT)), data);
    }

    @Nonnull
    @Override
    public Optional<ProcessNodeExecutionResult> onEventFromStaffTaskView(
            @Nonnull ProcessNodeExecutionContextUIStaff<SimpleSignatureRequestActionNodeV1Config> context,
            @Nonnull AuthoredElementValues update, @Nonnull String event
    ) throws ResponseException, ProcessNodeExecutionException {
        var configuration = context.getConfigurationOfExecutingNode();
        var task = context.getThisTask();
        if (!SEND_EVENT.equals(event) || !SemiAutomaticMessageConfig.isManual(configuration.messageConfig)
                || isInvitationSent(task)) {
            throw unavailableStaffTaskEvent(event, update);
        }
        var instance = context.getThisProcessInstance();
        var recipients = requireRecipients(instance, configuration);
        var invitation = requireInvitation(update.getLiteral(SUBJECT_FIELD_ID), update.getLiteral(BODY_FIELD_ID));
        signatures.verifyDocuments(instance.getId(), task.getNodeData());
        return Optional.of(ProcessNodeExecutionResultTaskAssignedCustomer
                .invite(recipients.getFirst().communicationRequest(invitationMessage(configuration, invitation)), TASK_LINK_LABEL)
                .setRuntimeData(invitation.runtimeData())
                .setNewDeadlineKey(SIGNATURE_DEADLINE.key())
                .setClearCurrentlyAssignedUser(true)
                .setNodeData(task.getNodeData())
                .setProcessData(context.getCurrentProcessExecutionData().getProcessData()));
    }

    @Nonnull
    @Override
    public ProcessNodeCustomerView getCustomerTaskView(@Nonnull ProcessNodeExecutionContextUICustomer<SimpleSignatureRequestActionNodeV1Config> context)
            throws ResponseException {
        var task = context.getThisTask();
        if (!isInvitationSent(task)) {
            throw ResponseException.notFound();
        }
        final RecipientIdentityConfig.Recipient signer;
        try {
            signer = requireCurrentSigner(task, requireRecipients(context.getThisProcessInstance(), context.getConfigurationOfExecutingNode()));
        } catch (ProcessNodeExecutionException e) {
            throw ResponseException.internalServerError(e, e.getMessage());
        }

        var layout = signatureLayout(task.getNodeData());
        var name = new TextInputElement();
        name.setId(SIGNER_NAME_FIELD_ID);
        name.setLabel("Vor- und Nachname");
        name.setHint("Dieser Name wird zusammen mit Ihrer Signatur erfasst.");
        name.setRequired(true);
        name.setMaxCharacters(MAX_SIGNER_NAME_LENGTH);
        layout.addChild(name);
        return new ProcessNodeCustomerView(layout, events(), new AuthoredElementValues(), signer.existingIdentityId(), signer.newIdentitySlot());
    }

    @Nonnull
    @Override
    public ProcessNodeCustomerView getCompletedCustomerTaskView(
            @Nonnull ProcessNodeExecutionContextUICustomer<SimpleSignatureRequestActionNodeV1Config> context
    ) {
        return signatureReceipt(context.getConfigurationOfExecutingNode(), false).createView();
    }

    @Nonnull
    @Override
    public Optional<ProcessNodeExecutionResult> onAutoSaveFromCustomerTaskView(
            @Nonnull ProcessNodeExecutionContextUICustomer<SimpleSignatureRequestActionNodeV1Config> context,
            @Nonnull AuthoredElementValues update, @Nonnull DerivedRuntimeElementData derived
    ) {
        // The only customer input is the name submitted with the signature.
        return Optional.empty();
    }

    @Nonnull
    @Override
    public Optional<ProcessNodeExecutionResult> onEventFromCustomerTaskView(
            @Nonnull ProcessNodeExecutionContextUICustomer<SimpleSignatureRequestActionNodeV1Config> context,
            @Nonnull AuthoredElementValues update, @Nonnull DerivedRuntimeElementData derived, @Nonnull String event
    ) throws ProcessNodeExecutionException {
        if (!SIGN_EVENT.equals(event)) {
            throw new ProcessNodeExecutionExceptionUnknown("Die gewählte Aktion ist für die Signaturaufgabe nicht verfügbar.");
        }

        var instance = context.getThisProcessInstance();
        var configuration = context.getConfigurationOfExecutingNode();
        var task = context.getThisTask();
        var recipients = requireRecipients(instance, configuration);
        var signer = requireCurrentSigner(task, recipients);
        // The platform stores a new identity together with the result of this event.
        var identity = signer.isNew() ? context.getNewIdentity() : instance.getIdentities().get(signer.identityId());
        if (identity == null) {
            throw new ProcessNodeExecutionExceptionInvalidAssignment(WRONG_SIGNER);
        }

        var name = StringUtils.toNullableTrimmedString(derived.getEffectiveValues().get(SIGNER_NAME_FIELD_ID));
        if (name == null || name.length() > MAX_SIGNER_NAME_LENGTH) {
            throw new ProcessNodeExecutionExceptionInvalidConfiguration("Geben Sie Ihren Vor- und Nachnamen an.");
        }

        signatures.verifyDocuments(instance.getId(), task.getNodeData());
        var complete = signer == recipients.getLast();
        var data = addSignature(task.getNodeData(), Map.of(IDENTITY_ID, signer.identityId(), "name", name, "identityType", identity.type().name()), complete);
        ProcessNodeExecutionResult result;
        if (complete) {
            result = new ProcessNodeExecutionResultTaskCompleted().setViaPort(OUTPUT_PORT).setRuntimeData(Map.of());
        } else {
            var invitation = requireInvitation(task.getRuntimeData().get(SUBJECT_FIELD_ID), task.getRuntimeData().get(BODY_FIELD_ID));
            final ProcessNodeExecutionResultCommunicationRequest request;
            try {
                request = recipients.get(recipients.indexOf(signer) + 1).communicationRequest(invitationMessage(configuration, invitation));
            } catch (ProcessNodeExecutionExceptionInvalidConfiguration e) {
                throw new ProcessNodeExecutionExceptionTaskConflict(
                        "Ihre Signatur konnte wegen fehlerhafter Einstellungen nicht gespeichert werden. Bitte wenden Sie sich an die zuständige Stelle.",
                        e.getMessage()
                );
            }
            result = ProcessNodeExecutionResultTaskAssignedCustomer.handOffTo(
                    request, TASK_LINK_LABEL, signatureReceipt(configuration, true)).setRuntimeData(invitation.runtimeData());
        }
        context.getLogger().logf(ProcessNodeExecutionLogLevel.Info, false, true, true, null, signer.identityId(),
                identity.title(), "Einfache elektronische Signatur erfasst", Map.of(),
                "Die Identität %s hat die Dokumente einfach elektronisch unterzeichnet.",
                StringUtils.quote(ProcessHistoryLabels.nameOrId(signer.identityId(), identity.title())));
        return Optional.of(result.setNodeData(data).setProcessData(task.getProcessData()));
    }

    @Nonnull
    @Override
    public String generateExecutionSummary(@Nonnull ProcessNodeExecutionSummaryContext<SimpleSignatureRequestActionNodeV1Config> context) {
        var data = context.thisTask().getNodeData();
        var summary = new ExecutionSummaryMarkdown(context);
        var signedBy = entries(data, SIGNATURES).stream()
                .map(item -> "- " + text(item.get("name")) + " (" + summary.identity(item.get(IDENTITY_ID)) + ")" + summary.at(item.get("signedAt")))
                .collect(Collectors.joining("\n"));
        return "Die Dokumente wurden von den angefragten Beteiligten einfach elektronisch unterzeichnet."
                + section("Signaturen", signedBy)
                + section("Unterzeichnete Dokumente", documentLinks(data))
                + detail("Kurzbeschreibung", context.thisNode().getDescription());
    }

    @Nonnull
    @Override
    public AuthoredElementValues cleanConfigurationForExport(@Nonnull AuthoredElementValues configuration) {
        configuration.remove(RECIPIENTS_FIELD_ID);
        AssignmentContextPreset.removeForExport(configuration, SemiAutomaticMessageConfig.ManualContent.ASSIGNMENT_FIELD_ID);
        configuration.remove(SemiAutomaticMessageConfig.LayoutConfig.SIGNATURE_DEPARTMENT_FIELD_ID_1);
        configuration.remove(SemiAutomaticMessageConfig.LayoutConfig.SIGNATURE_DEPARTMENT_FIELD_ID_2);
        return configuration;
    }

    @Nonnull
    private static ProcessNodeCustomerReceipt signatureReceipt(@Nonnull SimpleSignatureRequestActionNodeV1Config configuration,
                                                               boolean awaitingMoreSignatures) {
        var text = "Ihre elektronische Signatur ist für die angezeigten Dokumente im Vorgang gespeichert.";
        if (awaitingMoreSignatures) {
            text += " Weitere Beteiligte werden noch um ihre Signatur gebeten. Für diese Unterzeichnung müssen Sie nichts weiter tun.";
        }
        return new ProcessNodeCustomerReceipt(
                "Ihre Signatur wurde erfasst",
                text,
                configuration.successHint
        );
    }

    @Nonnull
    private CommunicationMessage invitationMessage(
            @Nonnull SimpleSignatureRequestActionNodeV1Config configuration, @Nonnull Invitation invitation
    ) throws ProcessNodeExecutionExceptionInvalidConfiguration {
        return new CommunicationMessage.Builder()
                .subject(invitation.subject())
                .body(MarkdownRenderer.renderPlainText(invitation.body()))
                .markdownBody(invitation.body())
                .signatureDepartment(SemiAutomaticMessageConfig.resolveSignatureDepartment(configuration.messageConfig, departments))
                .build();
    }

    @Nonnull
    private static RichTextContentElement recipientList(@Nonnull ProcessInstanceEntity instance,
                                                        @Nonnull SimpleSignatureRequestActionNodeV1Config configuration) throws ResponseException {
        List<RecipientIdentityConfig.Recipient> recipients;
        try {
            recipients = requireRecipients(instance, configuration);
        } catch (ProcessNodeExecutionException e) {
            throw ResponseException.internalServerError(e, e.getMessage());
        }
        var list = IntStream.range(0, recipients.size())
                .mapToObj(index -> (index + 1) + ". " + recipientLabel(recipients.get(index), instance))
                .collect(Collectors.joining("\n"));
        var content = new RichTextContentElement().setContent("**Unterzeichnende**\n\n" + list
                + "\n\nProsuna versendet die Anfragen in dieser Reihenfolge.");
        content.setId("signature-recipients");
        return content;
    }

    @Nonnull
    private static String recipientLabel(@Nonnull RecipientIdentityConfig.Recipient signer, @Nonnull ProcessInstanceEntity instance) {
        if (signer.isNew()) {
            return text(signer.title()) + " (Einladung an " + text(signer.configuredEmailAddress()) + ")";
        }
        var identity = instance.getIdentities().get(signer.identityId());
        var attributes = identity.attributes();
        var recipient = Stream.of(identity.emailAddress(), attributes.get("name"),
                        Stream.of(attributes.get("given_name"), attributes.get("family_name"))
                                .map(StringUtils::toNullableTrimmedString).filter(Objects::nonNull).collect(Collectors.joining(" ")))
                .map(StringUtils::toNullableTrimmedString).filter(Objects::nonNull).findFirst().orElse(null);
        var identityLabel = ProcessHistoryLabels.nameOrId(identity.identityId(), identity.title());
        return text(identityLabel) + (recipient == null || recipient.equals(identityLabel) ? "" : " (" + text(recipient) + ")");
    }

    @Nonnull
    private static List<RecipientIdentityConfig.Recipient> requireRecipients(@Nonnull ProcessInstanceEntity instance,
                                                   @Nonnull SimpleSignatureRequestActionNodeV1Config configuration)
            throws ProcessNodeExecutionException {
        if (configuration.recipients == null || configuration.recipients.isEmpty()) {
            throw new ProcessNodeExecutionExceptionInvalidConfiguration("Legen Sie mindestens eine unterzeichnende Person oder Organisation fest.");
        }
        var recipients = new LinkedHashMap<String, RecipientIdentityConfig.Recipient>();
        for (var configured : configuration.recipients) {
            var recipient = RecipientIdentityConfig.resolve(configured.recipientMode, configured.identityId, configured.newRecipient, instance);
            var identityId = recipient.identityId();
            if (recipients.putIfAbsent(identityId, recipient) != null) {
                throw new ProcessNodeExecutionExceptionInvalidConfiguration("Legen Sie für jeden Eintrag eine andere unterzeichnende Identität fest.");
            }
            if (recipient.isNew()) {
                // Every address is checked before the first request, so nobody signs in vain.
                recipient.requireEmailAddress();
                if (allowsUnconfirmedMail(recipient.newIdentitySlot())) {
                    throw new ProcessNodeExecutionExceptionInvalidConfiguration(UNCONFIRMED_MAIL);
                }
            } else if (instance.getIdentities() == null || !instance.getIdentities().containsKey(identityId)) {
                throw new ProcessNodeExecutionExceptionInvalidAssignment(
                        "Die für die Unterzeichnung ausgewählte Identität %s ist im Vorgang nicht vorhanden.", StringUtils.quote(identityId));
            }
        }
        return List.copyOf(recipients.values());
    }

    /** The number of signatures determines whose turn it is, because a new signer has no assigned identity yet. */
    @Nonnull
    private static RecipientIdentityConfig.Recipient requireCurrentSigner(@Nonnull ProcessInstanceTaskEntity task,
                                                                          @Nonnull List<RecipientIdentityConfig.Recipient> recipients)
            throws ProcessNodeExecutionExceptionInvalidAssignment {
        var signaturesSoFar = entries(task.getNodeData(), SIGNATURES).size();
        var signer = signaturesSoFar < recipients.size() ? recipients.get(signaturesSoFar) : null;
        var assignedIdentityId = task.getAssignedCustomerIdentityId();
        if (signer == null || !isInvitationSent(task) || assignedIdentityId != null && !assignedIdentityId.equals(signer.identityId())) {
            throw new ProcessNodeExecutionExceptionInvalidAssignment(WRONG_SIGNER);
        }
        return signer;
    }

    /** Dispatch stores the message for the following requests. The assigned identity does not tell: a new signer has none. */
    private static boolean isInvitationSent(@Nonnull ProcessInstanceTaskEntity task) {
        return task.getRuntimeData() != null && task.getRuntimeData().containsKey(SUBJECT_FIELD_ID);
    }

    @Nonnull
    private static Invitation requireInvitation(@Nullable Object subject, @Nullable Object body)
            throws ProcessNodeExecutionExceptionInvalidConfiguration {
        var subjectText = StringUtils.toNullableTrimmedString(subject);
        var bodyText = StringUtils.toNullableTrimmedString(body);
        if (subjectText == null || bodyText == null) {
            throw new ProcessNodeExecutionExceptionInvalidConfiguration("Geben Sie einen Betreff und eine Nachricht für die Signaturanforderung ein.");
        }
        return new Invitation(subjectText, bodyText);
    }

    private record Invitation(@Nonnull String subject, @Nonnull String body) {
        @Nonnull
        private Map<String, Object> runtimeData() {
            return Map.of(SUBJECT_FIELD_ID, subject, BODY_FIELD_ID, body);
        }
    }
}
