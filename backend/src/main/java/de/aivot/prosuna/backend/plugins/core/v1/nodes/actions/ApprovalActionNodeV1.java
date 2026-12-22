package de.aivot.prosuna.backend.plugins.core.v1.nodes.actions;

import com.fasterxml.jackson.annotation.JsonIgnore;
import de.aivot.prosuna.backend.core.services.JsonMapperFactory;
import de.aivot.prosuna.backend.elements.enums.ElementDisplayContext;
import de.aivot.prosuna.backend.elements.enums.ValueFunctionType;
import de.aivot.prosuna.backend.elements.exceptions.ElementDataConversionException;
import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.ElementDerivationOptions;
import de.aivot.prosuna.backend.elements.models.ElementDerivationRequest;
import de.aivot.prosuna.backend.elements.models.elements.BaseElement;
import de.aivot.prosuna.backend.elements.models.elements.BaseFormElement;
import de.aivot.prosuna.backend.elements.models.elements.ElementValueFunctions;
import de.aivot.prosuna.backend.elements.models.elements.ElementVisibilityFunctions;
import de.aivot.prosuna.backend.elements.models.elements.form.content.HeadlineContentElement;
import de.aivot.prosuna.backend.elements.models.elements.form.content.ProcessExecutionSummaryContentElement;
import de.aivot.prosuna.backend.elements.models.elements.form.content.RichTextContentElement;
import de.aivot.prosuna.backend.elements.models.elements.form.content.SpacerContentElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.*;
import de.aivot.prosuna.backend.elements.models.elements.layout.ConfigLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.GroupLayoutElement;
import de.aivot.prosuna.backend.elements.services.AuthoredInputValueService;
import de.aivot.prosuna.backend.elements.services.ElementDerivationService;
import de.aivot.prosuna.backend.elements.utils.ElementPOJOMapper;
import de.aivot.prosuna.backend.enums.ElementType;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.nocode.models.NoCodeExpression;
import de.aivot.prosuna.backend.nocode.models.NoCodeReference;
import de.aivot.prosuna.backend.nocode.models.NoCodeStaticValue;
import de.aivot.prosuna.backend.plugins.core.CorePlugin;
import de.aivot.prosuna.backend.plugins.core.v1.operators.common.NoCodeEqualsOperator;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.process.enums.ProcessNodeExecutionLogLevel;
import de.aivot.prosuna.backend.process.enums.ProcessNodeExecutionType;
import de.aivot.prosuna.backend.process.enums.ProcessNodeType;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionException;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionInvalidAssignment;
import de.aivot.prosuna.backend.process.models.*;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResult;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskAssigned;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskCompleted;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeDefinitionConfigurationLayoutContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionContextUIStaff;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionSummaryContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionInitContext;
import de.aivot.prosuna.backend.process.services.AssignmentContextAssigneeResolverService;
import de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown;
import de.aivot.prosuna.backend.process.utils.ProcessHistoryLabels;
import de.aivot.prosuna.backend.submission.services.ElementDataTransformService;
import de.aivot.prosuna.backend.utils.StringUtils;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;

import static de.aivot.prosuna.backend.process.permissions.ProcessInstancePermissionProvider.PROCESS_INSTANCE_EDIT_TASK;
import static de.aivot.prosuna.backend.process.permissions.ProcessInstancePermissionProvider.PROCESS_INSTANCE_READ;
import static de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown.detail;
import static de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown.section;

@Component
public class ApprovalActionNodeV1 implements ProcessNodeDefinition<ApprovalActionNodeV1Config> {
    private static final ProcessNodeDeadlineDefinition APPROVAL_DEADLINE = new ProcessNodeDeadlineDefinition(
            "approval", "Freigabeentscheidung",
            "Zeit ab Zuweisung der Aufgabe, innerhalb derer die Freigabeentscheidung getroffen werden soll.",
            new ProcessNodePort("approval_overdue", "Freigabefrist überschritten",
                    "Der Vorgang wird hier fortgesetzt, wenn die Frist überschritten und die Freigabeaufgabe automatisch beendet wurde."));

    public static final String NODE_KEY = "approval";
    private static final String TASK_VIEW_ROOT_ID = "approval-task-view";
    private static final String TASK_VIEW_REMARK_FIELD_ID = "approvalRemark";
    private static final String TASK_VIEW_ACTIONS_SPACER_ID = "approval-actions-spacer";

    private static final String MODE_DATA = "data";
    private static final String MODE_CUSTOM_CONTENT = "custom";
    private static final String MODE_PREVIOUS_NODES = "previousNodes";
    private static final String LABEL_DATA_VIEW = "Datenansicht";
    private static final String LABEL_HISTORY_EXCERPT = "Auszug aus dem Vorgangsverlauf";
    private static final String LABEL_CUSTOM_TEXT = "Eigener Text";
    private static final List<String> TASK_VIEW_PERMISSIONS = List.of(PROCESS_INSTANCE_EDIT_TASK, PROCESS_INSTANCE_READ);

    private static final String PORT_APPROVED = "approved";
    private static final String PORT_REJECTED = "rejected";

    private static final String EVENT_APPROVE = "approve";
    private static final String EVENT_REJECT = "reject";

    private static final String OUTPUT_DECISION = "decision";
    private static final String OUTPUT_REMARK = "remark";
    private static final String OUTPUT_PROCESSED_BY_USER_ID = "processedByUserId";
    private static final String OUTPUT_PROCESSED_AT = "processedAt";
    private static final String OUTPUT_UNMAPPED = "unmapped";
    private static final String SUMMARY_REVIEWED_NODES = "reviewedNodes";

    private final AssignmentContextAssigneeResolverService assigneeResolverService;
    private final ElementDataTransformService elementDataTransformService;
    private final ElementDerivationService elementDerivationService;
    private final AuthoredInputValueService authoredInputValueService;
    private final ApprovalReviewHistory reviewHistory;

    public ApprovalActionNodeV1(@Nonnull AssignmentContextAssigneeResolverService assigneeResolverService,
                                @Nonnull ElementDataTransformService elementDataTransformService,
                                @Nonnull ElementDerivationService elementDerivationService,
                                @Nonnull AuthoredInputValueService authoredInputValueService,
                                @Nonnull ApprovalReviewHistory reviewHistory) {
        this.assigneeResolverService = assigneeResolverService;
        this.elementDataTransformService = elementDataTransformService;
        this.elementDerivationService = elementDerivationService;
        this.authoredInputValueService = authoredInputValueService;
        this.reviewHistory = reviewHistory;
    }

    @Nonnull
    @Override
    public String generateExecutionSummary(@Nonnull ProcessNodeExecutionSummaryContext<ApprovalActionNodeV1Config> context) {
        var summary = new ExecutionSummaryMarkdown(context);
        var configuration = context.configurationOfExecutingNode();
        var decision = PORT_APPROVED.equals(context.viaPort()) ? "erteilt" : "abgelehnt";
        var reviewSection = switch (Objects.toString(configuration.contentMode, "")) {
            case MODE_DATA -> section(LABEL_DATA_VIEW, "Die Feldwerte finden Sie in den Elementdaten.");
            case MODE_PREVIOUS_NODES -> {
                var reviewedNodes = ExecutionSummaryMarkdown.list(summary.metadata(SUMMARY_REVIEWED_NODES))
                        .stream().map(ExecutionSummaryMarkdown::text).collect(Collectors.joining("\n- "));
                yield section(LABEL_HISTORY_EXCERPT, reviewedNodes.isEmpty()
                        ? "Für den Auszug lag keine Zusammenfassung vor."
                        : "Die Aufgabe zeigte die Zusammenfassungen dieser Prozesselemente.\n\n- " + reviewedNodes);
            }
            case MODE_CUSTOM_CONTENT -> section(LABEL_CUSTOM_TEXT, configuration.customContent);
            default -> "";
        };
        return "Die Freigabe wurde" + summary.eventAt(OUTPUT_PROCESSED_AT) + " durch " + summary.actor() + " " + decision + "."
                + section("Vermerk", summary.data(OUTPUT_REMARK))
                + section("Freigabekriterien", configuration.criteria)
                + reviewSection
                + detail("Kurzbeschreibung", context.thisNode().getDescription());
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
        return "Freigabe einholen";
    }

    @Nonnull
    @Override
    public String getAbstract() {
        return "Holt eine dokumentierte Freigabeentscheidung ein und setzt den Vorgang je nach Ergebnis fort.";
    }

    @Nonnull
    @Override
    public String getDescription() {
        return """
                # Wofür verwenden Sie dieses Prozesselement?

                Lassen Sie Vorgangsdaten, vorangegangene Schritte oder eigene Inhalte fachlich prüfen. Die zuständige Person entscheidet anhand Ihrer Freigabekriterien. Über die Ausgänge legen Sie fest, wie der Vorgang nach einer Freigabe oder Ablehnung weitergeht.

                # Was richten Sie ein?

                Beschreiben Sie unter **„Freigabekriterien“**, was geprüft werden soll und unter welchen Voraussetzungen eine Freigabe erteilt werden darf. Sie können die Kriterien als Text oder Checkliste formulieren.

                Unter **„Was soll zur Prüfung angezeigt werden?“** wählen Sie, welche Informationen die zuständige Person zusätzlich zu den Freigabekriterien in der Aufgabe sieht.

                - **Auszug aus dem Vorgangsverlauf.** Wenn Sie das Prozesselement hinzufügen, ist diese Option vorausgewählt. Wenn Sie keine Prozesselemente auswählen, zeigt die Aufgabe die jüngste verfügbare Zusammenfassung auf dem durchlaufenen Prozesspfad. Dabei überspringt Prosuna Elemente der Ablaufsteuerung. Unter **„Zu prüfende Prozesselemente“** können Sie vorangegangene Schritte auswählen. Ihre gespeicherten Zusammenfassungen erscheinen in der Reihenfolge der Ausführung. Bei wiederholten Schritten zählt für jedes ausgewählte Prozesselement die letzte Ausführung.
                - **Datenansicht.** Gestalten Sie unter **„Ansicht für die Prüfung“** eine UI-Definition mit Feldern und Hinweisen. Dort können Vorgangsdaten angezeigt, ergänzt oder geändert werden.
                - **Eigener Text.** Beschreiben Sie unter **„Text für die Prüfung“** den Prüfgegenstand, etwa wenn die Prüfung in einem Fachsystem stattfindet.

                Legen Sie unter **„Verantwortlicher Personenkreis“** fest, welche Organisationseinheiten, Teams oder Mitarbeiter:innen für die Aufgabe infrage kommen. Optional stellen Sie Bevorzugungen für die Zuweisung ein.

                Unter **„Fristen“** können Sie für die Freigabeentscheidung eine Frist in Tagen festlegen. Mit **„Aufgabe bei Fristüberschreitung beenden“** läuft der Vorgang bei Fristablauf automatisch weiter.

                # Was passiert bei der Ausführung?

                Prosuna erstellt eine Mitarbeitendenaufgabe und weist sie einer berechtigten Person aus dem gewählten Personenkreis zu. Diese Person sieht die Freigabekriterien und die zu prüfenden Inhalte. Unter **„Freigabeentscheidung“** kann sie einen Vermerk ergänzen und **„Freigabe erteilen“** oder **„Freigabe ablehnen“** wählen.

                Bis zur Entscheidung wartet dieser Schritt. Danach wird die Aufgabe abgeschlossen und der Vorgang über **„Freigabe erteilt“** beziehungsweise **„Freigabe abgelehnt“** fortgesetzt.

                Haben Sie eine automatische Beendigung bei Fristüberschreitung eingerichtet, kann die Aufgabe stattdessen ohne fachliche Entscheidung enden. Der Vorgang folgt dann dem Ausgang **„Freigabefrist überschritten“**.

                # Welches Ergebnis steht danach bereit?

                Nach einer Entscheidung stehen das Ergebnis, ein gegebenenfalls erfasster Vermerk sowie Angaben zur entscheidenden Person und zum Zeitpunkt in den Elementdaten bereit. Über die Datenzuordnung können Sie diese Ergebnisse zusätzlich in die Vorgangsdaten übernehmen.

                Bei einer Datenansicht werden die Angaben aus Feldern mit Datenschlüssel in die Vorgangsdaten übernommen. Das gilt sowohl bei einer Freigabe als auch bei einer Ablehnung.

                Der Vorgangsverlauf hält fest, wer wann entschieden hat und wie die Entscheidung ausgefallen ist. Die Zusammenfassung enthält die Freigabekriterien und den erfassten Vermerk. Unter **„Datenansicht“** verweist sie auf die Feldwerte in den Elementdaten. Unter **„Auszug aus dem Vorgangsverlauf“** nennt sie die Prozesselemente, deren Zusammenfassungen angezeigt wurden. Unter **„Eigener Text“** zeigt sie den Text für die Prüfung. Bei automatischer Beendigung hält der Verlauf den Fristablauf fest.

                # Wie sieht ein Beispiel aus?

                Vor dem Versand eines Schreibens soll eine zuständige Person prüfen, ob die fachlichen Voraussetzungen erfüllt sind.

                Beschreiben Sie diese Voraussetzungen als Freigabekriterien und wählen Sie einen Personenkreis aus. Stellen Sie die benötigten Angaben über eine Datenansicht bereit.

                Verbinden Sie **„Freigabe erteilt“** mit dem Versand des Schreibens und **„Freigabe abgelehnt“** mit einer Aufgabe zur Überarbeitung. Die prüfende Person kann im Vermerk erläutern, welche Voraussetzungen noch fehlen.

                # Was ist zu beachten?

                Die zuständige Person braucht am Vorgang die Berechtigungen **„Vorgang anzeigen“** und **„Aufgaben bearbeiten“**. Wenn Sie **„Auszug aus dem Vorgangsverlauf“** wählen, erscheinen die Karten unter **„Zusammenfassungen zur Prüfung“**. Mit **„Prozess anzeigen“** führt **„Im Vorgangsverlauf ansehen“** zur konkreten Ausführung. Dort finden Sie auch die Aufgabendetails und Datenänderungen.

                Die Auswahl vorangegangener Prozesselemente verwendet deren Datenschlüssel. Prüfen Sie die Auswahl, wenn Sie einen dieser Datenschlüssel ändern oder das Freigabeelement einzeln importieren.

                Pflichtangaben und Feldprüfungen in der Datenansicht gelten bei beiden Entscheidungen. Richten Sie die Felder bei einer reinen Prüfung so ein, dass die zuständige Person die Angaben nur lesen kann.

                Ist keine bevorzugte Person verfügbar, kann Prosuna die Aufgabe einer anderen berechtigten Person aus dem Personenkreis zuweisen.

                Ohne automatische Beendigung bleibt die Aufgabe nach Fristüberschreitung bearbeitbar. Prosuna markiert sie als überfällig.
                """;
    }

    @Nonnull
    @Override
    @JsonIgnore
    public ConfigLayoutElement getConfigurationLayout(@Nonnull ProcessNodeDefinitionConfigurationLayoutContext context) throws ResponseException {
        ConfigLayoutElement layout;
        try {
            layout = ElementPOJOMapper.createFromPOJO(ApprovalActionNodeV1Config.class);
        } catch (ElementDataConversionException e) {
            throw ResponseException.internalServerError(e, "Die Konfiguration des Prozesselements konnte nicht geladen werden.");
        }

        var fallbackMode = defaultContentMode(context.thisNode().getConfiguration());
        layout
                .findChild(ApprovalActionNodeV1Config.CONTENT_MODE_FIELD_ID, SelectInputElement.class)
                .ifPresent(contentModeField -> {
                    contentModeField.setValue(new ElementValueFunctions()
                            .setType(ValueFunctionType.NoCode)
                            .setNoCode(new NoCodeStaticValue(fallbackMode)));
                    contentModeField.setOptions(List.of(
                            SelectInputElementOption.of(MODE_PREVIOUS_NODES, LABEL_HISTORY_EXCERPT),
                            SelectInputElementOption.of(MODE_DATA, LABEL_DATA_VIEW),
                            SelectInputElementOption.of(MODE_CUSTOM_CONTENT, LABEL_CUSTOM_TEXT)
                    ));
                });

        // Configure the ui definition modeling field
        layout
                .findChild(ApprovalActionNodeV1Config.DATA_CONTENT_FIELD_ID, UiDefinitionInputElement.class)
                .ifPresent(dataContentField -> {
                    dataContentField.setElementType(ElementType.GroupLayout);
                    dataContentField.setVisibility(buildModeVisibility(MODE_DATA));
                    dataContentField.setDisplayContext(ElementDisplayContext.StaffFacing);
                });

        // Configure the text content field
        layout
                .findChild(ApprovalActionNodeV1Config.CUSTOM_CONTENT_FIELD_ID, RichTextInputElement.class)
                .ifPresent(customContentField -> {
                    customContentField.setVisibility(buildModeVisibility(MODE_CUSTOM_CONTENT));
                });

        layout
                .findChild(ApprovalActionNodeV1Config.PREVIOUS_NODES_FIELD_ID, MultiCheckboxInputElement.class)
                .ifPresent(field -> {
                    field.setVisibility(buildModeVisibility(MODE_PREVIOUS_NODES));
                    field.setOptions(reviewHistory.options(context.thisNode()));
                });

        layout
                .findChild(ApprovalActionNodeV1Config.ASSIGNMENT_CONTEXT_FIELD_ID, AssignmentContextInputElement.class)
                .ifPresent(assignmentContextField -> {
                    assignmentContextField.setAllowedTypes(List.of("orgUnit", "team", "user"));
                    assignmentContextField.setProcessAccessConstraint(new DomainAndUserSelectProcessAccessConstraint()
                            .setProcessId(context.processDefinition().getId())
                            .setProcessVersion(context.processDefinitionVersion().getProcessVersion())
                            .setRequiredPermissions(TASK_VIEW_PERMISSIONS));
                });

        return layout;
    }

    @Nonnull
    @Override
    public List<ProcessNodeDeadlineDefinition> getDeadlines(@Nonnull ApprovalActionNodeV1Config configuration) {
        return List.of(APPROVAL_DEADLINE);
    }

    @Nonnull
    @Override
    public Optional<AssignmentContextInputElementValue> getTaskAssignmentContext(@Nonnull ApprovalActionNodeV1Config configuration) {
        return Optional.ofNullable(configuration.assignmentContext);
    }

    @Nonnull
    @Override
    public List<ProcessNodePort> getPorts(@Nonnull ApprovalActionNodeV1Config configuration) {
        return List.of(
                new ProcessNodePort(
                        PORT_APPROVED,
                        "Freigabe erteilt",
                        "Der Vorgang wird hier fortgesetzt, nachdem die zuständige Person die Freigabe erteilt hat."
                ),
                new ProcessNodePort(
                        PORT_REJECTED,
                        "Freigabe abgelehnt",
                        "Der Vorgang wird hier fortgesetzt, nachdem die zuständige Person die Freigabe abgelehnt hat."
                )
        );
    }

    @Nonnull
    @Override
    public List<ProcessNodeOutput> getOutputs() {
        return List.of(
                new ProcessNodeOutput(
                        OUTPUT_DECISION,
                        "Entscheidung",
                        "Gibt an, ob die Freigabe erteilt („approved“) oder abgelehnt („rejected“) wurde.",
                        "\"approved\" | \"rejected\""
                ),
                new ProcessNodeOutput(
                        OUTPUT_REMARK,
                        "Vermerk",
                        "Der bei der Freigabe oder Ablehnung erfasste Vermerk. Ohne Angabe ist der Wert null.",
                        "string | null"
                ),
                new ProcessNodeOutput(
                        OUTPUT_PROCESSED_BY_USER_ID,
                        "Entschieden durch",
                        "Die Kennung des Kontos der Person, die die Entscheidung getroffen hat.",
                        "string"
                ),
                new ProcessNodeOutput(
                        OUTPUT_PROCESSED_AT,
                        "Entschieden am",
                        "Der Zeitpunkt der Entscheidung im ISO-Format.",
                        "string"
                ),
                new ProcessNodeOutput(
                        OUTPUT_UNMAPPED,
                        "Feldwerte nach Element-ID",
                        "Fasst die Werte der Eingabefelder und den Vermerk unter ihren Element-IDs zusammen.",
                        "Record<string, unknown>"
                )
        );
    }

    @Nonnull
    @Override
    public ProcessNodeDefinitionMetadata getMetadata(@Nonnull ProcessNodeEntity processNodeEntity,
                                                     @Nonnull ApprovalActionNodeV1Config configuration,
                                                     @Nonnull ProcessNodeDefinitionMetadata previousMetadata) {
        if (MODE_DATA.equals(configuration.contentMode)) {
            return ProcessNodeDefinitionMetadata
                    .reuse(previousMetadata)
                    .withLayout(configuration.dataContent, processNodeEntity, ApprovalActionNodeV1Config.DATA_CONTENT_FIELD_ID);
        }
        return previousMetadata;
    }

    @Override
    public ProcessNodeExecutionResult init(@Nonnull ProcessNodeExecutionInitContext<ApprovalActionNodeV1Config> context) throws ProcessNodeExecutionException {
        var config = context.getConfigurationOfExecutingNode();
        var assigneeUserId = assigneeResolverService
                .resolveAssignee(
                        context.getThisNode().getProcessId(),
                        context.getThisNode().getProcessVersion(),
                        context.getThisProcessInstance().getId(),
                        context.getThisNode().getId(),
                        context.getThisTask().getId(),
                        context.getThisTask().getPreviousProcessInstanceTaskId(),
                        context.getThisProcessInstance().getAssignedUserId(),
                        config.assignmentContext,
                        // The selected membership grants task editing. The resolver also checks both effective
                        // permissions on the concrete instance, including read access from other grants.
                        List.of(PROCESS_INSTANCE_EDIT_TASK)
                )
                .orElseThrow(() -> new ProcessNodeExecutionExceptionInvalidAssignment(
                        "Für %s konnte keine zuständige Person ermittelt werden. Prüfen Sie, ob Personen im Personenkreis den Vorgang anzeigen und die Aufgabe bearbeiten dürfen.",
                        StringUtils.quote(this.resolveNodeName(context.getThisNode()))
                ));

        return ProcessNodeExecutionResultTaskAssigned
                .of(assigneeUserId)
                .setNewDeadlineKey(APPROVAL_DEADLINE.key())
                .setProcessData(new LinkedHashMap<>(context.getCurrentProcessExecutionData().getProcessData()))
                .setNodeData(Map.of())
                .setRuntimeData(Map.of());
    }

    @Nonnull
    @Override
    public ProcessNodeStaffView getStaffTaskView(@Nonnull ProcessNodeExecutionContextUIStaff<ApprovalActionNodeV1Config> context) throws ResponseException {
        var config = context.getConfigurationOfExecutingNode();
        var layout = buildStaffTaskLayout(config, reviewItems(context, config));
        var events = List.of(
                new TaskViewEvent("Freigabe erteilen", EVENT_APPROVE),
                new TaskViewEvent("Freigabe ablehnen", EVENT_REJECT)
        );
        return ProcessNodeStaffView.ofPrefilled(context, layout, events, prefilledValues(layout, context));
    }

    @Nonnull
    private AuthoredElementValues prefilledValues(@Nonnull GroupLayoutElement layout,
                                                  @Nonnull ProcessNodeExecutionContextUIStaff<ApprovalActionNodeV1Config> context) {
        return authoredInputValueService.toPrefilledValues(layout,
                elementDataTransformService.buildEffectiveValues(layout, context.getThisTask().getProcessData()));
    }

    @Nonnull
    private GroupLayoutElement buildStaffTaskLayout(@Nonnull ApprovalActionNodeV1Config config,
                                                   @Nonnull List<ApprovalReviewHistory.ReviewItem> reviewItems) {
        var layout = new GroupLayoutElement();
        layout.setId(TASK_VIEW_ROOT_ID);

        var children = new ArrayList<BaseFormElement>();
        var criteriaHeadline = new HeadlineContentElement();
        criteriaHeadline.setId("approval-criteria-headline");
        criteriaHeadline.setContent("Freigabekriterien");
        children.add(criteriaHeadline);

        var criteriaContent = new RichTextContentElement();
        criteriaContent.setId("approval-criteria-content");
        criteriaContent.setContent(config.criteria);
        children.add(criteriaContent);

        var contentHeadline = new HeadlineContentElement();
        contentHeadline.setId("approval-content-headline");
        contentHeadline.setContent(MODE_PREVIOUS_NODES.equals(config.contentMode)
                ? "Zusammenfassungen zur Prüfung"
                : "Zu prüfende Inhalte");
        children.add(contentHeadline);

        if (MODE_DATA.equals(config.contentMode)) {
            children.add((GroupLayoutElement) JsonMapperFactory.getInstance().convertValue(config.dataContent, BaseElement.class));
        } else if (MODE_PREVIOUS_NODES.equals(config.contentMode)) {
            if (reviewItems.isEmpty()) {
                var emptyHistory = new RichTextContentElement();
                emptyHistory.setId("approval-history-empty");
                emptyHistory.setContent("Auf dem durchlaufenen Prozesspfad liegt keine Zusammenfassung zur Prüfung vor.");
                children.add(emptyHistory);
            }
            for (var index = 0; index < reviewItems.size(); index++) {
                var item = reviewItems.get(index);
                var missingSummary = item.executed()
                        ? "Für diese Ausführung liegt keine Zusammenfassung vor."
                        : "Für diesen Schritt ist im bisherigen Prozesspfad keine Ausführung verfügbar.";
                var historyContent = new ProcessExecutionSummaryContentElement()
                        .setTitle(item.label())
                        .setMarkdown(Objects.requireNonNullElse(item.markdown(), missingSummary))
                        .setHistoryHref(item.historyHref());
                historyContent.setId("approval-history-" + index);
                children.add(historyContent);
            }
        } else {
            var customContent = new RichTextContentElement();
            customContent.setId("approval-custom-content");
            customContent.setContent(config.customContent);
            children.add(customContent);
        }

        var decisionHeadline = new HeadlineContentElement();
        decisionHeadline.setId("approval-decision-headline");
        decisionHeadline.setContent("Freigabeentscheidung");
        children.add(decisionHeadline);

        var remarkField = new RichTextInputElement();
        remarkField.setId(TASK_VIEW_REMARK_FIELD_ID);
        remarkField.setLabel("Vermerk");
        remarkField.setHint("Erläutern Sie Ihre Entscheidung oder halten Sie Hinweise für die weitere Bearbeitung fest.");
        remarkField.setRequired(false);
        remarkField.setWeight(6.0);
        children.add(remarkField);

        var actionsSpacer = new SpacerContentElement();
        actionsSpacer.setId(TASK_VIEW_ACTIONS_SPACER_ID);
        actionsSpacer.setHeight("8");
        children.add(actionsSpacer);

        layout.setChildren(children);
        return layout;
    }

    @Nonnull
    @Override
    public Optional<ProcessNodeExecutionResult> onEventFromStaffTaskView(@Nonnull ProcessNodeExecutionContextUIStaff<ApprovalActionNodeV1Config> context,
                                                                         @Nonnull AuthoredElementValues update,
                                                                         @Nonnull String event) throws ResponseException {
        var port = switch (event) {
            case EVENT_APPROVE -> PORT_APPROVED;
            case EVENT_REJECT -> PORT_REJECTED;
            default -> throw unavailableStaffTaskEvent(event, update);
        };
        var approved = PORT_APPROVED.equals(port);
        var configuration = context.getConfigurationOfExecutingNode();
        var reviewItems = reviewItems(context, configuration);
        var layout = buildStaffTaskLayout(configuration, reviewItems);
        var prefilledValues = prefilledValues(layout, context);
        var derivedRuntimeData = elementDerivationService
                .derive(new ElementDerivationRequest(layout, update,
                        new ElementDerivationOptions().setPrefilledValues(prefilledValues),
                        context.getCurrentProcessExecutionData()));
        if (derivedRuntimeData.hasAnyError()) {
            throw ResponseException.badRequest(derivedRuntimeData);
        }
        var effectiveValues = derivedRuntimeData.getEffectiveValues();
        var remarkText = (String) effectiveValues.get(TASK_VIEW_REMARK_FIELD_ID);
        var processDataUiDefinitions = MODE_DATA.equals(configuration.contentMode)
                ? List.of(configuration.dataContent)
                : List.<GroupLayoutElement>of();
        var updatedProcessData = elementDataTransformService.buildUpdatedProcessData(
                processDataUiDefinitions,
                derivedRuntimeData,
                context.getThisTask().getProcessData(),
                prefilledValues
        );

        var nodeData = new LinkedHashMap<String, Object>();
        nodeData.put(OUTPUT_DECISION, port);
        nodeData.put(OUTPUT_REMARK, remarkText);
        nodeData.put(OUTPUT_PROCESSED_BY_USER_ID, context.getCallingUser().getId());
        nodeData.put(OUTPUT_PROCESSED_AT, Instant.now());
        nodeData.put(OUTPUT_UNMAPPED, effectiveValues);

        var runtimeData = MODE_PREVIOUS_NODES.equals(configuration.contentMode)
                ? ExecutionSummaryMarkdown.withMetadata(null, Map.of(SUMMARY_REVIEWED_NODES,
                        reviewItems.stream().filter(item -> item.markdown() != null).map(ApprovalReviewHistory.ReviewItem::label).toList()))
                : Map.<String, Object>of();
        var result = new ProcessNodeExecutionResultTaskCompleted()
                .setViaPort(port)
                .setNodeData(nodeData)
                .setRuntimeData(runtimeData)
                .setProcessData(updatedProcessData);

        context
                .getLogger()
                .logf(
                        ProcessNodeExecutionLogLevel.Info,
                        false,
                        true,
                        true,
                        context.getThisTask().getAssignedUserId(),
                        null,
                        null,
                        approved ? "Freigabe erteilt" : "Freigabe abgelehnt",
                        Map.of(),
                        "Die Freigabe wurde durch %s %s.%s",
                        ProcessHistoryLabels.quotedUser(context.getCallingUser()),
                        approved ? "erteilt" : "abgelehnt",
                        StringUtils.isNotNullOrEmpty(remarkText) ? " Der folgende Vermerk wurde angegeben: " + remarkText : ""
                );

        return Optional.of(result);
    }

    @Nonnull
    @Override
    public ResponseException unavailableStaffTaskEvent(@Nonnull String event, @Nonnull AuthoredElementValues inputs) {
        return ResponseException.badRequest("Die ausgewählte Aktion ist für diese Freigabeaufgabe nicht verfügbar.");
    }

    @Nonnull
    private List<ApprovalReviewHistory.ReviewItem> reviewItems(
            @Nonnull ProcessNodeExecutionContextUIStaff<ApprovalActionNodeV1Config> context,
            @Nonnull ApprovalActionNodeV1Config config) throws ResponseException {
        return MODE_PREVIOUS_NODES.equals(config.contentMode)
                ? reviewHistory.load(context, config.previousNodes)
                : List.of();
    }

    @Nonnull
    private static ElementVisibilityFunctions buildModeVisibility(@Nonnull String expectedMode) {
        return ElementVisibilityFunctions
                .of(NoCodeExpression.of(
                        NoCodeEqualsOperator.OPERATOR_ID,
                        new NoCodeReference(ApprovalActionNodeV1Config.CONTENT_MODE_FIELD_ID),
                        new NoCodeStaticValue(expectedMode)
                ))
                .recalculateReferencedIds();
    }

    @Nonnull
    private static String defaultContentMode(@Nullable AuthoredElementValues configuration) {
        // Resolve the default from the configuration so version copies preserve data views with no explicit mode.
        return configuration != null && configuration.containsKey(ApprovalActionNodeV1Config.DATA_CONTENT_FIELD_ID)
                ? MODE_DATA
                : MODE_PREVIOUS_NODES;
    }

    @Nonnull
    @Override
    public AuthoredElementValues cleanConfigurationForExport(@Nonnull AuthoredElementValues configuration) {
        configuration.remove(ApprovalActionNodeV1Config.ASSIGNMENT_CONTEXT_FIELD_ID);
        return configuration;
    }

    @Nonnull
    @Override
    public AuthoredElementValues prefillConfigurationOnImport(@Nonnull AuthoredElementValues configuration) {
        if (!configuration.containsKey(ApprovalActionNodeV1Config.CONTENT_MODE_FIELD_ID)) {
            configuration.putLiteral(ApprovalActionNodeV1Config.CONTENT_MODE_FIELD_ID, defaultContentMode(configuration));
        }
        return configuration;
    }

    @Nonnull
    @Override
    public Class<ApprovalActionNodeV1Config> getNodeConfigurationClass() {
        return ApprovalActionNodeV1Config.class;
    }
}
