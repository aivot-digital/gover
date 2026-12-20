package de.aivot.prosuna.backend.plugins.core.v1.nodes.actions;

import com.fasterxml.jackson.annotation.JsonIgnore;
import de.aivot.prosuna.backend.core.exceptions.HttpConnectionException;
import de.aivot.prosuna.backend.core.models.HttpServiceHeaders;
import de.aivot.prosuna.backend.core.services.HttpService;
import de.aivot.prosuna.backend.elements.enums.ElementDisplayContext;
import de.aivot.prosuna.backend.elements.exceptions.ElementDataConversionException;
import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.DerivedRuntimeElementData;
import de.aivot.prosuna.backend.elements.models.ElementDerivationOptions;
import de.aivot.prosuna.backend.elements.models.ElementDerivationRequest;
import de.aivot.prosuna.backend.elements.models.elements.ElementVisibilityFunctions;
import de.aivot.prosuna.backend.elements.models.elements.form.content.HeadlineContentElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.DateInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.SelectInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.SelectInputElementOption;
import de.aivot.prosuna.backend.elements.models.elements.form.input.UiDefinitionInputElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.ConfigLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.FormLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.GroupLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.steps.GenericStepElement;
import de.aivot.prosuna.backend.elements.services.AuthoredInputValueService;
import de.aivot.prosuna.backend.elements.services.ElementDerivationLogger;
import de.aivot.prosuna.backend.elements.services.ElementDerivationService;
import de.aivot.prosuna.backend.elements.utils.ElementPOJOMapper;
import de.aivot.prosuna.backend.enums.ElementType;
import de.aivot.prosuna.backend.identity.entities.IdentityProviderEntity;
import de.aivot.prosuna.backend.identity.enums.IdentityProviderType;
import de.aivot.prosuna.backend.identity.repositories.IdentityProviderRepository;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.nocode.models.NoCodeExpression;
import de.aivot.prosuna.backend.nocode.models.NoCodeReference;
import de.aivot.prosuna.backend.nocode.models.NoCodeStaticValue;
import de.aivot.prosuna.backend.ozgCloud.enums.OZGCloudPostfachAdresseType;
import de.aivot.prosuna.backend.ozgCloud.enums.OZGCloudServiceKontoType;
import de.aivot.prosuna.backend.ozgCloud.models.OZGCloudControlData;
import de.aivot.prosuna.backend.ozgCloud.models.OZGCloudFormDataItem;
import de.aivot.prosuna.backend.ozgCloud.models.OZGCloudPayload;
import de.aivot.prosuna.backend.ozgCloud.models.OZGCloudPostfachAdresse;
import de.aivot.prosuna.backend.ozgCloud.models.OZGCloudServiceKontoData;
import de.aivot.prosuna.backend.ozgCloud.services.OZGCloudDataFormatService;
import de.aivot.prosuna.backend.pdf.enums.FormPdfScope;
import de.aivot.prosuna.backend.pdf.models.PrintableFormPdfData;
import de.aivot.prosuna.backend.plugins.core.CorePlugin;
import de.aivot.prosuna.backend.plugins.core.v1.operators.common.NoCodeEqualsOperator;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceAttachmentEntity;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.process.entities.ProcessVersionEntity;
import de.aivot.prosuna.backend.process.entities.ProcessVersionEntityId;
import de.aivot.prosuna.backend.process.enums.ProcessNodeExecutionLogLevel;
import de.aivot.prosuna.backend.process.enums.ProcessNodeExecutionType;
import de.aivot.prosuna.backend.process.enums.ProcessNodeType;
import de.aivot.prosuna.backend.process.exceptions.ExternalServiceResponseException;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionException;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionIO;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionInvalidConfiguration;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionMissingValue;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionUnknown;
import de.aivot.prosuna.backend.process.models.ProcessNodeDefinition;
import de.aivot.prosuna.backend.process.models.ProcessNodeDefinitionMetadata;
import de.aivot.prosuna.backend.process.models.ProcessNodeOutput;
import de.aivot.prosuna.backend.process.models.ProcessNodePort;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResult;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskCompleted;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeConfigurationValidationContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeDefinitionConfigurationLayoutContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionInitContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionSummaryContext;
import de.aivot.prosuna.backend.process.repositories.ProcessVersionRepository;
import de.aivot.prosuna.backend.process.services.FileUploadMultipartInputService;
import de.aivot.prosuna.backend.process.services.ProcessInstanceAttachmentService;
import de.aivot.prosuna.backend.process.services.ProcessInstanceAttachmentSetService;
import de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown;
import de.aivot.prosuna.backend.services.PdfService;
import de.aivot.prosuna.backend.storage.services.StorageService;
import de.aivot.prosuna.backend.submission.services.ElementDataTransformService;
import de.aivot.prosuna.backend.utils.MultipartUtils;
import de.aivot.prosuna.backend.utils.StringUtils;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.util.unit.DataSize;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.MissingNode;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import static de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown.detail;
import static de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown.list;
import static de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown.map;

/**
 * Sends process data in the structure of a UI definition to OZG-Cloud, together with a PDF and attachments. The wire
 * format is version 1.7 of the „Universeller Eingangsadapter“, see docs/antrag-eingang/uni in
 * https://gitlab.opencode.de/sh/zit/ozg-cloud/doc/dokumentation.
 */
@Component
public class OzgCloudSendActionNodeV1 implements ProcessNodeDefinition<OzgCloudSendActionNodeV1Config> {
    public static final String NODE_KEY = "ozg_cloud_send";

    private static final String PORT_NAME = "output";

    private static final String OUTPUT_TRANSMITTED_DATA = "transmittedData";
    private static final String OUTPUT_FILE_NAMES = "fileNames";
    private static final String OUTPUT_CASE_NUMBER = "ozgCloudCaseNumber";
    private static final String OUTPUT_CASE_ID = "ozgCloudCaseId";

    private static final String PART_FORM_DATA = "formData";
    private static final String PART_REPRESENTATION = "representation";
    private static final String PART_ATTACHMENT = "attachment";

    private static final String TRUST_LEVEL_ATTRIBUTE = "trust_level_authentication";
    private static final String SH_ID_MAILBOX_ATTRIBUTE = "dataport_inbox_id";
    private static final String POSTKORB_HANDLE_ATTRIBUTE = "legacy_postkorb_handle";
    private static final String BUND_ID_INBOX_PREFIX = "de-b1//";
    private static final String MUK_INBOX_PREFIX = "de-b2//";
    private static final String ELSTER_INBOX_PREFIX = "de-o2//";

    private final HttpService httpService;
    private final PdfService pdfService;
    private final ElementDerivationService elementDerivationService;
    private final ElementDataTransformService elementDataTransformService;
    private final AuthoredInputValueService authoredInputValueService;
    private final FileUploadMultipartInputService fileUploadMultipartInputService;
    private final ProcessInstanceAttachmentService processInstanceAttachmentService;
    private final ProcessInstanceAttachmentSetService processInstanceAttachmentSetService;
    private final StorageService storageService;
    private final IdentityProviderRepository identityProviderRepository;
    private final ProcessVersionRepository processVersionRepository;
    private final JsonMapper jsonMapper;
    private final DataSize maxTotalSize;

    public OzgCloudSendActionNodeV1(HttpService httpService,
                                    PdfService pdfService,
                                    ElementDerivationService elementDerivationService,
                                    ElementDataTransformService elementDataTransformService,
                                    AuthoredInputValueService authoredInputValueService,
                                    FileUploadMultipartInputService fileUploadMultipartInputService,
                                    ProcessInstanceAttachmentService processInstanceAttachmentService,
                                    ProcessInstanceAttachmentSetService processInstanceAttachmentSetService,
                                    StorageService storageService,
                                    IdentityProviderRepository identityProviderRepository,
                                    ProcessVersionRepository processVersionRepository,
                                    JsonMapper jsonMapper,
                                    // The total limit of one upload also bounds the attachments of one transfer.
                                    @Value("${spring.servlet.multipart.max-request-size}") DataSize maxTotalSize) {
        this.httpService = httpService;
        this.pdfService = pdfService;
        this.elementDerivationService = elementDerivationService;
        this.elementDataTransformService = elementDataTransformService;
        this.authoredInputValueService = authoredInputValueService;
        this.fileUploadMultipartInputService = fileUploadMultipartInputService;
        this.processInstanceAttachmentService = processInstanceAttachmentService;
        this.processInstanceAttachmentSetService = processInstanceAttachmentSetService;
        this.storageService = storageService;
        this.identityProviderRepository = identityProviderRepository;
        this.processVersionRepository = processVersionRepository;
        this.jsonMapper = jsonMapper;
        this.maxTotalSize = maxTotalSize;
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
        return new ProcessNodeExecutionType[]{ProcessNodeExecutionType.Automatic};
    }

    @Nonnull
    @Override
    public String getName() {
        return "Datenübertragung an OZG-Cloud";
    }

    @Nonnull
    @Override
    public String getAbstract() {
        return "Überträgt ausgewählte Vorgangsdaten mit einem PDF und den zugehörigen Anlagen an die OZG-Cloud.";
    }

    @Nonnull
    @Override
    public String getDescription() {
        return """
                # Wofür verwenden Sie dieses Prozesselement?

                Übergeben Sie die Daten eines Vorgangs an die OZG-Cloud, damit die zuständige Stelle sie dort weiterbearbeiten kann.

                # Was richten Sie ein?

                - **„Adresse der OZG-Cloud (URL)“** ist die Adresse, unter der die OZG-Cloud Daten entgegennimmt. Sie können sie fest eingeben oder aus den Vorgangsdaten übernehmen.
                - **„Zuständige Stelle“** ist die „OrganisationsEinheitID“ aus der OZG-Cloud. Sie können sie fest eingeben oder aus den Vorgangsdaten übernehmen, zum Beispiel nach einer Zuständigkeitsprüfung.
                - **„Zu übertragende Daten“** legt mit einer UI-Definition fest, welche Angaben in welcher Gliederung gesendet werden. Der Datenschlüssel eines Feldes bestimmt den Wert aus den Vorgangsdaten. Sie können auch die UI-Struktur eines anderen Prozesselements übernehmen.
                - **„Weitere Anlagensätze“** sind optional. Ihre Anlagen werden zusätzlich zu den Dateien aus Anlagen-Feldern der UI-Definition gesendet.
                - **„Identität für das Postfach“** ist optional. Die OZG-Cloud erhält das Postfach dieser Identität für Rückmeldungen.
                - **„Antragstellende Person oder Organisation strukturiert übertragen“** ist optional. Schalten Sie die Option ein und wählen Sie aus, ob eine Privatperson oder eine Organisation den Antrag stellt. Ordnen Sie dann den angezeigten Feldern Werte aus dem Vorgang zu, zum Beispiel aus einem Formular oder aus einer Identität. Die OZG-Cloud zeigt diese Angaben als Daten der antragstellenden Person oder Organisation an.

                # Was passiert bei der Ausführung?

                Prosuna liest die Werte der Felder aus den Vorgangsdaten und erstellt daraus ein PDF. Die strukturierten Daten, das PDF und die Anlagen werden gemeinsam an die OZG-Cloud gesendet. Felder, die nach ihren Sichtbarkeitsregeln ausgeblendet sind, werden nicht übertragen. Nimmt die OZG-Cloud die Daten an, wird der Vorgang über den Ausgang „Daten übertragen“ fortgesetzt.

                # Welches Ergebnis steht danach bereit?

                Die übertragenen Daten, die Namen der übertragenen Dateien sowie Vorgangsnummer und Vorgangs-ID aus der OZG-Cloud stehen in den Elementdaten bereit. Mit der Vorgangsnummer finden Sie den Vorgang in der OZG-Cloud. Die Vorgangsdaten bleiben unverändert.

                Die Zusammenfassung im Vorgangsverlauf zeigt die Vorgangsnummer in der OZG-Cloud, die zuständige Stelle, die übertragenen Dateien und ob ein Postfach übermittelt wurde. Eine hinterlegte Kurzbeschreibung wird ebenfalls angezeigt.

                # Wie sieht ein Beispiel aus?

                Die Stadt Musterstadt nimmt Anzeigen zur Hundehaltung über ein Formular entgegen. Übernehmen Sie unter „Zu übertragende Daten“ die UI-Struktur des Formulars, wählen Sie die Identität der anzeigenden Person aus und ordnen Sie ihren Namen und ihre Anschrift zu. Die Fachabteilung erhält die Angaben, das PDF und die hochgeladenen Nachweise in der OZG-Cloud.

                # Was ist zu beachten?

                Es kann nur das Postfach einer Identität übertragen werden. Unterstützt werden Postfächer der BundID, der BayernID und des Servicekontos Schleswig-Holstein. Bei anderen Identitäten werden die Daten ohne Postfach übertragen. Der Vorgangsverlauf enthält dann einen Hinweis.

                Das PDF enthält nur die Felder aus „Zu übertragende Daten“. Zugeordnete Angaben zur antragstellenden Person oder Organisation erscheinen dort nur, wenn die UI-Definition sie ebenfalls enthält.

                Können in einem Prozess sowohl Privatpersonen als auch Organisationen einen Antrag stellen, verwenden Sie für jeden Fall ein eigenes Prozesselement, zum Beispiel nach dem Prozesselement „Bedingte Verzweigung“.

                Felder, die nur einen Monat oder ein Jahr erfassen, werden als erster Tag dieses Zeitraums übertragen, weil die OZG-Cloud nur vollständige Datumsangaben annimmt. Das PDF zeigt den ursprünglichen Wert.

                Übernehmen Sie die Adresse der OZG-Cloud nicht aus Angaben von Beteiligten. Diese könnten sonst bestimmen, wohin die Daten übertragen werden.

                Die Übertragung erfolgt ohne Anmeldung an der OZG-Cloud. Der Zugriff muss dort für Ihre Prosuna-Instanz freigegeben sein, zum Beispiel über ihre IP-Adresse.

                Lehnt die OZG-Cloud die Daten ab, ist sie nicht erreichbar oder fehlt eine Anlage oder der Name der antragstellenden Organisation, schlägt die Aufgabe fehl. Prüfen Sie nach einem Verbindungsfehler in der OZG-Cloud, ob die Daten bereits angekommen sind, bevor Sie die Aufgabe erneut ausführen. Sonst werden sie möglicherweise doppelt übertragen.

                Ein ausgewählter Anlagensatz muss im Vorgang vorhanden sein und mindestens eine Anlage enthalten. Für freiwillige Nachweise verwenden Sie stattdessen ein Anlagen-Feld in der UI-Definition.

                Sonderzeichen und Umlaute in Dateinamen werden bei der Übertragung durch Unterstriche ersetzt.
                """;
    }

    @Nonnull
    @Override
    public Class<OzgCloudSendActionNodeV1Config> getNodeConfigurationClass() {
        return OzgCloudSendActionNodeV1Config.class;
    }

    @Nonnull
    @Override
    @JsonIgnore
    public ConfigLayoutElement getConfigurationLayout(@Nonnull ProcessNodeDefinitionConfigurationLayoutContext context) throws ResponseException {
        ConfigLayoutElement layout;
        try {
            layout = ElementPOJOMapper.createFromPOJO(OzgCloudSendActionNodeV1Config.class);
        } catch (ElementDataConversionException e) {
            throw ResponseException.internalServerError(e, "Die Konfiguration des Prozesselements konnte nicht geladen werden.");
        }

        layout
                .findChild(OzgCloudSendActionNodeV1Config.DATA_DEFINITION_FIELD_ID, UiDefinitionInputElement.class)
                .ifPresent(element -> {
                    element.setElementType(ElementType.GroupLayout);
                    element.setDisplayContext(ElementDisplayContext.StaffFacing);
                });

        showWhenEquals(layout, OzgCloudSendActionNodeV1Config.APPLICANT_GROUP_ID,
                OzgCloudSendActionNodeV1Config.TRANSMIT_APPLICANT_FIELD_ID, true);
        layout
                .findChild(OzgCloudSendActionNodeV1Config.APPLICANT_TYPE_FIELD_ID, SelectInputElement.class)
                .ifPresent(element -> element.setOptions(List.of(
                        SelectInputElementOption.of(OzgCloudSendActionNodeV1Config.APPLICANT_TYPE_OPTION_PERSON, "Privatperson"),
                        SelectInputElementOption.of(OzgCloudSendActionNodeV1Config.APPLICANT_TYPE_OPTION_ORGANIZATION, "Organisation")
                )));

        var person = showWhenEquals(layout, OzgCloudSendActionNodeV1Config.APPLICANT_PERSON_GROUP_ID,
                OzgCloudSendActionNodeV1Config.APPLICANT_TYPE_FIELD_ID, OzgCloudSendActionNodeV1Config.APPLICANT_TYPE_OPTION_PERSON);
        addHeadline(person, "applicantPersonSalutation", "Angaben zur Privatperson", false);
        addHeadline(person, "applicantPersonEmail", "Kontaktdaten", true);
        addHeadline(person, "applicantPersonStreet", "Anschrift", true);

        var organization = showWhenEquals(layout, OzgCloudSendActionNodeV1Config.APPLICANT_ORGANIZATION_GROUP_ID,
                OzgCloudSendActionNodeV1Config.APPLICANT_TYPE_FIELD_ID, OzgCloudSendActionNodeV1Config.APPLICANT_TYPE_OPTION_ORGANIZATION);
        addHeadline(organization, "applicantOrganizationName", "Angaben zur Organisation", false);
        addHeadline(organization, "applicantOrganizationStreet", "Anschrift der Organisation", true);
        addHeadline(organization, "applicantOrganizationSalutation", "Kontaktperson der Organisation", true);

        return layout;
    }

    @Nonnull
    private static GroupLayoutElement showWhenEquals(@Nonnull ConfigLayoutElement layout,
                                                     @Nonnull String groupId,
                                                     @Nonnull String fieldId,
                                                     @Nonnull Object value) {
        var group = layout.findChild(groupId, GroupLayoutElement.class).orElseThrow();
        group.setVisibility(ElementVisibilityFunctions
                .of(NoCodeExpression.of(NoCodeEqualsOperator.OPERATOR_ID, NoCodeReference.of(fieldId), NoCodeStaticValue.of(value)))
                .recalculateReferencedIds());
        return group;
    }

    private static void addHeadline(@Nonnull GroupLayoutElement group,
                                    @Nonnull String firstFieldId,
                                    @Nonnull String content,
                                    boolean small) {
        var headline = new HeadlineContentElement().setContent(content).setSmall(small);
        headline.setId(firstFieldId + "_headline");
        var firstField = group.findChild(firstFieldId).orElseThrow();
        group.getChildren().add(group.getChildren().indexOf(firstField), headline);
    }

    @Nonnull
    @Override
    public AuthoredElementValues cleanConfigurationForExport(@Nonnull AuthoredElementValues configuration) {
        configuration.remove(OzgCloudSendActionNodeV1Config.ENDPOINT_FIELD_ID);
        configuration.remove(OzgCloudSendActionNodeV1Config.RESPONSIBLE_UNIT_ID_FIELD_ID);
        configuration.remove(OzgCloudSendActionNodeV1Config.IDENTITY_ID_FIELD_ID);
        return configuration;
    }

    @Nonnull
    @Override
    public List<ProcessNodePort> getPorts(@Nonnull OzgCloudSendActionNodeV1Config configuration) {
        return List.of(
                new ProcessNodePort(
                        PORT_NAME,
                        "Daten übertragen",
                        "Der Vorgang wird fortgesetzt, nachdem die OZG-Cloud die Daten angenommen hat."
                )
        );
    }

    @Nonnull
    @Override
    public List<ProcessNodeOutput> getOutputs() {
        return List.of(
                new ProcessNodeOutput(
                        OUTPUT_TRANSMITTED_DATA,
                        "Übertragene Daten",
                        "Die strukturierten Daten, wie sie an die OZG-Cloud gesendet wurden.",
                        "{ control: Record<string, unknown>; formData: Array<Record<string, unknown>>; }"
                ),
                new ProcessNodeOutput(
                        OUTPUT_FILE_NAMES,
                        "Übertragene Dateien",
                        "Die Namen der Dateien, die an die OZG-Cloud gesendet wurden.",
                        "Array<string>"
                ),
                new ProcessNodeOutput(
                        OUTPUT_CASE_NUMBER,
                        "Vorgangsnummer in der OZG-Cloud",
                        "Die Nummer, unter der der Vorgang in der OZG-Cloud angezeigt und gefunden wird. Leer, wenn die OZG-Cloud keine Nummer zurückgibt.",
                        "string | null"
                ),
                new ProcessNodeOutput(
                        OUTPUT_CASE_ID,
                        "Vorgangs-ID in der OZG-Cloud",
                        "Die technische ID des Vorgangs in der OZG-Cloud. Leer, wenn die OZG-Cloud keine ID zurückgibt.",
                        "string | null"
                )
        );
    }

    /** Offers only the UI definition. Its data keys belong to the elements that write them, because this one only reads them. */
    @Nonnull
    @Override
    public ProcessNodeDefinitionMetadata getMetadata(@Nonnull ProcessNodeEntity processNodeEntity,
                                                     @Nonnull OzgCloudSendActionNodeV1Config configuration,
                                                     @Nonnull ProcessNodeDefinitionMetadata previousMetadata) {
        if (configuration.dataDefinition == null || configuration.dataDefinition.getChildren().isEmpty()) {
            return previousMetadata;
        }
        return ProcessNodeDefinitionMetadata
                .reuse(previousMetadata)
                .addReusableUiDefinition("Zu übertragende Daten", null, configuration.dataDefinition, processNodeEntity,
                        ProcessNodeDefinitionMetadata.ReusableUiDefinitionKind.UiDefinition, OzgCloudSendActionNodeV1Config.DATA_DEFINITION_FIELD_ID);
    }

    @Nullable
    @Override
    public Map<String, List<String>> validateConfiguration(@Nonnull ProcessNodeConfigurationValidationContext<OzgCloudSendActionNodeV1Config> context) {
        var endpoint = StringUtils.toNullableTrimmedString(context.configuration().endpoint);
        // A missing address is already reported by the required field.
        return endpoint == null || parseEndpoint(endpoint) != null ? null : Map.of(
                OzgCloudSendActionNodeV1Config.ENDPOINT_FIELD_ID,
                List.of("Geben Sie eine vollständige Adresse ein, die mit https:// oder http:// beginnt.")
        );
    }

    @Nullable
    private static URI parseEndpoint(@Nullable String endpoint) {
        try {
            var uri = new URI(endpoint == null ? "" : endpoint.trim());
            var isHttp = "https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme());
            return isHttp && uri.getHost() != null ? uri : null;
        } catch (URISyntaxException e) {
            return null;
        }
    }

    @Override
    public ProcessNodeExecutionResult init(@Nonnull ProcessNodeExecutionInitContext<OzgCloudSendActionNodeV1Config> context) throws ProcessNodeExecutionException {
        var configuration = context.getConfigurationOfExecutingNode();
        var instance = context.getThisProcessInstance();
        var node = context.getThisNode();

        var endpoint = parseEndpoint(configuration.endpoint);
        if (endpoint == null) {
            throw new ProcessNodeExecutionExceptionInvalidConfiguration("Die Adresse der OZG-Cloud fehlt oder ist ungültig.");
        }
        var responsibleUnitId = StringUtils.toNullableTrimmedString(configuration.responsibleUnitId);
        if (responsibleUnitId == null) {
            throw new ProcessNodeExecutionExceptionMissingValue("Die zuständige Stelle für die OZG-Cloud fehlt.");
        }
        var definition = configuration.dataDefinition;
        if (definition == null) {
            throw new ProcessNodeExecutionExceptionInvalidConfiguration("Die UI-Definition der zu übertragenden Daten fehlt.");
        }

        var title = processVersionRepository
                .findById(ProcessVersionEntityId.of(node.getProcessId(), node.getProcessVersion()))
                .map(ProcessVersionEntity::getPublicTitle)
                .orElseThrow(() -> new ProcessNodeExecutionExceptionUnknown("Die Prozessversion wurde nicht gefunden."));

        // The payload and the PDF use the same derived data, so they cannot contradict each other.
        var document = createDocument(title, definition);
        var derivedData = derive(context, document);

        var pdfName = normalizeFileName(title + ".pdf");
        var control = new OZGCloudControlData(
                instance.getCaseNumber(),
                responsibleUnitId,
                List.of(),
                node.getProcessId().toString(),
                title,
                resolveServiceAccount(context, configuration.identityId),
                new OZGCloudControlData.Representations(pdfName)
        );
        var formData = new ArrayList<OZGCloudFormDataItem>();
        if (Boolean.TRUE.equals(configuration.transmitApplicant)) {
            formData.addAll(buildApplicant(configuration.applicant));
        }
        formData.addAll(new OZGCloudDataFormatService().buildFormData(definition, new AuthoredElementValues(), derivedData));
        var payload = new OZGCloudPayload(control, formData);

        var attachments = resolveAttachments(context, definition, derivedData);
        var totalSize = attachments.stream().mapToLong(OzgCloudSendActionNodeV1::getKnownSize).sum();
        requireWithinMaxTotalSize(totalSize);

        var fileNames = new ArrayList<String>();
        var body = new MultipartUtils.MultipartBodyPublisher()
                // OZG-Cloud expects this part without a file name.
                .addPart(PART_FORM_DATA, null, jsonMapper.writeValueAsBytes(payload));
        addFile(body, fileNames, PART_REPRESENTATION, pdfName, createPdf(context, document, title, derivedData));
        for (var attachment : attachments) {
            var content = loadAttachment(attachment);
            // A storage provider may not report the size of a file, or the file changed since it was indexed.
            totalSize += content.length - getKnownSize(attachment);
            requireWithinMaxTotalSize(totalSize);
            addFile(body, fileNames, PART_ATTACHMENT, normalizeFileName(attachment.getFileName()), content);
        }

        var ozgCloudCase = readCase(send(endpoint, body));

        var nodeData = new LinkedHashMap<String, Object>();
        nodeData.put(OUTPUT_TRANSMITTED_DATA, jsonMapper.convertValue(payload, Map.class));
        nodeData.put(OUTPUT_FILE_NAMES, fileNames);
        nodeData.put(OUTPUT_CASE_NUMBER, ozgCloudCase.path("vorgangNummer").asString(null));
        nodeData.put(OUTPUT_CASE_ID, ozgCloudCase.path("vorgangId").asString(null));

        return new ProcessNodeExecutionResultTaskCompleted()
                .setViaPort(PORT_NAME)
                .setProcessData(context.getCurrentProcessExecutionData().getProcessData())
                .setNodeData(nodeData);
    }

    @Nonnull
    private static FormLayoutElement createDocument(@Nonnull String title, @Nonnull GroupLayoutElement definition) {
        var step = new GenericStepElement()
                .setTitle("Übertragene Daten")
                .setChildren(List.of(definition));
        step.setId(NODE_KEY + "_step");

        var document = new FormLayoutElement()
                .setPublicTitle(title)
                .setChildren(List.of(step));
        document.setId(NODE_KEY + "_document");
        return document;
    }

    @Nonnull
    private DerivedRuntimeElementData derive(@Nonnull ProcessNodeExecutionInitContext<OzgCloudSendActionNodeV1Config> context,
                                             @Nonnull FormLayoutElement document) {
        var executionData = context.getCurrentProcessExecutionData();
        var values = authoredInputValueService.toLiteralAuthoredElementValues(
                document,
                elementDataTransformService.buildEffectiveValues(document, executionData.getProcessData())
        );
        // The data was validated where it was entered; the definition only selects and structures it here.
        var options = new ElementDerivationOptions()
                .setSkipErrorsForElementIds(List.of(ElementDerivationOptions.ALL_ELEMENTS));
        return elementDerivationService.derive(
                new ElementDerivationRequest(document, values, options, executionData),
                context.getThisProcessInstance().getIdentities(),
                new ElementDerivationLogger()
        );
    }

    @Nullable
    private OZGCloudServiceKontoData resolveServiceAccount(@Nonnull ProcessNodeExecutionInitContext<OzgCloudSendActionNodeV1Config> context,
                                                           @Nullable String identityId) {
        if (StringUtils.isNullOrEmpty(identityId)) {
            return null;
        }

        var identity = context.getThisProcessInstance().getIdentities().get(identityId);
        if (identity == null) {
            logMissingMailbox(context, "Die ausgewählte Identität ist in diesem Vorgang nicht vorhanden.");
            return null;
        }

        var providerType = identity.providerKey() == null ? null : identityProviderRepository
                .findById(identity.providerKey())
                .map(IdentityProviderEntity::getType)
                .orElse(null);

        var mailboxAttribute = switch (providerType) {
            case ShId -> SH_ID_MAILBOX_ATTRIBUTE;
            case BayernId, BundId -> POSTKORB_HANDLE_ATTRIBUTE;
            case null, default -> null;
        };
        if (mailboxAttribute == null) {
            logMissingMailbox(context, "Das Postfach der ausgewählten Identität wird für die OZG-Cloud nicht unterstützt.");
            return null;
        }

        var mailbox = StringUtils.toNullableTrimmedString(identity.attributes().get(mailboxAttribute));
        if (mailbox == null) {
            logMissingMailbox(context, "Die ausgewählte Identität enthält kein Postfach.");
            return null;
        }

        var trustLevel = toStorkLevel(identity.attributes().get(TRUST_LEVEL_ATTRIBUTE));
        return switch (providerType) {
            case BayernId -> serviceAccount(OZGCloudServiceKontoType.BAYERN_ID, trustLevel, mailbox, null);
            case BundId -> serviceAccount(OZGCloudServiceKontoType.BUND_ID, trustLevel, mailbox, BUND_ID_INBOX_PREFIX + mailbox);
            default -> shServiceAccount(trustLevel, mailbox);
        };
    }

    /** The service account of Schleswig-Holstein also gives access to mailboxes of other accounts. The prefix names them. */
    @Nonnull
    private static OZGCloudServiceKontoData shServiceAccount(@Nullable String trustLevel, @Nonnull String mailbox) {
        if (mailbox.startsWith(BUND_ID_INBOX_PREFIX)) {
            return serviceAccount(OZGCloudServiceKontoType.BUND_ID, trustLevel, mailbox.substring(BUND_ID_INBOX_PREFIX.length()), mailbox);
        }
        if (mailbox.startsWith(MUK_INBOX_PREFIX) || mailbox.startsWith(ELSTER_INBOX_PREFIX)) {
            return serviceAccount(OZGCloudServiceKontoType.MUK, trustLevel, null, mailbox);
        }
        return mailbox.contains("/")
                ? serviceAccount(OZGCloudServiceKontoType.OSI, trustLevel, null, mailbox)
                : serviceAccount(OZGCloudServiceKontoType.OSI, trustLevel, mailbox, null);
    }

    /** For BundID both identifiers are needed, because OZG-Cloud has two delivery services that each read another one. */
    @Nonnull
    private static OZGCloudServiceKontoData serviceAccount(@Nonnull OZGCloudServiceKontoType type,
                                                           @Nullable String trustLevel,
                                                           @Nullable String mailboxId,
                                                           @Nullable String inboxReference) {
        return new OZGCloudServiceKontoData(type, trustLevel, new OZGCloudPostfachAdresse(
                new OZGCloudPostfachAdresse.Identifier(mailboxId, inboxReference),
                OZGCloudPostfachAdresseType.Citizen
        ));
    }

    /** Translates the levels of the service account of Schleswig-Holstein. OZG-Cloud ignores all but the STORK levels. */
    @Nullable
    private static String toStorkLevel(@Nullable String trustLevel) {
        return switch (trustLevel == null ? "" : trustLevel.trim().toLowerCase(Locale.ROOT)) {
            case "" -> null;
            case "low" -> "STORK-QAA-Level-1";
            case "substantial" -> "STORK-QAA-Level-3";
            case "high" -> "STORK-QAA-Level-4";
            default -> trustLevel.trim();
        };
    }

    /**
     * OZG-Cloud recognizes the applicant by the fixed names of this section and its fields. The field „firmaName“ makes
     * it an organization: the address then belongs to the organization and the other fields to its contact person.
     */
    @Nonnull
    private static List<OZGCloudFormDataItem> buildApplicant(@Nonnull OzgCloudSendActionNodeV1Config.Applicant applicant) throws ProcessNodeExecutionException {
        var items = new ArrayList<OZGCloudFormDataItem>();
        if (OzgCloudSendActionNodeV1Config.APPLICANT_TYPE_OPTION_PERSON.equals(applicant.type)) {
            var person = applicant.person;
            addApplicantField(items, "anrede", "Anrede", person.salutation);
            addApplicantField(items, "vorname", "Vorname", person.firstName);
            addApplicantField(items, "nachname", "Nachname", person.lastName);
            addApplicantField(items, "geburtsname", "Geburtsname", person.birthName);
            addApplicantField(items, "geburtsdatum", "Geburtsdatum", person.birthDate);
            addApplicantField(items, "geburtsort", "Geburtsort", person.birthPlace);
            addApplicantField(items, "email", "E-Mail-Adresse", person.email);
            addApplicantField(items, "telefon", "Telefonnummer", person.phone);
            addApplicantField(items, "strasse", "Straße", person.street);
            addApplicantField(items, "hausnummer", "Hausnummer", person.houseNumber);
            addApplicantField(items, "plz", "Postleitzahl", person.postalCode);
            addApplicantField(items, "ort", "Ort", person.city);
            return items.isEmpty() ? List.of() : List.of(OZGCloudFormDataItem.section("antragsteller", "Antragstellende Person", items));
        }
        if (OzgCloudSendActionNodeV1Config.APPLICANT_TYPE_OPTION_ORGANIZATION.equals(applicant.type)) {
            var organization = applicant.organization;
            // Without the name, OZG-Cloud would show the contact person as a private applicant.
            if (StringUtils.toNullableTrimmedString(organization.name) == null) {
                throw new ProcessNodeExecutionExceptionMissingValue("Der Name der antragstellenden Organisation fehlt.");
            }
            addApplicantField(items, "firmaName", "Name der Organisation", organization.name);
            addApplicantField(items, "strasse", "Straße", organization.street);
            addApplicantField(items, "hausnummer", "Hausnummer", organization.houseNumber);
            addApplicantField(items, "plz", "Postleitzahl", organization.postalCode);
            addApplicantField(items, "ort", "Ort", organization.city);
            addApplicantField(items, "anrede", "Anrede", organization.salutation);
            addApplicantField(items, "vorname", "Vorname", organization.firstName);
            addApplicantField(items, "nachname", "Nachname", organization.lastName);
            addApplicantField(items, "email", "E-Mail-Adresse", organization.email);
            addApplicantField(items, "telefon", "Telefonnummer", organization.phone);
            return List.of(OZGCloudFormDataItem.section("antragsteller", "Antragstellende Organisation", items));
        }
        throw new ProcessNodeExecutionExceptionInvalidConfiguration("Es ist nicht ausgewählt, ob eine Privatperson oder eine Organisation den Antrag stellt.");
    }

    private static void addApplicantField(@Nonnull List<OZGCloudFormDataItem> items,
                                          @Nonnull String name,
                                          @Nonnull String label,
                                          @Nullable String rawValue) {
        var value = StringUtils.toNullableTrimmedString(rawValue);
        if (value == null) {
            return;
        }
        // Only complete ISO dates become a date. OZG-Cloud shows other birth dates, for example 23.01.1990, as entered.
        var birthDate = "geburtsdatum".equals(name) && DateInputElement._formatValue(value) instanceof LocalDate date ? date : null;
        items.add(birthDate == null
                ? OZGCloudFormDataItem.text(name, label, value)
                : new OZGCloudFormDataItem(name, label, null, null, birthDate.toString(), null, null));
    }

    private static void logMissingMailbox(@Nonnull ProcessNodeExecutionInitContext<OzgCloudSendActionNodeV1Config> context,
                                          @Nonnull String reason) {
        context.getLogger().logf(
                ProcessNodeExecutionLogLevel.Warn, false, true,
                "Kein Postfach für die OZG-Cloud",
                "%s Die Daten werden ohne Postfach übertragen.",
                reason
        );
    }

    @Nonnull
    private byte[] createPdf(@Nonnull ProcessNodeExecutionInitContext<OzgCloudSendActionNodeV1Config> context,
                             @Nonnull FormLayoutElement document,
                             @Nonnull String title,
                             @Nonnull DerivedRuntimeElementData derivedData) throws ProcessNodeExecutionException {
        var form = new PrintableFormPdfData()
                .setInternalTitle(title)
                .setPublicTitle(title)
                .setVersion(context.getThisNode().getProcessVersion())
                .setRootElement(document);
        try {
            return pdfService.generateSummary(form, derivedData, FormPdfScope.Staff, context.getThisProcessInstance(), context.getThisNode());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ProcessNodeExecutionExceptionUnknown(e, "Die Erstellung des PDFs für die OZG-Cloud wurde unterbrochen.");
        } catch (IOException | URISyntaxException | ResponseException e) {
            throw new ProcessNodeExecutionExceptionUnknown(e, "Das PDF für die OZG-Cloud konnte nicht erstellt werden.");
        }
    }

    /** Returns the files of visible upload fields and of the selected attachment sets, each attachment once. */
    @Nonnull
    private Collection<ProcessInstanceAttachmentEntity> resolveAttachments(@Nonnull ProcessNodeExecutionInitContext<OzgCloudSendActionNodeV1Config> context,
                                                                           @Nonnull GroupLayoutElement definition,
                                                                           @Nonnull DerivedRuntimeElementData derivedData) throws ProcessNodeExecutionException {
        var instanceId = context.getThisProcessInstance().getId();
        var attachments = new LinkedHashMap<UUID, ProcessInstanceAttachmentEntity>();

        var referencedKeys = fileUploadMultipartInputService.findReferencedAttachmentKeys(
                definition,
                authoredInputValueService.toLiteralAuthoredElementValues(definition, derivedData.getEffectiveValues())
        );
        for (var key : referencedKeys) {
            attachments.put(key, retrieveAttachment(instanceId, key));
        }

        var dataKeys = context.getConfigurationOfExecutingNode().attachmentSetDataKeys;
        for (var dataKey : dataKeys == null ? List.<String>of() : dataKeys) {
            var setAttachments = processInstanceAttachmentSetService
                    .findAllByProcessInstanceIdAndDataKey(instanceId, dataKey)
                    .stream()
                    .flatMap(set -> processInstanceAttachmentService.findAllByAttachmentSetId(set.getId()).stream())
                    .toList();
            if (setAttachments.isEmpty()) {
                throw new ProcessNodeExecutionExceptionMissingValue(
                        "Der Anlagensatz mit dem Datenschlüssel %s fehlt im Vorgang oder enthält keine Anlagen.",
                        StringUtils.quote(dataKey)
                );
            }
            setAttachments.forEach(attachment -> attachments.put(attachment.getKey(), attachment));
        }

        return attachments.values();
    }

    @Nonnull
    private ProcessInstanceAttachmentEntity retrieveAttachment(@Nonnull Long instanceId, @Nonnull UUID key) throws ProcessNodeExecutionException {
        try {
            var attachment = processInstanceAttachmentService
                    .retrieve(key)
                    // Process data can contain any key, so a key alone must not give access to files of other instances.
                    .filter(candidate -> instanceId.equals(candidate.getProcessInstanceId()))
                    .orElseThrow(() -> new ProcessNodeExecutionExceptionMissingValue(
                            "Eine Datei aus den zu übertragenden Daten wurde im Vorgang nicht gefunden."
                    ));
            // Replaced files are kept for traceability only. Attachment sets leave them out as well.
            if (attachment.getRemovedAt() != null) {
                throw new ProcessNodeExecutionExceptionMissingValue(
                        "Die Datei %s aus den zu übertragenden Daten wurde im Vorgang ersetzt oder entfernt. Es wurden keine Daten übertragen.",
                        StringUtils.quote(attachment.getFileName())
                );
            }
            return attachment;
        } catch (ResponseException e) {
            throw new ProcessNodeExecutionExceptionUnknown(e, "Eine Datei aus den zu übertragenden Daten konnte nicht geladen werden.");
        }
    }

    private static long getKnownSize(@Nonnull ProcessInstanceAttachmentEntity attachment) {
        return Objects.requireNonNullElse(attachment.getSizeInBytes(), 0L);
    }

    /**
     * All attachments are held in memory until the request is sent. Only they count, so that a transfer never rejects
     * the files of a single accepted upload. A negative limit means unlimited, as for uploads.
     */
    private void requireWithinMaxTotalSize(long totalSize) throws ProcessNodeExecutionException {
        if (!maxTotalSize.isNegative() && totalSize > maxTotalSize.toBytes()) {
            throw new ProcessNodeExecutionExceptionIO(
                    "Die Dateien sind für die Übertragung an die OZG-Cloud zu groß. Es wurden keine Daten übertragen. "
                            + StorageService.describeUploadLimits(0, StorageService.toMegabytes(maxTotalSize))
            );
        }
    }

    @Nonnull
    private byte[] loadAttachment(@Nonnull ProcessInstanceAttachmentEntity attachment) throws ProcessNodeExecutionException {
        try (var content = storageService.getDocumentContent(attachment.getStorageProviderId(), attachment.getStoragePathFromRoot())) {
            return content.readAllBytes();
        } catch (IOException | ResponseException e) {
            throw new ProcessNodeExecutionExceptionUnknown(
                    e,
                    "Die Anlage %s konnte für die Übertragung an die OZG-Cloud nicht geladen werden.",
                    StringUtils.quote(attachment.getFileName())
            );
        }
    }

    private static void addFile(@Nonnull MultipartUtils.MultipartBodyPublisher body,
                                @Nonnull List<String> fileNames,
                                @Nonnull String partName,
                                @Nonnull String fileName,
                                @Nonnull byte[] content) {
        body.addPart(partName, fileName, content);
        fileNames.add(fileName);
    }

    /** Replaces special characters like version 4.6 did, because OZG-Cloud is known to accept these names. */
    @Nonnull
    private static String normalizeFileName(@Nonnull String fileName) {
        var extensionStart = fileName.lastIndexOf('.');
        return extensionStart < 0
                ? fileName.replaceAll("\\W+", "_")
                : fileName.substring(0, extensionStart).replaceAll("\\W+", "_") + fileName.substring(extensionStart);
    }

    /** The interface documentation does not describe the answer. The data has arrived, so an unknown answer is no error. */
    @Nonnull
    private JsonNode readCase(@Nullable byte[] responseBody) {
        try {
            return jsonMapper.readTree(responseBody == null ? new byte[0] : responseBody).path("vorgang");
        } catch (JacksonException e) {
            return MissingNode.getInstance();
        }
    }

    @Nullable
    private byte[] send(@Nonnull URI endpoint, @Nonnull MultipartUtils.MultipartBodyPublisher body) throws ProcessNodeExecutionException {
        ResponseEntity<byte[]> response;
        try {
            response = httpService.request(
                    HttpMethod.POST,
                    endpoint,
                    body,
                    HttpServiceHeaders.create().withContentType(HttpServiceHeaders.MULTIPART_FORM_DATA)
            );
        } catch (HttpConnectionException e) {
            throw new ProcessNodeExecutionExceptionIO(
                    e,
                    "%s",
                    "Die Verbindung zur OZG-Cloud ist fehlgeschlagen. Prüfen Sie dort, ob die Daten bereits angekommen sind, bevor Sie die Aufgabe erneut ausführen."
            );
        }

        var responseBody = response.getBody();
        var responseText = responseBody == null ? "" : new String(responseBody, StandardCharsets.UTF_8);
        if (!response.getStatusCode().is2xxSuccessful()) {
            throw new ProcessNodeExecutionExceptionIO(
                    new ExternalServiceResponseException(responseText),
                    "Die OZG-Cloud hat die Daten nicht angenommen und mit dem Statuscode %d geantwortet.",
                    response.getStatusCode().value()
            );
        }
        if (isWebPage(response.getHeaders().getFirst(HttpHeaders.CONTENT_TYPE), responseText)) {
            throw new ProcessNodeExecutionExceptionIO(
                    new ExternalServiceResponseException(responseText),
                    "%s",
                    "Die Adresse der OZG-Cloud hat mit einer Webseite geantwortet und die Daten nicht bestätigt. Prüfen Sie die Adresse und ob die Daten in der OZG-Cloud angekommen sind, bevor Sie die Aufgabe erneut ausführen."
            );
        }
        return responseBody;
    }

    /** A wrong address or a redirect to a login page can answer with status 200, although no adapter received the data. */
    private static boolean isWebPage(@Nullable String contentType, @Nonnull String responseText) {
        var text = responseText.replaceFirst("^[\\s\\uFEFF]+", "").toLowerCase(Locale.ROOT);
        var containsPage = text.startsWith("<") && (text.contains("<!doctype html") || text.contains("<html"));
        var declaresPage = contentType != null && contentType.toLowerCase(Locale.ROOT).contains("html");
        // The documentation leaves the answer open, so an empty answer and JSON are accepted with any content type.
        return containsPage || declaresPage && !text.isEmpty() && !text.startsWith("{");
    }

    @Nonnull
    @Override
    public String generateExecutionSummary(@Nonnull ProcessNodeExecutionSummaryContext<OzgCloudSendActionNodeV1Config> context) {
        var summary = new ExecutionSummaryMarkdown(context);
        var control = map(map(summary.data(OUTPUT_TRANSMITTED_DATA)).get("control"));
        var hasMailbox = map(control.get("serviceKonto")).get("postfachAddress") != null;
        return "Die Daten wurden erfolgreich an die OZG-Cloud übertragen."
                + detail("Vorgangsnummer in der OZG-Cloud", summary.data(OUTPUT_CASE_NUMBER))
                + detail("Zuständige Stelle", control.get("zustaendigeStelle"))
                + detail("Postfach", hasMailbox ? "Übermittelt" : "Nicht übermittelt")
                + detail("Übertragene Dateien", String.join(", ", list(summary.data(OUTPUT_FILE_NAMES)).stream().map(String::valueOf).toList()))
                + detail("Kurzbeschreibung", context.thisNode().getDescription());
    }
}
