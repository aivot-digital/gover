package de.aivot.prosuna.backend.plugins.core.v1.nodes.triggers.webhook;

import de.aivot.prosuna.backend.asset.repositories.AssetRepository;
import de.aivot.prosuna.backend.communication.services.IdentityCommunicationAvailabilityService;
import de.aivot.prosuna.backend.core.jackson.JsonMapperTestUtils;
import de.aivot.prosuna.backend.elements.services.AssetSelectionValidationService;
import de.aivot.prosuna.backend.elements.services.AuthoredInputValueService;
import de.aivot.prosuna.backend.elements.services.CodeListElementOptionsService;
import de.aivot.prosuna.backend.elements.services.ElementDerivationService;
import de.aivot.prosuna.backend.elements.services.InputVariableResolver;
import de.aivot.prosuna.backend.javascript.services.JavascriptEngineFactoryService;
import de.aivot.prosuna.backend.elements.enums.OverrideFunctionType;
import de.aivot.prosuna.backend.elements.enums.ValidationFunctionType;
import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.ComputedElementStates;
import de.aivot.prosuna.backend.elements.models.DerivedRuntimeElementData;
import de.aivot.prosuna.backend.elements.models.EffectiveElementValues;
import de.aivot.prosuna.backend.elements.models.elements.BaseElement;
import de.aivot.prosuna.backend.elements.models.elements.form.content.RichTextContentElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.SelectInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.TextInputElement;
import de.aivot.prosuna.backend.javascript.services.JavascriptEngine;
import de.aivot.prosuna.backend.models.config.ProsunaConfig;
import de.aivot.prosuna.backend.nocode.models.NoCodeExpression;
import de.aivot.prosuna.backend.nocode.models.NoCodeReference;
import de.aivot.prosuna.backend.nocode.models.NoCodeStaticValue;
import de.aivot.prosuna.backend.nocode.services.NoCodeEvaluationService;
import de.aivot.prosuna.backend.permissions.services.PermissionService;
import de.aivot.prosuna.backend.plugins.core.v1.operators.CommonOperatorsV1;
import de.aivot.prosuna.backend.plugins.core.v1.operators.text.NoCodeRegexMatchOperator;
import de.aivot.prosuna.backend.process.entities.ProcessEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceTaskEntity;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.process.entities.ProcessTestClaimEntity;
import de.aivot.prosuna.backend.process.entities.ProcessVersionEntity;
import de.aivot.prosuna.backend.process.entities.ProcessVersionEntityId;
import de.aivot.prosuna.backend.process.enums.ProcessVersionStatus;
import de.aivot.prosuna.backend.process.enums.ProcessNodeConfigurationValidationPhase;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionUnknown;
import de.aivot.prosuna.backend.process.models.ProcessExecutionData;
import de.aivot.prosuna.backend.process.models.ProcessNodeDefinitionMetadata;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskCompleted;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeConfigurationValidationContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeDefinitionConfigurationLayoutContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeDefinitionTestingLayoutContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionInitContext;
import de.aivot.prosuna.backend.process.repositories.ProcessEdgeRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessNodeRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessVersionRepository;
import de.aivot.prosuna.backend.process.services.ProcessNodeDefinitionService;
import de.aivot.prosuna.backend.process.services.ProcessNodePortResolutionCache;
import de.aivot.prosuna.backend.process.services.ProcessNodePortResolver;
import de.aivot.prosuna.backend.process.services.ProcessNodeService;
import de.aivot.prosuna.backend.process.services.ProcessVersionDraftGuard;
import de.aivot.prosuna.backend.process.services.PublicUrlService;
import de.aivot.prosuna.backend.secrets.entities.SecretEntity;
import de.aivot.prosuna.backend.secrets.services.SecretService;
import de.aivot.prosuna.backend.submission.services.ElementDataTransformService;
import de.aivot.prosuna.backend.user.entities.UserEntity;
import de.aivot.prosuna.backend.user.services.UserService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.ArgumentMatchers.any;
import org.springframework.data.jpa.domain.Specification;

class WebhookTriggerNodeV1Test {
    private static final Integer PROCESS_ID = 42;
    private static final Integer PROCESS_VERSION = 3;
    private static final Integer NODE_ID = 123;

    @Test
    void validateConfiguration_ShouldCheckSlugSyntaxAndUniquenessDuringAuthoring() throws Exception {
        var repository = mock(ProcessNodeRepository.class);
        when(repository.exists(any(Specification.class))).thenReturn(true);
        var node = new WebhookTriggerNodeV1(new PublicUrlService(prosunaConfig()), repository, new JavascriptEngineFactoryService(List.of()), mock(SecretService.class));
        var configuration = new WebhookTriggerConfigV1();
        configuration.slug = "Invalid Slug";

        var errors = node.validateConfiguration(new ProcessNodeConfigurationValidationContext<>(
                processNode(), configuration, DerivedRuntimeElementData.empty(), ProcessNodeConfigurationValidationPhase.Authoring
        ));

        assertNotNull(errors);
        assertEquals(List.of(
                "Das URL-Segment darf nur Kleinbuchstaben von a bis z, Zahlen und Bindestriche enthalten.",
                "Das URL-Segment wird in dieser Prozessversion bereits von einem anderen Webhook verwendet. Wählen Sie ein anderes Segment."
        ), errors.get(WebhookTriggerConfigV1.SLUG_CONFIG_KEY));
        verify(repository).exists(any(Specification.class));
    }

    @Test
    void validateConfiguration_ShouldSkipDefinitionChecksAtRuntime() throws Exception {
        var repository = mock(ProcessNodeRepository.class);
        var node = new WebhookTriggerNodeV1(new PublicUrlService(prosunaConfig()), repository, new JavascriptEngineFactoryService(List.of()), mock(SecretService.class));
        var configuration = new WebhookTriggerConfigV1();
        configuration.slug = "Invalid Slug";

        var errors = node.validateConfiguration(new ProcessNodeConfigurationValidationContext<>(
                processNode(), configuration, DerivedRuntimeElementData.empty(), ProcessNodeConfigurationValidationPhase.Runtime
        ));

        assertNull(errors);
        verifyNoInteractions(repository);
    }

    @Test
    void getConfigurationLayout_ShouldExposeCopyableSlugUrlTemplateAndDynamicOverride() throws Exception {
        var publicUrlService = new PublicUrlService(prosunaConfig());
        var node = new WebhookTriggerNodeV1(publicUrlService, mock(ProcessNodeRepository.class), new JavascriptEngineFactoryService(List.of()), mock(SecretService.class));

        var layout = node.getConfigurationLayout(configurationLayoutContext());
        var slugField = layout
                .findChild(WebhookTriggerConfigV1.SLUG_CONFIG_KEY, TextInputElement.class)
                .orElseThrow();

        var rootChildIds = layout
                .getChildren()
                .stream()
                .map(BaseElement::getId)
                .toList();
        assertTrue(rootChildIds.indexOf(WebhookTriggerConfigV1.REQUEST_BODY_CONFIG_GROUP_ID) < rootChildIds.indexOf(WebhookTriggerConfigV1.SLUG_CONFIG_KEY));

        assertEquals(true, slugField.getCopyable());
        assertEquals("https://example.test/api/public/webhook/antrag-prozess/{value}/", slugField.getCopyValueTemplate());
        var slugValidation = slugField.getValidation();
        assertNotNull(slugValidation);
        assertEquals(ValidationFunctionType.NoCode, slugValidation.getType());
        assertEquals(List.of(WebhookTriggerConfigV1.SLUG_CONFIG_KEY), List.copyOf(slugValidation.getReferencedIds()));
        assertEquals("Das URL-Segment darf nur Kleinbuchstaben von a bis z, Zahlen und Bindestriche enthalten.",
                slugValidation.getNoCodeList().getFirst().getMessage());
        var slugExpression = assertInstanceOf(
                NoCodeExpression.class,
                slugValidation.getNoCodeList().getFirst().getNoCode()
        );
        assertEquals(NoCodeRegexMatchOperator.OPERATOR_ID, slugExpression.getOperatorIdentifier());
        assertEquals(
                List.of(
                        NoCodeReference.of(WebhookTriggerConfigV1.SLUG_CONFIG_KEY),
                        NoCodeStaticValue.of("^[a-z0-9-]+$")
                ),
                List.copyOf(slugExpression.getOperands())
        );
        assertNotNull(slugField.getOverride());
        assertEquals(OverrideFunctionType.Javascript, slugField.getOverride().getType());
        assertNotNull(slugField.getOverride().getJavascriptCode());
        assertTrue(slugField.getOverride().getJavascriptCode().getCode().contains("ctx.effectiveValues"));

        assertEquals(
                "https://example.test/api/public/webhook/antrag-prozess/{value}/json/",
                resolveCopyValueTemplate(
                        slugField,
                        WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_POST,
                        WebhookTriggerConfigV1.REQUEST_BODY_TYPE_OPTION_JSON
                )
        );
        assertEquals(
                "https://example.test/api/public/webhook/antrag-prozess/{value}/form-data/",
                resolveCopyValueTemplate(
                        slugField,
                        WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_POST,
                        WebhookTriggerConfigV1.REQUEST_BODY_TYPE_OPTION_FORM
                )
        );
        assertEquals(
                "https://example.test/api/public/webhook/antrag-prozess/{value}/",
                resolveCopyValueTemplate(
                        slugField,
                        WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_GET,
                        WebhookTriggerConfigV1.REQUEST_BODY_TYPE_OPTION_JSON
                )
        );
    }

    // OP#1617
    @Test
    void dataTransferShouldBeRequiredAndPreselectTakingTheDataOverUnchanged() throws Exception {
        var layout = node().getConfigurationLayout(configurationLayoutContext());
        var dataTransferField = layout
                .findChild(WebhookTriggerConfigV1.DATA_TRANSFER_CONFIG_KEY, SelectInputElement.class)
                .orElseThrow();

        assertEquals(true, dataTransferField.getRequired());
        assertEquals(
                WebhookTriggerConfigV1.DATA_TRANSFER_OPTION_AUTOMATIC,
                node().getInitialConfiguration().getLiteral(WebhookTriggerConfigV1.DATA_TRANSFER_CONFIG_KEY)
        );
    }

    // OP#1618
    @Test
    void schemaEditorsShouldOnlyShowForTheirDataFormatWhileTheSchemaCheckIsSwitchedOn() throws Exception {
        var layout = node().getConfigurationLayout(configurationLayoutContext());

        for (var schemaField : List.of(WebhookTriggerConfigV1.JSON_SCHEMA_CONFIG_KEY, WebhookTriggerConfigV1.XML_SCHEMA_CONFIG_KEY)) {
            var visibility = layout.findChild(schemaField).orElseThrow().getVisibility();
            assertNotNull(visibility);
            assertEquals(
                    Set.of(WebhookTriggerConfigV1.REQUEST_BODY_TYPE_CONFIG_KEY, WebhookTriggerConfigV1.SCHEMA_CHECK_CONFIG_KEY),
                    Set.copyOf(visibility.getReferencedIds())
            );
        }
        assertEquals(
                Set.of(WebhookTriggerConfigV1.REQUEST_BODY_TYPE_CONFIG_KEY),
                Set.copyOf(layout.findChild(WebhookTriggerConfigV1.SCHEMA_CHECK_CONFIG_KEY).orElseThrow().getVisibility().getReferencedIds())
        );
    }

    // OP#1618
    @Test
    void getMetadata_ShouldIgnoreAStoredSchemaWhileTheSchemaCheckIsSwitchedOff() {
        var config = bodyConfig(WebhookTriggerConfigV1.REQUEST_BODY_TYPE_OPTION_JSON);
        config.requestBodyConfig.schemaCheck = false;
        config.requestBodyConfig.jsonSchema = """
                {"type": "object", "properties": {"name": {"type": "string"}}}
                """;
        config.requestBodyConfig.copyToProcessData = true;

        assertTrue(node().getMetadata(processNode(), config, ProcessNodeDefinitionMetadata.empty()).forwardedProcessDataKeys().isEmpty());
    }

    @Test
    void outputsNameTheReceivedDataAndReusableFileReferences() {
        var node = new WebhookTriggerNodeV1(new PublicUrlService(prosunaConfig()), mock(ProcessNodeRepository.class), new JavascriptEngineFactoryService(List.of()), mock(SecretService.class));
        var outputs = node.getOutputs().stream().collect(java.util.stream.Collectors.toMap(output -> output.key(), output -> output.label()));

        assertEquals("Empfangene Daten", outputs.get(WebhookTriggerNodeV1.INITIAL_DATA_KEY_PAYLOAD));
        assertEquals("Anlagen", outputs.get(WebhookTriggerNodeV1.INITIAL_DATA_KEY_ATTACHMENTS));
        assertEquals("Dateiverweise", outputs.get(WebhookTriggerNodeV1.INITIAL_DATA_KEY_FILES));
        assertEquals("Eingegangen am", outputs.get(WebhookTriggerNodeV1.INITIAL_DATA_KEY_STARTED));
    }

    @ParameterizedTest
    @CsvSource({"GET,,", "POST,json,basic", "PUT,form,query_param", "PATCH,xml,"})
    void testingHelpKeepsTheConfiguredCallAndDistinguishesTestClaimFromAuthentication(
            String method, String bodyType, String authentication) throws Exception {
        var node = new WebhookTriggerNodeV1(new PublicUrlService(prosunaConfig()), mock(ProcessNodeRepository.class), new JavascriptEngineFactoryService(List.of()), mock(SecretService.class));
        var config = new WebhookTriggerConfigV1();
        config.requestMethod = method;
        config.slug = "eingang";
        if (bodyType != null) {
            config.requestBodyConfig = new WebhookTriggerConfigV1.WebhookRequestBodyConfig();
            config.requestBodyConfig.requestBodyType = bodyType;
        }
        if (authentication != null) {
            config.authRequired = true;
            config.authConfig = new WebhookTriggerConfigV1.WebhookConfigAuth();
            config.authConfig.authMethod = authentication;
            config.authConfig.authUsername = "user";
            config.authPassword = "password";
            config.authToken = "hook+token&'=";
        }
        var claim = new ProcessTestClaimEntity().setAccessKey("test-session");
        var layout = node.getTestingLayout(new ProcessNodeDefinitionTestingLayoutContext<>(
                new UserEntity().setId("staff"), process(), processVersion(), processNode(), claim, config));
        var content = layout.findChild("text", RichTextContentElement.class).orElseThrow().getContent();
        var suffix = bodyType == null ? "" : bodyType.equals("form") ? "form-data/" : bodyType + "/";
        var expectedUrl = "https://example.test/api/public/webhook/antrag-prozess/eingang/" + suffix
                + "?test-claim=test-session" + ("query_param".equals(authentication) ? "&token=hook%2Btoken%26%27%3D" : "");

        assertTrue(content.startsWith("Senden Sie eine HTTP-Anfrage an die Testadresse"), content);
        assertTrue(content.contains("in einem Terminal mit curl aus"), content);
        assertTrue(content.contains("Er ordnet den Aufruf Ihrer Testsitzung zu."), content);
        assertTrue(content.contains("Eine für den Webhook eingerichtete Authentifizierung ist zusätzlich erforderlich."), content);
        assertTrue(content.contains("```text\n" + expectedUrl + "\n```"), content);
        assertTrue(content.contains("##### Beispielaufruf mit curl"), content);
        assertTrue(content.contains("```sh\n"), content);
        assertTrue(content.contains("--request '" + method + "'"), content);
        assertTrue(content.contains("--url '" + expectedUrl + "'"), content);
        assertFalse(content.contains("damit der Request authentifiziert ist"), content);
        assertFalse(content.contains("mit einem leeren Payload gestartet"), content);

        if (bodyType == null) {
            assertFalse(content.contains("--header 'Content-Type:"), content);
            assertFalse(content.contains("--data "), content);
            assertFalse(content.contains("--form "), content);
        } else if (bodyType.equals("json")) {
            assertTrue(content.contains("application/json"), content);
            assertTrue(content.contains("Für JSON ist ein Objekt erforderlich"), content);
            assertTrue(content.contains("--data '{\"key\": \"value\"}'"), content);
        } else if (bodyType.equals("form")) {
            assertTrue(content.contains("multipart/form-data"), content);
            assertTrue(content.contains("--form 'key=value'"), content);
            assertTrue(content.contains("--form 'file=@/path/to/file'"), content);
        } else {
            assertTrue(content.contains("application/xml"), content);
            assertTrue(content.contains("--data '<root><key>value</key></root>'"), content);
        }
        if (!"json".equals(bodyType)) {
            assertFalse(content.contains("Für JSON ist ein Objekt erforderlich"), content);
        }
        if ("basic".equals(authentication)) {
            assertTrue(content.contains("--user 'user'"), content);
            assertTrue(content.contains("Geben Sie das bisherige Passwort ein, wenn curl nach dem Passwort fragt."), content);
        } else if ("query_param".equals(authentication)) {
            assertTrue(content.contains("Die Testadresse enthält bereits den für diesen Webhook eingerichteten Parameter `token`."), content);
        }
    }

    @Test
    void testingHelpExplainsTheMissingContentTypeWithoutOfferingAnInvalidAddress() throws Exception {
        var node = node();
        var config = new WebhookTriggerConfigV1();
        config.slug = "eingang";
        config.requestMethod = WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_POST;
        var claim = new ProcessTestClaimEntity().setAccessKey("test-session");
        var layout = node.getTestingLayout(new ProcessNodeDefinitionTestingLayoutContext<>(
                new UserEntity().setId("staff"), process(), processVersion(), processNode(), claim, config));
        var content = layout.findChild("text", RichTextContentElement.class).orElseThrow().getContent();

        assertTrue(content.contains("Für die Testadresse und den Beispielaufruf muss ein Datenformat gespeichert sein."), content);
        assertFalse(content.contains("test-claim=test-session"), content);
        assertFalse(content.contains("```"), content);
    }

    @Test
    void invalidPayloadHasAReadableErrorAndRetainsItsCastCause() {
        var node = new WebhookTriggerNodeV1(new PublicUrlService(prosunaConfig()), mock(ProcessNodeRepository.class), new JavascriptEngineFactoryService(List.of()), mock(SecretService.class));
        var config = new WebhookTriggerConfigV1();
        config.requestBodyConfig = new WebhookTriggerConfigV1.WebhookRequestBodyConfig();
        config.requestBodyConfig.copyToProcessData = true;
        var context = new ProcessNodeExecutionInitContext<>(null, processNode(),
                new ProcessInstanceEntity().setInitialPayload(Map.of(WebhookTriggerNodeV1.INITIAL_DATA_KEY_PAYLOAD, List.of("value"))),
                new ProcessInstanceTaskEntity(), null, new ProcessExecutionData(), config);

        var error = assertThrows(ProcessNodeExecutionExceptionUnknown.class, () -> node.init(context));

        assertEquals("Die empfangenen Webhook-Daten können nicht in die Vorgangsdaten übernommen werden. Erwartet wird ein Objekt mit Feldnamen und Werten.",
                error.getMessage());
        assertInstanceOf(ClassCastException.class, error.getCause());
    }

    // OP#1548: the user asked that schemas announce the process data keys they describe.
    @Test
    void getMetadata_ShouldOfferTheProcessDataKeysOfTheJsonSchema() {
        var config = bodyConfig(WebhookTriggerConfigV1.REQUEST_BODY_TYPE_OPTION_JSON);
        config.requestBodyConfig.copyToProcessData = true;
        config.requestBodyConfig.jsonSchema = """
                {
                  "type": "object",
                  "$defs": {"address": {"type": "object", "properties": {"city": {"type": "string", "title": "Ort"}}}},
                  "properties": {
                    "name": {"type": "string", "title": "Name", "description": "Vor- und Nachname"},
                    "address": {"$ref": "#/$defs/address"},
                    "children": {"type": "array", "items": {"type": "object", "properties": {"age": {"type": "integer"}}}},
                    "tags": {"type": "array", "items": {"type": "string"}},
                    "extra": {"type": "object"}
                  },
                  "allOf": [{"properties": {"consent": {"type": "boolean"}}}]
                }
                """;

        var keys = node().getMetadata(processNode(), config, ProcessNodeDefinitionMetadata.empty()).forwardedProcessDataKeys();

        assertEquals(
                List.of("consent", "name", "address.city", "children[*].age", "tags", "extra"),
                keys.stream().map(ProcessNodeDefinitionMetadata.ForwardedProcessDataKey::processDataKey).toList()
        );
        var name = keys.stream().filter(key -> key.processDataKey().equals("name")).findFirst().orElseThrow();
        assertEquals("Name", name.label());
        assertEquals("Vor- und Nachname", name.subLabel());
        assertEquals("Ort", keys.stream().filter(key -> key.processDataKey().equals("address.city")).findFirst().orElseThrow().label());
    }

    @Test
    void getMetadata_ShouldOfferTheProcessDataKeysOfTheXsdAsTheXmlConverterMapsThem() {
        var config = bodyConfig(WebhookTriggerConfigV1.REQUEST_BODY_TYPE_OPTION_XML);
        config.requestBodyConfig.copyToProcessData = true;
        config.requestBodyConfig.xmlSchema = """
                <xs:schema xmlns:xs="http://www.w3.org/2001/XMLSchema">
                    <xs:complexType name="Kind">
                        <xs:sequence><xs:element name="alter" type="xs:integer"/></xs:sequence>
                    </xs:complexType>
                    <xs:element name="hinweis" type="xs:string"/>
                    <xs:element name="antrag">
                        <xs:complexType>
                            <xs:sequence>
                                <xs:element name="name" type="xs:string">
                                    <xs:annotation><xs:documentation>Vor- und Nachname</xs:documentation></xs:annotation>
                                </xs:element>
                                <xs:element name="kind" type="Kind" maxOccurs="unbounded"/>
                                <xs:element name="betrag">
                                    <xs:complexType>
                                        <xs:simpleContent>
                                            <xs:extension base="xs:decimal"><xs:attribute name="waehrung" type="xs:string"/></xs:extension>
                                        </xs:simpleContent>
                                    </xs:complexType>
                                </xs:element>
                                <xs:element ref="hinweis" minOccurs="0"/>
                            </xs:sequence>
                            <xs:attribute name="version" type="xs:string"/>
                        </xs:complexType>
                    </xs:element>
                </xs:schema>
                """;

        var keys = node().getMetadata(processNode(), config, ProcessNodeDefinitionMetadata.empty()).forwardedProcessDataKeys();

        assertEquals(
                List.of("name", "kind[*].alter", "betrag.waehrung", "betrag.$text", "hinweis", "version"),
                keys.stream().map(ProcessNodeDefinitionMetadata.ForwardedProcessDataKey::processDataKey).toList()
        );
        assertEquals("Vor- und Nachname", keys.getFirst().subLabel());
    }

    @Test
    void getMetadata_ShouldOfferSchemaKeysOnlyForDataTakenOverUnchangedIntoProcessData() {
        var schema = """
                {"type": "object", "properties": {"name": {"type": "string"}}}
                """;
        var notCopied = bodyConfig(WebhookTriggerConfigV1.REQUEST_BODY_TYPE_OPTION_JSON);
        notCopied.requestBodyConfig.jsonSchema = schema;
        var transformed = bodyConfig(WebhookTriggerConfigV1.REQUEST_BODY_TYPE_OPTION_JSON);
        transformed.requestBodyConfig.jsonSchema = schema;
        transformed.requestBodyConfig.copyToProcessData = true;
        transformed.requestBodyConfig.dataTransfer = WebhookTriggerConfigV1.DATA_TRANSFER_OPTION_LOW_CODE;
        var invalid = bodyConfig(WebhookTriggerConfigV1.REQUEST_BODY_TYPE_OPTION_JSON);
        invalid.requestBodyConfig.jsonSchema = "{ kein json";
        invalid.requestBodyConfig.copyToProcessData = true;

        for (var config : List.of(notCopied, transformed, invalid)) {
            assertTrue(node().getMetadata(processNode(), config, ProcessNodeDefinitionMetadata.empty()).forwardedProcessDataKeys().isEmpty());
        }
    }

    // OP#1552
    @Test
    void getMetadata_ShouldOfferTheExpectedFileFieldsAsAttachmentSets() {
        var config = bodyConfig(WebhookTriggerConfigV1.REQUEST_BODY_TYPE_OPTION_FORM);
        config.requestBodyConfig.fileFields = List.of("nachweise", " case.documents ", " ");

        var attachmentSets = node().getMetadata(processNode(), config, ProcessNodeDefinitionMetadata.empty()).forwardedAttachmentSets();

        assertEquals(List.of("nachweise", "case_documents"), attachmentSets.stream().map(ProcessNodeDefinitionMetadata.ForwardedAttachmentSet::dataKey).toList());
        assertEquals("case.documents", attachmentSets.get(1).label());
        assertTrue(attachmentSets.stream().allMatch(ProcessNodeDefinitionMetadata.ForwardedAttachmentSet::isMultifile));
    }

    @Test
    void validateConfiguration_ShouldReportUnusableSchemasAndTransformationCode() throws Exception {
        var json = bodyConfig(WebhookTriggerConfigV1.REQUEST_BODY_TYPE_OPTION_JSON);
        json.requestBodyConfig.jsonSchema = "{ kein json";
        json.requestBodyConfig.dataTransfer = WebhookTriggerConfigV1.DATA_TRANSFER_OPTION_LOW_CODE;
        json.requestBodyConfig.transformCode = "({ name: ";
        var xml = bodyConfig(WebhookTriggerConfigV1.REQUEST_BODY_TYPE_OPTION_XML);
        xml.requestBodyConfig.xmlSchema = "<xs:schema xmlns:xs=\"http://www.w3.org/2001/XMLSchema\"><xs:element name=\"a\" type=\"Unbekannt\"/></xs:schema>";
        xml.requestBodyConfig.dataTransfer = WebhookTriggerConfigV1.DATA_TRANSFER_OPTION_LOW_CODE;

        var jsonErrors = authoringErrors(json);
        var xmlErrors = authoringErrors(xml);

        assertTrue(jsonErrors.get(WebhookTriggerConfigV1.JSON_SCHEMA_CONFIG_KEY).getFirst().startsWith("Das JSON-Schema kann nicht verwendet werden"), jsonErrors.toString());
        assertTrue(jsonErrors.get(WebhookTriggerConfigV1.TRANSFORM_CODE_CONFIG_KEY).getFirst().startsWith("Der JavaScript-Code enthält einen Fehler"), jsonErrors.toString());
        assertTrue(xmlErrors.get(WebhookTriggerConfigV1.XML_SCHEMA_CONFIG_KEY).getFirst().startsWith("Das XSD-Schema kann nicht verwendet werden"), xmlErrors.toString());
        assertEquals(List.of("Hinterlegen Sie den JavaScript-Code für die Umwandlung."), xmlErrors.get(WebhookTriggerConfigV1.TRANSFORM_CODE_CONFIG_KEY));
    }

    // OP#1553
    @Test
    void validateConfiguration_ShouldRejectBearerTokensThatLookLikeApiKeys() throws Exception {
        var secretService = mock(SecretService.class);
        var config = authConfig(WebhookTriggerConfigV1.AUTH_METHOD_OPTION_BEARER);
        config.authConfig.authTokenSecretKey = storedSecret(secretService, "Webhook-Token", "prosuna_api_abc");

        var errors = authoringErrors(node(secretService), config);

        assertEquals(List.of("Das Token darf nicht mit „prosuna_api_“ beginnen, weil Prosuna solche Werte als API-Schlüssel auswertet."),
                errors.get(WebhookTriggerConfigV1.AUTH_TOKEN_SECRET_KEY_CONFIG_KEY));
    }

    // OP#1726
    @ParameterizedTest
    @CsvSource({"true,basic", "true,bearer", "true,query_param", "false,basic"})
    void publishingShouldRequireClearingEveryPlainTextCredentialWhateverAuthenticationIsConfigured(boolean authRequired, String authMethod) throws Exception {
        var secretService = mock(SecretService.class);
        var definition = node(secretService);
        var service = processNodeService(definition);
        var node = processNode();
        node.getConfiguration()
                .putLiteral(WebhookTriggerConfigV1.SLUG_CONFIG_KEY, "eingang")
                .putLiteral(WebhookTriggerConfigV1.REQUEST_METHOD_CONFIG_KEY, WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_GET)
                .putLiteral(WebhookTriggerConfigV1.AUTH_REQUIRED_CONFIG_KEY, authRequired)
                .putLiteral(WebhookTriggerConfigV1.AUTH_METHOD_CONFIG_KEY, authMethod)
                .putLiteral(WebhookTriggerConfigV1.AUTH_USERNAME_CONFIG_KEY, "user")
                .putLiteral(WebhookTriggerConfigV1.AUTH_PASSWORD_SECRET_KEY_CONFIG_KEY, storedSecret(secretService, "Webhook-Passwort", "stored-password"))
                .putLiteral(WebhookTriggerConfigV1.AUTH_TOKEN_SECRET_KEY_CONFIG_KEY, storedSecret(secretService, "Webhook-Token", "stored-token"))
                .putLiteral(WebhookTriggerConfigV1.AUTH_PASSWORD_CONFIG_KEY, "password")
                .putLiteral(WebhookTriggerConfigV1.AUTH_TOKEN_CONFIG_KEY, "token");

        var problems = service.validate(node, definition, false).orElseThrow();

        assertEquals(List.of(
                "Bisheriges Passwort im Klartext: Das Passwort ist noch im Klartext gespeichert. Leeren Sie dieses Feld. Wenn der Webhook das Passwort weiterhin benötigt, wählen Sie es unter „Passwort“ als gespeichertes Geheimnis aus.",
                "Bisheriges Token im Klartext: Das Token ist noch im Klartext gespeichert. Leeren Sie dieses Feld. Wenn der Webhook das Token weiterhin benötigt, wählen Sie es unter „Token“ als gespeichertes Geheimnis aus."
        ), problems.problems());
        for (var fieldId : List.of(WebhookTriggerConfigV1.AUTH_PASSWORD_CONFIG_KEY, WebhookTriggerConfigV1.AUTH_TOKEN_CONFIG_KEY)) {
            var state = problems.derivedRuntimeElementData().getElementStates().get(fieldId);
            assertTrue(state.getVisible(), fieldId);
            assertNotNull(state.getError(), fieldId);
            node.getConfiguration().putLiteral(fieldId, null);
        }

        assertEquals(Optional.empty(), service.validate(node, definition, false));
    }

    @Test
    void validateConfiguration_ShouldAcceptCredentialsFromStoredSecrets() throws Exception {
        var secretService = mock(SecretService.class);
        var config = authConfig(WebhookTriggerConfigV1.AUTH_METHOD_OPTION_BEARER);
        config.authConfig.authTokenSecretKey = storedSecret(secretService, "Webhook-Token", "hook-token");

        assertNull(node(secretService).validateConfiguration(new ProcessNodeConfigurationValidationContext<>(
                processNode(), config, DerivedRuntimeElementData.empty(), ProcessNodeConfigurationValidationPhase.Authoring
        )));
    }

    @ParameterizedTest
    @CsvSource({"basic", "bearer", "query_param"})
    void publishingShouldRequireAUsableSecretForEveryAuthenticationMethod(String authMethod) throws Exception {
        var secretService = mock(SecretService.class);
        var definition = node(secretService);
        var service = processNodeService(definition);
        var secretFieldId = "basic".equals(authMethod)
                ? WebhookTriggerConfigV1.AUTH_PASSWORD_SECRET_KEY_CONFIG_KEY
                : WebhookTriggerConfigV1.AUTH_TOKEN_SECRET_KEY_CONFIG_KEY;
        var unreadable = storedSecret(secretService, "Webhook", "");
        when(secretService.decrypt(secretService.retrieve(UUID.fromString(unreadable)).orElseThrow()))
                .thenThrow(new IllegalStateException("internal decryption detail"));
        var node = processNode();
        node.getConfiguration()
                .putLiteral(WebhookTriggerConfigV1.SLUG_CONFIG_KEY, "eingang")
                .putLiteral(WebhookTriggerConfigV1.REQUEST_METHOD_CONFIG_KEY, WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_GET)
                .putLiteral(WebhookTriggerConfigV1.AUTH_REQUIRED_CONFIG_KEY, true)
                .putLiteral(WebhookTriggerConfigV1.AUTH_METHOD_CONFIG_KEY, authMethod)
                .putLiteral(WebhookTriggerConfigV1.AUTH_USERNAME_CONFIG_KEY, "user");

        for (var unusable : Map.of(
                UUID.randomUUID().toString(), "Das ausgewählte Geheimnis wurde nicht gefunden. Wählen Sie ein anderes Geheimnis aus.",
                "no-uuid", "Das ausgewählte Geheimnis wurde nicht gefunden. Wählen Sie ein anderes Geheimnis aus.",
                unreadable, "Das ausgewählte Geheimnis kann nicht gelesen werden. Wählen Sie ein anderes Geheimnis aus.",
                storedSecret(secretService, "Webhook", ""), "Das ausgewählte Geheimnis enthält keinen Wert. Wählen Sie ein anderes Geheimnis aus."
        ).entrySet()) {
            node.getConfiguration().putLiteral(secretFieldId, unusable.getKey());

            var problems = service.validate(node, definition, false).orElseThrow();

            assertEquals(1, problems.problems().size(), () -> problems.problems().toString());
            assertEquals(unusable.getValue(), problems.derivedRuntimeElementData().getElementStates().get(secretFieldId).getError());
        }

        node.getConfiguration().putLiteral(secretFieldId, storedSecret(secretService, "Webhook", "stored-value"));
        assertEquals(Optional.empty(), service.validate(node, definition, false));
    }

    @Test
    void webhooksWithoutAPlainTextCredentialShouldRequireAStoredSecretAndOfferNoPlainTextField() throws Exception {
        var definition = node();
        var node = processNode();
        node.getConfiguration()
                .putLiteral(WebhookTriggerConfigV1.AUTH_REQUIRED_CONFIG_KEY, true)
                .putLiteral(WebhookTriggerConfigV1.AUTH_METHOD_CONFIG_KEY, WebhookTriggerConfigV1.AUTH_METHOD_OPTION_BASIC)
                // The other credential must not lift the requirement for this method.
                .putLiteral(WebhookTriggerConfigV1.AUTH_TOKEN_CONFIG_KEY, "token");

        var states = processNodeService(definition)
                .deriveConfiguration(node, definition, null, false)
                .derivedRuntimeElementData()
                .getElementStates();

        assertFalse(states.get(WebhookTriggerConfigV1.AUTH_PASSWORD_CONFIG_KEY).getVisible());
        assertNotNull(states.get(WebhookTriggerConfigV1.AUTH_PASSWORD_SECRET_KEY_CONFIG_KEY).getError());
    }

    @ParameterizedTest
    @CsvSource({"basic", "bearer", "query_param"})
    void testingHelpNeverShowsStoredSecrets(String authentication) throws Exception {
        var secretService = mock(SecretService.class);
        var config = bodyConfig(WebhookTriggerConfigV1.REQUEST_BODY_TYPE_OPTION_JSON);
        config.slug = "eingang";
        config.authRequired = true;
        config.authConfig = new WebhookTriggerConfigV1.WebhookConfigAuth();
        config.authConfig.authMethod = authentication;
        config.authConfig.authUsername = "o'brien";
        config.authConfig.authPasswordSecretKey = storedSecret(secretService, "Webhook-Passwort", "secret-password");
        config.authConfig.authTokenSecretKey = storedSecret(secretService, "Webhook-Token", "secret-token");

        var layout = node(secretService).getTestingLayout(new ProcessNodeDefinitionTestingLayoutContext<>(
                new UserEntity().setId("staff"), process(), processVersion(), processNode(),
                new ProcessTestClaimEntity().setAccessKey("test-session"), config));
        var content = layout.findChild("text", RichTextContentElement.class).orElseThrow().getContent();

        switch (authentication) {
            case "basic" -> {
                assertTrue(content.contains("--user 'o'\\''brien'"), content);
                assertTrue(content.contains("Geben Sie den Wert des Geheimnisses „Webhook-Passwort“ ein, wenn curl nach dem Passwort fragt."), content);
            }
            case "bearer" -> {
                assertTrue(content.contains("--header 'Authorization: Bearer <Token>'"), content);
                assertTrue(content.contains("Ersetzen Sie im folgenden Beispiel `<Token>` durch den Wert des Geheimnisses „Webhook-Token“."), content);
            }
            default -> {
                assertTrue(content.contains("?test-claim=test-session&token=<Token>\n```"), content);
                assertTrue(content.contains("Ersetzen Sie dort `<Token>` durch den Wert des Geheimnisses „Webhook-Token“. "
                        + "Der Wert muss URL-kodiert sein, zum Beispiel `%2B` anstelle von `+`."), content);
            }
        }
        assertFalse(content.contains("secret-"), content);
        verify(secretService, org.mockito.Mockito.never()).decrypt(any());
    }

    @Test
    void cleanConfigurationForExport_ShouldRemoveCredentialsAndTheirSecrets() {
        var configuration = new AuthoredElementValues()
                .putLiteral(WebhookTriggerConfigV1.SLUG_CONFIG_KEY, "eingang")
                .putLiteral(WebhookTriggerConfigV1.AUTH_USERNAME_CONFIG_KEY, "user")
                .putLiteral(WebhookTriggerConfigV1.AUTH_PASSWORD_CONFIG_KEY, "password")
                .putLiteral(WebhookTriggerConfigV1.AUTH_PASSWORD_SECRET_KEY_CONFIG_KEY, UUID.randomUUID().toString())
                .putLiteral(WebhookTriggerConfigV1.AUTH_TOKEN_CONFIG_KEY, "token")
                .putLiteral(WebhookTriggerConfigV1.AUTH_TOKEN_SECRET_KEY_CONFIG_KEY, UUID.randomUUID().toString());

        var cleaned = node().cleanConfigurationForExport(configuration);

        assertEquals(Set.of(WebhookTriggerConfigV1.SLUG_CONFIG_KEY, WebhookTriggerConfigV1.AUTH_USERNAME_CONFIG_KEY), cleaned.keySet());
    }

    @Test
    void init_ShouldCopyTheTransformedDataWhenLowCodeIsUsed() throws Exception {
        var config = bodyConfig(WebhookTriggerConfigV1.REQUEST_BODY_TYPE_OPTION_JSON);
        config.requestBodyConfig.copyToProcessData = true;
        config.requestBodyConfig.dataTransfer = WebhookTriggerConfigV1.DATA_TRANSFER_OPTION_LOW_CODE;
        var context = new ProcessNodeExecutionInitContext<>(null, processNode(),
                new ProcessInstanceEntity().setInitialPayload(Map.of(
                        WebhookTriggerNodeV1.INITIAL_DATA_KEY_PAYLOAD, Map.of("vorname", "Ada"),
                        WebhookTriggerNodeV1.INITIAL_DATA_KEY_TRANSFORMED, Map.of("name", "Ada")
                )),
                new ProcessInstanceTaskEntity(), null, new ProcessExecutionData(), config);

        var result = (ProcessNodeExecutionResultTaskCompleted) node().init(context);

        assertEquals(Map.of("name", "Ada"), result.getProcessData());
    }

    @Test
    void testingHelpShowsTheBearerHeaderAndTheAttachmentSetOfTheExampleFile() throws Exception {
        var config = bodyConfig(WebhookTriggerConfigV1.REQUEST_BODY_TYPE_OPTION_FORM);
        config.slug = "eingang";
        config.requestBodyConfig.fileFields = List.of("case.documents");
        config.authRequired = true;
        config.authConfig = new WebhookTriggerConfigV1.WebhookConfigAuth();
        config.authConfig.authMethod = WebhookTriggerConfigV1.AUTH_METHOD_OPTION_BEARER;
        config.authToken = "hook-token";

        var layout = node().getTestingLayout(new ProcessNodeDefinitionTestingLayoutContext<>(
                new UserEntity().setId("staff"), process(), processVersion(), processNode(),
                new ProcessTestClaimEntity().setAccessKey("test-session"), config));
        var content = layout.findChild("text", RichTextContentElement.class).orElseThrow().getContent();

        assertTrue(content.contains("--header 'Authorization: Bearer hook-token'"), content);
        assertTrue(content.contains("--form 'case.documents=@/path/to/file'"), content);
        assertTrue(content.contains("Anlagensatz `case_documents`"), content);
        assertFalse(content.contains("token=hook-token"), content);
    }

    static WebhookTriggerNodeV1 node() {
        return node(mock(SecretService.class));
    }

    private static WebhookTriggerNodeV1 node(SecretService secretService) {
        return new WebhookTriggerNodeV1(new PublicUrlService(prosunaConfig()), mock(ProcessNodeRepository.class), new JavascriptEngineFactoryService(List.of()), secretService);
    }

    /**
     * A node service that really derives and validates the configuration, as for editing, publishing and calls.
     */
    static ProcessNodeService processNodeService(WebhookTriggerNodeV1 node) {
        var processes = mock(ProcessRepository.class);
        when(processes.findById(PROCESS_ID)).thenReturn(Optional.of(process()));
        var versions = mock(ProcessVersionRepository.class);
        when(versions.findById(ProcessVersionEntityId.of(PROCESS_ID, PROCESS_VERSION))).thenReturn(Optional.of(processVersion()));
        var mapper = JsonMapperTestUtils.createMapper();
        var derivation = new ElementDerivationService(
                new JavascriptEngineFactoryService(List.of()),
                new NoCodeEvaluationService(List.of(new CommonOperatorsV1(null, null, null))),
                new ElementDataTransformService(),
                new CodeListElementOptionsService(null, null),
                new AuthoredInputValueService(mapper),
                new InputVariableResolver(),
                new AssetSelectionValidationService(mock(AssetRepository.class))
        );
        return new ProcessNodeService(
                mock(ProcessNodeRepository.class), new ProcessNodeDefinitionService(List.of(node)), derivation,
                mock(UserService.class), processes, versions, mock(ProcessEdgeRepository.class), new ProsunaConfig(),
                mock(IdentityCommunicationAvailabilityService.class), mock(PermissionService.class),
                new ProcessNodePortResolver(jakarta.validation.Validation.buildDefaultValidatorFactory().getValidator()),
                new ProcessNodePortResolutionCache(mapper), mock(ProcessVersionDraftGuard.class)
        );
    }

    private static WebhookTriggerConfigV1 authConfig(String authMethod) {
        var config = new WebhookTriggerConfigV1();
        config.slug = "eingang";
        config.authRequired = true;
        config.authConfig = new WebhookTriggerConfigV1.WebhookConfigAuth();
        config.authConfig.authMethod = authMethod;
        return config;
    }

    private static String storedSecret(SecretService secretService, String name, String value) throws Exception {
        var key = UUID.randomUUID();
        var secret = new SecretEntity();
        secret.setKey(key);
        secret.setName(name);
        when(secretService.retrieve(key)).thenReturn(Optional.of(secret));
        when(secretService.decrypt(secret)).thenReturn(value);
        return key.toString();
    }

    private static WebhookTriggerConfigV1 bodyConfig(String requestBodyType) {
        var config = new WebhookTriggerConfigV1();
        config.requestMethod = WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_POST;
        config.requestBodyConfig = new WebhookTriggerConfigV1.WebhookRequestBodyConfig();
        config.requestBodyConfig.requestBodyType = requestBodyType;
        // Switched on, so a test only needs to set a schema to have it checked.
        config.requestBodyConfig.schemaCheck = true;
        return config;
    }

    private static Map<String, List<String>> authoringErrors(WebhookTriggerConfigV1 config) throws Exception {
        return authoringErrors(node(), config);
    }

    private static Map<String, List<String>> authoringErrors(WebhookTriggerNodeV1 node, WebhookTriggerConfigV1 config) throws Exception {
        var errors = node.validateConfiguration(new ProcessNodeConfigurationValidationContext<>(
                processNode(), config, DerivedRuntimeElementData.empty(), ProcessNodeConfigurationValidationPhase.Authoring
        ));
        assertNotNull(errors);
        return errors;
    }

    private static String resolveCopyValueTemplate(TextInputElement slugField,
                                                   String requestMethod,
                                                   String requestBodyType) throws Exception {
        var effectiveValues = new EffectiveElementValues();
        effectiveValues.put(WebhookTriggerConfigV1.REQUEST_METHOD_CONFIG_KEY, requestMethod);
        effectiveValues.put(WebhookTriggerConfigV1.REQUEST_BODY_TYPE_CONFIG_KEY, requestBodyType);

        try (var javascriptEngine = new JavascriptEngine()) {
            var result = javascriptEngine
                    .registerGlobalContextObject(new DerivedRuntimeElementData(effectiveValues, new ComputedElementStates()))
                    .registerElementObject(slugField)
                    .evaluateCode(slugField.getOverride().getJavascriptCode());

            return (String) result.asMap().get("copyValueTemplate");
        }
    }

    private static ProcessNodeDefinitionConfigurationLayoutContext configurationLayoutContext() {
        return new ProcessNodeDefinitionConfigurationLayoutContext(
                null,
                process(),
                processVersion(),
                processNode()
        );
    }

    private static ProcessEntity process() {
        return new ProcessEntity()
                .setId(PROCESS_ID)
                .setInternalTitle("Antrag")
                .setDepartmentId(1)
                .setAccessKey(UUID.randomUUID())
                .setSlug("antrag-prozess")
                .setVersionCount(PROCESS_VERSION)
                .setDraftedVersion(PROCESS_VERSION);
    }

    private static ProcessVersionEntity processVersion() {
        return new ProcessVersionEntity()
                .setProcessId(PROCESS_ID)
                .setProcessVersion(PROCESS_VERSION)
                .setStatus(ProcessVersionStatus.Drafted)
                .setPublicTitle("Antrag");
    }

    static ProcessNodeEntity processNode() {
        return new ProcessNodeEntity()
                .setId(NODE_ID)
                .setProcessId(PROCESS_ID)
                .setProcessVersion(PROCESS_VERSION)
                .setName("Webhook")
                .setDataKey("webhookNode")
                .setProcessNodeDefinitionKey(WebhookTriggerNodeV1.NODE_KEY)
                .setProcessNodeDefinitionVersion(1)
                .setConfiguration(new AuthoredElementValues())
                .setOutputMappings(Map.of());
    }

    private static ProsunaConfig prosunaConfig() {
        var config = new ProsunaConfig();
        config.setProsunaHostname("https://example.test/");
        return config;
    }
}
