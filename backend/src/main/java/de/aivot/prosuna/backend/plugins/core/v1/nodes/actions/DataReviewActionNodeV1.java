package de.aivot.prosuna.backend.plugins.core.v1.nodes.actions;

import com.fasterxml.jackson.annotation.JsonIgnore;
import de.aivot.prosuna.backend.communication.models.CommunicationMessage;
import de.aivot.prosuna.backend.communication.models.CommunicationMessageCallToAction;
import de.aivot.prosuna.backend.core.services.JsonMapperFactory;
import de.aivot.prosuna.backend.department.services.VDepartmentShadowedService;
import de.aivot.prosuna.backend.elements.enums.ElementDisplayContext;
import de.aivot.prosuna.backend.elements.exceptions.ElementDataConversionException;
import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.ComputedElementStates;
import de.aivot.prosuna.backend.elements.models.ComputedElementSubState;
import de.aivot.prosuna.backend.elements.models.DerivedRuntimeElementData;
import de.aivot.prosuna.backend.elements.models.EffectiveElementValues;
import de.aivot.prosuna.backend.elements.models.ElementDerivationOptions;
import de.aivot.prosuna.backend.elements.models.ElementDerivationRequest;
import de.aivot.prosuna.backend.elements.models.elements.BaseElement;
import de.aivot.prosuna.backend.elements.models.elements.BaseFormElement;
import de.aivot.prosuna.backend.elements.models.elements.LayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.form.content.AlertContentElement;
import de.aivot.prosuna.backend.elements.models.elements.form.content.HeadlineContentElement;
import de.aivot.prosuna.backend.elements.models.elements.form.content.RichTextContentElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.AssignmentContextInputElementValue;
import de.aivot.prosuna.backend.elements.models.elements.form.input.FileUploadInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.RichTextInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.TableInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.TextInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.SelectInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.UiDefinitionInputElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.ConfigLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.GroupLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.ReplicatingContainerLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.ReplicatingContainerLayoutElementValue;
import de.aivot.prosuna.backend.elements.models.elements.layout.ReviewFrameLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.SummaryLayoutElement;
import de.aivot.prosuna.backend.elements.services.AuthoredInputValueService;
import de.aivot.prosuna.backend.elements.services.ElementDerivationService;
import de.aivot.prosuna.backend.elements.utils.ComparableElementValue;
import de.aivot.prosuna.backend.elements.uiPresets.AssignmentContextPreset;
import de.aivot.prosuna.backend.elements.uiPresets.SemiAutomaticMessageConfig;
import de.aivot.prosuna.backend.elements.utils.ElementPOJOMapper;
import de.aivot.prosuna.backend.elements.utils.ElementStreamUtils;
import de.aivot.prosuna.backend.enums.AlertType;
import de.aivot.prosuna.backend.elements.enums.ReviewFrameIcon;
import de.aivot.prosuna.backend.elements.enums.ReviewFrameTone;
import de.aivot.prosuna.backend.elements.models.elements.layout.ReviewFrameStatus;
import de.aivot.prosuna.backend.elements.models.elements.form.input.SelectInputElementOption;
import de.aivot.prosuna.backend.enums.ElementType;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.lib.models.LockVersioned;
import de.aivot.prosuna.backend.markdown.utils.MarkdownRenderer;
import de.aivot.prosuna.backend.models.config.ProsunaConfig;
import de.aivot.prosuna.backend.plugins.core.CorePlugin;
import de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.DataReviewState.Action;
import de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.DataReviewState.Change;
import de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.DataReviewState.Entry;
import de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.DataReviewState.Proposal;
import de.aivot.prosuna.backend.process.dtos.ProcessAssignmentOptionDTO;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceEntity;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.process.enums.ProcessNodeExecutionLogLevel;
import de.aivot.prosuna.backend.process.enums.ProcessNodeExecutionType;
import de.aivot.prosuna.backend.process.enums.ProcessNodeType;
import de.aivot.prosuna.backend.process.enums.ProcessTaskStatus;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionException;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionInvalidAssignment;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionInvalidConfiguration;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionTaskInvalidated;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionUnknown;
import de.aivot.prosuna.backend.process.models.*;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResult;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultCommunicationRequest;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskAssigned;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskAssignedCustomer;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskCompleted;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskUpdated;
import de.aivot.prosuna.backend.process.models.processContext.*;
import de.aivot.prosuna.backend.process.services.AssignmentContextAssigneeResolverService;
import de.aivot.prosuna.backend.process.services.FileUploadMultipartInputService;
import de.aivot.prosuna.backend.process.services.ProcessAssignmentService;
import de.aivot.prosuna.backend.process.services.ProcessInstanceAttachmentService;
import de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown;
import de.aivot.prosuna.backend.process.utils.ProcessHistoryLabels;
import de.aivot.prosuna.backend.submission.services.ElementDataTransformService;
import de.aivot.prosuna.backend.user.entities.UserEntity;
import de.aivot.prosuna.backend.utils.StringUtils;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiFunction;
import java.util.function.BiPredicate;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static de.aivot.prosuna.backend.process.permissions.ProcessInstancePermissionProvider.PROCESS_INSTANCE_EDIT_TASK;
import static de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown.detail;
import static de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown.section;

/**
 * Lets staff rate the fields of a UI definition and lets one participant correct them, in any number of rounds.
 * <p>
 * One task changes hands for the whole review. The process data only changes with the final decision; until then the
 * values and the history of the review are kept in the element data (see {@link DataReviewState}).
 */
@Component
public class DataReviewActionNodeV1 implements ProcessNodeDefinition<DataReviewActionNodeV1Config> {
    public static final String NODE_KEY = "data_review";

    private static final String PORT_ACCEPTED = "accepted";
    private static final String PORT_REJECTED = "rejected";
    private static final List<String> REVIEW_PERMISSIONS = List.of(PROCESS_INSTANCE_EDIT_TASK);

    private static final ProcessNodeDeadlineDefinition REVIEW_DEADLINE = new ProcessNodeDeadlineDefinition(
            "dataReview", "Prüfung durch Mitarbeiter:innen",
            "Zeit ab Zuweisung der Aufgabe, innerhalb derer die Daten geprüft werden sollen. Die Frist beginnt in jeder Runde neu.",
            new ProcessNodePort("data_review_overdue", "Prüfungsfrist überschritten",
                    "Der Vorgang wird hier fortgesetzt, wenn die Frist für die Prüfung überschritten und die Aufgabe automatisch beendet wurde."));
    private static final ProcessNodeDeadlineDefinition CORRECTION_DEADLINE = new ProcessNodeDeadlineDefinition(
            "dataCorrection", "Korrektur durch Beteiligte",
            "Zeit ab Anforderung der Korrektur, innerhalb derer Beteiligte antworten sollen. Die Frist beginnt in jeder Runde neu.",
            new ProcessNodePort("data_correction_overdue", "Korrekturfrist überschritten",
                    "Der Vorgang wird hier fortgesetzt, wenn die Frist für die Korrektur überschritten und die Aufgabe automatisch beendet wurde."));

    private static final String OUTPUT_DECISION = "decision";
    private static final String OUTPUT_DATA = "data";
    private static final String OUTPUT_PROCESSED_BY_USER_ID = "processedByUserId";
    private static final String OUTPUT_PROCESSED_AT = "processedAt";

    static final String EVENT_ACCEPT = "accept";
    static final String EVENT_REQUEST_CORRECTION = "request-correction";
    static final String EVENT_REJECT = "reject";
    static final String EVENT_CONFIRM_REMAINING = "confirm-remaining";
    static final String EVENT_SEND_MESSAGE = "send-message";
    static final String EVENT_BACK_TO_REVIEW = "back-to-review";
    static final String EVENT_DISCARD = "discard";
    static final String EVENT_SUBMIT = "submit";

    static final String REMARK_FIELD_ID = DataReviewForm.id("remark");
    static final String NOTICE_FIELD_ID = DataReviewForm.id("notice");
    static final String MESSAGE_SUBJECT_FIELD_ID = DataReviewForm.id("message-subject");
    static final String MESSAGE_CONTENT_FIELD_ID = DataReviewForm.id("message-content");
    /** Has no element. The forms keep the value in their data and send it back with every input. */
    private static final String REVISION_FIELD_ID = DataReviewForm.id("revision");
    /** Raise the number when drafts and prepared requests cannot be read anymore. They are then discarded. */
    private static final String REVISION_FORMAT = "2-";
    private static final String UNKNOWN_ROWS = "Die Datensätze konnten nicht zugeordnet werden. Laden Sie die Seite neu und versuchen Sie es erneut.";
    /** The review inputs of a correction request whose message staff still edit. */
    private static final String REQUEST_RUNTIME_KEY = "dataReviewRequest";
    /** Tells the requests apart that staff prepare one after another, so that no message is sent with another request. */
    private static final String REQUEST_ID_RUNTIME_KEY = "dataReviewRequestId";
    /** The {@link Reviewer} of such a request, because someone else can send its message. */
    private static final String REQUEST_REVIEWER_RUNTIME_KEY = "dataReviewRequestReviewer";

    private static final List<ReviewFrameStatus> PARTICIPANT_CHOICES = List.of(
            new ReviewFrameStatus(Action.Changed.key(), "Angabe ändern", ReviewFrameTone.Info, ReviewFrameIcon.Edit),
            new ReviewFrameStatus(Action.Kept.key(), "Angabe beibehalten", ReviewFrameTone.Success, ReviewFrameIcon.Check)
    );
    /** For a correction by staff that needs the participant's agreement. Keeping the value without agreeing is an objection. */
    private static final List<ReviewFrameStatus> AGREEMENT_CHOICES = List.of(
            new ReviewFrameStatus(Action.Agreed.key(), "Korrektur zustimmen", ReviewFrameTone.Success, ReviewFrameIcon.Check),
            new ReviewFrameStatus(Action.Changed.key(), "Angabe ändern", ReviewFrameTone.Info, ReviewFrameIcon.Edit),
            new ReviewFrameStatus(Action.Kept.key(), "Widersprechen", ReviewFrameTone.Warning, ReviewFrameIcon.Attention)
    );

    private final AssignmentContextAssigneeResolverService assigneeResolverService;
    private final ProcessAssignmentService processAssignmentService;
    private final ElementDataTransformService elementDataTransformService;
    private final ElementDerivationService elementDerivationService;
    private final AuthoredInputValueService authoredInputValueService;
    private final VDepartmentShadowedService vDepartmentShadowedService;
    private final ProsunaConfig prosunaConfig;
    private final FileUploadMultipartInputService fileUploadMultipartInputService;
    private final ProcessInstanceAttachmentService processInstanceAttachmentService;

    public DataReviewActionNodeV1(AssignmentContextAssigneeResolverService assigneeResolverService,
                                  ProcessAssignmentService processAssignmentService,
                                  ElementDataTransformService elementDataTransformService,
                                  ElementDerivationService elementDerivationService,
                                  AuthoredInputValueService authoredInputValueService,
                                  VDepartmentShadowedService vDepartmentShadowedService,
                                  ProsunaConfig prosunaConfig,
                                  FileUploadMultipartInputService fileUploadMultipartInputService,
                                  ProcessInstanceAttachmentService processInstanceAttachmentService) {
        this.assigneeResolverService = assigneeResolverService;
        this.processAssignmentService = processAssignmentService;
        this.elementDataTransformService = elementDataTransformService;
        this.elementDerivationService = elementDerivationService;
        this.authoredInputValueService = authoredInputValueService;
        this.vDepartmentShadowedService = vDepartmentShadowedService;
        this.prosunaConfig = prosunaConfig;
        this.fileUploadMultipartInputService = fileUploadMultipartInputService;
        this.processInstanceAttachmentService = processInstanceAttachmentService;
    }

    // region Definition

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
        return "Datenprüfung und Korrektur";
    }

    @Nonnull
    @Override
    public String getAbstract() {
        return "Lässt Mitarbeiter:innen Vorgangsdaten Feld für Feld prüfen und bei Bedarf in mehreren Runden durch Beteiligte korrigieren.";
    }

    @Nonnull
    @Override
    public String getDescription() {
        return """
                # Wofür verwenden Sie dieses Prozesselement?

                Lassen Sie Vorgangsdaten Feld für Feld prüfen. Mitarbeiter:innen bestätigen Angaben, korrigieren sie selbst oder fordern eine Korrektur bei Beteiligten an. Prüfung und Korrektur können sich beliebig oft abwechseln, ohne dass Sie im Prozess eine Schleife modellieren.

                # Was richten Sie ein?

                Beschreiben Sie unter **„Prüfziel“**, worauf bei der Prüfung zu achten ist.

                Gestalten Sie unter **„Zu prüfende Daten“** die Felder für die Prüfung. Mit dem Element **„UI-Definition einbinden“** können Sie zum Beispiel die Felder eines Formulars wiederverwenden. Unter **„Interne Zusatzinformationen“** gestalten Sie bei Bedarf weitere Felder, die nur Mitarbeiter:innen sehen. Sollen einzelne Felder nicht bearbeitet werden, deaktivieren Sie diese oder fügen Sie sie in eine Zusammenfassung ein.

                Wählen Sie unter **„Identität für Korrekturen“**, wer angeforderte Korrekturen vornimmt.

                Unter **„Zustimmung der Beteiligten“** legen Sie fest, ob eigene Korrekturen der Mitarbeiter:innen mit den Beteiligten geeint werden müssen.

                - **Ohne Zustimmung akzeptieren.** Mitarbeiter:innen akzeptieren Angaben, die sie selbst korrigiert haben, ohne Rückfrage.
                - **Zustimmung einholen.** Mitarbeiter:innen legen eigene Korrekturen mit **„Korrektur anfordern“** den Beteiligten vor. Erst wenn diese zustimmen, sind die Angaben geeint und können akzeptiert werden.

                Unter **„Bearbeitbare Felder“** legen Sie fest, welche Felder Beteiligte bei einer angeforderten Korrektur ändern dürfen.

                - **Nur beanstandete, korrigierte und neu sichtbare Felder.** Beteiligte bearbeiten Felder, für die eine Korrektur angefordert wurde oder die Mitarbeiter:innen korrigiert haben. Hinzu kommen Felder, die erst durch ihre Änderungen sichtbar werden.
                - **Alle bearbeitbaren Felder.** Beteiligte dürfen zusätzlich alle anderen Felder ändern, die in der UI-Definition nicht gesperrt sind.

                Unter **„Nachrichtenversand“** legen Sie fest, ob die Nachricht automatisch versendet wird oder ob die zuständige Person Betreff und Nachricht vor dem Versand prüft und bei Bedarf ändert. Die vorbereitete Nachricht gilt für jede Korrekturanforderung. Den Link zur Aufgabe ergänzt Prosuna automatisch, ebenso einen **„Hinweis an Beteiligte“**, falls die zuständige Person einen eingibt.

                Unter **„Verantwortlicher Personenkreis“** legen Sie fest, wer für die Prüfung infrage kommt.

                Unter **„Fristen“** können Sie je eine Frist in Tagen für die Prüfung und für die Korrektur festlegen. Beide Fristen beginnen in jeder Runde neu.

                # Was passiert bei der Ausführung?

                Prosuna weist die Aufgabe einer berechtigten Person aus dem Personenkreis zu. Sie wählt zu jedem Feld zuerst eine Bewertung.

                - **Korrekt.** Die Angabe stimmt und bleibt unverändert.
                - **Selbst korrigieren.** Das Feld wird zur Bearbeitung freigegeben.
                - **Korrektur durch …** Die Angabe soll durch die Beteiligten korrigiert werden. Die Auswahl nennt den Titel der Identität, zum Beispiel **„Korrektur durch Antragsteller:in“**.

                Zu den letzten beiden Bewertungen gehört ein Kommentar, den auch die Beteiligten sehen. Sind alle sichtbaren Felder bewertet, gibt es drei Möglichkeiten.

                - **Akzeptieren.** Keine Korrektur ist offen. Bei **„Zustimmung einholen“** sind außerdem alle eigenen Korrekturen geeint. Der Vorgang folgt dem Ausgang **„Akzeptiert“**.
                - **Korrektur anfordern.** Die Beteiligten erhalten eine Nachricht mit einem Link. Wird die Nachricht vor dem Versand geprüft, sieht die prüfende Person zuerst Betreff und Nachricht und versendet sie dann mit **„Nachricht versenden“**. Mit **„Zurück zur Prüfung“** ändert sie ihre Bewertungen. Sie wählen zu jeder Angabe, die sie bearbeiten dürfen, ob sie diese ändern oder beibehalten. Eine beanstandete Angabe behalten sie nur mit einem Kommentar bei. Einer Korrektur, die zur Einigung vorgelegt wurde, stimmen sie zu, sie ändern die Angabe oder widersprechen mit einem Kommentar. Einen optionalen **„Hinweis an Beteiligte“** setzt Prosuna unter den Nachrichtentext und zeigt ihn auch in der Aufgabe der Beteiligten. Danach geht die Aufgabe möglichst an dieselbe Person zurück. Geänderte und kommentierte Felder müssen neu bewertet werden.
                - **Endgültig ablehnen.** Die Prüfung endet ohne weitere Korrektur. Mindestens eine Angabe ist nicht als korrekt bewertet oder Beteiligte haben einer Korrektur widersprochen. Der Vorgang folgt dem Ausgang **„Abgelehnt“**.

                Widersprechen die Beteiligten einer Korrektur, die geeint werden muss, können Sie die Angabe nicht als korrekt bewerten. Korrigieren Sie sie erneut oder legen Sie sie mit **„Korrektur durch …“** und einem Kommentar noch einmal vor. Dasselbe gilt, wenn die Beteiligten in einer Feldgruppe nur andere Angaben ändern als die, die Sie korrigiert haben.

                Haben Sie eine automatische Beendigung bei Fristüberschreitung eingerichtet, kann die Aufgabe stattdessen ohne Entscheidung enden. Der Vorgang folgt dann dem Ausgang **„Prüfungsfrist überschritten“** oder **„Korrekturfrist überschritten“**.

                # Welches Ergebnis steht danach bereit?

                Nach **„Akzeptieren“** und **„Endgültig ablehnen“** werden die Angaben aus Feldern mit Datenschlüssel einschließlich aller Korrekturen in die Vorgangsdaten übernommen. Das gilt auch für die internen Zusatzinformationen. Zeigen mehrere Felder oder Listen dieselben Daten, gilt die Änderung. Widersprechen sich Änderungen, speichert Prosuna nichts und nennt die betroffenen Felder. Interne Zusatzinformationen können Angaben, die auch der geprüfte Bereich zeigt, nicht abweichend ändern. Angaben eines Datensatzes, die das Formular nicht zeigt, bleiben erhalten.

                Hat die Prüfung Dateien ersetzt oder entfernt, arbeiten spätere Prozesselemente nur noch mit den aktuellen Anlagen. Frühere Dateien, die eingereicht oder an die andere Seite übergeben wurden, bleiben bis zur Löschung des Vorgangs erhalten. Sie sind im Vorgangsverlauf verlinkt. Von dort erreichen Sie alle früheren Stände auch über **„Im Prozessmodell ansehen“** und **„Anlagensätze anzeigen“**.

                In den Elementdaten stehen die Entscheidung, der Prüfvermerk, die Anzahl der Runden, die letzte Bewertung jedes Feldes und der gesamte Austausch bereit. Der Austausch hält zu jeder Änderung fest, wer sie wann mit welchem Kommentar vorgenommen hat und welcher Wert vorher galt. Stimmen Beteiligte einer Korrektur zu, hält er auch die Einigung fest. Der Vorgangsverlauf enthält dann den Eintrag **„Angaben geeint“**.

                Der Vorgangsverlauf zeigt die Entscheidung, den Prüfvermerk und die Anzahl der Runden, Korrekturen, Kommentare und Widersprüche. Bei **„Zustimmung einholen“** sehen Sie auch die Anzahl der Einigungen. Unter **„Geänderte Anlagen“** können Sie frühere und neue Dateien öffnen.

                # Wie sieht ein Beispiel aus?

                In einem Antrag fehlt eine Angabe zur Anschrift und das Geburtsdatum ist offensichtlich vertippt.

                Die zuständige Person wählt beim Geburtsdatum **„Selbst korrigieren“**, berichtigt es und begründet die Änderung. Bei der Anschrift wählt sie **„Korrektur durch Antragsteller:in“**, beschreibt die fehlende Angabe und fordert eine Korrektur an. Die antragstellende Person ergänzt die Anschrift. In der zweiten Runde bewertet die zuständige Person nur noch dieses Feld und akzeptiert die Daten.

                # Was ist zu beachten?

                Die zuständige Person braucht am Vorgang die Berechtigungen **„Vorgang anzeigen“** und **„Aufgaben bearbeiten“**.

                Die ausgewählte Identität muss im Vorgang vorhanden sein, bevor eine Korrektur angefordert wird. An einer Prüfung ist immer genau eine Identität beteiligt.

                Beteiligte sehen weder das Prüfziel noch die internen Zusatzinformationen, den Prüfvermerk oder die Namen von Mitarbeiter:innen. Die Kommentare zu den Feldern sehen sie. An bestätigten Feldern sehen sie, ob die Prüfung oder sie selbst die Angabe bestätigt haben.

                Felder, die in der UI-Definition gesperrt sind, bleiben für alle gesperrt. In einer **„Feldgruppe für mehrere Einträge“** wird jedes Feld jedes Eintrags einzeln bewertet. Einträge lassen sich nur hinzufügen, entfernen oder verschieben, wenn an der Feldgruppe selbst **„Selbst korrigieren“** gewählt ist, bei Beteiligten **„Angabe ändern“**. Beides gilt auch für solche Feldgruppen innerhalb eines Eintrags. Ist eine Feldgruppe für mehrere Einträge gesperrt, wird sie als Ganzes bewertet. Inhalte in einer **„Zusammenfassung“** werden nur angezeigt.

                Berechnet eine Feldgruppe ihre Einträge aus anderen Angaben, die sich während der Prüfung ändern, gelten Bewertungen, Kommentare und Korrekturen nur noch für Einträge, die eindeutig zugeordnet werden können. Neue und geänderte Einträge müssen erneut bewertet werden. Gibt die Berechnung zu jedem Eintrag eine eigene `id` als Text zurück, bleibt die Zuordnung auch bei geänderten Angaben erhalten.

                Entfernt die Prüfung die letzte Datei eines Anlagensatzes ohne Ersatz, schlagen spätere Prozesselemente fehl, die Dateien aus diesem Anlagensatz erwarten.

                Endet die Aufgabe durch eine Fristüberschreitung, bleiben die Vorgangsdaten unverändert. Die bis dahin übermittelten Korrekturen stehen nur in den Elementdaten. Neu hochgeladene Dateien bleiben neben den bisherigen im Anlagensatz.
                """;
    }

    @Nonnull
    @Override
    public Class<DataReviewActionNodeV1Config> getNodeConfigurationClass() {
        return DataReviewActionNodeV1Config.class;
    }

    @Nonnull
    @Override
    @JsonIgnore
    public ConfigLayoutElement getConfigurationLayout(@Nonnull ProcessNodeDefinitionConfigurationLayoutContext context) throws ResponseException {
        ConfigLayoutElement layout;
        try {
            layout = ElementPOJOMapper.createFromPOJO(DataReviewActionNodeV1Config.class, context);
        } catch (ElementDataConversionException e) {
            throw ResponseException.internalServerError(e, "Die Konfiguration des Prozesselements konnte nicht geladen werden.");
        }

        layout.findChild(DataReviewActionNodeV1Config.DATA_DEFINITION_FIELD_ID, UiDefinitionInputElement.class)
                .ifPresent(field -> {
                    field.setElementType(ElementType.GroupLayout);
                    field.setDisplayContext(ElementDisplayContext.CustomerFacing);
                });
        layout.findChild(DataReviewActionNodeV1Config.INTERNAL_INFORMATION_FIELD_ID, UiDefinitionInputElement.class)
                .ifPresent(field -> {
                    field.setElementType(ElementType.GroupLayout);
                    field.setDisplayContext(ElementDisplayContext.StaffFacing);
                });
        layout.findChild(DataReviewActionNodeV1Config.EDITABLE_FIELDS_FIELD_ID, SelectInputElement.class)
                .ifPresent(field -> field.setOptions(List.of(
                        SelectInputElementOption.of(DataReviewActionNodeV1Config.EDITABLE_FIELDS_MARKED, "Nur beanstandete, korrigierte und neu sichtbare Felder"),
                        SelectInputElementOption.of(DataReviewActionNodeV1Config.EDITABLE_FIELDS_ALL, "Alle bearbeitbaren Felder")
                )));
        layout.findChild(DataReviewActionNodeV1Config.STAFF_CORRECTIONS_FIELD_ID, SelectInputElement.class)
                .ifPresent(field -> field.setOptions(List.of(
                        SelectInputElementOption.of(DataReviewActionNodeV1Config.STAFF_CORRECTIONS_ACCEPT, "Ohne Zustimmung akzeptieren"),
                        SelectInputElementOption.of(DataReviewActionNodeV1Config.STAFF_CORRECTIONS_AGREE, "Zustimmung einholen")
                )));
        layout.findChild(SemiAutomaticMessageConfig.GROUP_ID, GroupLayoutElement.class)
                .ifPresent(group -> {
                    SemiAutomaticMessageConfig.initConfigurationLayout(group);
                    removeChild(group, SemiAutomaticMessageConfig.ManualContent.ASSIGNMENT_FIELD_ID);
                    group.findChild(SemiAutomaticMessageConfig.LayoutConfig.EXECUTION_TYPE_FIELD_ID, SelectInputElement.class)
                            .ifPresent(field -> field.setHint("Legen Sie fest, ob die vorbereitete Nachricht bei jeder Korrekturanforderung automatisch versendet wird "
                                    + "oder Mitarbeiter:innen Betreff und Nachricht vor dem Versand prüfen und bei Bedarf ändern können."));
                    var request = "Bitten Sie die Beteiligten, die Angaben zu prüfen und bei Bedarf zu korrigieren. ";
                    var addition = " Prosuna ergänzt automatisch den Link zur Aufgabe und gegebenenfalls einen Hinweis der zuständigen Person.";
                    group.findChild(SemiAutomaticMessageConfig.AutomaticContent.CONTENT_FIELD_ID, RichTextInputElement.class)
                            .ifPresent(field -> field.setHint(request + "Die Nachricht wird bei jeder Korrekturanforderung verwendet." + addition));
                    group.findChild(SemiAutomaticMessageConfig.ManualContent.CONTENT_FIELD_ID, RichTextInputElement.class)
                            .ifPresent(field -> field.setHint(request + "Die Nachricht wird bei jeder Korrekturanforderung vorbelegt "
                                    + "und kann von der zuständigen Person vor dem Versand geprüft und angepasst werden." + addition));
                });
        return layout;
    }

    /** Removes the element with the ID from the group or one of its nested groups. */
    private static void removeChild(@Nonnull GroupLayoutElement group, @Nonnull String id) {
        group.setChildren(new LinkedList<>(group.getChildren().stream().filter(child -> !id.equals(child.getId())).toList()));
        group.getChildren().stream()
                .filter(GroupLayoutElement.class::isInstance)
                .forEach(child -> removeChild((GroupLayoutElement) child, id));
    }

    @Nonnull
    @Override
    public AuthoredElementValues getInitialConfiguration() {
        return new AuthoredElementValues()
                .putLiteral(DataReviewActionNodeV1Config.EDITABLE_FIELDS_FIELD_ID, DataReviewActionNodeV1Config.EDITABLE_FIELDS_MARKED)
                .putLiteral(DataReviewActionNodeV1Config.STAFF_CORRECTIONS_FIELD_ID, DataReviewActionNodeV1Config.STAFF_CORRECTIONS_ACCEPT);
    }

    @Nonnull
    @Override
    public AuthoredElementValues cleanConfigurationForExport(@Nonnull AuthoredElementValues configuration) {
        AssignmentContextPreset.removeForExport(configuration, DataReviewActionNodeV1Config.ASSIGNMENT_CONTEXT_FIELD_ID);
        configuration.remove(DataReviewActionNodeV1Config.PARTICIPANT_IDENTITY_ID_FIELD_ID);
        configuration.remove(SemiAutomaticMessageConfig.LayoutConfig.SIGNATURE_DEPARTMENT_FIELD_ID_1);
        configuration.remove(SemiAutomaticMessageConfig.LayoutConfig.SIGNATURE_DEPARTMENT_FIELD_ID_2);
        return configuration;
    }

    @Nonnull
    @Override
    public List<ProcessNodeDeadlineDefinition> getDeadlines(@Nonnull DataReviewActionNodeV1Config configuration) {
        return List.of(REVIEW_DEADLINE, CORRECTION_DEADLINE);
    }

    @Nonnull
    @Override
    public Optional<AssignmentContextInputElementValue> getTaskAssignmentContext(@Nonnull DataReviewActionNodeV1Config configuration) {
        return Optional.ofNullable(configuration.assignmentContext);
    }

    @Nonnull
    @Override
    public List<ProcessNodePort> getPorts(@Nonnull DataReviewActionNodeV1Config configuration) {
        return List.of(
                new ProcessNodePort(PORT_ACCEPTED, "Akzeptiert",
                        "Der Vorgang wird hier fortgesetzt, nachdem die zuständige Person die Daten akzeptiert hat."),
                new ProcessNodePort(PORT_REJECTED, "Abgelehnt",
                        "Der Vorgang wird hier fortgesetzt, nachdem die zuständige Person die Daten endgültig abgelehnt hat.")
        );
    }

    @Nonnull
    @Override
    public List<ProcessNodeOutput> getOutputs() {
        return List.of(
                new ProcessNodeOutput(OUTPUT_DECISION, "Entscheidung",
                        "Gibt an, ob die Daten akzeptiert („accepted“) oder abgelehnt („rejected“) wurden.",
                        "\"accepted\" | \"rejected\""),
                new ProcessNodeOutput(DataReviewState.REMARK, "Prüfvermerk",
                        "Der interne Vermerk zur Prüfung. Ohne Angabe ist der Wert null.",
                        "string | null"),
                new ProcessNodeOutput(DataReviewState.ROUNDS, "Anzahl der Runden",
                        "Die Anzahl der Prüfrunden. Jede übermittelte Korrektur beginnt eine neue Runde.",
                        "number"),
                new ProcessNodeOutput(DataReviewState.OPEN_CORRECTIONS, "Offene Korrekturen",
                        "Die Anzahl der Felder, für die zuletzt eine Korrektur durch Beteiligte nötig war.",
                        "number"),
                new ProcessNodeOutput(DataReviewState.FIELDS, "Bewertungen",
                        "Die letzte Bewertung und der zugehörige Kommentar je Feld.",
                        "Array<{ elementId: string; label: string; rating: \"correct\" | \"corrected\" | \"correction_needed\" | \"not_rated\"; note: string | null }>"),
                new ProcessNodeOutput(DataReviewState.HISTORY, "Austausch",
                        "Alle Bewertungen, Änderungen und Kommentare in zeitlicher Reihenfolge.",
                        "Array<{ round: number; at: string; staff: boolean; personId: string; personName: string | null; elementId: string; label: string; "
                                + "action: \"correct\" | \"corrected\" | \"correction_needed\" | \"not_rated\" | \"changed\" | \"agreed\" | \"objected\" | \"commented\"; note: string | null; "
                                + "automatic?: boolean; changes: Array<{ elementId: string; label: string; oldValue: unknown; newValue: unknown; oldText: string; newText: string }> }>"),
                new ProcessNodeOutput(OUTPUT_DATA, "Geprüfte Daten mit Datenschlüssel",
                        "Die geprüften Angaben aus Feldern mit Datenschlüssel, aufgebaut nach diesen Datenschlüsseln.",
                        "Record<string, unknown>"),
                new ProcessNodeOutput(DataReviewState.VALUES, "Feldwerte nach Element-ID",
                        "Die geprüften Feldwerte unter ihrer jeweiligen Element-ID. Ein Datenschlüssel ist dafür nicht erforderlich.",
                        "Record<string, unknown>"),
                new ProcessNodeOutput(DataReviewState.INTERNAL_VALUES, "Interne Zusatzinformationen nach Element-ID",
                        "Die Werte der internen Zusatzinformationen unter ihrer jeweiligen Element-ID. Ohne interne Zusatzinformationen ist der Wert null.",
                        "Record<string, unknown> | null"),
                new ProcessNodeOutput(OUTPUT_PROCESSED_BY_USER_ID, "Entschieden durch",
                        "Die Kennung des Kontos der Person, die die Entscheidung getroffen hat.",
                        "string"),
                new ProcessNodeOutput(OUTPUT_PROCESSED_AT, "Entschieden am",
                        "Der Zeitpunkt der Entscheidung im ISO-Format.",
                        "string")
        );
    }

    /** Until the decision, the outputs are missing or describe a round that is still open. */
    @Override
    public boolean mapsOutputsOfUpdates() {
        return false;
    }

    @Nonnull
    @Override
    public ProcessNodeDefinitionMetadata getMetadata(@Nonnull ProcessNodeEntity processNodeEntity,
                                                     @Nonnull DataReviewActionNodeV1Config configuration,
                                                     @Nonnull ProcessNodeDefinitionMetadata previousMetadata) {
        return ProcessNodeDefinitionMetadata
                .reuse(previousMetadata)
                .withLayout(configuration.dataDefinition, processNodeEntity, DataReviewActionNodeV1Config.DATA_DEFINITION_FIELD_ID)
                .withLayout(configuration.internalInformation, processNodeEntity, DataReviewActionNodeV1Config.INTERNAL_INFORMATION_FIELD_ID);
    }

    @Nullable
    @Override
    public Map<String, List<String>> validateConfiguration(@Nonnull ProcessNodeConfigurationValidationContext<DataReviewActionNodeV1Config> context) {
        var configuration = context.configuration();
        if (configuration.dataDefinition == null) {
            return null;
        }

        var dataElementIds = elementIds(configuration.dataDefinition);
        // An unresolved reference is reported on its own and says nothing about the fields it would add.
        if (!dataElementIds.containsValue(ElementType.UiStructureReference)
                && DataReviewForm.fields(configuration.dataDefinition).isEmpty()) {
            return Map.of(DataReviewActionNodeV1Config.DATA_DEFINITION_FIELD_ID,
                    List.of("Fügen Sie mindestens ein Eingabefeld hinzu, das geprüft werden soll."));
        }

        // Staff see both definitions in one view, where equal IDs would share one value.
        if (configuration.internalInformation != null
                && !Collections.disjoint(dataElementIds.keySet(), elementIds(configuration.internalInformation).keySet())) {
            return Map.of(DataReviewActionNodeV1Config.INTERNAL_INFORMATION_FIELD_ID,
                    List.of("Die internen Zusatzinformationen enthalten Elemente, die bereits unter „Zu prüfende Daten“ verwendet werden. Entfernen Sie die doppelten Elemente."));
        }

        var errors = new HashMap<String, List<String>>();
        putListsWithUnknownRows(errors, DataReviewActionNodeV1Config.DATA_DEFINITION_FIELD_ID, configuration.dataDefinition);
        putListsWithUnknownRows(errors, DataReviewActionNodeV1Config.INTERNAL_INFORMATION_FIELD_ID, configuration.internalInformation);
        return errors.isEmpty() ? null : errors;
    }

    private void putListsWithUnknownRows(@Nonnull Map<String, List<String>> errors, @Nonnull String fieldId, @Nullable GroupLayoutElement definition) {
        var lists = definition == null ? Set.<String>of() : listsWithUnknownRows(definition, new ComputedElementStates());
        if (!lists.isEmpty()) {
            errors.put(fieldId, List.of("Prosuna kann die Datensätze für %s nicht laden, weil nur dynamische Strukturen innerhalb der Datensätze Datenschlüssel enthalten. Geben Sie in der Feldgruppe selbst einen Datenschlüssel an."
                    .formatted(quoted(lists))));
        }
    }

    /**
     * Finds the lists whose rows are unknown, because only a dynamic structure inside the rows could name the array with
     * the rows. The review would show such a list without its rows.
     */
    @Nonnull
    private Set<String> listsWithUnknownRows(@Nonnull GroupLayoutElement definition, @Nonnull ComputedElementStates states) {
        var labels = new LinkedHashSet<String>();
        collectListsWithUnknownRows(labels, definition, states, 0);
        return labels;
    }

    private void collectListsWithUnknownRows(@Nonnull Set<String> labels, @Nonnull BaseElement element, @Nonnull ComputedElementStates states, int depth) {
        var state = states.get(element.getId());
        if (element instanceof SummaryLayoutElement || state != null && !Boolean.TRUE.equals(state.getVisible())
                || !(DataReviewForm.current(element, states) instanceof LayoutElement<?> layout)) {
            return;
        }
        if (!(layout instanceof ReplicatingContainerLayoutElement list)) {
            layout.getChildren().forEach(child -> collectListsWithUnknownRows(labels, child, states, depth));
            return;
        }
        // Rows from a default do not need any data.
        if (list.getValue() == null && DataReviewForm.hasDynamicRows(list) && !elementDataTransformService.addressesRows(list, depth)) {
            labels.add(DataReviewForm.label(list));
        }
        var rows = state == null || state.getSubStates() == null ? List.<ComputedElementSubState>of() : state.getSubStates();
        var rowStates = rows.isEmpty() ? List.of(new ComputedElementStates()) : rows.stream().map(ComputedElementSubState::getStates).toList();
        rowStates.forEach(row -> list.getChildren().forEach(child -> collectListsWithUnknownRows(labels, child, row, depth + 1)));
    }

    @Nonnull
    private static String quoted(@Nonnull Collection<String> labels) {
        return labels.stream().map(StringUtils::quote).collect(Collectors.joining(", "));
    }

    @Nonnull
    private static Map<String, ElementType> elementIds(@Nonnull BaseElement definition) {
        var ids = new HashMap<String, ElementType>();
        ElementStreamUtils.applyAction(definition, element -> ids.put(element.getId(), element.getType()));
        return ids;
    }

    // endregion

    // region Staff

    @Override
    public ProcessNodeExecutionResult init(@Nonnull ProcessNodeExecutionInitContext<DataReviewActionNodeV1Config> context) throws ProcessNodeExecutionException {
        return assignReviewer(context, context.getConfigurationOfExecutingNode(), null)
                .setProcessData(new LinkedHashMap<>(context.getCurrentProcessExecutionData().getProcessData()))
                .setNodeData(Map.of());
    }

    /** @param preferredReviewerId usually the staff member who requested the correction, because they already know the case */
    @Nonnull
    private ProcessNodeExecutionResult assignReviewer(@Nonnull ProcessNodeExecutionContextBase context,
                                                      @Nonnull DataReviewActionNodeV1Config configuration,
                                                      @Nullable String preferredReviewerId) throws ProcessNodeExecutionException {
        return ProcessNodeExecutionResultTaskAssigned
                .of(preferredReviewerId != null && canReturnToReviewer(context, configuration, preferredReviewerId)
                        ? preferredReviewerId
                        : resolveReviewer(context, configuration))
                .setNewDeadlineKey(REVIEW_DEADLINE.key())
                // Drafts of the previous round must not replace the current values.
                .setRuntimeData(Map.of());
    }

    @Nonnull
    private String resolveReviewer(@Nonnull ProcessNodeExecutionContextBase context,
                                   @Nonnull DataReviewActionNodeV1Config configuration) throws ProcessNodeExecutionException {
        var node = context.getThisNode();
        var instance = context.getThisProcessInstance();
        var task = context.getThisTask();

        Set<String> eligibleUserIds;
        try {
            eligibleUserIds = processAssignmentService.runtimeInstanceOptions(instance.getId(), REVIEW_PERMISSIONS).stream()
                    .map(ProcessAssignmentOptionDTO::id)
                    .collect(Collectors.toSet());
        } catch (ResponseException e) {
            throw new ProcessNodeExecutionExceptionInvalidAssignment(e, "Die für die Prüfung verfügbaren Personen konnten nicht ermittelt werden.");
        }

        return assigneeResolverService
                .resolveAssignee(
                        node.getProcessId(),
                        node.getProcessVersion(),
                        instance.getId(),
                        node.getId(),
                        task.getId(),
                        task.getPreviousProcessInstanceTaskId(),
                        instance.getAssignedUserId(),
                        configuration.assignmentContext,
                        REVIEW_PERMISSIONS,
                        eligibleUserIds,
                        true
                )
                .orElseThrow(() -> new ProcessNodeExecutionExceptionInvalidAssignment(
                        "Für %s konnte keine zuständige Person ermittelt werden. Prüfen Sie, ob Personen im Personenkreis den Vorgang anzeigen und die Aufgabe bearbeiten dürfen.",
                        StringUtils.quote(resolveNodeName(node))
                ));
    }

    private boolean canReturnToReviewer(@Nonnull ProcessNodeExecutionContextBase context,
                                        @Nonnull DataReviewActionNodeV1Config configuration,
                                        @Nonnull String reviewerId) {
        if (!processAssignmentService.canReceiveTaskAssignment(reviewerId, context.getThisProcessInstance().getId(), REVIEW_PERMISSIONS)) {
            return false;
        }
        // An explicit reassignment while waiting takes precedence. A previous reviewer must still belong to the selection.
        if (reviewerId.equals(context.getThisTask().getAssignedUserId())) {
            return true;
        }
        var node = context.getThisNode();
        return configuration.assignmentContext != null && assigneeResolverService.filterToAssignmentContext(
                node.getProcessId(), node.getProcessVersion(), configuration.assignmentContext, REVIEW_PERMISSIONS, Set.of(reviewerId)
        ).contains(reviewerId);
    }

    @Nonnull
    @Override
    public ProcessNodeStaffView getStaffTaskView(@Nonnull ProcessNodeExecutionContextUIStaff<DataReviewActionNodeV1Config> context) throws ResponseException {
        var configuration = context.getConfigurationOfExecutingNode();
        var state = DataReviewState.from(context.getThisTask().getNodeData());
        if (state.isFromEarlierVersion()) {
            return outdatedView(context);
        }
        if (requestInputs(context) != null) {
            return messageView(context);
        }
        var inputs = new AuthoredElementValues();
        var states = lockStaffInputs(context, inputs, new ElementDerivationOptions()).states();
        var data = withBindings(staffData(context, state, states), inputs);

        var layout = new GroupLayoutElement();
        layout.setId(DataReviewForm.id("staff-view"));
        layout.addChild(headline("goal-headline", "Prüfziel"));
        layout.addChild(richText("goal", configuration.reviewGoal));
        layout.addChild(headline("data-headline", "Zu prüfende Daten"));
        var instructions = state.round() == 1
                ? "Bewerten Sie jedes Feld. Mit „Selbst korrigieren“ können Sie eine Angabe ändern."
                : state.fields().stream().anyMatch(field -> field.rating() == Action.NotRated)
                ? "Beteiligte haben ihre Rückmeldung übermittelt. Bewerten Sie die geänderten und kommentierten Felder erneut."
                : "Beteiligte haben ihre Rückmeldung übermittelt. Kein Feld muss neu bewertet werden.";
        if (state.history().stream().anyMatch(entry -> entry.round() == state.round() - 1 && entry.action() == Action.Agreed)) {
            instructions += " Felder mit Zustimmung der Beteiligten sind als „Geeint“ vorbelegt.";
        }
        if (configuration.requiresAgreement()) {
            instructions += "\nLegen Sie eigene Korrekturen mit „Korrektur anfordern“ den Beteiligten zur Zustimmung vor.";
        }
        var section = reviewSection(state.round(), instructions, null);
        layout.addChild(section);
        section.addChild(DataReviewForm.mapFields(DataReviewForm.copy(configuration.dataDefinition),
                field -> staffFrame(context, state, field)));
        if (configuration.internalInformation != null) {
            layout.addChild(headline("internal-headline", "Interne Zusatzinformationen"));
            layout.addChild(configuration.internalInformation);
        }
        layout.addChild(headline("decision-headline", "Ergebnis der Prüfung"));
        var remark = new RichTextInputElement();
        remark.setId(REMARK_FIELD_ID);
        remark.setLabel("Prüfvermerk");
        remark.setHint("Dokumentieren Sie bei Bedarf Ihre Beobachtungen, die Ergebnisse der Prüfung oder die Gründe für Ihre Entscheidung. "
                + "Der Prüfvermerk dient der internen Nachvollziehbarkeit und ist für Beteiligte nicht sichtbar.");
        layout.addChild(remark);
        var notice = new TextInputElement().setIsMultiline(true);
        notice.setId(NOTICE_FIELD_ID);
        notice.setLabel("Hinweis an Beteiligte");
        notice.setHint("Ergänzen Sie bei Bedarf einen Hinweis zur Bearbeitung der Angaben. "
                + "Bei einer Korrekturanforderung fügt Prosuna diesen Hinweis der Nachricht hinzu und zeigt ihn in der Aufgabe für Beteiligte an.");
        layout.addChild(notice);

        data.putLiteral(REMARK_FIELD_ID, state.remark());
        putCorrectRatings(DataReviewForm.fields(configuration.dataDefinition, states), "", state, data, states);

        var view = ProcessNodeStaffView.of(
                context,
                layout,
                List.of(
                        new TaskViewEvent("Akzeptieren", EVENT_ACCEPT),
                        new TaskViewEvent("Korrektur anfordern", EVENT_REQUEST_CORRECTION, "outlined"),
                        new TaskViewEvent("Endgültig ablehnen", EVENT_REJECT, "outlined"),
                        new TaskViewEvent("Übrige Felder als korrekt markieren", EVENT_CONFIRM_REMAINING, "text")
                ),
                data
        );
        return withRevision(context, hasCurrentFormat(view.data()) ? view : new ProcessNodeStaffView(layout, view.events(), data, null));
    }

    /** Only a task that failed can start again, so staff end a review that cannot continue. */
    @Nonnull
    private static ProcessNodeStaffView outdatedView(@Nonnull ProcessNodeExecutionContextUIStaff<DataReviewActionNodeV1Config> context) {
        var alert = new AlertContentElement()
                .setTitle("Die Prüfung kann nicht fortgesetzt werden")
                .setText("Diese Prüfung wurde mit einer früheren Version von Prosuna begonnen. Die bisherigen Korrekturen lassen sich nicht übernehmen. "
                        + "Verwerfen Sie die begonnene Prüfung und führen Sie die Aufgabe anschließend erneut aus. Die Prüfung beginnt dann wieder mit den ursprünglichen Angaben.")
                .setAlertType(AlertType.Warning);
        alert.setId(DataReviewForm.id("outdated"));
        var layout = new GroupLayoutElement();
        layout.setId(DataReviewForm.id("outdated-view"));
        layout.addChild(alert);
        return withRevision(context, new ProcessNodeStaffView(layout, List.of(new TaskViewEvent("Begonnene Prüfung verwerfen", EVENT_DISCARD, "outlined", "error")), new AuthoredElementValues(), null));
    }

    /** Frames a field outside rows and the fields in its rows. The derivation replaces the frames in the rows that the review knows. */
    @Nonnull
    private static ReviewFrameLayoutElement staffFrame(@Nonnull ProcessNodeExecutionContextUIStaff<DataReviewActionNodeV1Config> context,
                                                       @Nonnull DataReviewState state,
                                                       @Nonnull BaseFormElement field) {
        DataReviewForm.frameRows(field, rowField -> staffFrame(context, state, rowField, null));
        return staffFrame(context, state, field, field.getId());
    }

    /**
     * Frames a field with the rating of staff.
     *
     * @param key the key of the field in the review, or {@code null} for the fields of a row that staff add
     */
    @Nonnull
    private static ReviewFrameLayoutElement staffFrame(@Nonnull ProcessNodeExecutionContextUIStaff<DataReviewActionNodeV1Config> context,
                                                       @Nonnull DataReviewState state,
                                                       @Nonnull BaseFormElement field,
                                                       @Nullable String key) {
        var agreed = key != null && state.rating(key) != null && agreedFieldIds(state).contains(key);
        var choices = List.of(
                agreed
                        ? new ReviewFrameStatus(Action.Correct.key(), "Geeint", ReviewFrameTone.Success, ReviewFrameIcon.Check)
                        : new ReviewFrameStatus(Action.Correct.key(), "Korrekt", ReviewFrameTone.Success, ReviewFrameIcon.Check),
                new ReviewFrameStatus(Action.Corrected.key(), "Selbst korrigieren", ReviewFrameTone.Info, ReviewFrameIcon.Edit),
                new ReviewFrameStatus(Action.CorrectionNeeded.key(),
                        participantChoiceLabel(context.getThisProcessInstance(), context.getConfigurationOfExecutingNode()),
                        ReviewFrameTone.Warning, ReviewFrameIcon.Request)
        );
        // Fields that were correct stay rated in later rounds, so every field without a rating needs another look.
        var pending = state.round() > 1
                ? new ReviewFrameStatus(null, "Neu zu prüfen", ReviewFrameTone.Neutral, ReviewFrameIcon.Attention)
                : new ReviewFrameStatus(null, "Nicht bewertet", ReviewFrameTone.Neutral, ReviewFrameIcon.Pending);
        return DataReviewForm.frame(field, key, "Bewertung", Action.Corrected, choices, pending, true, state, true)
                .setInstruction(DataReviewForm.rowContainer(field) == null ? null
                        : "Prüfen Sie, ob Datensätze fehlen, überzählig sind oder ihre Reihenfolge angepasst werden muss. "
                        + "Mit „Selbst korrigieren“ können Sie Datensätze hinzufügen, entfernen oder gegebenenfalls verschieben. "
                        + "Bewerten Sie die Angaben innerhalb jedes Datensatzes einzeln.")
                .setChildren(List.of(
                        field,
                        DataReviewForm.note(DataReviewForm.noteId(field), field,
                                "Beschreiben Sie, was nicht stimmt oder was Sie geändert haben. Beteiligte sehen diesen Kommentar.",
                                true, Action.Corrected, Action.CorrectionNeeded)
                ));
    }

    /** Keeps the fields rated that were correct at the last hand-over, also in rows. */
    private static void putCorrectRatings(@Nonnull List<BaseFormElement> fields,
                                          @Nonnull String keyPrefix,
                                          @Nonnull DataReviewState state,
                                          @Nonnull AuthoredElementValues data,
                                          @Nonnull ComputedElementStates states) {
        for (var field : fields) {
            if (state.rating(keyPrefix + field.getId()) == Action.Correct) {
                data.putLiteral(DataReviewForm.choiceId(field), Action.Correct.key());
            }
            forEachRow(field, keyPrefix, data, states, (rowFields, rowId, key, values, rowStates) ->
                    putCorrectRatings(rowFields, key, state, values, rowStates));
        }
    }

    /** Fields whose last entry is the participant's agreement, so that nobody changed or rated them since. */
    @Nonnull
    private static Set<String> agreedFieldIds(@Nonnull DataReviewState state) {
        var lastActions = new HashMap<String, Action>();
        state.history().forEach(entry -> lastActions.put(entry.elementId(), entry.action()));
        return lastActions.entrySet().stream()
                .filter(entry -> entry.getValue() == Action.Agreed)
                .map(Map.Entry::getKey)
                .collect(Collectors.toSet());
    }

    /**
     * The data without anything that staff entered since the last hand-over.
     *
     * @param states decide which inputs the dynamic structures contain
     */
    @Nonnull
    private AuthoredElementValues staffData(@Nonnull ProcessNodeExecutionContextUIStaff<DataReviewActionNodeV1Config> context,
                                            @Nonnull DataReviewState state,
                                            @Nonnull ComputedElementStates states) {
        var configuration = context.getConfigurationOfExecutingNode();
        var inputs = ElementStreamUtils.collectRuntimeInputs(configuration.dataDefinition, states);
        // Both sides have to see the same reviewed data, so the internal information does not change them.
        var data = initialData(inputs, work(context, state, false), state.dataKeys(), state.values());
        if (configuration.internalInformation != null) {
            var internalData = initialData(ElementStreamUtils.collectRuntimeInputs(configuration.internalInformation, states), work(context, state, true), state.internalDataKeys(), state.internalValues());
            // Dynamic structures can use an ID in both sections, also for an input that they leave out. Participants see the
            // reviewed data, so they must not contain an internal value, and vice versa the value belongs to other data.
            var reviewedIds = DataReviewForm.displayedInputs(configuration.dataDefinition, states).map(BaseElement::getId).collect(Collectors.toSet());
            DataReviewForm.displayedInputs(configuration.internalInformation, states).map(BaseElement::getId)
                    .filter(id -> !reviewedIds.contains(id)).forEach(data::remove);
            internalData.keySet().removeAll(reviewedIds);
            data.putAll(internalData);
        }
        return data;
    }

    /** Lets staff edit the prepared message of a correction request before it is sent. */
    @Nonnull
    private ProcessNodeStaffView messageView(@Nonnull ProcessNodeExecutionContextUIStaff<DataReviewActionNodeV1Config> context) {
        var messageConfig = context.getConfigurationOfExecutingNode().messageConfig;
        var content = messageConfig == null ? null : messageConfig.manualContent;

        var layout = new GroupLayoutElement();
        layout.setId(DataReviewForm.id("message-view"));
        layout.addChild(headline("message-headline", "Nachricht an Beteiligte"));
        layout.addChild(richText("message-introduction",
                "Prüfen Sie die Nachricht und ändern Sie sie bei Bedarf. Der Link zur Aufgabe und Ihr Hinweis an Beteiligte werden beim Versand ergänzt. "
                        + "Mit „Zurück zur Prüfung“ ändern Sie Ihre Bewertungen."));
        var subject = new TextInputElement();
        subject.setId(MESSAGE_SUBJECT_FIELD_ID);
        subject.setLabel("Betreff der Nachricht");
        subject.setRequired(true);
        layout.addChild(subject);
        var message = new RichTextInputElement();
        message.setId(MESSAGE_CONTENT_FIELD_ID);
        message.setLabel("Nachricht");
        message.setRequired(true);
        layout.addChild(message);

        return withRevision(context, ProcessNodeStaffView.of(
                context,
                layout,
                List.of(
                        new TaskViewEvent("Nachricht versenden", EVENT_SEND_MESSAGE),
                        new TaskViewEvent("Zurück zur Prüfung", EVENT_BACK_TO_REVIEW, "outlined")
                ),
                new AuthoredElementValues()
                        .putLiteral(MESSAGE_SUBJECT_FIELD_ID, content == null ? null : trimmed(content.subject))
                        .putLiteral(MESSAGE_CONTENT_FIELD_ID, content == null ? null : trimmed(content.content))
        ));
    }

    /** A saved draft always belongs to the current round, because every hand-over discards it. */
    @Nonnull
    private static ProcessNodeStaffView withRevision(@Nonnull ProcessNodeExecutionContextBase context, @Nonnull ProcessNodeStaffView view) {
        view.data().putLiteral(REVISION_FIELD_ID, revision(context));
        return view;
    }

    /** Tells the form what its inputs stand for, see {@link DataReviewBindings}. */
    @Nonnull
    private static AuthoredElementValues withBindings(@Nonnull AuthoredElementValues data, @Nonnull AuthoredElementValues lockedInputs) {
        if (lockedInputs.containsKey(DataReviewBindings.FIELD_ID)) {
            data.put(DataReviewBindings.FIELD_ID, lockedInputs.get(DataReviewBindings.FIELD_ID));
        }
        return data;
    }

    @Nullable
    private static AuthoredElementValues requestInputs(@Nonnull ProcessNodeExecutionContextUIStaff<?> context) {
        var inputs = ProcessNodeDefinition.getAutoSavedTaskViewData(context.getThisTask().getRuntimeData(), REQUEST_RUNTIME_KEY);
        return inputs == null || !hasCurrentFormat(inputs) ? null : inputs;
    }

    @Override
    public boolean retiresReplacedFiles() {
        return true;
    }

    /** The first step for all inputs of the view, so this also keeps outdated inputs out of the draft. */
    @Override
    public void prepareStaffTaskViewDerivation(@Nonnull ProcessNodeExecutionContextUIStaff<DataReviewActionNodeV1Config> context,
                                               @Nonnull AuthoredElementValues inputs,
                                               @Nonnull ElementDerivationOptions options) throws ResponseException {
        requireCurrentRevision(context, inputs);
        if (!DataReviewState.from(context.getThisTask().getNodeData()).isFromEarlierVersion()) {
            lockStaffInputs(context, inputs, options);
        }
    }

    /** Staff only edit the fields that they chose to correct themselves, and the internal information. */
    @Nonnull
    private LockedInputs lockStaffInputs(@Nonnull ProcessNodeExecutionContextUIStaff<DataReviewActionNodeV1Config> context,
                                         @Nonnull AuthoredElementValues inputs,
                                         @Nonnull ElementDerivationOptions options) {
        var configuration = context.getConfigurationOfExecutingNode();
        var definition = configuration.dataDefinition;
        var internalInformation = configuration.internalInformation;
        var state = DataReviewState.from(context.getThisTask().getNodeData());
        var layout = staffLayout(definition, internalInformation);
        var sections = internalInformation == null ? Map.of(DataReviewBindings.REVIEWED, definition)
                : Map.of(DataReviewBindings.REVIEWED, definition, DataReviewBindings.INTERNAL, internalInformation);
        return lockInputs(layout, inputs, options, context.getCurrentProcessExecutionData(), work(context, state, true), (lockedOptions, bindings, states, replacedFields) -> {
            var trusted = staffData(context, state, states);
            var current = states.isEmpty() ? bindings : bindings.apply(sections, states, inputs, replacedFields);
            var currentState = states.isEmpty() ? state : state.forInputs(current, definition, states, work(context, state, false));
            putMissingInputs(layout, states, trusted, inputs);
            var lastRows = removeComputedLists(definition, state, trusted, states);
            // The choices for the fields of a list are in its rows, so the contents of the rows are locked one by one.
            var locked = DataReviewForm.lockedElementIds(DataReviewForm.displayed(definition, states),
                    field -> DataReviewForm.rowContainer(field) != null
                            || Action.Corrected.key().equals(inputs.getLiteral(DataReviewForm.choiceId(field))));
            lockedOptions.setLockedElementIds(locked.collect(Collectors.toSet()))
                    .setIgnoreAuthoredValuesOfNonEditableInputs(true)
                    .setTrustedAuthoredValues(trusted)
                    .setReplacedElements(replacedFrames(definition, states, field -> staffFrame(context, state, field), field -> staffFrame(context, currentState, field)));
            lockRows(context, currentState, inputs, lockedOptions, trusted, states, Map.of());
            var computedRows = new HashMap<String, Object>();
            var shownRows = new HashMap<String, Object>();
            if (hasDefaultLists(DataReviewForm.fields(definition, states), trusted, states)) {
                addDefaultRows(definition, state, inputs, lockedOptions, trusted, lastRows, states, context.getCurrentProcessExecutionData(), computedRows);
            }
            if (followTrustedRows(DataReviewForm.fields(definition, states), "", null, bindings, computedRows.keySet(), trusted, inputs, states, Action.Corrected,
                    replacedFields, shownRows)) {
                var changedRows = changedRows(context, state, bindings, inputs, trusted, states);
                lockRows(context, currentState, inputs, lockedOptions, trusted, states, changedRows);
                var replaced = new HashMap<>(lockedOptions.getReplacedElements());
                DataReviewForm.fields(definition, states).stream().filter(list -> changedRows.containsKey(list.getId())).forEach(list -> {
                    var frame = withChangedRows(staffFrame(context, currentState, list), list.getId(), changedRows);
                    replaced.put(frame.getId(), frame);
                });
                lockedOptions.setReplacedElements(replaced);
            }
            // A removed row that comes back with another choice for its list is the one of the last hand-over, ratings included.
            putCorrectRatings(DataReviewForm.fields(definition, states), "", currentState, trusted, states);
            return new LockedInputs(states, current.withShownRows(shownRows), computedRows, Set.of(), Set.of());
        });
    }

    private static void lockRows(@Nonnull ProcessNodeExecutionContextUIStaff<DataReviewActionNodeV1Config> context,
                                 @Nonnull DataReviewState state,
                                 @Nonnull AuthoredElementValues inputs,
                                 @Nonnull ElementDerivationOptions options,
                                 @Nonnull AuthoredElementValues trusted,
                                 @Nonnull ComputedElementStates states,
                                 @Nonnull Map<String, String> changedRows) {
        var fields = DataReviewForm.fields(context.getConfigurationOfExecutingNode().dataDefinition, states);
        options.setFixedRowContainerIds(fixedRowContainerIds(fields, "", inputs,
                        (key, choice) -> Action.Corrected.key().equals(choice)))
                .setRowOptions(rowOptions(fields, "", trusted, inputs, states,
                        (key, choice) -> Action.Corrected.key().equals(choice),
                        (field, key) -> withChangedRows(staffFrame(context, state, field, key), key, changedRows)));
    }

    /**
     * Finds the lists whose inputs contain computed rows that do not exist anymore, because the values from which they
     * are computed changed. The inputs in these rows must not move to other rows, which could belong to someone else.
     *
     * @return what staff have to do by the key of the list
     */
    @Nonnull
    private Map<String, String> changedRows(@Nonnull ProcessNodeExecutionContextUIStaff<DataReviewActionNodeV1Config> context,
                                            @Nonnull DataReviewState state,
                                            @Nonnull DataReviewBindings bindings,
                                            @Nonnull AuthoredElementValues inputs,
                                            @Nonnull AuthoredElementValues trusted,
                                            @Nonnull ComputedElementStates states) {
        var definition = context.getConfigurationOfExecutingNode().dataDefinition;
        var stored = staffData(context, state, states);
        removeComputedLists(definition, state, stored, states);
        var changedRows = new HashMap<String, String>();
        collectChangedRows(changedRows, DataReviewForm.fields(definition, states), "", null, bindings.withComputedRows(rowIds(state.computedRows())).computedRows(),
                stored, trusted, inputs, states);
        return changedRows;
    }

    /**
     * @param group       the group around the row of these fields, or {@code null}
     * @param earlierRows the IDs of all rows that the default is known to have computed, because it can use the same kind
     *                    of ID as the browser for rows that someone added
     * @param stored      the trusted data without the computed rows
     */
    private static void collectChangedRows(@Nonnull Map<String, String> changedRows,
                                           @Nonnull List<BaseFormElement> fields,
                                           @Nonnull String keyPrefix,
                                           @Nullable GroupChoice group,
                                           @Nonnull Map<String, Set<String>> earlierRows,
                                           @Nonnull AuthoredElementValues stored,
                                           @Nonnull AuthoredElementValues trusted,
                                           @Nonnull AuthoredElementValues inputs,
                                           @Nonnull ComputedElementStates states) {
        for (var field : fields) {
            var decidingGroup = GroupChoice.of(group, field, keyPrefix, inputs);
            var isCorrected = Action.Corrected.key().equals(decidingGroup == null ? inputs.getLiteral(DataReviewForm.choiceId(field)) : decidingGroup.choice());
            for (var list : DataReviewForm.lists(List.of(field), states)) {
                var id = list.getId();
                // A list inside a computed row is computed as well, even without a function of its own. A group has no
                // ratings of single rows, so its rows only matter while staff edit them.
                if (!stored.containsKey(id) && (((ReplicatingContainerLayoutElement) list).getValue() != null || trusted.containsKey(id))
                        && (decidingGroup == null || isCorrected)) {
                    var computedIds = DataReviewForm.rowIds(trusted.getLiteral(id));
                    var enteredIds = DataReviewForm.rowIds(inputs.getLiteral(id));
                    var knownIds = earlierRows.getOrDefault(keyPrefix + id, Set.of());
                    var changed = IntStream.range(0, enteredIds.size())
                            .filter(index -> isOutdatedRow(enteredIds.get(index), computedIds, knownIds))
                            .mapToObj(index -> DataReviewForm.rowLabel((ReplicatingContainerLayoutElement) list, index))
                            .collect(Collectors.joining(", "));
                    if (!changed.isEmpty()) {
                        changedRows.put(decidingGroup == null ? keyPrefix + id : decidingGroup.key(), "Die Angaben, aus denen diese Datensätze berechnet werden, wurden geändert. "
                                + (isCorrected
                                ? "Entfernen Sie die Datensätze, die auf früheren Angaben beruhen (" + changed + "), oder wählen Sie eine andere Bewertung, um nur die neu berechneten Datensätze zu übernehmen."
                                : "Bewertungen, Kommentare und Korrekturen gelten nur noch für Datensätze, die eindeutig zugeordnet werden können. Bewerten Sie alle noch offenen Datensätze."));
                    }
                }
                forEachRow(list, keyPrefix, trusted, states, (rowFields, rowId, key, values, rowStates) ->
                        collectChangedRows(changedRows, rowFields, key, decidingGroup, earlierRows, rowInputs(stored, id, rowId), values, rowInputs(inputs, id, rowId), rowStates));
            }
        }
    }

    /**
     * What somebody chose for a group, which is rated as a whole and therefore also decides about the lists inside of it.
     *
     * @param key the key of the group in the review
     */
    private record GroupChoice(@Nonnull String key, @Nonnull String label, @Nullable Object choice) {
        /**
         * @param around the group around the row of the field, or {@code null}
         * @return {@code null} for a field that no group decides about
         */
        @Nullable
        static GroupChoice of(@Nullable GroupChoice around, @Nonnull BaseFormElement field, @Nonnull String keyPrefix, @Nonnull AuthoredElementValues inputs) {
            return around != null || !(field instanceof GroupLayoutElement) ? around
                    : new GroupChoice(keyPrefix + field.getId(), DataReviewForm.label(field), inputs.getLiteral(DataReviewForm.choiceId(field)));
        }
    }

    /** @param earlierIds the rows that the default computed before */
    private static boolean isOutdatedRow(@Nullable String rowId, @Nonnull List<String> currentIds, @Nonnull Set<String> earlierIds) {
        return rowId != null && !currentIds.contains(rowId)
                && (earlierIds.contains(rowId) || !AuthoredInputValueService.isAddedRowId(rowId));
    }

    /** Tells staff in the frame of a list why ratings are missing or which rows they have to remove, see {@link #changedRows}. */
    @Nonnull
    private static ReviewFrameLayoutElement withChangedRows(@Nonnull ReviewFrameLayoutElement frame,
                                                            @Nullable String key,
                                                            @Nonnull Map<String, String> changedRows) {
        if (key != null && changedRows.containsKey(key)) {
            var alert = new AlertContentElement()
                    .setTitle("Datensätze haben sich geändert")
                    .setText(DataReviewForm.plainText(changedRows.get(key)))
                    .setAlertType(AlertType.Warning);
            alert.setId(frame.getId() + "-changed-rows");
            var children = new ArrayList<>(frame.getChildren());
            children.add(1, alert);
            frame.setChildren(children);
        }
        return frame;
    }

    private static boolean hasDefaultLists(@Nonnull List<BaseFormElement> fields, @Nonnull AuthoredElementValues trusted,
                                           @Nonnull ComputedElementStates states) {
        var found = new AtomicBoolean();
        for (var field : DataReviewForm.lists(fields, states)) {
            if (takesDefaultRows(field, trusted)) {
                return true;
            }
            forEachRow(field, "", trusted, states, (rowFields, rowId, key, values, rowStates) ->
                    found.compareAndSet(false, hasDefaultLists(rowFields, values, rowStates)));
        }
        return found.get();
    }

    private static void removeDefaultLists(@Nonnull List<BaseFormElement> fields,
                                           @Nonnull AuthoredElementValues trusted,
                                           @Nonnull AuthoredElementValues inputs,
                                           @Nonnull ComputedElementStates states) {
        for (var field : DataReviewForm.lists(fields, states)) {
            if (takesDefaultRows(field, trusted)) {
                inputs.remove(field.getId());
            } else {
                forEachRow(field, "", trusted, states, (rowFields, rowId, key, values, rowStates) ->
                        changeRow(inputs, field.getId(), rowId, rowInputs -> removeDefaultLists(rowFields, values, rowInputs, rowStates)));
            }
        }
    }

    /** @param computedRows receives the rows of the default by the key of the list, see {@link DataReviewState} */
    private void putDefaultRows(@Nonnull List<BaseFormElement> fields,
                                @Nonnull String keyPrefix,
                                @Nonnull Map<String, Object> values,
                                @Nonnull AuthoredElementValues trusted,
                                @Nonnull AuthoredElementValues lastRows,
                                @Nonnull DataReviewState state,
                                @Nonnull ComputedElementStates states,
                                @Nonnull Map<String, Object> computedRows) {
        for (var field : DataReviewForm.lists(fields, states)) {
            var id = field.getId();
            if (!takesDefaultRows(field, trusted)) {
                forEachRow(field, keyPrefix, trusted, states, (rowFields, rowId, key, rowValues, rowStates) ->
                        putDefaultRows(rowFields, key, DataReviewForm.rowValues(values.get(id), rowId), rowValues, rowInputs(lastRows, id, rowId), state, rowStates, computedRows));
                continue;
            }
            // Dynamic structures in the rows can contain further lists.
            var list = (ReplicatingContainerLayoutElement) ElementStreamUtils.collectRuntimeInputs(field, states).getChildren().getFirst();
            var current = values.get(id) instanceof List<?> rows ? authoredInputValueService.toLiteralReplicatingContainerRows(list, rows) : null;
            var earlier = state.computedRows().get(keyPrefix + id);
            // Somebody can also have removed all rows.
            var last = Objects.requireNonNullElse(ReplicatingContainerLayoutElement._formatValue(lastRows.getLiteral(id)), List.<ReplicatingContainerLayoutElementValue>of());
            // A default without rows can compute some later. A list that somebody emptied before keeps the rows that tell this.
            computedRows.put(keyPrefix + id, current != null && !current.isEmpty() ? values.get(id) : last.isEmpty() && earlier != null ? earlier : List.of());
            var merged = earlier == null ? current : mergeRows(
                    list, authoredInputValueService.toLiteralReplicatingContainerRows(list, DataReviewForm.rows(earlier)), last, Objects.requireNonNullElse(current, List.of()), false);
            if (merged != null && (current != null || !merged.isEmpty())) {
                trusted.putLiteral(id, merged);
            }
        }
    }

    /**
     * Applies what a default computes now to rows that somebody could edit: rows that are no longer computed disappear and
     * new ones are added. Rows that somebody added, removed or moved and values that somebody corrected stay so, and a list
     * that somebody emptied stays empty.
     *
     * @param earlier       the computed rows before somebody edited them
     * @param last          the edited rows
     * @param keepsOutdated whether rows that are no longer computed stay until somebody removes them
     */
    @Nonnull
    private static List<ReplicatingContainerLayoutElementValue> mergeRows(@Nonnull ReplicatingContainerLayoutElement list,
                                                                          @Nonnull List<ReplicatingContainerLayoutElementValue> earlier,
                                                                          @Nonnull List<ReplicatingContainerLayoutElementValue> last,
                                                                          @Nonnull List<ReplicatingContainerLayoutElementValue> current,
                                                                          boolean keepsOutdated) {
        if (last.isEmpty() && !earlier.isEmpty()) {
            return List.of();
        }
        var earlierIds = DataReviewForm.rowIds(earlier);
        var lastIds = DataReviewForm.rowIds(last);
        var currentIds = DataReviewForm.rowIds(current);
        var rows = new ArrayList<ReplicatingContainerLayoutElementValue>();
        if (earlierIds.equals(lastIds) && (!keepsOutdated || currentIds.containsAll(lastIds))) {
            rows.addAll(current);
        } else {
            last.stream().filter(row -> keepsOutdated || !earlierIds.contains(row.getId()) || currentIds.contains(row.getId())).forEach(rows::add);
            current.stream().filter(row -> !earlierIds.contains(row.getId()) && !lastIds.contains(row.getId())).forEach(rows::add);
        }
        rows.replaceAll(row -> {
            var index = lastIds.indexOf(row.getId());
            var currentIndex = currentIds.indexOf(row.getId());
            var earlierIndex = earlierIds.indexOf(row.getId());
            if (index < 0 || currentIndex < 0 || earlierIndex < 0) {
                return row;
            }
            var values = Objects.requireNonNullElseGet(current.get(currentIndex).getValues(), AuthoredElementValues::new).clone();
            var earlierValues = Objects.requireNonNullElseGet(earlier.get(earlierIndex).getValues(), AuthoredElementValues::new);
            var lists = list.getRowChildren(row.getId()).stream().filter(ReplicatingContainerLayoutElement.class::isInstance)
                    .collect(Collectors.toMap(BaseElement::getId, ReplicatingContainerLayoutElement.class::cast, (first, second) -> first));
            Objects.requireNonNullElseGet(last.get(index).getValues(), AuthoredElementValues::new).forEach((id, value) -> {
                // Only a value that differs from what the default computed is a correction.
                if (Objects.equals(ComparableElementValue.of(value), ComparableElementValue.of(earlierValues.get(id)))) {
                    return;
                }
                if (lists.containsKey(id)) {
                    values.putLiteral(id, mergeRows(lists.get(id), rows(earlierValues, id), rows(last.get(index).getValues(), id), rows(values, id), keepsOutdated));
                } else {
                    values.put(id, value);
                }
            });
            return new ReplicatingContainerLayoutElementValue().setId(row.getId()).setValues(values);
        });
        return rows;
    }

    /**
     * Removes the lists that took their rows from their default, so that the default computes them again.
     *
     * @return the data with these lists
     */
    @Nonnull
    private static AuthoredElementValues removeComputedLists(@Nonnull GroupLayoutElement definition,
                                                             @Nonnull DataReviewState state,
                                                             @Nonnull AuthoredElementValues data,
                                                             @Nonnull ComputedElementStates states) {
        var lastRows = data.clone();
        if (!state.computedRows().isEmpty()) {
            removeComputedLists(DataReviewForm.fields(definition, states), "", state, data, states);
        }
        return lastRows;
    }

    private static void removeComputedLists(@Nonnull List<BaseFormElement> fields, @Nonnull String keyPrefix, @Nonnull DataReviewState state,
                                            @Nonnull AuthoredElementValues data, @Nonnull ComputedElementStates states) {
        for (var field : DataReviewForm.lists(fields, states)) {
            if (DataReviewForm.rowContainer(field) instanceof ReplicatingContainerLayoutElement list && list.getValue() != null
                    && state.computedRows().containsKey(keyPrefix + list.getId())) {
                data.remove(list.getId());
            } else {
                forEachRow(field, keyPrefix, data, states, (rowFields, rowId, key, values, rowStates) ->
                        removeComputedLists(rowFields, key, state, values, rowStates));
            }
        }
    }

    /**
     * Adds the rows that lists without a value take from their default, so that they are rated and corrected like rows
     * from the process data. The rows still follow corrections of the fields from which the default computes them, also
     * in later rounds, but not discarded edits, because the options already lock the other rows.
     *
     * @param lastRows     the trusted data with the rows of the last hand-over
     * @param computedRows receives the rows of the default by the key of the list, see {@link DataReviewState}
     */
    private void addDefaultRows(@Nonnull GroupLayoutElement definition,
                                @Nonnull DataReviewState state,
                                @Nonnull AuthoredElementValues inputs,
                                @Nonnull ElementDerivationOptions options,
                                @Nonnull AuthoredElementValues trusted,
                                @Nonnull AuthoredElementValues lastRows,
                                @Nonnull ComputedElementStates states,
                                @Nonnull ProcessExecutionData processExecutionData,
                                @Nonnull Map<String, Object> computedRows) {
        var fields = DataReviewForm.fields(definition, states);
        var inputsWithoutLists = inputs.clone();
        removeDefaultLists(fields, trusted, inputsWithoutLists, states);
        var values = elementDerivationService.derive(new ElementDerivationRequest(definition, inputsWithoutLists, options, processExecutionData)).getEffectiveValues();
        putDefaultRows(fields, "", values, trusted, lastRows, state, states, computedRows);
    }

    /** The IDs of the rows by the key of their list. */
    @Nonnull
    private static Map<String, Set<String>> rowIds(@Nonnull Map<String, Object> rows) {
        return rows.entrySet().stream().collect(Collectors.toMap(Map.Entry::getKey, entry ->
                DataReviewForm.rowIds(entry.getValue()).stream().filter(Objects::nonNull).collect(Collectors.toSet())));
    }

    private static boolean takesDefaultRows(@Nonnull BaseFormElement field, @Nonnull AuthoredElementValues trusted) {
        return DataReviewForm.rowContainer(field) instanceof ReplicatingContainerLayoutElement list
                && list.getValue() != null
                && !trusted.containsKey(list.getId());
    }

    @Nonnull
    @Override
    public ResponseException unavailableStaffTaskEvent(@Nonnull String event, @Nonnull AuthoredElementValues inputs) {
        return ResponseException.badRequest("Die ausgewählte Aktion ist für diese Prüfaufgabe nicht verfügbar. Laden Sie die Seite neu.");
    }

    @Override
    public void validateStaffTaskViewEvent(@Nonnull ProcessNodeExecutionContextUIStaff<DataReviewActionNodeV1Config> context,
                                           @Nonnull AuthoredElementValues update,
                                           @Nonnull DerivedRuntimeElementData derived,
                                           @Nonnull String event) throws ResponseException {
        if (EVENT_BACK_TO_REVIEW.equals(event) || EVENT_DISCARD.equals(event)) {
            return;
        }
        if (EVENT_CONFIRM_REMAINING.equals(event)) {
            requireShownInputs(update);
            return;
        }
        if (EVENT_SEND_MESSAGE.equals(event)) {
            var errors = new DerivedRuntimeElementData();
            if (trimmed(update.getLiteral(MESSAGE_SUBJECT_FIELD_ID)) == null) {
                errors.putError(MESSAGE_SUBJECT_FIELD_ID, "Geben Sie einen Betreff ein.");
            }
            if (trimmed(update.getLiteral(MESSAGE_CONTENT_FIELD_ID)) == null) {
                errors.putError(MESSAGE_CONTENT_FIELD_ID, "Geben Sie eine Nachricht ein.");
            }
            if (errors.hasAnyError()) {
                throw ResponseException.badRequest("Bitte prüfen Sie die markierten Felder.", errors);
            }
            return;
        }

        requireShownInputs(update);
        var configuration = context.getConfigurationOfExecutingNode();
        var review = reviewByStaff(context, update);
        var options = new ElementDerivationOptions();
        var locked = lockStaffInputs(context, update, options);
        var inputStates = locked.states();
        var internalInformation = configuration.internalInformation == null ? null : deriveInternalInformation(context, update);
        requireKnownInputs(configuration, inputStates, review.derived(), internalInformation);
        var changedRows = changedRows(context, review.state(), locked.bindings(), update, Objects.requireNonNull(options.getTrustedAuthoredValues()), inputStates);
        var errors = new DerivedRuntimeElementData();
        for (var field : review.fields()) {
            var states = field.errorStates(errors);
            var choiceId = DataReviewForm.choiceId(field.element());
            // Every decision needs a rating for each field, so that no field ends up in an undefined state.
            if (field.choice() == null) {
                DataReviewForm.putError(states, choiceId, "Wählen Sie eine Bewertung für dieses Feld.");
                continue;
            }
            if (field.choice() == Action.Corrected && field.changes().isEmpty()) {
                DataReviewForm.putError(states, choiceId, field.isList()
                        ? "Fügen Sie Datensätze hinzu oder entfernen Sie welche, oder wählen Sie eine andere Bewertung."
                        : "Ändern Sie die Angabe oder wählen Sie eine andere Bewertung.");
            }
            // Otherwise the own rows of staff would keep ratings of rows that nobody can match anymore.
            if (field.choice() == Action.Corrected && changedRows.containsKey(field.id())) {
                DataReviewForm.putError(states, choiceId, changedRows.get(field.id()));
            }
            if (field.choice() == Action.CorrectionNeeded && EVENT_ACCEPT.equals(event)) {
                DataReviewForm.putError(states, choiceId, "Solange eine Korrektur nötig ist, können Sie die Daten nicht akzeptieren. Fordern Sie die Korrektur an oder ändern Sie die Bewertung.");
            }
            if (field.choice() == Action.Corrected && EVENT_ACCEPT.equals(event) && configuration.requiresAgreement()) {
                DataReviewForm.putError(states, choiceId, "Ihre Korrektur braucht die Zustimmung der Beteiligten. Legen Sie sie mit „Korrektur anfordern“ vor oder ändern Sie die Bewertung.");
            }
            // Rating the value as correct must not settle a correction without the participant, not even in a later round.
            var openProposals = review.state().proposals(field.id());
            if (field.choice() == Action.Correct && !EVENT_REJECT.equals(event) && !openProposals.isEmpty()) {
                var rowProposals = openProposals.stream().filter(proposal -> !proposal.elementId().equals(field.id())).map(Proposal::label).distinct().toList();
                DataReviewForm.putError(states, choiceId, (rowProposals.isEmpty()
                        ? "Beteiligte haben dieser Korrektur nicht zugestimmt. Korrigieren Sie die Angabe erneut oder legen Sie sie mit "
                        : "Beteiligte haben Korrekturen in dieser Feldgruppe nicht zugestimmt (" + quoted(rowProposals) + "). Legen Sie die Feldgruppe mit ")
                        + StringUtils.quote(participantChoiceLabel(context.getThisProcessInstance(), configuration)) + " noch einmal vor.");
            }
            if (field.choice() != Action.CorrectionNeeded) {
                states.putAll(field.errors());
            }
            if (field.choice() != Action.Correct && field.note() == null) {
                DataReviewForm.putError(states, DataReviewForm.noteId(field.element()), "Geben Sie einen Kommentar ein.");
            }
        }
        checkRowIds(review, inputFields(configuration, review), locked.unknownRecords(), errors);
        // Its fields have no state, so ratings of them are ignored. Rejecting and requesting a correction stay possible,
        // because a correction of another field can solve the problem.
        var hasFailedGroup = DataReviewForm.hasFailedGroup(configuration.dataDefinition, review.derived());
        if (EVENT_ACCEPT.equals(event) && hasFailedGroup) {
            throw ResponseException.badRequest("Ein Abschnitt der Daten enthält einen technischen Fehler und kann deshalb nicht bewertet werden. Sie können die Daten so nicht akzeptieren.", errors);
        }
        // The internal information is only written with the decision, so it may stay incomplete until then.
        if (internalInformation != null && !EVENT_REQUEST_CORRECTION.equals(event)) {
            DataReviewForm.fields(configuration.internalInformation)
                    .forEach(field -> errors.getElementStates().putAll(DataReviewForm.errors(field, internalInformation)));
        }
        if (internalInformation != null) {
            var internalInputs = DataReviewForm.inputFields(configuration.internalInformation, internalInformation.getElementStates());
            // Nobody rates its rows, so the error belongs to the outermost list.
            locked.unknownRecords().stream().filter(internalInputs::containsKey)
                    .forEach(key -> DataReviewForm.putError(errors.getElementStates(), key.split("/")[0], UNKNOWN_ROWS));
        }
        if (errors.hasAnyError()) {
            throw ResponseException.badRequest("Bitte prüfen Sie die markierten Felder.", errors);
        }

        // An open objection of the participant is a reason to reject, even if staff consider every value correct.
        if (EVENT_REJECT.equals(event) && !hasFailedGroup && review.fields().stream()
                .allMatch(field -> field.choice() == Action.Correct && review.state().proposals(field.id()).isEmpty())) {
            throw ResponseException.badRequest("Sie haben alle Felder als korrekt bewertet. Ändern Sie mindestens eine Bewertung, bevor Sie die Daten endgültig ablehnen, oder akzeptieren Sie die Daten.");
        }

        if (EVENT_REQUEST_CORRECTION.equals(event)) {
            if (review.fields().stream().noneMatch(field -> field.choice() == Action.CorrectionNeeded
                    || field.choice() == Action.Corrected && configuration.requiresAgreement())) {
                throw ResponseException.badRequest("Wählen Sie bei mindestens einem Feld "
                        + StringUtils.quote(participantChoiceLabel(context.getThisProcessInstance(), configuration))
                        + (configuration.requiresAgreement() ? " oder „Selbst korrigieren“" : "")
                        + ", bevor Sie eine Korrektur anfordern.");
            }
            if (participantName(context.getThisProcessInstance(), configuration) == null) {
                throw ResponseException.badRequest("In diesem Vorgang ist die Identität für Korrekturen nicht vorhanden. Sie können die Daten nur akzeptieren oder endgültig ablehnen.");
            }
        }
    }

    /**
     * Stops before the inputs of dynamic structures are written or handed over with the value of another input or without
     * their own one. Nobody would notice that in the form.
     *
     * @param loaded the states for which the stored values were loaded
     */
    private void requireKnownInputs(@Nonnull DataReviewActionNodeV1Config configuration, @Nonnull ComputedElementStates loaded,
                                    @Nonnull DerivedRuntimeElementData reviewed, @Nullable DerivedRuntimeElementData internal) throws ResponseException {
        var advice = " Damit keine Angaben verloren gehen, ist derzeit keine Entscheidung möglich. Wenden Sie sich an die Person, die den Prozess modelliert hat.";
        var definition = configuration.dataDefinition;
        var internalDefinition = configuration.internalInformation;
        var states = reviewed.getElementStates();
        var isSettled = isSettled(definition, loaded, states);
        var unknown = listsWithUnknownRows(definition, states);
        var repeated = DataReviewForm.inputsWithSameId(definition, states);
        if (internalDefinition != null && internal != null) {
            var internalStates = internal.getElementStates();
            isSettled &= isSettled(internalDefinition, loaded, internalStates);
            unknown.addAll(listsWithUnknownRows(internalDefinition, internalStates));
            repeated.addAll(DataReviewForm.inputsWithSameId(internalDefinition, internalStates));
            // Like in the configuration, no ID may occur in both sections, because participants must not see the internal values.
            var reviewedInputs = new HashMap<String, BaseElement>();
            ElementStreamUtils.applyAction(runtimeInputs(definition, reviewed), input -> reviewedInputs.put(input.getId(), input));
            ElementStreamUtils.applyAction(runtimeInputs(internalDefinition, internal), input -> {
                if (reviewedInputs.get(input.getId()) instanceof BaseElement other) {
                    repeated.addAll(List.of(DataReviewForm.label(other), DataReviewForm.label(input)));
                }
            });
        }
        if (!isSettled) {
            throw ResponseException.badRequest("Die Daten konnten nicht vollständig geladen werden, weil zu viele dynamische Strukturen voneinander abhängen oder eine von ihnen sich ständig ändert." + advice);
        }
        if (!unknown.isEmpty()) {
            throw ResponseException.badRequest("Die Datensätze für " + quoted(unknown) + " konnten nicht geladen werden, weil die Feldgruppe keinen Datenschlüssel hat." + advice);
        }
        if (!repeated.isEmpty()) {
            throw ResponseException.badRequest("Durch dynamische Strukturen haben mehrere Felder dieselbe Element-ID (" + quoted(repeated) + "), sodass ihre Werte nicht unterschieden werden können." + advice);
        }
    }

    /**
     * Stops if the last edits gave fields other data that the form did not show yet. Otherwise somebody would decide about
     * values that they have not seen, or lose what they entered for the earlier data without noticing.
     */
    private static void requireShownInputs(@Nonnull AuthoredElementValues inputs) throws ResponseException {
        var replaced = DataReviewBindings.replacedFields(inputs);
        if (!replaced.isEmpty()) {
            throw ResponseException.badRequest("Durch Ihre letzten Eingaben gehören zu " + quoted(replaced)
                    + " jetzt andere Daten. Prosuna hat diese Daten geladen. Prüfen Sie die Angaben und wiederholen Sie die Aktion.");
        }
    }

    /** @param loaded the states for which the stored values were loaded, see {@link #lockInputs} */
    private static boolean isSettled(@Nonnull GroupLayoutElement definition, @Nonnull ComputedElementStates loaded, @Nonnull ComputedElementStates derived) {
        return !ElementStreamUtils.hasDynamicStructure(definition)
                || DataReviewForm.structure(definition, loaded).equals(DataReviewForm.structure(definition, derived));
    }

    @Nonnull
    @Override
    public Optional<ProcessNodeExecutionResult> onEventFromStaffTaskView(@Nonnull ProcessNodeExecutionContextUIStaff<DataReviewActionNodeV1Config> context,
                                                                         @Nonnull AuthoredElementValues update,
                                                                         @Nonnull String event) throws ResponseException, ProcessNodeExecutionException {
        var messageConfig = context.getConfigurationOfExecutingNode().messageConfig;
        var task = context.getThisTask();
        return switch (event) {
            case EVENT_ACCEPT -> Optional.of(decide(context, update, reviewByStaff(context, update), PORT_ACCEPTED));
            case EVENT_REJECT -> Optional.of(decide(context, update, reviewByStaff(context, update), PORT_REJECTED));
            case EVENT_REQUEST_CORRECTION -> {
                if (SemiAutomaticMessageConfig.isManual(messageConfig)) {
                    // Contradicting edits stop here, where staff can still change them.
                    collectStaffChanges(context, reviewByStaff(context, update),
                            context.getConfigurationOfExecutingNode().internalInformation == null ? null : deriveInternalInformation(context, update), false);
                    // The review inputs wait on the server, because the message step neither shows nor sends them.
                    yield new ProcessNodeExecutionResultTaskUpdated()
                            .setRuntimeData(Map.of(
                                    REQUEST_RUNTIME_KEY, update,
                                    REQUEST_ID_RUNTIME_KEY, UUID.randomUUID().toString(),
                                    REQUEST_REVIEWER_RUNTIME_KEY, Reviewer.of(context.getCallingUser())))
                            .setNodeData(new LinkedHashMap<>(task.getNodeData()))
                            .setProcessData(task.getProcessData())
                            .asOptional();
                }
                if (!SemiAutomaticMessageConfig.isAutomatic(messageConfig) || messageConfig.automaticContent == null) {
                    throw new ProcessNodeExecutionExceptionInvalidConfiguration(
                            "Für die Nachricht an Beteiligte ist keine gültige Versandart eingerichtet.");
                }
                yield Optional.of(requestCorrection(context, update, reviewByStaff(context, update), Reviewer.of(context.getCallingUser()),
                        messageConfig.automaticContent.subject, messageConfig.automaticContent.content));
            }
            case EVENT_SEND_MESSAGE -> {
                var inputs = requestInputs(context);
                if (inputs == null) {
                    throw unavailableStaffTaskEvent(event, update);
                }
                // Requests that were prepared before their reviewer was stored count as reviewed by the sender.
                var reviewer = task.getRuntimeData().containsKey(REQUEST_REVIEWER_RUNTIME_KEY)
                        ? JsonMapperFactory.getInstance().convertValue(task.getRuntimeData().get(REQUEST_REVIEWER_RUNTIME_KEY), Reviewer.class)
                        : Reviewer.of(context.getCallingUser());
                // The inputs were validated when staff requested the correction, and nobody else can change this task meanwhile.
                yield Optional.of(requestCorrection(context, inputs, reviewByStaff(context, inputs), reviewer,
                        trimmed(update.getLiteral(MESSAGE_SUBJECT_FIELD_ID)), trimmed(update.getLiteral(MESSAGE_CONTENT_FIELD_ID))));
            }
            case EVENT_BACK_TO_REVIEW -> {
                var inputs = requestInputs(context);
                yield new ProcessNodeExecutionResultTaskUpdated()
                        .setRuntimeData(inputs == null ? Map.of() : Map.of(STAFF_TASK_VIEW_DATA_RUNTIME_KEY, inputs))
                        .setNodeData(new LinkedHashMap<>(task.getNodeData()))
                        .setProcessData(task.getProcessData())
                        .asOptional();
            }
            case EVENT_CONFIRM_REMAINING -> {
                var review = reviewByStaff(context, update);
                var draft = update.clone();
                var options = new ElementDerivationOptions();
                var states = lockStaffInputs(context, update, options).states();
                keepKnownRows(DataReviewForm.fields(context.getConfigurationOfExecutingNode().dataDefinition, states),
                        Objects.requireNonNull(options.getTrustedAuthoredValues()), draft, states);
                review.fields().stream()
                        .filter(field -> field.choice() == null && field.errors().isEmpty() && review.state().proposals(field.id()).isEmpty())
                        .forEach(field -> changeRow(draft, field.row(),
                                values -> values.putLiteral(DataReviewForm.choiceId(field.element()), Action.Correct.key())));
                yield onAutoSaveFromStaffTaskView(context, draft);
            }
            case EVENT_DISCARD -> throw new ProcessNodeExecutionExceptionTaskInvalidated(
                    "Die begonnene Prüfung wurde verworfen. Führen Sie die Aufgabe erneut aus.",
                    "Die Prüfung wurde mit einer früheren Version von Prosuna begonnen und konnte nicht fortgesetzt werden. Führen Sie die Aufgabe erneut aus.");
            default -> throw unavailableStaffTaskEvent(event, update);
        };
    }

    /** The form shows every known row of a list with fixed rows, also one that staff removed before. */
    private static void keepKnownRows(@Nonnull List<BaseFormElement> fields,
                                      @Nonnull AuthoredElementValues known,
                                      @Nonnull AuthoredElementValues draft,
                                      @Nonnull ComputedElementStates states) {
        for (var field : fields) {
            // A value for a hidden list would replace its default once the list appears.
            if (DataReviewForm.rowContainer(field) == null || !known.containsKey(field.getId())) {
                continue;
            }
            if (!Action.Corrected.key().equals(draft.getLiteral(DataReviewForm.choiceId(field)))) {
                draft.putLiteral(field.getId(), ReplicatingContainerLayoutElement.keepKnownRows(
                        known.getLiteral(field.getId()), draft.getLiteral(field.getId())));
            }
            forEachRow(field, "", draft, states, (rowFields, rowId, key, values, rowStates) ->
                    keepKnownRows(rowFields, rowInputs(known, field.getId(), rowId), values, rowStates));
        }
    }

    /** Derives only the reviewed data, so that neither ratings nor internal information reach the participant. */
    @Nonnull
    private Review reviewByStaff(@Nonnull ProcessNodeExecutionContextUIStaff<DataReviewActionNodeV1Config> context,
                                 @Nonnull AuthoredElementValues update) {
        var configuration = context.getConfigurationOfExecutingNode();
        var state = DataReviewState.from(context.getThisTask().getNodeData());
        var before = deriveUneditedForStaff(context, configuration.dataDefinition).getEffectiveValues();
        var options = new ElementDerivationOptions();
        var derived = deriveForStaff(context, update, options);
        // An open correction is settled where staff see its value.
        var current = currentState(context, configuration, state, update, derived);
        var inputs = update.clone();
        keepKnownRows(DataReviewForm.fields(configuration.dataDefinition, derived.getElementStates()),
                Objects.requireNonNull(options.getTrustedAuthoredValues()), inputs, derived.getElementStates());
        return review(configuration, current.withProposals(current.proposalsIn(configuration.dataDefinition, derived.getElementStates(), work(context, state, false))),
                before, derived, Action.ratings(), new AuthoredInputs(inputs));
    }

    @Nonnull
    private DerivedRuntimeElementData deriveForStaff(@Nonnull ProcessNodeExecutionContextUIStaff<DataReviewActionNodeV1Config> context,
                                                     @Nonnull AuthoredElementValues inputs,
                                                     @Nonnull ElementDerivationOptions options) {
        lockStaffInputs(context, inputs, options);
        return elementDerivationService.derive(new ElementDerivationRequest(
                context.getConfigurationOfExecutingNode().dataDefinition, inputs, options, context.getCurrentProcessExecutionData()));
    }

    /** What the layout shows when the turn starts. All fields take their trusted value, also those that staff can always edit. */
    @Nonnull
    private DerivedRuntimeElementData deriveUneditedForStaff(@Nonnull ProcessNodeExecutionContextUIStaff<DataReviewActionNodeV1Config> context,
                                                             @Nonnull GroupLayoutElement layout) {
        var inputs = new AuthoredElementValues();
        var options = new ElementDerivationOptions();
        lockStaffInputs(context, inputs, options);
        options.setLockedElementIds(Set.of(ElementDerivationOptions.ALL_ELEMENTS));
        return elementDerivationService.derive(new ElementDerivationRequest(layout, inputs, options, context.getCurrentProcessExecutionData()));
    }

    /** Derives the internal information together with the reviewed data, because the form lets it depend on them. */
    @Nonnull
    private DerivedRuntimeElementData deriveInternalInformation(@Nonnull ProcessNodeExecutionContextUIStaff<DataReviewActionNodeV1Config> context,
                                                                @Nonnull AuthoredElementValues inputs) {
        var configuration = context.getConfigurationOfExecutingNode();
        var options = new ElementDerivationOptions();
        lockStaffInputs(context, inputs, options);
        return elementDerivationService.derive(new ElementDerivationRequest(
                staffLayout(configuration.dataDefinition, configuration.internalInformation),
                inputs, options, context.getCurrentProcessExecutionData()));
    }

    /** Only for the values. The participant's layout must never contain the internal information. */
    @Nonnull
    private static GroupLayoutElement staffLayout(@Nonnull GroupLayoutElement dataDefinition, @Nullable GroupLayoutElement internalInformation) {
        var layout = new GroupLayoutElement();
        layout.setId(DataReviewForm.id("staff-data"));
        layout.addChild(dataDefinition);
        if (internalInformation != null) {
            layout.addChild(internalInformation);
        }
        return layout;
    }

    @Nullable
    private static Map<String, Object> internalValues(@Nonnull DataReviewActionNodeV1Config configuration,
                                                      @Nullable DerivedRuntimeElementData derived,
                                                      @Nonnull Predicate<String> filter) {
        if (configuration.internalInformation == null || derived == null) {
            return null;
        }
        var values = new LinkedHashMap<>(derived.getEffectiveValues());
        values.keySet().retainAll(runtimeInputs(configuration.internalInformation, derived).getChildren().stream().map(BaseElement::getId).toList());
        values.keySet().removeIf(filter.negate());
        return values;
    }

    @Nonnull
    private static DataReviewState recordStaffReview(@Nonnull AuthoredElementValues update,
                                                     @Nonnull Review review,
                                                     @Nonnull Reviewer reviewer,
                                                     @Nullable Map<String, Object> internalValues,
                                                     boolean recordUnrated,
                                                     @Nullable String notice) {
        var entries = review.fields().stream()
                .filter(field -> !field.changes().isEmpty()
                        || (field.choice() == null ? recordUnrated : field.choice() != field.previousRating()))
                .map(field -> field.entry(review.state().round(), reviewer.at(), true, reviewer.userId(), reviewer.name(), field.rating()))
                .toList();
        var fields = review.fields().stream()
                .map(field -> new DataReviewState.Field(field.id(), field.label(), field.rating(), field.note()))
                .toList();
        return review.state().next(review.state().round(), trimmed(update.getLiteral(REMARK_FIELD_ID)), notice,
                review.derived().getEffectiveValues(), internalValues, fields, entries);
    }

    @Nonnull
    private ProcessNodeExecutionResult decide(@Nonnull ProcessNodeExecutionContextUIStaff<DataReviewActionNodeV1Config> context,
                                              @Nonnull AuthoredElementValues update,
                                              @Nonnull Review review,
                                              @Nonnull String port) throws ResponseException {
        var configuration = context.getConfigurationOfExecutingNode();
        var derived = review.derived();
        var internalDerived = configuration.internalInformation == null ? null : deriveInternalInformation(context, update);
        var internalValues = internalValues(configuration, internalDerived, id -> true);
        var collected = collectStaffChanges(context, review, internalDerived, true);
        var accepted = PORT_ACCEPTED.equals(port);
        var state = recordStaffReview(update, review, Reviewer.of(context.getCallingUser()), internalValues, !accepted, null).withoutChanges();

        var earlierData = context.getThisTask().getProcessData();
        // Fields without a data key have their files only here. For all others the process data decide, because several
        // fields can have the same data key. They also cover hidden fields and data keys outside the review.
        var currentFiles = filesWithoutDataKey(runtimeInputs(withoutSummaries(configuration.dataDefinition, derived), derived), derived.getEffectiveValues());
        if (internalDerived != null) {
            currentFiles.addAll(filesWithoutDataKey(runtimeInputs(withoutSummaries(configuration.internalInformation, internalDerived), internalDerived), internalValues));
        }
        var work = collected.changes().apply(earlierData, true);
        var processData = JsonMapperFactory.Utils.convertToMapPreservingNulls(work.data());

        var nodeData = nodeData(context, state);
        nodeData.put(OUTPUT_DECISION, port);
        nodeData.put(OUTPUT_DATA, work.select(collected));
        nodeData.put(OUTPUT_PROCESSED_BY_USER_ID, context.getCallingUser().getId());
        nodeData.put(OUTPUT_PROCESSED_AT, Instant.now());

        currentFiles.addAll(FileUploadMultipartInputService.findAttachmentKeys(DataReviewState.toJsonValue(processData)));
        var instanceId = context.getThisProcessInstance().getId();
        fileUploadMultipartInputService.replaceAttachments(instanceId, context.getThisTask().getId(),
                FileUploadMultipartInputService.findAttachmentKeys(DataReviewState.toJsonValue(earlierData)), currentFiles);
        // Another field with the same data key can win, but the recorded values still show the file that lost.
        var lostFiles = FileUploadMultipartInputService.findAttachmentKeys(
                Arrays.asList(nodeData.get(DataReviewState.VALUES), nodeData.get(DataReviewState.INTERNAL_VALUES)));
        lostFiles.removeAll(currentFiles);
        processInstanceAttachmentService.retain(instanceId, lostFiles);

        context.getLogger().logf(
                ProcessNodeExecutionLogLevel.Info, false, true, true,
                context.getCallingUser().getId(), null, null,
                accepted ? "Daten akzeptiert" : "Daten abgelehnt",
                Map.of(),
                "Die Daten wurden in Runde %d durch %s %s.",
                state.round(),
                ProcessHistoryLabels.quotedUser(context.getCallingUser()),
                accepted ? "akzeptiert" : "endgültig abgelehnt"
        );
        if (!collected.skipped().isEmpty()) {
            context.getLogger().logf(
                    ProcessNodeExecutionLogLevel.Warn, false, true, true,
                    context.getCallingUser().getId(), null, null,
                    "Berechnete Datensätze nicht gespeichert",
                    Map.of("fields", collected.skipped()),
                    "%s wurde nicht gespeichert, weil die gespeicherten Datensätze weitere Angaben enthalten, die dabei verloren gegangen wären.",
                    quoted(collected.skipped())
            );
        }

        return ProcessNodeExecutionResultTaskCompleted.of(port)
                .setNodeData(nodeData)
                .setRuntimeData(Map.of())
                .setProcessData(processData);
    }

    /**
     * @param internalDerived the derived staff form, or {@code null} without internal information
     * @throws ResponseException if edits contradict each other
     */
    @Nonnull
    private DataReviewChanges.Collected collectStaffChanges(@Nonnull ProcessNodeExecutionContextUIStaff<DataReviewActionNodeV1Config> context,
                                                            @Nonnull Review review,
                                                            @Nullable DerivedRuntimeElementData internalDerived,
                                                            boolean isDecision) throws ResponseException {
        var configuration = context.getConfigurationOfExecutingNode();
        var definition = configuration.dataDefinition;
        var internalDefinition = configuration.internalInformation;
        var state = review.state();
        // The reviewed data come first, so that their new records keep their IDs without the internal information.
        var forms = new ArrayList<>(List.of(form(context, state, definition, definition, review.derived(), deriveUneditedForStaff(context, definition),
                context.getCurrentProcessExecutionData(), false)));
        if (internalDefinition != null && internalDerived != null) {
            var layout = staffLayout(definition, internalDefinition);
            forms.add(form(context, state, internalDefinition, layout, internalDerived, deriveUneditedForStaff(context, layout), context.getCurrentProcessExecutionData(), true));
        }
        return DataReviewChanges.collect(context.getThisTask().getProcessData(), state.startChanges(), forms, isDecision);
    }

    /**
     * Keeps the files that one side hands over to the other, so that every version stays available in a dispute. Files
     * that someone removed before choosing to leave the field as it is are in use again.
     *
     * @param derived the derived data that is handed over
     */
    private void handOverFiles(@Nonnull ProcessNodeExecutionContextBase context,
                               @Nonnull DataReviewActionNodeV1Config configuration,
                               @Nonnull DataReviewState state,
                               @Nonnull DerivedRuntimeElementData derived) {
        var instanceId = context.getThisProcessInstance().getId();
        var inputs = runtimeInputs(withoutSummaries(configuration.dataDefinition, derived), derived);
        var files = attachmentKeys(inputs, Objects.requireNonNullElse(state.values(), Map.of()), upload -> true);
        var currentFiles = new HashSet<>(files);
        // The dynamic structure of the internal information is unknown while participants answer, but not its files.
        currentFiles.addAll(FileUploadMultipartInputService.findAttachmentKeys(DataReviewState.toJsonValue(state.internalValues())));
        fileUploadMultipartInputService.replaceAttachments(instanceId, context.getThisTask().getId(), Set.of(), currentFiles);
        processInstanceAttachmentService.retain(instanceId, files);
    }

    @Nonnull
    private Set<UUID> filesWithoutDataKey(@Nonnull GroupLayoutElement definition, @Nonnull Map<String, Object> values) {
        return attachmentKeys(definition, values, upload -> StringUtils.isNullOrEmpty(upload.getDestinationKey()));
    }

    @Nonnull
    private Set<UUID> attachmentKeys(@Nonnull GroupLayoutElement definition, @Nonnull Map<String, Object> values,
                                     @Nonnull Predicate<FileUploadInputElement> filter) {
        return fileUploadMultipartInputService.findReferencedAttachmentKeys(definition,
                authoredInputValueService.toLiteralAuthoredElementValues(definition, values), filter);
    }

    /**
     * Copies the definition without summaries, which only show the values of other inputs and may lag behind them. This
     * also removes them from the dynamic structures in the derived data.
     */
    @Nonnull
    private static GroupLayoutElement withoutSummaries(@Nonnull GroupLayoutElement definition, @Nonnull DerivedRuntimeElementData derived) {
        var copy = DataReviewForm.copy(definition);
        DataReviewForm.removeSummaries(copy);
        DataReviewForm.removeSummaries(derived.getElementStates());
        return copy;
    }

    @Nonnull
    private ProcessNodeExecutionResult requestCorrection(@Nonnull ProcessNodeExecutionContextUIStaff<DataReviewActionNodeV1Config> context,
                                                         @Nonnull AuthoredElementValues update,
                                                         @Nonnull Review review,
                                                         @Nonnull Reviewer reviewer,
                                                         @Nonnull String subject,
                                                         @Nullable String content) throws ResponseException, ProcessNodeExecutionException {
        var configuration = context.getConfigurationOfExecutingNode();
        var instance = context.getThisProcessInstance();
        var task = context.getThisTask();
        var internalDerived = configuration.internalInformation == null ? null : deriveInternalInformation(context, update);
        // Computed values are left out, so that they follow the corrections of the participant in the next round.
        var known = internalDerived == null ? Set.of() : staffData(context, review.state(), internalDerived.getElementStates()).keySet();
        var internalValues = internalValues(configuration, internalDerived, id -> known.contains(id) || update.containsKey(id));
        var collected = collectStaffChanges(context, review, internalDerived, false);
        var state = recordStaffReview(update, review, reviewer, internalValues, false, trimmed(update.getLiteral(NOTICE_FIELD_ID)))
                .withInputs(dataKeys(configuration.dataDefinition, review.derived()), dataKeys(configuration.internalInformation, internalDerived), inputFields(configuration, review),
                        proposals(context, review, collected))
                .withComputedRows(lockStaffInputs(context, update, new ElementDerivationOptions()).computedRows())
                .withChanges(collected);
        handOverFiles(context, configuration, state, review.derived());

        var markdown = content;
        if (state.notice() != null) {
            markdown = (markdown == null ? "" : markdown + "\n\n") + "**Hinweis der Prüfung**\n\n" + noticeMarkdown(state.notice());
        }
        var requested = new ArrayList<String>();
        var proposed = new ArrayList<String>();
        for (var field : state.fields()) {
            if (needsAgreement(state, field.elementId())) {
                proposed.add(field.label());
            } else if (field.rating() == Action.CorrectionNeeded) {
                requested.add(field.label());
            }
        }
        var message = new CommunicationMessage.Builder()
                .subject(subject)
                .body(MarkdownRenderer.renderPlainText(markdown))
                .markdownBody(markdown)
                .callToActions(List.of(new CommunicationMessageCallToAction(
                        requested.isEmpty() ? "Korrekturen prüfen" : "Angaben korrigieren",
                        prosunaConfig.createUrl("/process/", instance.getAccessKey(), "tasks", task.getAccessKey())
                )))
                .signatureDepartment(SemiAutomaticMessageConfig.resolveSignatureDepartment(configuration.messageConfig, vDepartmentShadowedService))
                .build();

        var participant = participantName(instance, configuration);
        var details = new LinkedHashMap<String, Object>();
        details.put("requestedFields", requested);
        details.put("proposedFields", proposed);
        if (state.notice() != null) {
            details.put("notice", state.notice());
        }
        context.getLogger().logf(
                ProcessNodeExecutionLogLevel.Info, false, true, true,
                context.getCallingUser().getId(), configuration.participantIdentityId, participant,
                "Korrektur angefordert",
                details,
                "In Runde %d hat %s eine Rückmeldung von %s angefordert.%s%s%s",
                state.round(),
                ProcessHistoryLabels.quotedUser(context.getCallingUser()),
                StringUtils.quote(participant),
                requested.isEmpty() ? "" : " Für " + count(requested.size(), "Feld", "Felder") + " ist eine Korrektur nötig.",
                proposed.isEmpty() ? "" : " " + count(proposed.size(), "Feld wurde", "Felder wurden") + " zur Einigung vorgelegt.",
                reviewer.userId().equals(context.getCallingUser().getId()) ? ""
                        : " Die Bewertungen stammen von " + StringUtils.quote(ProcessHistoryLabels.nameOrId(reviewer.userId(), reviewer.name())) + "."
        );

        return ProcessNodeExecutionResultTaskAssignedCustomer.of(configuration.participantIdentityId)
                .setCommunicationRequest(new ProcessNodeExecutionResultCommunicationRequest(configuration.participantIdentityId, message))
                .setClearCurrentlyAssignedUser(true)
                .setNewDeadlineKey(CORRECTION_DEADLINE.key())
                .setRuntimeData(Map.of())
                .setNodeData(nodeData(context, state))
                .setProcessData(task.getProcessData());
    }

    /** The corrections of staff that are open after this hand-over, see {@link DataReviewState}. */
    @Nonnull
    private Map<String, Proposal> proposals(@Nonnull ProcessNodeExecutionContextUIStaff<DataReviewActionNodeV1Config> context, @Nonnull Review review,
                                            @Nonnull DataReviewChanges.Collected collected) {
        var configuration = context.getConfigurationOfExecutingNode();
        var proposals = new HashMap<>(review.state().proposals());
        if (!configuration.requiresAgreement() || review.fields().stream().noneMatch(field -> field.choice() == Action.Corrected)) {
            return proposals;
        }
        review.fields().stream().filter(field -> field.choice() == Action.Corrected).forEach(field -> field.changes()
                .forEach(change -> DataReviewForm.collectCorrections(change.elementId(), change.oldValue(), change.newValue(), !field.isList(),
                        new Proposal(field.id(), field.id(), field.label(), null, List.of(), List.of()), proposals)));
        // The form no longer shows the rows that staff removed.
        var definition = configuration.dataDefinition;
        var scope = DataReviewScope.of(work(context, review.state(), false));
        var shownPaths = scope.shownPaths(definition, deriveUneditedForStaff(context, definition).getElementStates());
        shownPaths.putAll(scope.shownPaths(definition, review.derived().getElementStates()));
        proposals.replaceAll((key, proposal) -> !proposal.paths().isEmpty() ? proposal
                : proposal.withPaths(shownPaths.getOrDefault(key, List.of()).stream().map(collected::finalPath).toList()));
        return proposals;
    }

    // endregion

    // region Participant

    @Nonnull
    @Override
    public ProcessNodeCustomerView getCustomerTaskView(@Nonnull ProcessNodeExecutionContextUICustomer<DataReviewActionNodeV1Config> context) throws ResponseException {
        var task = context.getThisTask();
        if (task.getStatus() != ProcessTaskStatus.AwaitingCustomer) {
            // This view needs no authentication, so it must not contain any data.
            return receipt("Ihre Angaben werden geprüft",
                    "Derzeit müssen Sie nichts tun. Wenn eine weitere Korrektur nötig ist, erhalten Sie eine Nachricht.");
        }

        var configuration = context.getConfigurationOfExecutingNode();
        var state = DataReviewState.from(task.getNodeData());
        if (state.isFromEarlierVersion()) {
            return receipt("Die Korrektur kann nicht fortgesetzt werden",
                    "Diese Korrektur wurde mit einer früheren Version von Prosuna begonnen. Die zuständige Stelle muss die Prüfung neu starten. Wenden Sie sich an die zuständige Stelle.");
        }
        var inputs = new AuthoredElementValues();
        var states = lockParticipantInputs(context, inputs, new ElementDerivationOptions()).states();
        var data = withBindings(participantData(context, state, states), inputs)
                .putLiteral(REVISION_FIELD_ID, revision(context));

        var layout = new GroupLayoutElement();
        layout.setId(DataReviewForm.id("participant-view"));
        var requested = requestsCorrection(state);
        var proposed = state.fields().stream().anyMatch(field -> needsAgreement(state, field.elementId()));
        layout.addChild(headline("participant-headline", requested ? "Angaben korrigieren" : "Korrekturen prüfen"));
        var instructions = "Geben Sie für jedes offene Feld eine Rückmeldung. Mit „Angabe ändern“ können Sie das Feld bearbeiten.";
        if (requested) {
            instructions += "\nWenn Sie eine Angabe mit dem Hinweis „Korrektur nötig“ beibehalten, begründen Sie dies im Kommentar.";
        }
        if (proposed) {
            instructions += "\nBei Korrekturen der Prüfung können Sie zustimmen, die Angabe ändern oder widersprechen. Begründen Sie einen Widerspruch im Kommentar.";
        }
        var section = reviewSection(state.round(), instructions, state.notice());
        layout.addChild(section);
        section.addChild(DataReviewForm.mapFields(DataReviewForm.copy(configuration.dataDefinition),
                field -> participantFrame(configuration, state, field)));
        return ProcessNodeCustomerView.of(
                context,
                layout,
                List.of(new TaskViewEvent("Korrektur übermitteln", EVENT_SUBMIT)),
                data,
                configuration.participantIdentityId
        );
    }

    @Nonnull
    @Override
    public ProcessNodeCustomerView getCompletedCustomerTaskView(@Nonnull ProcessNodeExecutionContextUICustomer<DataReviewActionNodeV1Config> context) {
        return receipt("Die Prüfung ist abgeschlossen", "Für diese Aufgabe sind keine weiteren Korrekturen möglich.");
    }

    /** Frames a field outside rows and the fields in its rows. The derivation replaces the frames in the rows that the review knows. */
    @Nonnull
    private static BaseFormElement participantFrame(@Nonnull DataReviewActionNodeV1Config configuration,
                                                    @Nonnull DataReviewState state,
                                                    @Nonnull BaseFormElement field) {
        DataReviewForm.frameRows(field, rowField -> participantFrame(configuration, state, rowField, null, true));
        return participantFrame(configuration, state, field, field.getId(), false);
    }

    /**
     * Frames a field for participants. A field that they cannot answer gets a frame that only shows its status, for example
     * if it was hidden at the hand-over or shows other data by now.
     *
     * @param key the key of the field in the review, or {@code null} for the fields of a row that participants add
     */
    @Nonnull
    private static BaseFormElement participantFrame(@Nonnull DataReviewActionNodeV1Config configuration,
                                                    @Nonnull DataReviewState state,
                                                    @Nonnull BaseFormElement field,
                                                    @Nullable String key,
                                                    boolean inRow) {
        var rating = key == null ? null : state.rating(key);
        var confirmation = rating == Action.Correct ? confirmation(state, key) : null;
        if (key == null || !canAnswer(configuration, state, key)) {
            // Participants see who confirmed a value, also where they cannot change it. The frame only shows the
            // status, and as a disabled input it accepts no answer.
            var status = DataReviewForm.frame(field, key, "Prüfstatus", Action.Changed, List.of(),
                            confirmation != null ? confirmation : new ReviewFrameStatus(null, "Neue Angabe", ReviewFrameTone.Neutral, ReviewFrameIcon.Pending),
                            false, state, false)
                    // The form derives again only when an element of the definition references the changed choice. In
                    // rows, the hidden note is that reference, so that a choice in a row that participants can answer
                    // unlocks its field.
                    .setChildren(inRow
                            ? List.of(field, DataReviewForm.note(DataReviewForm.noteId(field), field, "Erläutern Sie bei Bedarf Ihre Rückmeldung.", false, Action.Changed, Action.Kept))
                            : List.of(field));
            status.setDisabled(true);
            return status;
        }
        var isRequested = needsCorrection(state, key);
        var isProposed = needsAgreement(state, key);
        var pending = isRequested ? new ReviewFrameStatus(null, "Korrektur nötig", ReviewFrameTone.Warning, ReviewFrameIcon.Attention)
                // Otherwise the corrected value has left the group.
                : isProposed || rating == Action.Corrected && !configuration.requiresAgreement() ? new ReviewFrameStatus(null, "Wert wurde korrigiert", ReviewFrameTone.Neutral, ReviewFrameIcon.Pending)
                : new ReviewFrameStatus(null, "Noch offen", ReviewFrameTone.Neutral, ReviewFrameIcon.Pending);
        var request = isRequested || isProposed ? trimmed(state.fields().stream()
                .filter(reviewed -> reviewed.elementId().equals(key))
                .map(DataReviewState.Field::note)
                .findFirst()
                .orElse(null)) : null;
        return DataReviewForm.frame(field, key, "Ihre Rückmeldung", Action.Changed, isProposed ? AGREEMENT_CHOICES : PARTICIPANT_CHOICES,
                        pending, true, state, false)
                // The request is the work instruction, so it stays in view instead of only in the history.
                .setRequest(request)
                .setInstruction(Stream.of(
                                confirmation != null ? confirmation.label() + "." : "",
                                DataReviewForm.rowContainer(field) != null
                                        ? "Mit „Angabe ändern“ können Sie Datensätze hinzufügen, entfernen oder gegebenenfalls ihre Reihenfolge ändern. "
                                        + "Die Angaben innerhalb jedes Datensatzes bearbeiten Sie einzeln."
                                        : "")
                        .filter(text -> !text.isEmpty())
                        .collect(Collectors.joining("\n")))
                .setChildren(List.of(
                        field,
                        DataReviewForm.note(DataReviewForm.changeNoteId(field), field, "Erläutern Sie bei Bedarf Ihre Änderung.", false, Action.Changed),
                        // The rating is fixed while participants answer, so it alone decides whether keeping needs a comment.
                        DataReviewForm.note(DataReviewForm.noteId(field), field, isProposed ? "Begründen Sie, warum Sie der Korrektur widersprechen."
                                : isRequested ? "Erläutern Sie, warum die Angabe richtig ist."
                                : "Erläutern Sie bei Bedarf, warum Sie die Angabe beibehalten.", isProposed || isRequested, Action.Kept)
                ));
    }

    /** The participant only edits the fields that they chose to change. */
    @Override
    public void prepareCustomerTaskViewDerivation(@Nonnull ProcessNodeExecutionContextUICustomer<DataReviewActionNodeV1Config> context,
                                                  @Nonnull AuthoredElementValues inputs,
                                                  @Nonnull ElementDerivationOptions options) throws ResponseException {
        // Otherwise the link only shows a receipt or the expiry notice, which have no inputs. The notice has no configuration either.
        if (context.getThisTask().getStatus() != ProcessTaskStatus.AwaitingCustomer
                || inputs.isEmpty() && DataReviewState.from(context.getThisTask().getNodeData()).isFromEarlierVersion()) {
            return;
        }
        requireCurrentRevision(context, inputs);
        lockParticipantInputs(context, inputs, options);
    }

    @Nonnull
    private LockedInputs lockParticipantInputs(@Nonnull ProcessNodeExecutionContextUICustomer<DataReviewActionNodeV1Config> context,
                                               @Nonnull AuthoredElementValues inputs,
                                               @Nonnull ElementDerivationOptions options) {
        var configuration = context.getConfigurationOfExecutingNode();
        var definition = configuration.dataDefinition;
        var state = DataReviewState.from(context.getThisTask().getNodeData());
        return lockInputs(definition, inputs, options, context.getCurrentProcessExecutionData(), work(context, state, false), (lockedOptions, bindings, states, replacedFields) -> {
            var trusted = participantData(context, state, states);
            var current = states.isEmpty() ? bindings : bindings.apply(Map.of(DataReviewBindings.REVIEWED, definition), states, inputs, replacedFields);
            var currentState = states.isEmpty() ? state : state.forInputs(current, definition, states, work(context, state, false));
            putMissingInputs(definition, states, trusted, inputs);
            var lastRows = removeComputedLists(definition, state, trusted, states);
            var unratedRows = new HashSet<String>();
            DataReviewForm.fields(definition, states).forEach(field -> collectUnratedRows(field, "", trusted, states, currentState, unratedRows));
            // The choices for the fields of a list are in its rows, so the contents of the rows are locked one by one.
            lockedOptions.setLockedElementIds(DataReviewForm.lockedElementIds(DataReviewForm.displayed(definition, states),
                            field -> DataReviewForm.rowContainer(field) != null
                                    || isUnlocked(configuration, currentState, unratedRows, field.getId(), inputs.getLiteral(DataReviewForm.choiceId(field))))
                    .collect(Collectors.toSet()))
                    .setIgnoreAuthoredValuesOfNonEditableInputs(true)
                    .setTrustedAuthoredValues(trusted)
                    .setReplacedElements(replacedFrames(definition, states, field -> participantFrame(configuration, state, field), field -> participantFrame(configuration, currentState, field)));
            lockRows(configuration, currentState, unratedRows, inputs, lockedOptions, trusted, states);
            var computedRows = new HashMap<String, Object>();
            var shownRows = new HashMap<String, Object>();
            if (hasDefaultLists(DataReviewForm.fields(definition, states), trusted, states)) {
                addDefaultRows(definition, state, inputs, lockedOptions, trusted, lastRows, states, context.getCurrentProcessExecutionData(), computedRows);
            }
            if (followTrustedRows(DataReviewForm.fields(definition, states), "", null, bindings, computedRows.keySet(), trusted, inputs, states, Action.Changed,
                    replacedFields, shownRows)) {
                lockRows(configuration, currentState, unratedRows, inputs, lockedOptions, trusted, states);
            }
            return new LockedInputs(states, current.withShownRows(shownRows), computedRows, Set.of(), unratedRows);
        });
    }

    private static void lockRows(@Nonnull DataReviewActionNodeV1Config configuration,
                                 @Nonnull DataReviewState state,
                                 @Nonnull Set<String> unratedRows,
                                 @Nonnull AuthoredElementValues inputs,
                                 @Nonnull ElementDerivationOptions options,
                                 @Nonnull AuthoredElementValues trusted,
                                 @Nonnull ComputedElementStates states) {
        var fields = DataReviewForm.fields(configuration.dataDefinition, states);
        options.setFixedRowContainerIds(fixedRowContainerIds(fields, "", inputs,
                        (key, choice) -> isUnlocked(configuration, state, unratedRows, key, choice)))
                .setRowOptions(rowOptions(fields, "", trusted, inputs, states,
                        (key, choice) -> isUnlocked(configuration, state, unratedRows, key, choice),
                        (field, key) -> participantFrame(configuration, state, field, key, true)));
    }

    /**
     * Applies changes of the trusted rows to the inputs, see {@link #mergeRows}. The rows of a list change without an edit of
     * the list if its default computes other ones or if its fields address another array. Somebody who edits a group for
     * another value of it, or a single value in a row, has not decided about the rest.
     *
     * @param group          the group around the row of these fields, or {@code null}
     * @param bindings       contain the rows that the form had before
     * @param computedLists  the keys of the lists with rows of their default
     * @param editing        the choice that unlocks a field. Staff remove rows that are no longer computed themselves.
     * @param replacedFields receives the fields that somebody is editing and that have other rows now
     * @param shownRows      receives the rows that the form gets
     * @return whether there are such lists
     */
    private static boolean followTrustedRows(@Nonnull List<BaseFormElement> fields,
                                             @Nonnull String keyPrefix,
                                             @Nullable GroupChoice group,
                                             @Nonnull DataReviewBindings bindings,
                                             @Nonnull Set<String> computedLists,
                                             @Nonnull AuthoredElementValues trusted,
                                             @Nonnull AuthoredElementValues inputs,
                                             @Nonnull ComputedElementStates states,
                                             @Nonnull Action editing,
                                             @Nonnull Set<String> replacedFields,
                                             @Nonnull Map<String, Object> shownRows) {
        var found = new AtomicBoolean();
        for (var field : fields) {
            var decidingGroup = GroupChoice.of(group, field, keyPrefix, inputs);
            for (var element : DataReviewForm.lists(List.of(field), states)) {
                var id = element.getId();
                var key = keyPrefix + id;
                if (!computedLists.contains(key) && StringUtils.isNotNullOrEmpty(((ReplicatingContainerLayoutElement) element).getDestinationKey())) {
                    forEachRow(element, keyPrefix, trusted, states, (rowFields, rowId, rowKey, values, rowStates) -> changeRow(inputs, id, rowId, rowInputs ->
                            found.compareAndSet(false, followTrustedRows(rowFields, rowKey, decidingGroup, bindings, computedLists, values, rowInputs, rowStates, editing, replacedFields, shownRows))));
                    continue;
                }
                found.set(true);
                var current = rows(trusted, id);
                var last = rows(new AuthoredElementValues().putLiteral(id, bindings.shownRows().get(key)), id);
                // The rows still tell that somebody removed all of them.
                var isEmptied = inputs.containsKey(id) && rows(inputs, id).isEmpty() && !last.isEmpty();
                shownRows.put(key, (isEmptied ? last : current).stream().map(row -> new ReplicatingContainerLayoutElementValue()
                        .setId(row.getId()).setValues(row.getValues() == null ? null : row.getValues().clone())).toList());
                if (!inputs.containsKey(id) || !bindings.shownRows().containsKey(key)) {
                    continue;
                }
                var list = (ReplicatingContainerLayoutElement) ElementStreamUtils.collectRuntimeInputs(element, states).getChildren().getFirst();
                var entered = rows(inputs, id);
                var merged = mergeRows(list, last, entered, current, editing == Action.Corrected);
                if (!DataReviewForm.rowIds(merged).equals(DataReviewForm.rowIds(entered)) || !Objects.equals(ComparableElementValue.of(merged), ComparableElementValue.of(entered))) {
                    inputs.putLiteral(id, merged);
                    if (editing.key().equals(decidingGroup == null ? inputs.getLiteral(DataReviewForm.choiceId(field)) : decidingGroup.choice())) {
                        replacedFields.add(decidingGroup == null ? DataReviewForm.label(field) : decidingGroup.label());
                    }
                }
            }
        }
        return found.get();
    }

    @Nonnull
    private static List<ReplicatingContainerLayoutElementValue> rows(@Nonnull AuthoredElementValues data, @Nonnull String listId) {
        return Objects.requireNonNullElse(ReplicatingContainerLayoutElement._formatValue(data.getLiteral(listId)), List.of());
    }

    /**
     * The data without anything that the participant entered since the last hand-over.
     *
     * @param states decide which inputs the dynamic structures contain
     */
    @Nonnull
    private AuthoredElementValues participantData(@Nonnull ProcessNodeExecutionContextUICustomer<DataReviewActionNodeV1Config> context,
                                                  @Nonnull DataReviewState state,
                                                  @Nonnull ComputedElementStates states) {
        return initialData(ElementStreamUtils.collectRuntimeInputs(context.getConfigurationOfExecutingNode().dataDefinition, states),
                work(context, state, false), state.dataKeys(), state.values());
    }

    private static boolean canAnswer(@Nonnull DataReviewActionNodeV1Config configuration,
                                     @Nonnull DataReviewState state,
                                     @Nonnull String key) {
        var rating = state.rating(key);
        return rating != null
                && (configuration.allowsAllFields() || rating == Action.Corrected || rating == Action.CorrectionNeeded);
    }

    /**
     * Who confirmed a correct value, as participants read it. Keeping a correction by staff leaves no entry, so a correct
     * value whose last entry is that correction was confirmed by the participant.
     */
    @Nonnull
    private static ReviewFrameStatus confirmation(@Nonnull DataReviewState state, @Nonnull String elementId) {
        var last = state.history().stream()
                .filter(entry -> entry.elementId().equals(elementId))
                .reduce((first, second) -> second)
                .orElse(null);
        var label = last == null || last.staff() && last.action() != Action.Corrected ? "Von der Prüfung bestätigt"
                : last.action() == Action.Agreed ? "Geeint"
                : "Von Ihnen bestätigt";
        return new ReviewFrameStatus(null, label, ReviewFrameTone.Success, ReviewFrameIcon.Check);
    }

    /** Whether the participant must correct something, and not only answer corrections that staff presented for agreement. */
    private static boolean requestsCorrection(@Nonnull DataReviewState state) {
        return state.fields().stream().anyMatch(field -> needsCorrection(state, field.elementId()));
    }

    private static boolean needsCorrection(@Nonnull DataReviewState state, @Nonnull String key) {
        return state.rating(key) == Action.CorrectionNeeded && !needsAgreement(state, key);
    }

    /**
     * A correction by staff that the participant must agree to before the values are geeint. If staff request a correction
     * after an objection, the value is still their own correction, so they present it for agreement once more.
     */
    private static boolean needsAgreement(@Nonnull DataReviewState state, @Nonnull String key) {
        var rating = state.rating(key);
        return (rating == Action.Corrected || rating == Action.CorrectionNeeded) && !state.proposals(key).isEmpty();
    }

    /** Finds the rows that staff did not see in this list, because they added the record in another list. */
    private static void collectUnratedRows(@Nonnull BaseFormElement field, @Nonnull String keyPrefix, @Nonnull AuthoredElementValues trusted,
                                           @Nonnull ComputedElementStates states, @Nonnull DataReviewState state, @Nonnull Set<String> found) {
        forEachRow(field, keyPrefix, trusted, states, (rowFields, rowId, key, values, rowStates) -> {
            if (state.rating(keyPrefix + field.getId()) != null && state.inputFields().keySet().stream().noneMatch(input -> input.startsWith(key))) {
                found.add(key);
            }
            rowFields.forEach(rowField -> collectUnratedRows(rowField, key, values, rowStates, state, found));
        });
    }

    /** A field that was hidden at the last hand-over needs no choice, because there is no value yet to keep or change. */
    private static boolean isUnlocked(@Nonnull DataReviewActionNodeV1Config configuration,
                                      @Nonnull DataReviewState state,
                                      @Nonnull Set<String> unratedRows,
                                      @Nonnull String key,
                                      @Nullable Object choice) {
        return state.rating(key) == null && unratedRows.stream().noneMatch(key::startsWith)
                || canAnswer(configuration, state, key) && Action.Changed.key().equals(choice);
    }

    @Override
    public void validateCustomerTaskViewInputs(@Nonnull ProcessNodeExecutionContextUICustomer<DataReviewActionNodeV1Config> context,
                                               @Nonnull AuthoredElementValues inputs,
                                               @Nonnull DerivedRuntimeElementData derived,
                                               @Nullable String event) throws ResponseException {
        var configuration = context.getConfigurationOfExecutingNode();
        if (event != null) {
            requireShownInputs(inputs);
        }
        var errors = new DerivedRuntimeElementData();
        var locked = lockParticipantInputs(context, inputs.clone(), new ElementDerivationOptions());
        var review = reviewByParticipant(context, inputs, derived);
        var state = review.state();
        for (var field : review.fields()) {
            var states = field.errorStates(errors);
            var choiceId = DataReviewForm.choiceId(field.element());
            var isProposed = needsAgreement(state, field.id());
            if (field.choice() == null && canAnswer(configuration, state, field.id())) {
                DataReviewForm.putError(states, choiceId, isProposed
                        ? "Wählen Sie, ob Sie der Korrektur zustimmen, die Angabe ändern oder widersprechen."
                        : "Wählen Sie, ob Sie die Angabe ändern oder beibehalten.");
            }
            if (field.choice() == Action.Agreed && !isProposed) {
                DataReviewForm.putError(states, choiceId, "Wählen Sie, ob Sie die Angabe ändern oder beibehalten.");
            }
            // Fields that the participant neither changes nor sees for the first time may stay as incomplete as staff left them.
            // In a row that they only see because staff added the record in another list, they cannot change anything.
            if (!field.readOnly() && (field.choice() == Action.Changed || field.previousRating() == null && locked.unratedRows().stream().noneMatch(field.id()::startsWith))) {
                states.putAll(field.errors());
            }
            if (field.choice() == Action.Changed && field.changes().isEmpty()) {
                DataReviewForm.putError(states, choiceId, field.isList()
                        ? "Fügen Sie Datensätze hinzu oder entfernen Sie welche, oder wählen Sie eine andere Rückmeldung."
                        : "Ändern Sie die Angabe oder wählen Sie eine andere Rückmeldung.");
            }
            if (needsCorrection(state, field.id()) && field.choice() == Action.Kept && field.note() == null) {
                DataReviewForm.putError(states, DataReviewForm.noteId(field.element()), "Erläutern Sie, warum die Angabe richtig ist.");
            }
            if (isProposed && field.choice() == Action.Kept && field.note() == null) {
                DataReviewForm.putError(states, DataReviewForm.noteId(field.element()), "Begründen Sie Ihren Widerspruch.");
            }
        }
        checkRowIds(review, inputFields(configuration, review), locked.unknownRecords(), errors);
        if (errors.hasAnyError()) {
            throw ResponseException.badRequest("Bitte prüfen Sie Ihre Angaben und korrigieren Sie die angezeigten Fehler.", errors);
        }
    }

    /** Participants submit all corrections at once. Storing inputs in between would take the task away from them. */
    @Nonnull
    @Override
    public Optional<ProcessNodeExecutionResult> onAutoSaveFromCustomerTaskView(@Nonnull ProcessNodeExecutionContextUICustomer<DataReviewActionNodeV1Config> context,
                                                                               @Nonnull AuthoredElementValues update,
                                                                               @Nonnull DerivedRuntimeElementData derived) {
        return Optional.empty();
    }

    @Nonnull
    @Override
    public Optional<ProcessNodeExecutionResult> onEventFromCustomerTaskView(@Nonnull ProcessNodeExecutionContextUICustomer<DataReviewActionNodeV1Config> context,
                                                                            @Nonnull AuthoredElementValues update,
                                                                            @Nonnull DerivedRuntimeElementData derived,
                                                                            @Nonnull String event) throws ResponseException, ProcessNodeExecutionException {
        if (!EVENT_SUBMIT.equals(event)) {
            throw new ProcessNodeExecutionExceptionUnknown(
                    "Das Ereignis %s wird von diesem Prozesselement nicht unterstützt.",
                    StringUtils.quote(event)
            );
        }

        var configuration = context.getConfigurationOfExecutingNode();
        var review = reviewByParticipant(context, update, derived);
        // The states of the task view miss what is inside of hidden frames, so derive the definition itself.
        var inputs = update.clone();
        var options = new ElementDerivationOptions();
        var loaded = lockParticipantInputs(context, inputs, options);
        var derivedDefinition = elementDerivationService.derive(new ElementDerivationRequest(
                configuration.dataDefinition, inputs, options, context.getCurrentProcessExecutionData()));
        if (!isSettled(configuration.dataDefinition, loaded.states(), derivedDefinition.getElementStates())) {
            throw ResponseException.badRequest("Die Daten konnten nicht vollständig geladen werden. Damit keine Angaben verloren gehen, können Sie die Korrektur derzeit nicht übermitteln. Wenden Sie sich an die zuständige Stelle.");
        }
        var participant = participantName(context.getThisProcessInstance(), configuration);
        var now = Instant.now().toString();
        // Values can change without the participant, which says nothing about the correction they answered.
        Predicate<ReviewedField> answersProposal = field -> (field.choice() == Action.Agreed || field.choice() == Action.Kept)
                && needsAgreement(review.state(), field.id());
        var entries = review.fields().stream()
                .filter(field -> field.isAnswered() || field.choice() == Action.Agreed)
                .map(field -> field.entry(review.state().round(), now, false, configuration.participantIdentityId, participant,
                        (!field.changes().isEmpty() || field.previousRating() == null) && !answersProposal.test(field) ? Action.Changed
                                : field.choice() == Action.Agreed ? Action.Agreed
                                : field.previousRating() == Action.CorrectionNeeded || needsAgreement(review.state(), field.id()) ? Action.Objected
                                : Action.Commented))
                .toList();
        // Changing what staff corrected settles their correction, and so does agreeing to the field that presented it. All
        // others stay open where their value is now.
        var inputFields = inputFields(configuration, review);
        var work = work(context, review.state(), false);
        var collected = DataReviewChanges.collect(context.getThisTask().getProcessData(), review.state().startChanges(),
                List.of(form(context, review.state(), configuration.dataDefinition, configuration.dataDefinition, derivedDefinition, deriveUneditedForParticipant(context),
                        context.getCurrentProcessExecutionData(), false)), false);
        // Without what the form lost with a hidden field, which is no answer either.
        var keptWork = collected.kept().apply(context.getThisTask().getProcessData(), false);
        var changedWork = collected.changes().apply(context.getThisTask().getProcessData(), false);
        var shownPaths = DataReviewScope.of(work).shownPaths(configuration.dataDefinition, review.derived().getElementStates());
        var openProposals = review.state().proposalsIn(configuration.dataDefinition, review.derived().getElementStates(), work);
        var keptFieldIds = review.fields().stream().filter(field -> field.choice() == Action.Kept).map(ReviewedField::id).collect(Collectors.toSet());
        // Defaults can change the data as well, so only a difference from these values is an answer of the participant.
        var trusted = DataReviewForm.literals(Objects.requireNonNull(options.getTrustedAuthoredValues()));
        var current = review.derived().getEffectiveValues();
        var addedRows = new HashMap<String, List<Object>>();
        openProposals.entrySet().removeIf(entry -> {
            var key = entry.getKey();
            var proposal = entry.getValue();
            var isKept = keptFieldIds.contains(proposal.decidedBy());
            if (!proposal.isShownByItsInput(key, shownPaths)) {
                // The participant saw the correction in another field.
                return !isKept && proposal.paths().stream().anyMatch(path -> keptWork.differsFrom(changedWork, path));
            }
            if (proposal.openParts().isEmpty()) {
                return !isKept && isChanged(key, proposal, trusted, current, addedRows);
            }
            if (!isKept) {
                entry.setValue(proposal.withParts(DataReviewPart.stillInPlace(proposal.openParts(), DataReviewForm.valueAt(trusted, key), DataReviewForm.valueAt(current, key))));
            }
            return entry.getValue().openParts().isEmpty();
        });
        var history = new ArrayList<>(entries);
        var agreedFieldIds = new HashSet<String>();
        review.fields().stream().filter(field -> field.choice() == Action.Agreed).forEach(field -> review.state().proposals().forEach((key, proposal) -> {
            // A field that is not rated on its own, for example in the row of a locked list, has no answer of its own.
            if (proposal.decidedBy().equals(field.id()) && openProposals.remove(key) != null
                    && review.fields().stream().noneMatch(other -> other.id().equals(proposal.elementId())) && agreedFieldIds.add(proposal.elementId())) {
                history.add(new Entry(review.state().round(), now, false, configuration.participantIdentityId, participant,
                        proposal.elementId(), proposal.label(), Action.Agreed, null, List.of(), false));
            }
        }));
        var dataKeys = dataKeys(configuration.dataDefinition, review.derived());
        var fields = review.fields().stream()
                .map(field -> new DataReviewState.Field(field.id(), field.label(),
                        field.isAnswered() || field.previousRating() == null || field.previousRating() == Action.NotRated
                                || hasOtherData(field, review.state(), dataKeys, inputFields)
                                || openProposals.values().stream().anyMatch(proposal -> proposal.decidedBy().equals(field.id()))
                                ? Action.NotRated
                                : Action.Correct,
                        null))
                .toList();
        var state = review.state().next(review.state().round() + 1, review.state().remark(), null,
                        review.derived().getEffectiveValues(), review.state().internalValues(), fields, history)
                .withInputs(dataKeys, review.state().internalDataKeys(), inputFields, openProposals)
                .withComputedRows(loaded.computedRows())
                .withChanges(collected);
        handOverFiles(context, configuration, state, review.derived());

        // The request cleared the assignment, so staff chose an assigned person while the task was waiting.
        var preferredReviewerId = Optional.ofNullable(context.getThisTask().getAssignedUserId())
                .orElseGet(() -> review.state().history().stream()
                        .filter(Entry::staff)
                        .reduce((first, second) -> second)
                        .map(Entry::personId)
                        .orElse(null));
        var result = assignReviewer(context, configuration, preferredReviewerId)
                .setNodeData(nodeData(context, state))
                .setProcessData(context.getThisTask().getProcessData());

        var participantLabel = StringUtils.quote(ProcessHistoryLabels.nameOrId(configuration.participantIdentityId, participant));
        var answered = entries.stream().filter(entry -> entry.action() != Action.Agreed).map(Entry::label).toList();
        context.getLogger().logf(
                ProcessNodeExecutionLogLevel.Info, false, true, true,
                null, configuration.participantIdentityId, participant,
                "Korrektur übermittelt",
                Map.of("answeredFields", answered),
                "%s hat die Korrektur für Runde %d übermittelt.%s",
                participantLabel,
                review.state().round(),
                answered.isEmpty() ? "" : " " + count(answered.size(), "Feld wurde", "Felder wurden") + " geändert oder kommentiert."
        );
        var agreed = entries.stream().filter(entry -> entry.action() == Action.Agreed).map(Entry::label).toList();
        if (!agreed.isEmpty()) {
            context.getLogger().logf(
                    ProcessNodeExecutionLogLevel.Info, false, true, true,
                    null, configuration.participantIdentityId, participant,
                    "Angaben geeint",
                    Map.of("agreedFields", agreed),
                    "%s hat in Runde %d den Korrekturen für %s zugestimmt.",
                    participantLabel,
                    review.state().round(),
                    count(agreed.size(), "Feld", "Felder")
            );
        }
        return Optional.of(result);
    }

    /**
     * Whether the participant changed what staff corrected. The parts of a value are compared by {@link DataReviewPart}.
     *
     * @param key       see {@link DataReviewState#proposals}
     * @param trusted   the values without anything that the participant entered
     * @param addedRows the values of the rows that the participant added, by the key of the list. Each one only restores a
     *                  single row.
     */
    private static boolean isChanged(@Nonnull String key, @Nonnull Proposal proposal, @Nonnull Map<String, Object> trusted, @Nonnull Map<String, Object> current,
                                     @Nonnull Map<String, List<Object>> addedRows) {
        var before = DataReviewForm.valueAt(trusted, key);
        var after = DataReviewForm.valueAt(current, key);
        if (proposal.removedRow() != null) {
            var added = addedRows.computeIfAbsent(key.substring(0, key.lastIndexOf('/')), listKey -> {
                var knownIds = DataReviewForm.rowIds(DataReviewForm.valueAt(trusted, listKey));
                return DataReviewForm.rows(DataReviewForm.valueAt(current, listKey)).stream()
                        .filter(row -> !knownIds.contains(row.getId()))
                        .map(row -> DataReviewPart.withoutStoredName(ComparableElementValue.of(row.getValues())))
                        .collect(Collectors.toCollection(ArrayList::new));
            });
            return added.remove(DataReviewPart.withoutStoredName(ComparableElementValue.of(proposal.removedRow())));
        }
        if (!DataReviewState.isRowKey(key) && (DataReviewForm.hasRows(before) || DataReviewForm.hasRows(after))) {
            return DataReviewForm.hasOtherOrder(DataReviewForm.rowIds(before), DataReviewForm.rowIds(after));
        }
        // A row can also be there without any values.
        return DataReviewState.isRowKey(key) && (before == null) != (after == null)
                || !Objects.equals(ComparableElementValue.of(before), ComparableElementValue.of(after));
    }

    /** A rating does not carry over to other data, not even if they have the same value, or to inputs that the field did not contain. */
    private static boolean hasOtherData(@Nonnull ReviewedField field, @Nonnull DataReviewState state, @Nonnull Map<String, String> dataKeys,
                                        @Nonnull Map<String, String> inputFields) {
        return inputFields.entrySet().stream()
                .filter(entry -> entry.getValue().equals(field.id()))
                .map(Map.Entry::getKey)
                .anyMatch(key -> !field.id().equals(state.inputFields().get(key))
                        || dataKeys.containsKey(key) && !dataKeys.get(key).equals(state.dataKeys().getOrDefault(key, dataKeys.get(key))));
    }

    @Nonnull
    private static Map<String, String> inputFields(@Nonnull DataReviewActionNodeV1Config configuration, @Nonnull Review review) {
        return DataReviewForm.inputFields(configuration.dataDefinition, review.derived().getElementStates());
    }

    /** See {@link #deriveUneditedForStaff}. */
    @Nonnull
    private DerivedRuntimeElementData deriveUneditedForParticipant(@Nonnull ProcessNodeExecutionContextUICustomer<DataReviewActionNodeV1Config> context) {
        var inputs = new AuthoredElementValues();
        var options = new ElementDerivationOptions();
        lockParticipantInputs(context, inputs, options);
        options.setLockedElementIds(Set.of(ElementDerivationOptions.ALL_ELEMENTS));
        return elementDerivationService.derive(new ElementDerivationRequest(
                context.getConfigurationOfExecutingNode().dataDefinition, inputs, options, context.getCurrentProcessExecutionData()));
    }

    /** The platform has already replaced inputs for locked fields with the values of the last hand-over. */
    @Nonnull
    private Review reviewByParticipant(@Nonnull ProcessNodeExecutionContextUICustomer<DataReviewActionNodeV1Config> context,
                                       @Nonnull AuthoredElementValues inputs,
                                       @Nonnull DerivedRuntimeElementData derived) {
        var state = DataReviewState.from(context.getThisTask().getNodeData());
        var configuration = context.getConfigurationOfExecutingNode();
        var reviewed = new DerivedRuntimeElementData(DataReviewForm.withoutReviewElements(derived.getEffectiveValues()),
                DataReviewForm.withoutFrames(derived.getElementStates()));
        return review(
                configuration,
                currentState(context, configuration, state, inputs, reviewed),
                deriveUneditedForParticipant(context).getEffectiveValues(),
                reviewed,
                Action.answers(),
                new EffectiveInputs(derived.getEffectiveValues())
        );
    }

    @Nonnull
    private static ProcessNodeCustomerView receipt(@Nonnull String title, @Nonnull String text) {
        var alert = new AlertContentElement()
                .setTitle(title)
                .setText(text)
                .setAlertType(AlertType.Info);
        alert.setId(DataReviewForm.id("receipt"));
        var layout = new GroupLayoutElement();
        layout.setId(DataReviewForm.id("receipt-view"));
        layout.addChild(alert);
        return new ProcessNodeCustomerView(layout, List.of(), new AuthoredElementValues(), null);
    }

    // endregion

    @Nullable
    @Override
    public String generateExecutionSummary(@Nonnull ProcessNodeExecutionSummaryContext<DataReviewActionNodeV1Config> context) {
        var summary = new ExecutionSummaryMarkdown(context);
        var state = DataReviewState.from(context.thisTask().getNodeData());
        var history = state.history();
        var counts = new ArrayList<String>();
        counts.add(count(history.stream().filter(Entry::countsAsCorrection).count(), "Korrektur", "Korrekturen"));
        counts.add(count(history.stream().filter(entry -> entry.note() != null).count(), "Kommentar", "Kommentare"));
        if (context.configurationOfExecutingNode().requiresAgreement()) {
            counts.add(count(history.stream().filter(entry -> entry.action() == Action.Agreed).count(), "Einigung", "Einigungen"));
        }
        counts.add(count(history.stream().filter(entry -> entry.action() == Action.Objected).count(), "Widerspruch", "Widersprüche"));
        var files = DataReviewForm.describeFiles(history);
        var lead = state.round() > 1 ? "Nach " + state.round() + " Runden wurden die Daten" : "In der ersten Runde wurden die Daten";
        return lead + summary.eventAt(OUTPUT_PROCESSED_AT) + " durch " + summary.actor()
                + (PORT_ACCEPTED.equals(context.viaPort()) ? " akzeptiert." : " endgültig abgelehnt.")
                + section("Prüfvermerk", state.remark())
                + section("Prüfziel", context.configurationOfExecutingNode().reviewGoal)
                + detail("Korrekturen und Rückmeldungen", String.join(" · ", counts))
                + section("Geänderte Anlagen", files)
                + detail("Kurzbeschreibung", context.thisNode().getDescription());
    }

    // region Shared

    /**
     * Identifies what a task view shows. The values and ratings to answer only change with the round, and within a round
     * the message step of each prepared request replaces the review.
     */
    @Nonnull
    private static String revision(@Nonnull ProcessNodeExecutionContextBase context) {
        var runtimeData = context.getThisTask().getRuntimeData();
        // Requests that were prepared before they got an ID have none.
        return REVISION_FORMAT + DataReviewState.from(context.getThisTask().getNodeData()).round()
                + (runtimeData.containsKey(REQUEST_RUNTIME_KEY) ? "-message" + Objects.toString(runtimeData.get(REQUEST_ID_RUNTIME_KEY), "") : "");
    }

    private static boolean hasCurrentFormat(@Nonnull AuthoredElementValues inputs) {
        return inputs.getLiteral(REVISION_FIELD_ID) instanceof String revision && revision.startsWith(REVISION_FORMAT);
    }

    /** Rejects inputs from a view that shows something else by now, because they would apply to values nobody saw there. */
    private static void requireCurrentRevision(@Nonnull ProcessNodeExecutionContextBase context,
                                               @Nonnull AuthoredElementValues inputs) throws ResponseException {
        if (!revision(context).equals(inputs.getLiteral(REVISION_FIELD_ID))) {
            throw ResponseException.conflictWithDetails(
                    "Die Aufgabe wurde zwischenzeitlich geändert. Laden Sie die Seite neu, bevor Sie die Aufgabe weiter bearbeiten.",
                    LockVersioned.CONFLICT_DETAILS);
        }
    }

    /**
     * Locks the inputs of a task view and tells the form what they stand for now, see {@link DataReviewBindings}. Views
     * without a dynamic structure or a computed list have no bindings.
     *
     * @param inputs change in place to what applies to the current bindings
     */
    @Nonnull
    private LockedInputs lockInputs(@Nonnull GroupLayoutElement layout,
                                    @Nonnull AuthoredElementValues inputs,
                                    @Nonnull ElementDerivationOptions options,
                                    @Nonnull ProcessExecutionData processExecutionData,
                                    @Nonnull DataReviewChanges.Work work,
                                    @Nonnull InputLock lock) {
        var bindings = DataReviewBindings.of(inputs);
        var original = inputs.clone();
        if (bindings == null) {
            bindings = DataReviewBindings.NONE;
            if (!inputs.isEmpty() && (ElementStreamUtils.hasDynamicStructure(layout) || hasComputedList(layout))) {
                // Without bindings, the form still has the ones of the view before the first edit.
                inputs.clear();
                bindings = lockInputs(layout, inputs, new ElementDerivationOptions(), processExecutionData, work, bindings, inputs.clone(), lock).bindings();
            }
        }
        return lockInputs(layout, inputs, options, processExecutionData, work, bindings, original, lock);
    }

    @Nonnull
    private LockedInputs lockInputs(@Nonnull GroupLayoutElement layout,
                                    @Nonnull AuthoredElementValues inputs,
                                    @Nonnull ElementDerivationOptions options,
                                    @Nonnull ProcessExecutionData processExecutionData,
                                    @Nonnull DataReviewChanges.Work work,
                                    @Nonnull DataReviewBindings bindings,
                                    @Nonnull AuthoredElementValues original,
                                    @Nonnull InputLock lock) {
        var replacedFields = new LinkedHashSet<String>();
        var result = new AtomicReference<LockedInputs>();
        resolveDynamicStructures(layout, inputs, options, processExecutionData, states -> {
            // The steps before the last one can see other bindings, so each step starts with what the form sent.
            inputs.clear();
            inputs.putAll(original.clone());
            replacedFields.clear();
            result.set(lock.apply(options, bindings, states, replacedFields));
        });
        var locked = result.get();
        var current = locked.bindings().withComputedRows(rowIds(locked.computedRows()));
        current.put(inputs, replacedFields);
        var unknownRecords = new HashSet<String>();
        nameRecords(ElementStreamUtils.collectRuntimeInputs(layout, locked.states()).getChildren(), "", inputs,
                Objects.requireNonNull(options.getTrustedAuthoredValues()), DataReviewScope.of(work), unknownRecords);
        return new LockedInputs(locked.states(), current, locked.computedRows(), unknownRecords, locked.unratedRows());
    }

    private static boolean hasComputedList(@Nonnull BaseElement layout) {
        var found = new AtomicBoolean();
        ElementStreamUtils.applyAction(layout, element ->
                found.compareAndSet(false, element instanceof ReplicatingContainerLayoutElement list && list.getValue() != null));
        return found.get();
    }

    /**
     * @param states       the states of the dynamic structures, see {@link #resolveDynamicStructures}
     * @param bindings     what the inputs stand for now
     * @param computedRows the rows of the defaults by the key of their list, see {@link DataReviewState}
     * @param unknownRecords see {@link #nameRecords}
     * @param unratedRows    see {@link #collectUnratedRows}. Empty for staff.
     */
    private record LockedInputs(@Nonnull ComputedElementStates states, @Nonnull DataReviewBindings bindings, @Nonnull Map<String, Object> computedRows,
                                @Nonnull Set<String> unknownRecords, @Nonnull Set<String> unratedRows) {
    }

    @FunctionalInterface
    private interface InputLock {
        /**
         * @param lockedOptions  receives the locks
         * @param replacedFields receives the fields with other data than the form showed
         */
        @Nonnull
        LockedInputs apply(@Nonnull ElementDerivationOptions lockedOptions, @Nonnull DataReviewBindings bindings, @Nonnull ComputedElementStates states, @Nonnull Set<String> replacedFields);
    }

    /**
     * Applies the locks until the dynamic structures no longer change. Which inputs a structure contains and disables
     * decides which stored values they take and what is locked, and a structure can depend on both.
     *
     * @param lock changes the options and the inputs for the states of the structures that are known so far
     * @return the last of these states, which are empty without a dynamic structure. If the structures do not settle, the
     * values of some inputs are missing, so check them with {@link #isSettled} before using the result of a derivation.
     */
    @Nonnull
    private ComputedElementStates resolveDynamicStructures(@Nonnull GroupLayoutElement layout,
                                                           @Nonnull AuthoredElementValues inputs,
                                                           @Nonnull ElementDerivationOptions options,
                                                           @Nonnull ProcessExecutionData processExecutionData,
                                                           @Nonnull Consumer<ComputedElementStates> lock) {
        var states = new ComputedElementStates();
        lock.accept(states);
        if (!ElementStreamUtils.hasDynamicStructure(layout)) {
            return states;
        }
        // shortcut: 25 steps, so structures that depend on each other in a longer chain do not settle and block the decision; raise it if a process needs more.
        for (var step = 0; step < 25; step++) {
            var next = elementDerivationService.derive(new ElementDerivationRequest(layout, inputs, options, processExecutionData)).getElementStates();
            if (next.equals(states)) {
                break;
            }
            var isSettled = isSettled(layout, states, next);
            states = next;
            lock.accept(states);
            if (isSettled) {
                break;
            }
        }
        return states;
    }

    /**
     * Fills inputs that a dynamic structure only adds after a change. The form never got their values, so it cannot send
     * them, and an unlocked field would lose them. Someone who clears a field sends an empty value instead.
     */
    private static void putMissingInputs(@Nonnull GroupLayoutElement layout,
                                         @Nonnull ComputedElementStates states,
                                         @Nonnull AuthoredElementValues trusted,
                                         @Nonnull AuthoredElementValues inputs) {
        if (!states.isEmpty()) {
            putMissingValues(ElementStreamUtils.collectRuntimeInputs(layout, states).getChildren(), trusted.clone(), inputs);
        }
    }

    /**
     * The frames that differ from the ones in the layout, because a dynamic structure changed the field or gave it other
     * data than the review status belongs to.
     *
     * @param layoutFrame creates the frames in the layout, which only know the definition and the last hand-over
     */
    @Nonnull
    private static Map<String, BaseElement> replacedFrames(@Nonnull GroupLayoutElement definition,
                                                           @Nonnull ComputedElementStates states,
                                                           @Nonnull UnaryOperator<BaseFormElement> layoutFrame,
                                                           @Nonnull UnaryOperator<BaseFormElement> frame) {
        var defined = DataReviewForm.fields(definition).stream().map(layoutFrame).collect(Collectors.toSet());
        return DataReviewForm.fields(definition, states).stream()
                .map(frame)
                .filter(displayed -> !defined.contains(displayed))
                .collect(Collectors.toMap(BaseElement::getId, Function.identity()));
    }

    /** The inputs of a definition with the ones that its dynamic structures contain in the derived data. */
    @Nonnull
    private static GroupLayoutElement runtimeInputs(@Nonnull GroupLayoutElement definition, @Nonnull DerivedRuntimeElementData derived) {
        return ElementStreamUtils.collectRuntimeInputs(definition, derived.getElementStates());
    }

    /** The process data with what the review has changed in them so far. */
    @Nonnull
    private static DataReviewChanges.Work work(@Nonnull ProcessNodeExecutionContextBase context, @Nonnull DataReviewState state, boolean withInternal) {
        return state.startChanges().apply(context.getThisTask().getProcessData(), withInternal);
    }

    /**
     * What the inputs show when a turn starts. Rows keep their IDs from one hand-over to the next, so that their ratings and
     * history stay with them when rows are removed or moved.
     *
     * @param inputs       the inputs of the definition, see {@link ElementStreamUtils#collectRuntimeInputs}
     * @param lastDataKeys the data keys that belong to the last values
     * @param lastValues   the values of the last hand-over, which also cover the inputs without a data key
     */
    @Nonnull
    private AuthoredElementValues initialData(@Nonnull GroupLayoutElement inputs,
                                              @Nonnull DataReviewChanges.Work work,
                                              @Nonnull Map<String, String> lastDataKeys,
                                              @Nullable Map<String, Object> lastValues) {
        var data = DataReviewScope.of(work).values(inputs.getChildren());
        if (lastValues != null) {
            var last = authoredInputValueService.toLiteralAuthoredElementValues(inputs, lastValues);
            removeOtherData(inputs.getChildren(), lastDataKeys, "", last);
            putLastValues(inputs.getChildren(), last, data);
        }
        return data;
    }

    /**
     * Adds the last values that the process data do not contain: those of inputs without a data key, and lists with rows from
     * their default. A single default follows its source instead.
     */
    private static void putLastValues(@Nonnull List<BaseFormElement> inputs, @Nonnull AuthoredElementValues last, @Nonnull AuthoredElementValues data) {
        for (var input : inputs) {
            var id = input.getId();
            if (!(input instanceof ReplicatingContainerLayoutElement list)) {
                if (DataReviewForm.dataKey(input).isEmpty() && last.containsKey(id)) {
                    data.put(id, last.get(id));
                }
            } else if (!data.containsKey(id)) {
                // Without a default, the last rows were records that are gone or that the list no longer shows, because its data key contains an index.
                if (last.containsKey(id) && (list.getValue() != null || DataReviewForm.dataKey(list).isEmpty())) {
                    data.put(id, last.get(id));
                }
            } else {
                forEachRow(list, data, row -> putLastValues(list.getRowChildren(row.getId()), rowInputs(last, id, row.getId()), row.getValues()));
            }
        }
    }

    /**
     * Removes the values that belonged to another data key at the last hand-over. A dynamic structure can use an ID for
     * other data once somebody corrects the field on which it depends, and the value would overwrite these data.
     */
    private static void removeOtherData(@Nonnull List<BaseFormElement> inputs,
                                        @Nonnull Map<String, String> lastDataKeys,
                                        @Nonnull String keyPrefix,
                                        @Nonnull AuthoredElementValues data) {
        if (lastDataKeys.isEmpty()) {
            return;
        }
        for (var input : inputs) {
            var id = input.getId();
            var dataKey = DataReviewForm.dataKey(input);
            if (!dataKey.equals(lastDataKeys.getOrDefault(keyPrefix + id, dataKey))) {
                data.remove(id);
            } else if (input instanceof ReplicatingContainerLayoutElement list
                    && ReplicatingContainerLayoutElement._formatValue(data.getLiteral(id)) instanceof List<ReplicatingContainerLayoutElementValue> rows) {
                for (var index = 0; index < rows.size(); index++) {
                    var row = rows.get(index);
                    if (row.getValues() != null) {
                        removeOtherData(list.getRowChildren(row.getId()), lastDataKeys, DataReviewForm.rowKey(keyPrefix + id, row.getId(), index), row.getValues());
                    }
                }
                data.putLiteral(id, rows);
            }
        }
    }

    /** The data keys to store with the values at a hand-over, see {@link DataReviewState}. */
    @Nonnull
    private static Map<String, String> dataKeys(@Nullable GroupLayoutElement definition, @Nullable DerivedRuntimeElementData derived) {
        return definition == null || derived == null || !ElementStreamUtils.hasDynamicStructure(definition) ? Map.of()
                : DataReviewForm.dataKeys(runtimeInputs(definition, derived).getChildren(), derived.getEffectiveValues());
    }

    /** Adds the known values of the inputs that the data do not contain, also in the rows of lists. */
    private static void putMissingValues(@Nonnull List<BaseFormElement> inputs,
                                         @Nonnull AuthoredElementValues known,
                                         @Nonnull AuthoredElementValues data) {
        for (var input : inputs) {
            var id = input.getId();
            if (!data.containsKey(id)) {
                if (known.containsKey(id)) {
                    data.put(id, known.get(id));
                }
            } else if (input instanceof ReplicatingContainerLayoutElement list) {
                forEachRow(list, data, row -> putMissingValues(list.getRowChildren(row.getId()), rowInputs(known, id, row.getId()), row.getValues()));
            }
        }
    }

    /** Changes the rows of a list, which then all have values. */
    private static void forEachRow(@Nonnull ReplicatingContainerLayoutElement list, @Nonnull AuthoredElementValues data,
                                   @Nonnull Consumer<ReplicatingContainerLayoutElementValue> change) {
        if (ReplicatingContainerLayoutElement._formatValue(data.getLiteral(list.getId())) instanceof List<ReplicatingContainerLayoutElementValue> rows) {
            for (var row : rows) {
                if (row.getValues() == null) {
                    row.setValues(new AuthoredElementValues());
                }
                change.accept(row);
            }
            data.putLiteral(list.getId(), rows);
        }
    }

    /**
     * Names the record of each table row that somebody added or that a default returned, see {@link TableInputElement#RECORD_KEY}.
     *
     * @param known          the data that the form has shown
     * @param unknownRecords receives the keys of the tables in which several rows name the same record, and those of the tables
     *                       and lists with a row that the form has not shown and that has no ID of a new one. Only a default
     *                       can give a row another ID, which the review does not know in a row that somebody added.
     */
    private static void nameRecords(@Nonnull List<BaseFormElement> inputs, @Nonnull String keyPrefix, @Nonnull AuthoredElementValues data,
                                    @Nonnull AuthoredElementValues known, @Nonnull DataReviewScope scope, @Nonnull Set<String> unknownRecords) {
        for (var input : inputs) {
            var id = input.getId();
            if (input instanceof TableInputElement table && StringUtils.isNotNullOrEmpty(table.getDestinationKey()) && data.getLiteral(id) instanceof List<?> rows) {
                var array = scope.locate(table.getDestinationKey());
                if (array.contains(DataReviewScope.ALL_RECORDS)) {
                    continue;
                }
                var knownKeys = recordKeys(known.getLiteral(id));
                var usedKeys = new HashSet<Object>();
                var namedRows = new ArrayList<Object>();
                for (var index = 0; index < rows.size(); index++) {
                    if (!(rows.get(index) instanceof Map<?, ?> row)) {
                        namedRows.add(rows.get(index));
                        continue;
                    }
                    var key = row.get(TableInputElement.RECORD_KEY);
                    // The default of a table can return rows of another one.
                    if (!DataReviewScope.isRecordOf(array, key)) {
                        key = DataReviewScope.recordKey(DataReviewChanges.append(array, UUID.randomUUID().toString()));
                    } else if (!usedKeys.add(key) || !knownKeys.contains(key) && !DataReviewScope.isNewId(DataReviewScope.record(key).toString())) {
                        unknownRecords.add(keyPrefix + id);
                    }
                    var namedRow = new LinkedHashMap<Object, Object>(row);
                    namedRow.put(TableInputElement.RECORD_KEY, key);
                    namedRows.add(namedRow);
                }
                data.putLiteral(id, namedRows);
            } else if (input instanceof ReplicatingContainerLayoutElement list
                    && ReplicatingContainerLayoutElement._formatValue(data.getLiteral(id)) instanceof List<ReplicatingContainerLayoutElementValue> rows) {
                var knownIds = DataReviewForm.rowIds(known.getLiteral(id));
                for (var index = 0; index < rows.size(); index++) {
                    var row = rows.get(index);
                    if (!DataReviewScope.isNewId(row.getId()) && !knownIds.contains(row.getId()) && list.getValue() == null || DataReviewScope.ALL_RECORDS.equals(row.getId())) {
                        unknownRecords.add(keyPrefix + id);
                    }
                    if (row.getValues() != null) {
                        nameRecords(list.getRowChildren(row.getId()), DataReviewForm.rowKey(keyPrefix + id, row.getId(), index), row.getValues(),
                                rowInputs(known, id, row.getId()), scope.row(list, null, row.getId(), index), unknownRecords);
                    }
                }
                data.putLiteral(id, rows);
            }
        }
    }

    @Nonnull
    private static List<?> recordKeys(@Nullable Object table) {
        return table instanceof List<?> rows ? rows.stream().map(row -> DataReviewPart.entries(row).get(TableInputElement.RECORD_KEY)).filter(Objects::nonNull).toList() : List.of();
    }

    /** What the layout shows for the process data without the review. */
    @Nonnull
    private DerivedRuntimeElementData deriveProcessData(@Nonnull ProcessNodeExecutionContextBase context, @Nonnull GroupLayoutElement layout,
                                                        @Nonnull ProcessExecutionData processExecutionData) {
        var options = new ElementDerivationOptions().setLockedElementIds(Set.of(ElementDerivationOptions.ALL_ELEMENTS));
        var inputs = new AuthoredElementValues();
        var scope = DataReviewScope.of(DataReviewChanges.NONE.apply(context.getThisTask().getProcessData(), false));
        resolveDynamicStructures(layout, inputs, options, processExecutionData, states -> options.setTrustedAuthoredValues(
                scope.values(ElementStreamUtils.collectRuntimeInputs(layout, states).getChildren())));
        return elementDerivationService.derive(new ElementDerivationRequest(layout, inputs, options, processExecutionData));
    }

    /**
     * Compares a form with what it shows when the turn starts.
     *
     * @param unedited see {@link DataReviewChanges.Form}
     */
    @Nonnull
    private DataReviewChanges.Form form(@Nonnull ProcessNodeExecutionContextBase context, @Nonnull DataReviewState state, @Nonnull GroupLayoutElement definition,
                                        @Nonnull GroupLayoutElement layout, @Nonnull DerivedRuntimeElementData derived, @Nonnull DerivedRuntimeElementData unedited,
                                        @Nonnull ProcessExecutionData processExecutionData, boolean internal) {
        var original = state.changes() == null ? unedited : deriveProcessData(context, layout, processExecutionData);
        return new DataReviewChanges.Form(new DataReviewChanges.View(runtimeInputs(withoutSummaries(definition, derived), derived), derived),
                new DataReviewChanges.View(runtimeInputs(definition, unedited), unedited), new DataReviewChanges.View(runtimeInputs(definition, original), original), internal);
    }

    /** @param inputs the prepared inputs of the form, which tell what the fields stand for now */
    @Nonnull
    private static DataReviewState currentState(@Nonnull ProcessNodeExecutionContextBase context, @Nonnull DataReviewActionNodeV1Config configuration, @Nonnull DataReviewState state,
                                                @Nonnull AuthoredElementValues inputs, @Nonnull DerivedRuntimeElementData derived) {
        return state.forInputs(Objects.requireNonNullElse(DataReviewBindings.of(inputs), DataReviewBindings.NONE),
                configuration.dataDefinition, derived.getElementStates(), work(context, state, false));
    }

    /** Collects the visible fields with what was chosen for them. The fields of each row of a list follow the list. */
    @Nonnull
    private static Review review(@Nonnull DataReviewActionNodeV1Config configuration,
                                 @Nonnull DataReviewState state,
                                 @Nonnull Map<String, Object> before,
                                 @Nonnull DerivedRuntimeElementData derived,
                                 @Nonnull List<Action> choices,
                                 @Nonnull Inputs inputs) {
        var fields = new ArrayList<ReviewedField>();
        collectFields(fields, DataReviewForm.fields(configuration.dataDefinition, derived.getElementStates()), null, state, before, derived, choices, inputs);
        return new Review(state, derived, fields);
    }

    /** @param row the row of the candidates, or {@code null} outside rows */
    private static void collectFields(@Nonnull List<ReviewedField> fields,
                                      @Nonnull List<BaseFormElement> candidates,
                                      @Nullable Row row,
                                      @Nonnull DataReviewState state,
                                      @Nonnull Map<String, Object> before,
                                      @Nonnull DerivedRuntimeElementData derived,
                                      @Nonnull List<Action> choices,
                                      @Nonnull Inputs inputs) {
        for (var field : candidates) {
            if (!DataReviewForm.isVisible(field, derived.getElementStates())) {
                continue;
            }
            var reviewed = reviewed(field, row, state, before, derived, choices, inputs);
            fields.add(reviewed);
            if (!(DataReviewForm.rowContainer(field) instanceof ReplicatingContainerLayoutElement container)) {
                continue;
            }
            var rows = DataReviewForm.rows(derived.getEffectiveValues().get(container.getId()));
            var subStates = derived.getElementStates().get(container.getId()).getSubStates();
            // Both come from the same rows. If the derivation of the list failed, its error stops the review.
            if (subStates == null || subStates.size() != rows.size()) {
                continue;
            }
            for (var index = 0; index < rows.size(); index++) {
                var rowId = rows.get(index).getId();
                collectFields(
                        fields,
                        DataReviewForm.rowFields(container, subStates.get(index).getStates()),
                        new Row(row, container.getId(), rowId, DataReviewForm.rowKey(reviewed.id(), rowId, index),
                                reviewed.label() + " › " + DataReviewForm.rowLabel(container, index) + " › "),
                        state,
                        DataReviewForm.rowValues(before.get(container.getId()), rowId),
                        new DerivedRuntimeElementData(
                                Objects.requireNonNullElseGet(rows.get(index).getValues(), EffectiveElementValues::new),
                                subStates.get(index).getStates()),
                        choices,
                        inputs.row(container.getId(), rowId)
                );
            }
        }
    }

    /** @param row the row of the field, or {@code null} outside rows */
    @Nonnull
    private static ReviewedField reviewed(@Nonnull BaseFormElement field,
                                          @Nullable Row row,
                                          @Nonnull DataReviewState state,
                                          @Nonnull Map<String, Object> before,
                                          @Nonnull DerivedRuntimeElementData derived,
                                          @Nonnull List<Action> choices,
                                          @Nonnull Inputs inputs) {
        var keyPrefix = row == null ? "" : row.key();
        var key = keyPrefix + field.getId();
        var choice = choices.stream()
                .filter(action -> action.key().equals(inputs.get(DataReviewForm.choiceId(field))))
                .findFirst()
                .orElse(null);
        var list = DataReviewForm.rowContainer(field);
        var rowIds = list == null ? List.<String>of()
                : DataReviewForm.rowIds(derived.getEffectiveValues().get(list.getId())).stream().filter(Objects::nonNull).toList();
        return new ReviewedField(
                field,
                row,
                key,
                (row == null ? "" : row.label()) + DataReviewForm.label(field),
                state.rating(key),
                choice,
                // The form hides the comments that do not belong to the choice, but the inputs still contain them.
                choice == null || choice == Action.Correct || choice == Action.Agreed ? null
                        : trimmed(inputs.get(choice == Action.Changed ? DataReviewForm.changeNoteId(field) : DataReviewForm.noteId(field))),
                list != null ? DataReviewForm.rowChanges(list, keyPrefix, before, derived) : DataReviewForm.changes(field, keyPrefix, before, derived),
                list != null ? DataReviewForm.ownErrors(list, derived) : DataReviewForm.errors(field, derived),
                DataReviewForm.isReadOnly(field, derived),
                rowIds.size() != new HashSet<>(rowIds).size()
        );
    }

    /** What someone entered for the fields, either as the form sends it or as the platform already derived it. */
    private interface Inputs {
        @Nullable
        Object get(@Nonnull String elementId);

        /** The inputs in a row, which are empty for an unknown row. */
        @Nonnull
        Inputs row(@Nonnull String containerId, @Nullable String rowId);
    }

    private record AuthoredInputs(@Nonnull AuthoredElementValues values) implements Inputs {
        @Override
        public Object get(@Nonnull String elementId) {
            return values.getLiteral(elementId);
        }

        @Nonnull
        @Override
        public Inputs row(@Nonnull String containerId, @Nullable String rowId) {
            return new AuthoredInputs(rowInputs(values, containerId, rowId));
        }
    }

    private record EffectiveInputs(@Nonnull Map<String, Object> values) implements Inputs {
        @Override
        public Object get(@Nonnull String elementId) {
            return values.get(elementId);
        }

        @Nonnull
        @Override
        public Inputs row(@Nonnull String containerId, @Nullable String rowId) {
            return new EffectiveInputs(DataReviewForm.rowValues(values.get(containerId), rowId));
        }
    }

    /**
     * Calls the action for every row of a list, with the fields, the key prefix and the values of the row, which it may
     * change. Other fields have no rows.
     *
     * @param states decide per row which fields it has and which of them are disabled, see {@link DataReviewForm#displayed}
     */
    private static void forEachRow(@Nonnull BaseFormElement field, @Nonnull String keyPrefix, @Nonnull AuthoredElementValues data,
                                   @Nonnull ComputedElementStates states, @Nonnull RowAction action) {
        if (!(DataReviewForm.rowContainer(field) instanceof ReplicatingContainerLayoutElement container)) {
            return;
        }
        var rows = ReplicatingContainerLayoutElement._formatValue(data.getLiteral(container.getId()));
        if (rows == null) {
            return;
        }
        var definedFields = DataReviewForm.rowFields(container, new ComputedElementStates());
        for (var index = 0; index < rows.size(); index++) {
            var row = rows.get(index);
            if (row.getValues() == null) {
                row.setValues(new AuthoredElementValues());
            }
            var rowStates = DataReviewForm.rowStates(states, container.getId(), row.getId());
            action.accept(rowStates.isEmpty() ? definedFields : DataReviewForm.rowFields(container, rowStates),
                    row.getId(), DataReviewForm.rowKey(keyPrefix + container.getId(), row.getId(), index), row.getValues(), rowStates);
        }
        data.putLiteral(container.getId(), rows);
    }

    @FunctionalInterface
    private interface RowAction {
        void accept(@Nonnull List<BaseFormElement> rowFields, @Nullable String rowId, @Nonnull String key, @Nonnull AuthoredElementValues values,
                    @Nonnull ComputedElementStates rowStates);
    }

    /** The lists whose rows can be neither added, removed nor moved, because the choice for the list does not allow it. */
    @Nonnull
    private static Set<String> fixedRowContainerIds(@Nonnull List<BaseFormElement> fields,
                                                    @Nonnull String keyPrefix,
                                                    @Nonnull AuthoredElementValues inputs,
                                                    @Nonnull BiPredicate<String, Object> isUnlocked) {
        return fields.stream()
                .filter(field -> DataReviewForm.rowContainer(field) != null)
                .filter(field -> !isUnlocked.test(keyPrefix + field.getId(), inputs.getLiteral(DataReviewForm.choiceId(field))))
                .map(BaseElement::getId)
                .collect(Collectors.toSet());
    }

    /**
     * Locks the fields of each known row that may not be changed and frames them with their own status, because all rows
     * share one definition. Rows that the review does not know get neither, so the review checks the rows of each list.
     * Lists inside a row are handled the same way.
     */
    @Nonnull
    private static Map<String, Map<String, ElementDerivationOptions.RowOptions>> rowOptions(
            @Nonnull List<BaseFormElement> fields,
            @Nonnull String keyPrefix,
            @Nonnull AuthoredElementValues known,
            @Nonnull AuthoredElementValues inputs,
            @Nonnull ComputedElementStates states,
            @Nonnull BiPredicate<String, Object> isUnlocked,
            @Nonnull BiFunction<BaseFormElement, String, BaseFormElement> frame) {
        var options = new HashMap<String, Map<String, ElementDerivationOptions.RowOptions>>();
        fields.forEach(list -> forEachRow(list, keyPrefix, known, states, (rowFields, rowId, key, values, rowStates) -> {
            if (rowId == null) {
                return;
            }
            var choices = rowInputs(inputs, list.getId(), rowId);
            var elements = DataReviewForm.rowElements((ReplicatingContainerLayoutElement) list, rowStates);
            // The choices for the fields of a list are in its rows, so the contents of the rows are locked one by one.
            var locked = elements.stream()
                    .flatMap(child -> DataReviewForm.lockedElementIds(child, field -> DataReviewForm.rowContainer(field) != null
                            || isUnlocked.test(key + field.getId(), choices.getLiteral(DataReviewForm.choiceId(field)))))
                    .collect(Collectors.toSet());
            options.computeIfAbsent(list.getId(), id -> new HashMap<>())
                    .put(rowId, new ElementDerivationOptions.RowOptions(locked, rowFrames(elements, key, frame),
                            fixedRowContainerIds(rowFields, key, choices, isUnlocked),
                            rowOptions(rowFields, key, values, choices, rowStates, isUnlocked, frame)));
        }));
        // An added row is unlocked and has no ratings yet, but its lists can have a dynamic structure of their own.
        fields.forEach(list -> forEachRow(list, keyPrefix, inputs, states, (rowFields, rowId, key, values, rowStates) -> {
            var rows = options.computeIfAbsent(list.getId(), id -> new HashMap<>());
            if (rowId != null && !rowStates.isEmpty() && !rows.containsKey(rowId)) {
                rows.put(rowId, new ElementDerivationOptions.RowOptions(Set.of(),
                        rowFrames(DataReviewForm.rowElements((ReplicatingContainerLayoutElement) list, rowStates), null, frame),
                        Set.of(),
                        rowOptions(rowFields, key, new AuthoredElementValues(), values, rowStates, isUnlocked, frame)));
            }
        }));
        return options;
    }

    /** @param key the key prefix of the row in the review, or {@code null} for a row that the review does not know yet */
    @Nonnull
    private static Map<String, BaseElement> rowFrames(@Nonnull List<BaseFormElement> elements,
                                                      @Nullable String key,
                                                      @Nonnull BiFunction<BaseFormElement, String, BaseFormElement> frame) {
        var frames = new HashMap<String, BaseElement>();
        elements.forEach(element -> DataReviewForm.mapFields(element, field -> {
            DataReviewForm.frameRows(field, rowField -> frame.apply(rowField, null));
            var framed = frame.apply(field, key == null ? null : key + field.getId());
            frames.put(framed.getId(), framed);
            return framed;
        }));
        return frames;
    }

    @Nonnull
    private static AuthoredElementValues rowInputs(@Nonnull AuthoredElementValues inputs, @Nonnull String containerId, @Nullable String rowId) {
        var rows = ReplicatingContainerLayoutElement._formatValue(inputs.getLiteral(containerId));
        return rows == null || rowId == null ? new AuthoredElementValues() : rows.stream()
                .filter(row -> rowId.equals(row.getId()) && row.getValues() != null)
                .map(ReplicatingContainerLayoutElementValue::getValues)
                .findFirst()
                .orElseGet(AuthoredElementValues::new);
    }

    /** Changes the values where the form keeps them, which for the fields of a row is in the row. */
    private static void changeRow(@Nonnull AuthoredElementValues data, @Nullable Row row, @Nonnull Consumer<AuthoredElementValues> change) {
        if (row == null) {
            change.accept(data);
        } else {
            changeRow(data, row.parent(), values -> changeRow(values, row.containerId(), row.rowId(), change));
        }
    }

    private static void changeRow(@Nonnull AuthoredElementValues data, @Nonnull String containerId, @Nullable String rowId,
                                  @Nonnull Consumer<AuthoredElementValues> change) {
        var rows = ReplicatingContainerLayoutElement._formatValue(data.getLiteral(containerId));
        if (rows == null) {
            return;
        }
        rows.stream()
                .filter(row -> Objects.equals(row.getId(), rowId) && row.getValues() != null)
                .findFirst()
                .ifPresent(row -> change.accept(row.getValues()));
        data.putLiteral(containerId, rows);
    }

    /**
     * Ratings and history belong to a row by its ID, which a browser never sends twice. The derivation already keeps the
     * rows of a list as they were unless its choice unlocks them. The same applies to the record that a table row names.
     *
     * @param unknownRecords see {@link #nameRecords}
     */
    private static void checkRowIds(@Nonnull Review review, @Nonnull Map<String, String> inputFields, @Nonnull Set<String> unknownRecords,
                                    @Nonnull DerivedRuntimeElementData errors) {
        var fieldIds = unknownRecords.stream().map(inputFields::get).collect(Collectors.toSet());
        review.fields().stream().filter(field -> field.hasRepeatedRowIds() || fieldIds.contains(field.id())).forEach(list ->
                DataReviewForm.putError(list.errorStates(errors), list.element().getId(), UNKNOWN_ROWS));
    }

    /** Keeps other entries such as the result of the last message. */
    @Nonnull
    private static Map<String, Object> nodeData(@Nonnull ProcessNodeExecutionContextBase context, @Nonnull DataReviewState state) {
        var current = context.getThisTask().getNodeData();
        var nodeData = current == null ? new LinkedHashMap<String, Object>() : new LinkedHashMap<>(current);
        nodeData.putAll(state.toNodeData());
        return nodeData;
    }

    /** {@code null} if the identity does not exist in the process instance. */
    @Nullable
    private static String participantName(@Nonnull ProcessInstanceEntity instance, @Nonnull DataReviewActionNodeV1Config configuration) {
        var identity = instance.getIdentities() == null ? null : instance.getIdentities().get(configuration.participantIdentityId);
        return identity == null ? null : ProcessHistoryLabels.nameOrId(configuration.participantIdentityId, identity.title());
    }

    /** Names the participant by the title that the process gives their identity. */
    @Nonnull
    private static String participantChoiceLabel(@Nonnull ProcessInstanceEntity instance, @Nonnull DataReviewActionNodeV1Config configuration) {
        var identity = instance.getIdentities() == null ? null : instance.getIdentities().get(configuration.participantIdentityId);
        var title = identity == null ? null : trimmed(identity.title());
        return "Korrektur durch " + (title == null ? "Beteiligte" : title);
    }

    @Nonnull
    private static String count(long number, @Nonnull String singular, @Nonnull String plural) {
        return number + " " + (number == 1 ? singular : plural);
    }

    @Nonnull
    private static GroupLayoutElement reviewSection(int round, @Nonnull String instructions, @Nullable String notice) {
        var section = new GroupLayoutElement();
        section.setId(DataReviewForm.id("round"));
        return section.setReviewInstructions(new GroupLayoutElement.ReviewInstructions(round, instructions, notice));
    }

    @Nullable
    private static String trimmed(@Nullable Object value) {
        return value instanceof String text ? StringUtils.toNullableTrimmedString(text) : null;
    }

    /** Staff write the notice as plain text. Escaping keeps links and formatting out of messages, and keeps the line breaks. */
    @Nonnull
    private static String noticeMarkdown(@Nonnull String notice) {
        return notice.lines().map(DataReviewForm::plainText).collect(Collectors.joining("  \n"));
    }

    @Nonnull
    private static HeadlineContentElement headline(@Nonnull String id, @Nonnull String content) {
        var headline = new HeadlineContentElement().setOrigin(HeadlineContentElement.Origin.ReviewArea).setContent(content);
        headline.setId(DataReviewForm.id(id));
        return headline;
    }

    @Nonnull
    private static RichTextContentElement richText(@Nonnull String id, @Nullable String content) {
        var richText = new RichTextContentElement();
        richText.setId(DataReviewForm.id(id));
        richText.setContent(content);
        return richText;
    }

    /** @param at when they rated the data, which can be before the message is sent */
    private record Reviewer(@Nonnull String userId, @Nullable String name, @Nonnull String at) {
        @Nonnull
        static Reviewer of(@Nonnull UserEntity user) {
            return new Reviewer(user.getId(), user.getFullName(), Instant.now().toString());
        }
    }

    private record Review(@Nonnull DataReviewState state, @Nonnull DerivedRuntimeElementData derived, @Nonnull List<ReviewedField> fields) {
    }

    /**
     * A row of a list whose fields are rated one by one.
     *
     * @param parent the row that contains the list, or {@code null} outside rows
     * @param rowId the ID of the row, or {@code null} for a row that a value function computed without one
     * @param key   precedes the IDs of its fields to form their keys in the review
     * @param label precedes the labels of its fields
     */
    private record Row(@Nullable Row parent, @Nonnull String containerId, @Nullable String rowId, @Nonnull String key, @Nonnull String label) {
        @Nonnull
        ComputedElementStates errorStates(@Nonnull DerivedRuntimeElementData errors) {
            return DataReviewForm.rowErrors(parent == null ? errors.getElementStates() : parent.errorStates(errors), containerId, rowId);
        }
    }

    /**
     * @param row            the row of the field, or {@code null} outside rows
     * @param id             the key of the field in the review: its element ID, in a row prefixed with the row's key
     * @param previousRating the rating at the last hand-over, or {@code null} if the field was not visible
     * @param choice         what staff or the participant chose for the field, or {@code null} without a choice
     */
    private record ReviewedField(@Nonnull BaseFormElement element, @Nullable Row row, @Nonnull String id, @Nonnull String label,
                                 @Nullable Action previousRating, @Nullable Action choice,
                                 @Nullable String note, @Nonnull List<Change> changes, @Nonnull ComputedElementStates errors,
                                 boolean readOnly, boolean hasRepeatedRowIds) {
        /** A list whose rating decides whether rows may be added or removed. */
        boolean isList() {
            return DataReviewForm.rowContainer(element) != null;
        }

        /** Where the errors of the field go, so that the form shows them in the right row. */
        @Nonnull
        ComputedElementStates errorStates(@Nonnull DerivedRuntimeElementData errors) {
            return row == null ? errors.getElementStates() : row.errorStates(errors);
        }

        /** The value of a locked field can change as well if it is computed from other fields. */
        boolean isAnswered() {
            return !changes.isEmpty() || note != null;
        }

        @Nonnull
        Action rating() {
            return choice == null ? Action.NotRated : choice;
        }

        @Nonnull
        Entry entry(int round, @Nonnull String at, boolean staff, @Nonnull String personId, @Nullable String personName,
                    @Nonnull Action action) {
            return new Entry(round, at, staff, personId, personName, id(), label(), action, note, changes,
                    action == Action.Changed && readOnly);
        }
    }

    // endregion
}
