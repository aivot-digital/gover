package de.aivot.prosuna.backend.plugins.core.v1.nodes.actions;

import de.aivot.prosuna.backend.asset.repositories.AssetRepository;
import de.aivot.prosuna.backend.av.services.AVService;
import de.aivot.prosuna.backend.core.exceptions.HttpConnectionException;
import de.aivot.prosuna.backend.core.jackson.JsonMapperTestUtils;
import de.aivot.prosuna.backend.core.services.HttpService;
import de.aivot.prosuna.backend.elements.enums.InputModeEvaluationContext;
import de.aivot.prosuna.backend.elements.enums.InputVariableSource;
import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.DerivedRuntimeElementData;
import de.aivot.prosuna.backend.elements.models.ElementDerivationOptions;
import de.aivot.prosuna.backend.elements.models.ElementDerivationRequest;
import de.aivot.prosuna.backend.elements.models.elements.BaseElement;
import de.aivot.prosuna.backend.elements.models.elements.BaseInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.content.HeadlineContentElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.FileUploadInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.TextInputElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.ConfigLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.GroupLayoutElement;
import de.aivot.prosuna.backend.elements.models.input.InputVariableReference;
import de.aivot.prosuna.backend.elements.models.input.VariableAuthoredInputValue;
import de.aivot.prosuna.backend.elements.services.AssetSelectionValidationService;
import de.aivot.prosuna.backend.elements.services.AuthoredInputValueService;
import de.aivot.prosuna.backend.elements.services.CodeListElementOptionsService;
import de.aivot.prosuna.backend.elements.services.ElementDerivationLogger;
import de.aivot.prosuna.backend.elements.services.ElementDerivationService;
import de.aivot.prosuna.backend.elements.services.InputVariableResolver;
import de.aivot.prosuna.backend.elements.utils.ElementPOJOMapper;
import de.aivot.prosuna.backend.identity.entities.IdentityProviderEntity;
import de.aivot.prosuna.backend.identity.enums.IdentityProviderType;
import de.aivot.prosuna.backend.identity.enums.IdentityType;
import de.aivot.prosuna.backend.identity.models.IdentityData;
import de.aivot.prosuna.backend.identity.models.IdentityDataMap;
import de.aivot.prosuna.backend.identity.repositories.IdentityProviderRepository;
import de.aivot.prosuna.backend.javascript.services.JavascriptEngineFactoryService;
import de.aivot.prosuna.backend.nocode.services.NoCodeEvaluationService;
import de.aivot.prosuna.backend.pdf.enums.FormPdfScope;
import de.aivot.prosuna.backend.pdf.models.PrintableFormPdfData;
import de.aivot.prosuna.backend.plugins.core.v1.operators.CommonOperatorsV1;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceAttachmentEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceAttachmentSetEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceTaskEntity;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.process.entities.ProcessVersionEntity;
import de.aivot.prosuna.backend.process.entities.ProcessVersionEntityId;
import de.aivot.prosuna.backend.process.enums.ProcessNodeConfigurationValidationPhase;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionException;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionIO;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionInvalidConfiguration;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionMissingValue;
import de.aivot.prosuna.backend.process.models.ProcessExecutionData;
import de.aivot.prosuna.backend.process.models.ProcessNodeDefinitionMetadata;
import de.aivot.prosuna.backend.process.models.ProcessNodeExecutionLogger;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskCompleted;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeConfigurationValidationContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionInitContext;
import de.aivot.prosuna.backend.process.repositories.ProcessVersionRepository;
import de.aivot.prosuna.backend.process.services.FileUploadMultipartInputService;
import de.aivot.prosuna.backend.process.services.ProcessInstanceAttachmentService;
import de.aivot.prosuna.backend.process.services.ProcessInstanceAttachmentSetService;
import de.aivot.prosuna.backend.services.PdfService;
import de.aivot.prosuna.backend.services.pdf.PdfElementsGenerator;
import de.aivot.prosuna.backend.storage.services.StorageService;
import de.aivot.prosuna.backend.submission.services.ElementDataTransformService;
import de.aivot.prosuna.backend.utils.MultipartUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.util.MultiValueMap;
import org.springframework.util.unit.DataSize;
import tools.jackson.databind.json.JsonMapper;

import java.io.ByteArrayInputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OzgCloudSendActionNodeV1Test {
    private static final String ENDPOINT = "https://ozg-cloud.example.org/antrag";
    private static final UUID PROVIDER_KEY = UUID.randomUUID();
    private static final UUID UPLOAD_KEY = UUID.randomUUID();

    private final JsonMapper jsonMapper = JsonMapperTestUtils.createMapper();
    private final HttpService httpService = mock(HttpService.class);
    private final PdfService pdfService = mock(PdfService.class);
    private final ProcessInstanceAttachmentService attachmentService = mock(ProcessInstanceAttachmentService.class);
    private final ProcessInstanceAttachmentSetService attachmentSetService = mock(ProcessInstanceAttachmentSetService.class);
    private final StorageService storageService = mock(StorageService.class);
    private final IdentityProviderRepository identityProviderRepository = mock(IdentityProviderRepository.class);
    private final ProcessVersionRepository processVersionRepository = mock(ProcessVersionRepository.class);
    private final ProcessNodeExecutionLogger logger = mock(ProcessNodeExecutionLogger.class);
    private final ProcessInstanceEntity instance = new ProcessInstanceEntity()
            .setId(1L)
            .setCaseNumber("2026-0042")
            .setAccessKey("access-key")
            .setIdentities(new IdentityDataMap());
    private final OzgCloudSendActionNodeV1Config configuration = new OzgCloudSendActionNodeV1Config();
    private ElementDerivationService elementDerivationService;
    private OzgCloudSendActionNodeV1 node;

    @BeforeEach
    void setUp() throws Exception {
        var authoredInputValueService = new AuthoredInputValueService(jsonMapper);
        elementDerivationService = new ElementDerivationService(
                new JavascriptEngineFactoryService(List.of()),
                new NoCodeEvaluationService(List.of(new CommonOperatorsV1(null, null, null))),
                new ElementDataTransformService(),
                new CodeListElementOptionsService(null, null),
                authoredInputValueService,
                new InputVariableResolver(),
                new AssetSelectionValidationService(mock(AssetRepository.class))
        );
        node = createNode(DataSize.ofMegabytes(1));

        configuration.endpoint = ENDPOINT;
        configuration.responsibleUnitId = "unit-7";
        configuration.dataDefinition = definition();

        when(processVersionRepository.findById(ProcessVersionEntityId.of(42, 7)))
                .thenReturn(Optional.of(new ProcessVersionEntity().setPublicTitle("Hund anmelden")));
        when(pdfService.generateSummary(any(), any(), any(), any(), any())).thenReturn(new byte[]{1});
        when(attachmentService.retrieve(UPLOAD_KEY)).thenReturn(Optional.of(attachment(UPLOAD_KEY, 1L, "Nachweis für Müller.pdf")));
        when(storageService.getDocumentContent(any(), any())).thenAnswer(ignored -> new ByteArrayInputStream(new byte[]{2}));
        respondWith(202);
    }

    @Test
    void sendsTheDataOfTheDefinitionWithPdfAndFiles() throws Exception {
        var setAttachmentKey = UUID.randomUUID();
        configuration.attachmentSetDataKeys = List.of("bescheid");
        when(attachmentSetService.findAllByProcessInstanceIdAndDataKey(1L, "bescheid"))
                .thenReturn(List.of(new ProcessInstanceAttachmentSetEntity().setId(5)));
        // The upload is part of the set as well and must be sent once only.
        when(attachmentService.findAllByAttachmentSetId(5)).thenReturn(List.of(
                attachment(UPLOAD_KEY, 1L, "Nachweis für Müller.pdf"),
                attachment(setAttachmentKey, 1L, "Bescheid")
        ));

        var result = assertInstanceOf(ProcessNodeExecutionResultTaskCompleted.class, node.init(context()));

        var parts = sentParts();
        var formDataPart = (ByteArrayResource) parts.getFirst("formData");
        assertNull(formDataPart.getFilename());
        var payload = jsonMapper.readValue(formDataPart.getByteArray(), Map.class);
        assertEquals(Map.of(
                "control", Map.of(
                        "transactionId", "2026-0042",
                        "zustaendigeStelle", "unit-7",
                        "leikaIds", List.of(),
                        "formId", "42",
                        "name", "Hund anmelden",
                        "representations", Map.of("formDataPdf", "Hund_anmelden.pdf")
                ),
                "formData", List.of(
                        Map.of("name", "field-name", "label", "Name", "stringValue", "Bello"),
                        ((List<?>) payload.get("formData")).get(1)
                )
        ), payload);
        assertFalse(new String(formDataPart.getByteArray(), StandardCharsets.UTF_8).contains("access-key"));

        assertEquals("Hund_anmelden.pdf", ((ByteArrayResource) parts.getFirst("representation")).getFilename());
        assertEquals(
                List.of("Nachweis_f_r_M_ller.pdf", "Bescheid"),
                parts.get("attachment").stream().map(part -> ((ByteArrayResource) part).getFilename()).toList()
        );
        assertFalse(new String(formDataPart.getByteArray(), StandardCharsets.UTF_8).contains("Nicht Teil der Definition"));

        assertEquals("output", result.getViaPort());
        assertEquals(processData(), result.getProcessData());
        assertEquals(payload, result.getNodeData().get("transmittedData"));
        assertEquals(
                List.of("Hund_anmelden.pdf", "Nachweis_f_r_M_ller.pdf", "Bescheid"),
                result.getNodeData().get("fileNames")
        );
    }

    @Test
    void printsTheTransmittedValues() throws Exception {
        node.init(context());

        var form = ArgumentCaptor.forClass(PrintableFormPdfData.class);
        var derivedData = ArgumentCaptor.forClass(DerivedRuntimeElementData.class);
        verify(pdfService).generateSummary(form.capture(), derivedData.capture(), eq(FormPdfScope.Staff), eq(instance), any());

        var steps = PdfElementsGenerator.generatePdfElements(form.getValue().getRootElement(), derivedData.getValue(), false, false);
        assertEquals(1, steps.size());
        assertTrue(steps.toString().contains("Bello"), steps.toString());
    }

    @ParameterizedTest
    @CsvSource({
            // provider, attribute, stored mailbox, expected type, expected postfachId, expected inboxReference
            "BayernId, legacy_postkorb_handle, handle-1, BAYERN_ID, handle-1,",
            "BundId, legacy_postkorb_handle, handle-1, BUND_ID, handle-1, de-b1//handle-1",
            "ShId, dataport_inbox_id, sh/sh/inbox-1, OSI, , sh/sh/inbox-1",
            "ShId, dataport_inbox_id, inbox-1, OSI, inbox-1,",
            "ShId, dataport_inbox_id, de-b1//handle-1, BUND_ID, handle-1, de-b1//handle-1",
            "ShId, dataport_inbox_id, de-b2//account-1, MUK, , de-b2//account-1",
            "ShId, dataport_inbox_id, de-o2//account-1, MUK, , de-o2//account-1",
    })
    void sendsTheMailboxOfTheSelectedIdentity(IdentityProviderType providerType, String attribute, String mailbox,
                                              String expectedType, String expectedMailboxId, String expectedInboxReference) throws Exception {
        selectIdentity(providerType, Map.of(attribute, mailbox, "trust_level_authentication", "STORK-QAA-Level-3"));
        var expectedIdentifier = new HashMap<String, String>();
        // OZG-Cloud rejects null values, so an unknown identifier must be missing.
        if (expectedMailboxId != null) expectedIdentifier.put("postfachId", expectedMailboxId);
        if (expectedInboxReference != null) expectedIdentifier.put("inboxReference", expectedInboxReference);

        node.init(context());

        assertEquals(Map.of(
                "type", expectedType,
                "trustLevel", "STORK-QAA-Level-3",
                "postfachAddress", Map.of("identifier", expectedIdentifier, "type", "Citizen")
        ), sentControl().get("serviceKonto"));
        verifyMissingMailboxIsLogged(false);
    }

    @ParameterizedTest
    @CsvSource({
            "Low, STORK-QAA-Level-1",
            "Substantial, STORK-QAA-Level-3",
            "high, STORK-QAA-Level-4",
            "STORK-QAA-Level-2, STORK-QAA-Level-2",
            ",",
    })
    void sendsTheTrustLevelAsStorkLevel(String trustLevel, String expected) throws Exception {
        var attributes = new HashMap<>(Map.of("dataport_inbox_id", "sh/sh/inbox-1"));
        if (trustLevel != null) attributes.put("trust_level_authentication", trustLevel);
        selectIdentity(IdentityProviderType.ShId, attributes);

        node.init(context());

        var serviceAccount = (Map<?, ?>) sentControl().get("serviceKonto");
        assertEquals(expected, serviceAccount.get("trustLevel"));
        assertEquals(expected != null, serviceAccount.containsKey("trustLevel"));
    }

    @ParameterizedTest
    @EnumSource(value = IdentityProviderType.class, names = {"MUK", "Custom"})
    void sendsTheDataWithoutAnUnsupportedMailbox(IdentityProviderType providerType) throws Exception {
        selectIdentity(providerType, Map.of("legacy_postkorb_handle", "mailbox-1"));

        node.init(context());

        assertFalse(sentControl().containsKey("serviceKonto"));
        verifyMissingMailboxIsLogged(true);
    }

    @Test
    void sendsTheDataWithoutAMailboxIfTheIdentityIsMissing() throws Exception {
        configuration.identityId = "customer";

        node.init(context());

        assertFalse(sentControl().containsKey("serviceKonto"));
        verifyMissingMailboxIsLogged(true);
    }

    @Test
    void sendsNoServiceAccountForAnIdentityWithoutMailbox() throws Exception {
        selectIdentity(IdentityProviderType.ShId, Map.of("dataport_inbox_id", " "));

        node.init(context());

        assertFalse(sentControl().containsKey("serviceKonto"));
        verifyMissingMailboxIsLogged(true);
    }

    @Test
    void sendsAPrivatePersonUnderTheNamesOfOzgCloud() throws Exception {
        selectApplicant("person");
        configuration.applicant.person.firstName = "Maxine";
        configuration.applicant.person.lastName = " ";
        configuration.applicant.person.birthDate = "1990-01-23";
        configuration.applicant.organization.name = "Nicht ausgewählt";

        node.init(context());

        var formData = (List<?>) sentPayload().get("formData");
        assertEquals(Map.of(
                "name", "antragsteller",
                "label", "Antragstellende Person",
                "formItems", List.of(
                        Map.of("name", "vorname", "label", "Vorname", "stringValue", "Maxine"),
                        Map.of("name", "geburtsdatum", "label", "Geburtsdatum", "dateValue", "1990-01-23")
                )
        ), formData.getFirst());
        assertEquals("field-name", ((Map<?, ?>) formData.get(1)).get("name"));
    }

    @Test
    void sendsAnOrganizationWithItsContactPerson() throws Exception {
        selectApplicant("organization");
        configuration.applicant.organization.name = "Muster GmbH";
        configuration.applicant.organization.city = "Musterstadt";
        configuration.applicant.organization.lastName = "Mustermann";
        configuration.applicant.person.birthDate = "1990-01-23";

        node.init(context());

        assertEquals(Map.of(
                "name", "antragsteller",
                "label", "Antragstellende Organisation",
                "formItems", List.of(
                        Map.of("name", "firmaName", "label", "Name der Organisation", "stringValue", "Muster GmbH"),
                        Map.of("name", "ort", "label", "Ort", "stringValue", "Musterstadt"),
                        Map.of("name", "nachname", "label", "Nachname", "stringValue", "Mustermann")
                )
        ), ((List<?>) sentPayload().get("formData")).getFirst());
    }

    @Test
    void sendsNothingIfTheNameOfTheOrganizationIsMissing() throws Exception {
        selectApplicant("organization");
        configuration.applicant.organization.lastName = "Mustermann";

        assertThrows(ProcessNodeExecutionExceptionMissingValue.class, () -> node.init(context()));

        verify(httpService, never()).request(any(), any(), any(MultipartUtils.MultipartBodyPublisher.class), any());
    }

    @Test
    void sendsNothingIfTheTypeOfTheApplicantIsMissing() throws Exception {
        selectApplicant(null);

        assertThrows(ProcessNodeExecutionExceptionInvalidConfiguration.class, () -> node.init(context()));

        verify(httpService, never()).request(any(), any(), any(MultipartUtils.MultipartBodyPublisher.class), any());
    }

    @ParameterizedTest
    @CsvSource({
            // switch, type, visible groups, missing type is reported
            "true, person, applicant applicantPerson, false",
            "true, organization, applicant applicantOrganization, false",
            "true, , applicant, true",
            "false, person, '', false",
            ", , '', false",
    })
    void showsOnlyTheFieldsOfTheSelectedApplicant(Boolean transmitApplicant, String type, String visibleGroups, boolean typeMissing) throws Exception {
        var values = new AuthoredElementValues()
                .putLiteral("applicantPersonFirstName", "Maxine")
                .putLiteral("applicantOrganizationName", "Muster GmbH");
        if (transmitApplicant != null) values.putLiteral("transmitApplicant", transmitApplicant);
        if (type != null) values.putLiteral("applicantType", type);

        var derivedData = elementDerivationService.derive(
                new ElementDerivationRequest(node.getConfigurationLayout(null), values, new ElementDerivationOptions(), new ProcessExecutionData()),
                new IdentityDataMap(),
                new ElementDerivationLogger()
        );

        var states = derivedData.getElementStates();
        assertEquals(visibleGroups, Stream.of("applicant", "applicantPerson", "applicantOrganization")
                .filter(id -> states.get(id).getVisible())
                .collect(Collectors.joining(" ")));
        assertEquals(typeMissing, states.get("applicantType").getError() != null);
        // Values of hidden fields must not reach the execution.
        var applicant = ElementPOJOMapper.mapToPOJO(derivedData.getEffectiveValues(), OzgCloudSendActionNodeV1Config.class).applicant;
        assertEquals(visibleGroups.contains("applicantPerson") ? "Maxine" : null, applicant.person.firstName);
        assertEquals(visibleGroups.contains("applicantOrganization") ? "Muster GmbH" : null, applicant.organization.name);
    }

    @Test
    void offersItsDefinitionAsASourceWithoutClaimingTheDataKeys() {
        var origin = new ProcessNodeEntity().setId(3).setDataKey("ozgCloud");

        var metadata = node.getMetadata(origin, configuration, ProcessNodeDefinitionMetadata.empty());

        var offered = metadata.reusableUiDefinitions().getFirst();
        assertSame(configuration.dataDefinition, offered.uiDefinition());
        assertEquals("dataDefinition", offered.fieldId());
        assertTrue(metadata.forwardedProcessDataKeys().isEmpty());
        configuration.dataDefinition = null;
        assertTrue(node.getMetadata(origin, configuration, ProcessNodeDefinitionMetadata.empty()).reusableUiDefinitions().isEmpty());
    }

    @Test
    void showsTheSettingsInTheAgreedOrder() throws Exception {
        assertEquals(
                List.of("endpoint", "responsibleUnitId", "dataDefinition", "attachmentSetDataKeys", "identityId", "transmitApplicant", "applicant"),
                node.getConfigurationLayout(null).getChildren().stream().map(BaseElement::getId).toList()
        );
    }

    @Test
    void labelsTheFieldsOfBothApplicantTypes() throws Exception {
        var layout = node.getConfigurationLayout(null);

        assertEquals(List.of("# Angaben zur Privatperson", "Anrede", "Vorname", "Nachname", "Geburtsname", "Geburtsdatum", "Geburtsort",
                "# Kontaktdaten", "E-Mail-Adresse", "Telefonnummer",
                "# Anschrift", "Straße", "Hausnummer", "Postleitzahl", "Ort"), labels(layout, "applicantPerson"));
        assertEquals(List.of("# Angaben zur Organisation", "Name der Organisation",
                "# Anschrift der Organisation", "Straße", "Hausnummer", "Postleitzahl", "Ort",
                "# Kontaktperson der Organisation", "Anrede", "Vorname", "Nachname", "E-Mail-Adresse", "Telefonnummer"), labels(layout, "applicantOrganization"));
    }

    @Test
    void sendsNoApplicantIfTheSwitchIsOff() throws Exception {
        selectApplicant("person");
        configuration.transmitApplicant = false;
        configuration.applicant.person.firstName = "Maxine";

        node.init(context());

        assertEquals("field-name", ((Map<?, ?>) ((List<?>) sentPayload().get("formData")).getFirst()).get("name"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"23.01.1990", "1990-01", "1990-00-00"})
    void sendsOtherBirthDatesAsText(String birthDate) throws Exception {
        selectApplicant("person");
        configuration.applicant.person.birthDate = birthDate;

        node.init(context());

        var applicant = (Map<?, ?>) ((List<?>) sentPayload().get("formData")).getFirst();
        assertEquals(List.of(Map.of("name", "geburtsdatum", "label", "Geburtsdatum", "stringValue", birthDate)), applicant.get("formItems"));
    }

    @Test
    void doesNotSendFilesOfOtherInstances() throws Exception {
        when(attachmentService.retrieve(UPLOAD_KEY)).thenReturn(Optional.of(attachment(UPLOAD_KEY, 2L, "Fremd.pdf")));

        assertThrows(ProcessNodeExecutionExceptionMissingValue.class, () -> node.init(context()));

        verify(httpService, never()).request(any(), any(), any(MultipartUtils.MultipartBodyPublisher.class), any());
        verify(storageService, never()).getDocumentContent(any(), any());
    }

    @Test
    void doesNotSendReplacedFiles() throws Exception {
        when(attachmentService.retrieve(UPLOAD_KEY)).thenReturn(Optional.of(
                attachment(UPLOAD_KEY, 1L, "Nachweis.pdf").setRetained(true).setRemovedAt(Instant.now())
        ));

        var exception = assertThrows(ProcessNodeExecutionExceptionMissingValue.class, () -> node.init(context()));

        assertTrue(exception.getMessage().contains("„Nachweis.pdf“"), exception.getMessage());
        verify(httpService, never()).request(any(), any(), any(MultipartUtils.MultipartBodyPublisher.class), any());
        verify(storageService, never()).getDocumentContent(any(), any());
    }

    @Test
    void loadsNoFileIfTheAttachmentsAreTooLarge() throws Exception {
        var setAttachmentKey = UUID.randomUUID();
        configuration.attachmentSetDataKeys = List.of("bescheid");
        when(attachmentSetService.findAllByProcessInstanceIdAndDataKey(1L, "bescheid"))
                .thenReturn(List.of(new ProcessInstanceAttachmentSetEntity().setId(5)));
        var upload = attachment(UPLOAD_KEY, 1L, "Nachweis.pdf");
        var setAttachment = attachment(setAttachmentKey, 1L, "Bescheid.pdf");
        when(attachmentService.retrieve(UPLOAD_KEY)).thenReturn(Optional.of(upload));
        when(attachmentService.findAllByAttachmentSetId(5)).thenReturn(List.of(setAttachment));
        // Each file fits on its own, but not both together.
        upload.setSizeInBytes(512L * 1024 + 1);
        setAttachment.setSizeInBytes(512L * 1024);

        var exception = assertThrows(ProcessNodeExecutionExceptionIO.class, () -> node.init(context()));

        assertTrue(exception.getMessage().contains("höchstens 1 MB"), exception.getMessage());
        verify(storageService, never()).getDocumentContent(any(), any());
        verify(httpService, never()).request(any(), any(), any(MultipartUtils.MultipartBodyPublisher.class), any());
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(longs = {0, 1})
    void sendsNothingIfTheContentIsLargerThanTheKnownSize(Long sizeInBytes) throws Exception {
        var upload = attachment(UPLOAD_KEY, 1L, "Nachweis.pdf");
        upload.setSizeInBytes(sizeInBytes);
        when(attachmentService.retrieve(UPLOAD_KEY)).thenReturn(Optional.of(upload));
        when(storageService.getDocumentContent(any(), any())).thenReturn(new ByteArrayInputStream(new byte[1024 * 1024 + 1]));

        assertThrows(ProcessNodeExecutionExceptionIO.class, () -> node.init(context()));

        verify(httpService, never()).request(any(), any(), any(MultipartUtils.MultipartBodyPublisher.class), any());
    }

    @Test
    void sendsFilesThatASingleUploadAccepts() throws Exception {
        var upload = attachment(UPLOAD_KEY, 1L, "Nachweis.pdf");
        upload.setSizeInBytes(1024L * 1024);
        when(attachmentService.retrieve(UPLOAD_KEY)).thenReturn(Optional.of(upload));
        when(storageService.getDocumentContent(any(), any())).thenReturn(new ByteArrayInputStream(new byte[1024 * 1024]));

        // The form data and the PDF do not count towards the limit.
        assertInstanceOf(ProcessNodeExecutionResultTaskCompleted.class, node.init(context()));
    }

    @Test
    void sendsFilesOfAnySizeIfUploadsAreUnlimited() throws Exception {
        node = createNode(DataSize.ofBytes(-1));

        assertInstanceOf(ProcessNodeExecutionResultTaskCompleted.class, node.init(context()));
    }

    @Test
    void failsIfASelectedAttachmentSetHasNoFiles() {
        configuration.attachmentSetDataKeys = List.of("bescheid");

        assertThrows(ProcessNodeExecutionExceptionMissingValue.class, () -> node.init(context()));
    }

    @Test
    void returnsTheCaseOfOzgCloud() throws Exception {
        respondWith(202, """
                {"transactionId": "2026-0042", "vorgang": {"vorgangId": "id-1", "vorgangNummer": "6C18-K7M2XP", "status": "NEU", "statusSince": "2026-12-18T15:10:00+01:00"}}
                """);

        var result = assertInstanceOf(ProcessNodeExecutionResultTaskCompleted.class, node.init(context()));

        assertEquals("6C18-K7M2XP", result.getNodeData().get("ozgCloudCaseNumber"));
        assertEquals("id-1", result.getNodeData().get("ozgCloudCaseId"));
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "OK", "[]", "{}", "{\"vorgang\": null}", "{\"vorgang\": {\"vorgangNummer\": null}}"})
    void completesTheTaskWithoutAKnownAnswer(String body) throws Exception {
        respondWith(202, body);

        var result = assertInstanceOf(ProcessNodeExecutionResultTaskCompleted.class, node.init(context()));

        assertTrue(result.getNodeData().containsKey("ozgCloudCaseNumber"));
        assertNull(result.getNodeData().get("ozgCloudCaseNumber"));
        assertNull(result.getNodeData().get("ozgCloudCaseId"));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', nullValues = "null", textBlock = """
            text/html;charset=UTF-8 | <!DOCTYPE html><html><body>Willkommen</body></html>
            TEXT/HTML               | <h1>Willkommen</h1>
            text/html               | Willkommen
            null                    | <!doctype html><title>Willkommen</title>
            application/json        | <?xml version="1.0"?><html xmlns="http://www.w3.org/1999/xhtml"></html>
            """)
    void failsIfAWebPageAnswers(String contentType, String body) throws Exception {
        respondWith(200, contentType, "\uFEFF\n" + body);

        var exception = assertThrows(ProcessNodeExecutionExceptionIO.class, () -> node.init(context()));

        assertTrue(exception.getMessage().contains("mit einer Webseite geantwortet"), exception.getMessage());
        assertTrue(exception.getCause().getMessage().contains(body));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            text/html        | ''
            text/html        | {"vorgang": {}}
            application/json | {"hinweis": "<html>"}
            application/xml  | <antwort/>
            kein Medientyp   | OK
            """)
    void completesTheTaskIfTheAnswerIsNoWebPage(String contentType, String body) throws Exception {
        respondWith(200, contentType, body);

        assertInstanceOf(ProcessNodeExecutionResultTaskCompleted.class, node.init(context()));
    }

    @Test
    void failsIfOzgCloudRejectsTheData() throws Exception {
        respondWith(422);

        var exception = assertThrows(ProcessNodeExecutionExceptionIO.class, () -> node.init(context()));

        assertEquals("Die OZG-Cloud hat die Daten nicht angenommen und mit dem Statuscode 422 geantwortet.", exception.getMessage());
        assertTrue(exception.getCause().getMessage().contains("response body"));
    }

    @Test
    void warnsAboutADuplicateTransferAfterAConnectionError() throws Exception {
        when(httpService.request(any(), any(), any(MultipartUtils.MultipartBodyPublisher.class), any()))
                .thenThrow(mock(HttpConnectionException.class));

        ProcessNodeExecutionException exception = assertThrows(ProcessNodeExecutionExceptionIO.class, () -> node.init(context()));

        assertTrue(exception.getMessage().contains("ob die Daten bereits angekommen sind"));
    }

    @ParameterizedTest
    @CsvSource({
            "https://ozg-cloud.example.org/antrag, true",
            "http://ozg-cloud:8080/antrag, true",
            "ozg-cloud.example.org/antrag, false",
            "ftp://ozg-cloud.example.org/antrag, false",
            "https://, false",
            "https://ozg cloud/antrag, false",
    })
    void acceptsOnlyCompleteHttpAddresses(String endpoint, boolean valid) {
        configuration.endpoint = endpoint;

        var errors = node.validateConfiguration(new ProcessNodeConfigurationValidationContext<>(
                processNode(), configuration, DerivedRuntimeElementData.empty(), ProcessNodeConfigurationValidationPhase.Authoring
        ));

        assertEquals(valid, errors == null);
    }

    @ParameterizedTest
    @CsvSource({
            // phase, address in the process data, valid
            "Authoring, , true",
            "Runtime, https://ozg-cloud.example.org/antrag, true",
            "Runtime, ozg-cloud.example.org/antrag, false",
    })
    void checksAnAddressFromTheProcessDataAtRuntime(ProcessNodeConfigurationValidationPhase phase, String address, boolean valid) throws Exception {
        var values = new AuthoredElementValues();
        values.put("endpoint", new VariableAuthoredInputValue(new InputVariableReference(InputVariableSource.ProcessData, "ozgCloudUrl", null)));
        var processData = new HashMap<String, Object>();
        processData.put("ozgCloudUrl", address);

        var derivedData = elementDerivationService.derive(
                new ElementDerivationRequest(node.getConfigurationLayout(null), values, new ElementDerivationOptions(),
                        new ProcessExecutionData().addProcessData(processData)),
                InputModeEvaluationContext.valueOf(phase.name())
        );
        var derivedConfiguration = ElementPOJOMapper.mapToPOJO(derivedData.getEffectiveValues(), OzgCloudSendActionNodeV1Config.class);

        assertNull(derivedData.getElementStates().get("endpoint").getError());
        assertEquals(address, derivedConfiguration.endpoint);
        var errors = node.validateConfiguration(new ProcessNodeConfigurationValidationContext<>(processNode(), derivedConfiguration, derivedData, phase));
        assertEquals(valid, errors == null);
    }

    private OzgCloudSendActionNodeV1 createNode(DataSize maxTotalSize) {
        return new OzgCloudSendActionNodeV1(
                httpService,
                pdfService,
                elementDerivationService,
                new ElementDataTransformService(),
                new AuthoredInputValueService(jsonMapper),
                new FileUploadMultipartInputService(attachmentService, attachmentSetService, mock(AVService.class)),
                attachmentService,
                attachmentSetService,
                storageService,
                identityProviderRepository,
                processVersionRepository,
                jsonMapper,
                maxTotalSize
        );
    }

    private void selectApplicant(String type) {
        configuration.transmitApplicant = true;
        configuration.applicant.type = type;
    }

    private static List<String> labels(ConfigLayoutElement layout, String groupId) {
        return layout.findChild(groupId, GroupLayoutElement.class).orElseThrow().getChildren().stream()
                .map(child -> child instanceof HeadlineContentElement headline
                        ? "# " + headline.getContent()
                        : ((BaseInputElement<?>) child).getLabel())
                .toList();
    }

    private void selectIdentity(IdentityProviderType providerType, Map<String, String> attributes) {
        configuration.identityId = "customer";
        var identities = new IdentityDataMap();
        identities.put("customer", new IdentityData(null, "customer", IdentityType.IdentityProvider, PROVIDER_KEY,
                "provider", "unique-id", null, attributes, null, Map.of(), "Anzeigende Person"));
        instance.setIdentities(identities);
        when(identityProviderRepository.findById(PROVIDER_KEY))
                .thenReturn(Optional.of(new IdentityProviderEntity().setType(providerType)));
    }

    private void verifyMissingMailboxIsLogged(boolean logged) {
        verify(logger, times(logged ? 1 : 0))
                .logf(any(), anyBoolean(), anyBoolean(), eq("Kein Postfach für die OZG-Cloud"), any(String.class), any(Object[].class));
    }

    private void respondWith(int status) throws Exception {
        respondWith(status, "response body");
    }

    private void respondWith(int status, String body) throws Exception {
        respondWith(status, null, body);
    }

    private void respondWith(int status, String contentType, String body) throws Exception {
        var response = ResponseEntity.status(status);
        if (contentType != null) response.header(HttpHeaders.CONTENT_TYPE, contentType);
        when(httpService.request(eq(HttpMethod.POST), eq(URI.create(ENDPOINT)), any(MultipartUtils.MultipartBodyPublisher.class), any()))
                .thenReturn(response.body(body == null ? null : body.getBytes(StandardCharsets.UTF_8)));
    }

    @SuppressWarnings("unchecked")
    private MultiValueMap<String, Object> sentParts() throws Exception {
        var body = ArgumentCaptor.forClass(MultipartUtils.MultipartBodyPublisher.class);
        verify(httpService).request(any(), any(), body.capture(), any());
        return (MultiValueMap<String, Object>) body.getValue().build();
    }

    private Map<?, ?> sentPayload() throws Exception {
        return jsonMapper.readValue(((ByteArrayResource) sentParts().getFirst("formData")).getByteArray(), Map.class);
    }

    private Map<?, ?> sentControl() throws Exception {
        return (Map<?, ?>) sentPayload().get("control");
    }

    private static GroupLayoutElement definition() {
        var name = new TextInputElement();
        name.setId("field-name");
        name.setLabel("Name");
        name.setDestinationKey("hund.name");
        var upload = new FileUploadInputElement();
        upload.setId("field-upload");
        upload.setLabel("Nachweise");
        upload.setDestinationKey("nachweise");
        upload.setIsMultifile(true);
        var definition = new GroupLayoutElement();
        definition.setId("definition");
        definition.setChildren(List.of(name, upload));
        return definition;
    }

    private static Map<String, Object> processData() {
        return Map.of(
                "hund", Map.of("name", "Bello"),
                "intern", "Nicht Teil der Definition",
                "nachweise", List.of(Map.of(
                        "name", "Nachweis für Müller.pdf",
                        "uri", "process-instance-attachment:" + UPLOAD_KEY,
                        "size", 1
                ))
        );
    }

    private static ProcessInstanceAttachmentEntity attachment(UUID key, long instanceId, String fileName) {
        var attachment = new ProcessInstanceAttachmentEntity();
        attachment.setKey(key);
        attachment.setProcessInstanceId(instanceId);
        attachment.setFileName(fileName);
        attachment.setStorageProviderId(3);
        attachment.setStoragePathFromRoot("path/" + key);
        return attachment;
    }

    private static ProcessNodeEntity processNode() {
        return new ProcessNodeEntity().setId(9).setProcessId(42).setProcessVersion(7);
    }

    private ProcessNodeExecutionInitContext<OzgCloudSendActionNodeV1Config> context() {
        return new ProcessNodeExecutionInitContext<>(
                logger,
                processNode(),
                instance,
                new ProcessInstanceTaskEntity().setId(2L),
                null,
                new ProcessExecutionData().addProcessData(processData()),
                configuration
        );
    }
}
