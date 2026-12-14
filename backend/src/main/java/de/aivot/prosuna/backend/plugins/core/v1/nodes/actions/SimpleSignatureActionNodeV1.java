package de.aivot.prosuna.backend.plugins.core.v1.nodes.actions;

import com.fasterxml.jackson.annotation.JsonIgnore;
import de.aivot.prosuna.backend.process.services.AssignmentContextAssigneeResolverService;
import de.aivot.prosuna.backend.elements.exceptions.ElementDataConversionException;
import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.elements.form.input.AssignmentContextInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.AssignmentContextInputElementValue;
import de.aivot.prosuna.backend.elements.models.elements.form.input.DomainAndUserSelectProcessAccessConstraint;
import de.aivot.prosuna.backend.elements.models.elements.layout.ConfigLayoutElement;
import de.aivot.prosuna.backend.elements.utils.ElementPOJOMapper;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.plugins.core.CorePlugin;
import de.aivot.prosuna.backend.process.enums.ProcessNodeExecutionType;
import de.aivot.prosuna.backend.process.enums.ProcessNodeType;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionException;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionInvalidAssignment;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionInvalidConfiguration;
import de.aivot.prosuna.backend.process.models.ProcessNodeDeadlineDefinition;
import de.aivot.prosuna.backend.process.models.ProcessNodeDefinition;
import de.aivot.prosuna.backend.process.models.ProcessNodeOutput;
import de.aivot.prosuna.backend.process.models.ProcessNodePort;
import de.aivot.prosuna.backend.process.models.ProcessNodeStaffView;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResult;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskAssigned;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskCompleted;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeDefinitionConfigurationLayoutContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionContextUIStaff;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionInitContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionSummaryContext;
import de.aivot.prosuna.backend.process.permissions.ProcessPermissionProvider;
import de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown;
import jakarta.annotation.Nonnull;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.SimpleSignatureSupport.*;
import static de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.SimpleSignatureActionNodeV1Config.ASSIGNMENT_CONTEXT_FIELD_ID;
import static de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown.detail;
import static de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown.section;

/** Waits for an explicit signature by a staff member and records the selected file versions. */
@Component
public class SimpleSignatureActionNodeV1 implements ProcessNodeDefinition<SimpleSignatureActionNodeV1Config> {
    public static final String NODE_KEY = "simple_signature";

    private static final ProcessNodeDeadlineDefinition PROCESSING_DEADLINE = new ProcessNodeDeadlineDefinition(
            "processing", "Unterzeichnung", "Die Frist beginnt mit der Zuweisung der Mitarbeitendenaufgabe.",
            new ProcessNodePort("processing_overdue", "Fristüberschreitung: Unterzeichnung", "Die Frist ist ohne Signatur abgelaufen.")
    );

    private final AssignmentContextAssigneeResolverService assigneeResolver;
    private final SimpleSignatureSupport signatures;

    public SimpleSignatureActionNodeV1(AssignmentContextAssigneeResolverService assigneeResolver, SimpleSignatureSupport signatures) {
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
        return new ProcessNodeExecutionType[]{ProcessNodeExecutionType.Manual};
    }

    @Nonnull
    @Override
    public String getName() {
        return "Einfache elektronische Signatur (intern)";
    }

    @Nonnull
    @Override
    public String getAbstract() {
        return "Mitarbeiter:innen unterzeichnen Dokumente mit einer einfachen elektronischen Signatur.";
    }

    @Nonnull
    @Override
    public String getDescription() {
        return """
                # Wofür verwenden Sie dieses Prozesselement?

                Lassen Sie Dokumente eines Vorgangs durch eine mitarbeitende Person einfach elektronisch unterzeichnen.

                # Was richten Sie ein?

                Wählen Sie unter **„Anlagensätze“** die Sammlungen mit den Dokumenten aus. Unter **„Verantwortlicher Personenkreis“** legen Sie fest, wem Prosuna die Aufgabe zuweisen kann. Bei Bedarf können Sie eine Frist für die Unterzeichnung einrichten.

                # Was passiert bei der Ausführung?

                Prosuna weist die Aufgabe einer berechtigten Person zu. Die bearbeitende Person kann die Dokumente prüfen und mit „Dokumente elektronisch signieren“ die Signatur abgeben. Der Vorgang wird über „Dokumente unterzeichnet“ fortgesetzt. Bei Ablauf einer strikten Frist endet die Aufgabe über „Fristüberschreitung: Unterzeichnung“.

                # Welches Ergebnis steht danach bereit?

                Im Verlauf stehen die unterzeichnende Person, der Zeitpunkt und Links zu den Dokumenten. Die Elementdaten enthalten die Erklärung und die zugehörigen Dateifassungen mit ihren Prüfwerten.

                # Wie sieht ein Beispiel aus?

                Nach der Dokumentenerstellung unterzeichnet eine mitarbeitende Person das erzeugte PDF in der Bearbeitungsoberfläche. Ein nachfolgendes Prozesselement kann die Signaturdaten weiterverarbeiten.

                # Was ist zu beachten?

                Die Signatur wird im Vorgang erfasst. Verwenden Sie das Prozesselement für Erklärungen, für die eine einfache elektronische Signatur ausreicht. Weitere Mitarbeiter:innen mit der Berechtigung zum Bearbeiten der Aufgabe können sie ebenfalls unterzeichnen. Prosuna erfasst das tatsächlich handelnde Konto.
                """;
    }

    @Nonnull
    @Override
    public Class<SimpleSignatureActionNodeV1Config> getNodeConfigurationClass() {
        return SimpleSignatureActionNodeV1Config.class;
    }

    @Nonnull
    @Override
    @JsonIgnore
    public ConfigLayoutElement getConfigurationLayout(@Nonnull ProcessNodeDefinitionConfigurationLayoutContext context) throws ResponseException {
        try {
            ConfigLayoutElement layout = ElementPOJOMapper.createFromPOJO(getNodeConfigurationClass());
            layout.findChild(ASSIGNMENT_CONTEXT_FIELD_ID, AssignmentContextInputElement.class).ifPresent(field -> {
                field.setHeadline("Verantwortlicher Personenkreis");
                field.setPlaceholder("Organisationseinheit, Team oder Mitarbeiter:in suchen");
                field.setAllowedTypes(List.of("orgUnit", "team", "user"));
                field.setProcessAccessConstraint(new DomainAndUserSelectProcessAccessConstraint()
                        .setProcessId(context.processDefinition().getId())
                        .setProcessVersion(context.processDefinitionVersion().getProcessVersion())
                        .setRequiredPermissions(List.of(ProcessPermissionProvider.PROCESS_INSTANCE_EDIT_TASK)));
            });
            return layout;
        } catch (ElementDataConversionException e) {
            throw ResponseException.internalServerError(e, "Die Einstellungen für die interne Signatur konnten nicht geladen werden.");
        }
    }

    @Nonnull
    @Override
    public List<ProcessNodePort> getPorts(@Nonnull SimpleSignatureActionNodeV1Config configuration) {
        return ports();
    }

    @Nonnull
    @Override
    public List<ProcessNodeDeadlineDefinition> getDeadlines(@Nonnull SimpleSignatureActionNodeV1Config configuration) {
        return List.of(PROCESSING_DEADLINE);
    }

    @Nonnull
    @Override
    public List<ProcessNodeOutput> getOutputs() {
        return outputs("userId: string; name: string");
    }

    @Nonnull
    @Override
    public Optional<AssignmentContextInputElementValue> getTaskAssignmentContext(@Nonnull SimpleSignatureActionNodeV1Config configuration) {
        return Optional.ofNullable(AssignmentContextInputElement._formatValue(configuration.assignmentContext));
    }

    @Override
    public ProcessNodeExecutionResult init(@Nonnull ProcessNodeExecutionInitContext<SimpleSignatureActionNodeV1Config> context)
            throws ProcessNodeExecutionException {
        var configuration = context.getConfigurationOfExecutingNode();
        var assignment = getTaskAssignmentContext(configuration).orElseThrow(() ->
                new ProcessNodeExecutionExceptionInvalidConfiguration("Richten Sie den verantwortlichen Personenkreis für die Unterzeichnung ein."));
        var node = context.getThisNode();
        var instance = context.getThisProcessInstance();
        var task = context.getThisTask();
        var assignee = assigneeResolver.resolveAssignee(node.getProcessId(), node.getProcessVersion(), instance.getId(),
                node.getId(), task.getId(), task.getPreviousProcessInstanceTaskId(), instance.getAssignedUserId(),
                assignment, List.of(ProcessPermissionProvider.PROCESS_INSTANCE_EDIT_TASK)
        ).orElseThrow(() -> new ProcessNodeExecutionExceptionInvalidAssignment(
                "Im verantwortlichen Personenkreis wurde keine berechtigte Person gefunden. Prüfen Sie den Personenkreis und seine Berechtigungen."));
        return ProcessNodeExecutionResultTaskAssigned.of(assignee)
                .setNewDeadlineKey(PROCESSING_DEADLINE.key())
                .setRuntimeData(Map.of())
                .setNodeData(signatures.prepare(instance.getId(), configuration.attachmentSetDataKeys))
                .setProcessData(context.getCurrentProcessExecutionData().getProcessData());
    }

    @Nonnull
    @Override
    public ProcessNodeStaffView getStaffTaskView(@Nonnull ProcessNodeExecutionContextUIStaff<SimpleSignatureActionNodeV1Config> context) {
        var data = context.getThisTask().getNodeData();
        return new ProcessNodeStaffView(signatureLayout(data), events(), new AuthoredElementValues());
    }

    @Nonnull
    @Override
    public Optional<ProcessNodeExecutionResult> onEventFromStaffTaskView(
            @Nonnull ProcessNodeExecutionContextUIStaff<SimpleSignatureActionNodeV1Config> context,
            @Nonnull AuthoredElementValues update, @Nonnull String event
    ) throws ResponseException, ProcessNodeExecutionException {
        if (!SIGN_EVENT.equals(event)) {
            throw unavailableStaffTaskEvent(event, update);
        }
        var nodeData = context.getThisTask().getNodeData();
        signatures.verifyDocuments(context.getThisProcessInstance().getId(), nodeData);
        var signer = context.getCallingUser();
        return Optional.of(new ProcessNodeExecutionResultTaskCompleted()
                .setViaPort(OUTPUT_PORT)
                .setNodeData(addSignature(nodeData, Map.of("userId", signer.getId(), "name", signer.getFullName()), true))
                .setProcessData(context.getCurrentProcessExecutionData().getProcessData()));
    }

    @Nonnull
    @Override
    public String generateExecutionSummary(@Nonnull ProcessNodeExecutionSummaryContext<SimpleSignatureActionNodeV1Config> context) {
        var summary = new ExecutionSummaryMarkdown(context);
        var data = context.thisTask().getNodeData();
        var signatures = entries(data, SIGNATURES);
        var signedAt = signatures.isEmpty() ? summary.completedAt() : summary.at(signatures.getFirst().get("signedAt"));
        return "Die Dokumente wurden" + signedAt + " durch " + summary.actor() + " einfach elektronisch unterzeichnet."
                + section("Unterzeichnete Dokumente", documentLinks(data))
                + detail("Kurzbeschreibung", context.thisNode().getDescription());
    }

    @Nonnull
    @Override
    public AuthoredElementValues cleanConfigurationForExport(@Nonnull AuthoredElementValues configuration) {
        configuration.remove(ASSIGNMENT_CONTEXT_FIELD_ID);
        return configuration;
    }
}
