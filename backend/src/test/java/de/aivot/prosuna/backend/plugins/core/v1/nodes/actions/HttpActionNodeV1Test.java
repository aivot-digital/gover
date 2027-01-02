package de.aivot.prosuna.backend.plugins.core.v1.nodes.actions;

import com.sun.net.httpserver.HttpServer;
import de.aivot.prosuna.backend.core.exceptions.HttpConnectionException;
import de.aivot.prosuna.backend.core.exceptions.HttpResponseTooLargeException;
import de.aivot.prosuna.backend.core.models.HttpServiceHeaders;
import de.aivot.prosuna.backend.core.properties.HttpServiceProperties;
import de.aivot.prosuna.backend.core.services.AuthoredTargetHttpService;
import de.aivot.prosuna.backend.asset.services.AssetContentResolverService;
import de.aivot.prosuna.backend.elements.enums.AssetVisibility;
import de.aivot.prosuna.backend.elements.enums.InputMode;
import de.aivot.prosuna.backend.elements.enums.InputVariableSource;
import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.DerivedRuntimeElementData;
import de.aivot.prosuna.backend.elements.models.EffectiveElementValues;
import de.aivot.prosuna.backend.elements.models.elements.BaseInputElement;
import de.aivot.prosuna.backend.elements.models.elements.DynamicTextElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.AssetSelectInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.FileUploadInputElementItem;
import de.aivot.prosuna.backend.elements.models.elements.form.input.SecretSelectInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.ProcessDataKeyInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.SelectInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.TextInputElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.ReplicatingContainerLayoutElement;
import de.aivot.prosuna.backend.identity.models.IdentityDataMap;
import de.aivot.prosuna.backend.javascript.services.JavascriptEngineFactoryService;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.HttpActionNodeV1;
import de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.HttpActionNodeV1Config;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceAttachmentEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceAttachmentSetEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceEventEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceTaskEntity;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.process.enums.ProcessInstanceStatus;
import de.aivot.prosuna.backend.process.enums.ProcessNodeConfigurationValidationPhase;
import de.aivot.prosuna.backend.process.enums.ProcessTaskExecutionStep;
import de.aivot.prosuna.backend.process.enums.ProcessTaskStatus;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionException;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionIO;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionInvalidConfiguration;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionInvalidDataType;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionMissingValue;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionTaskConflict;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionUnknown;
import de.aivot.prosuna.backend.process.models.ProcessExecutionData;
import de.aivot.prosuna.backend.process.models.ProcessNodeExecutionLogger;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResult;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskCompleted;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeConfigurationValidationContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionInitContext;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceHistoryEventRepository;
import de.aivot.prosuna.backend.process.services.ProcessInstanceAttachmentService;
import de.aivot.prosuna.backend.process.services.ProcessInstanceAttachmentSetService;
import de.aivot.prosuna.backend.process.enums.TemplateOutputFormat;
import de.aivot.prosuna.backend.process.services.TemplateRenderService;
import de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown;
import de.aivot.prosuna.backend.process.utils.ProcessHistoryExecutionNotices;
import de.aivot.prosuna.backend.secrets.services.SecretService;
import de.aivot.prosuna.backend.secrets.entities.SecretEntity;
import de.aivot.prosuna.backend.storage.services.StorageService;
import de.aivot.prosuna.backend.utils.MultipartUtils;
import org.bouncycastle.asn1.DERNull;
import org.bouncycastle.asn1.pkcs.PKCSObjectIdentifiers;
import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.asn1.x509.AlgorithmIdentifier;
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter;
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder;
import org.bouncycastle.operator.ContentSigner;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.ssl.SslBundle;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.util.MultiValueMap;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.core.JacksonException;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.lang.reflect.Proxy;
import java.math.BigInteger;
import java.net.ConnectException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.cert.Certificate;
import java.security.cert.X509Certificate;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeoutException;
import javax.net.ssl.SSLHandshakeException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class HttpActionNodeV1Test {
    private static final Integer PROCESS_ID = 42;
    private static final Integer PROCESS_VERSION = 3;
    private static final Integer NODE_ID = 123;
    private static final Long PROCESS_INSTANCE_ID = 99L;
    private static final Long TASK_ID = 456L;

    private AuthoredTargetHttpService httpService;
    private AssetContentResolverService assetContentResolverService;
    private ProcessInstanceAttachmentService processInstanceAttachmentService;
    private ProcessInstanceAttachmentSetService processInstanceAttachmentSetService;
    private StorageService storageService;
    private SecretService secretService;
    private HttpActionNodeV1 node;
    private PassthroughTemplateRenderService templateRenderService;

    @BeforeEach
    void setUp() {
        httpService = mock(AuthoredTargetHttpService.class);
        assetContentResolverService = mock(AssetContentResolverService.class);
        processInstanceAttachmentService = mock(ProcessInstanceAttachmentService.class);
        processInstanceAttachmentSetService = mock(ProcessInstanceAttachmentSetService.class);
        storageService = mock(StorageService.class);
        secretService = mock(SecretService.class);

        templateRenderService = new PassthroughTemplateRenderService();
        node = new HttpActionNodeV1(
                httpService,
                new HttpServiceProperties(),
                templateRenderService,
                new JavascriptEngineFactoryService(List.of()),
                processInstanceAttachmentService,
                processInstanceAttachmentSetService,
                storageService,
                secretService,
                assetContentResolverService
        );
    }

    @Test
    void configurationLayout_ShouldDeserializeBasicAuthPasswordAsSecretSelection() throws Exception {
        var layout = node.loadConfigLayoutFromResource(
                new ClassPathResource("nodes/configs/HttpActionNodeV1Config.json")
        );

        assertTrue(layout.findChild(
                HttpActionNodeV1Config.BasicAuthConfig.PASSWORD_SECRET_KEY_FIELD_ID,
                SecretSelectInputElement.class
        ).isPresent());
    }

    @Test
    void getOutputs_ShouldExposeDynamicAndStructuredResponseTypes() {
        var processedResponseOutput = node
                .getOutputs()
                .stream()
                .filter(output -> "processedResponse".equals(output.key()))
                .findFirst()
                .orElseThrow();
        var headersOutput = node
                .getOutputs()
                .stream()
                .filter(output -> "headers".equals(output.key()))
                .findFirst()
                .orElseThrow();
        var filesOutput = node
                .getOutputs()
                .stream()
                .filter(output -> "files".equals(output.key()))
                .findFirst()
                .orElseThrow();

        assertEquals("unknown", processedResponseOutput.typeDefinition());
        assertEquals("Antwortdaten", processedResponseOutput.label());
        assertEquals("Record<string, Array<string>>", headersOutput.typeDefinition());
        assertEquals("Antwortheader", headersOutput.label());
        assertEquals("Dateiverweise", filesOutput.label());
        assertEquals(
                "Array<{ name: string; originalFileName: string; uri: string; size: number; }>",
                filesOutput.typeDefinition()
        );
    }

    @Test
    void getConfigurationLayout_ShouldEnableDynamicRuntimeValuesOnly() throws Exception {
        ReflectionTestUtils.setField(
                node,
                "configResource",
                new ClassPathResource("nodes/configs/HttpActionNodeV1Config.json")
        );

        var layout = node.getConfigurationLayout(null);
        assertEquals("HTTP-Schnittstelle aufrufen", node.getName());
        var port = node.getPorts(baseConfig("GET", "https://prosuna.test/api", "text", "200")).getFirst();
        assertEquals("success", port.key());
        assertEquals("Antwort verarbeitet", port.label());
        assertTrue(port.description().contains("Statuscode zugelassen"));
        assertEquals("Adresse der HTTP-Schnittstelle (URL)", layout.findChild("url", TextInputElement.class).orElseThrow().getLabel());
        var requestContentType = layout.findChild("requestContentType", SelectInputElement.class).orElseThrow();
        assertEquals("Format des Anfrageinhalts", requestContentType.getLabel());
        assertEquals("Ohne Anfrageinhalt", requestContentType.getOptions().stream()
                .filter(option -> "custom".equals(option.getValue())).findFirst().orElseThrow().getLabel());
        var path = layout.findChild("requestJsonProcessDataKey", ProcessDataKeyInputElement.class).orElseThrow();
        assertEquals("Vorgangsdatenpfad", path.getLabel());
        assertTrue(path.getHint().contains("Präfix $. steht für die Vorgangsdatenebene"));
        for (var fieldId : List.of("url", "bearerToken")) {
            var input = assertInstanceOf(BaseInputElement.class, layout.findChild(fieldId).orElseThrow());
            assertEquals(List.of(InputMode.values()), input.getInputModePolicy().allowedModes(), fieldId);
            assertEquals(List.of(InputVariableSource.values()), input.getInputModePolicy().allowedVariableSources(), fieldId);
        }
        for (var fieldId : List.of("url", "bearerToken", "responseFileName")) {
            var input = assertInstanceOf(DynamicTextElement.class, layout.findChild(fieldId).orElseThrow());
            assertEquals(
                    List.of(InputVariableSource.values()),
                    input.getDynamicTextPolicy().variableSuggestionSources(),
                    fieldId
            );
            assertEquals(TemplateOutputFormat.SingleLineText, input.getDynamicTextPolicy().outputFormat(), fieldId);
        }

        var username = layout.findChild("username").orElseThrow();
        assertNull(assertInstanceOf(BaseInputElement.class, username).getInputModePolicy());
        assertNull(assertInstanceOf(DynamicTextElement.class, username).getDynamicTextPolicy());

        var passwordSecret = assertInstanceOf(
                BaseInputElement.class,
                layout.findChild("passwordSecretKey").orElseThrow()
        );
        assertNull(passwordSecret.getInputModePolicy());
        assertFalse(passwordSecret instanceof DynamicTextElement);
    }

    @Test
    void init_ShouldBuildMultipartFieldsFromConfiguredRows() throws Exception {
        when(httpService.request(eq(HttpMethod.POST), any(), any(), any(), anyLong(), any(), any()))
                .thenReturn(ResponseEntity.ok("ok".getBytes(StandardCharsets.UTF_8)));

        var configuration = baseConfig("POST", "https://prosuna.test/api", "text", "200");
        configuration.requestData = new HttpActionNodeV1Config.RequestData();
        configuration.requestData.requestContentType = HttpActionNodeV1Config.RequestData.REQUEST_CONTENT_TYPE_OPT_MULTIPARTFORMDATA;
        configuration.requestData.requestFormFields = List.of(
                Map.of("name", "firstName", "value", "Anna"),
                Map.of("name", "status", "value", "done")
        );

        var result = assertInstanceOf(
                ProcessNodeExecutionResultTaskCompleted.class,
                node.init(context(configuration))
        );

        assertEquals("success", result.getViaPort());

        var bodyCaptor = ArgumentCaptor.forClass(Object.class);
        verify(httpService).request(eq(HttpMethod.POST), any(), bodyCaptor.capture(), any(), anyLong(), any(), any());

        @SuppressWarnings("unchecked")
        var builtBody = (MultiValueMap<String, Object>) bodyCaptor.getValue();
        assertEquals(List.of("Anna"), builtBody.get("firstName"));
        assertEquals(List.of("done"), builtBody.get("status"));
    }

    @Test
    void init_ShouldInsertValuesIntoHeadersAsOneLineAndIntoFormFieldsWithTheirLineBreaks() throws Exception {
        when(httpService.request(eq(HttpMethod.POST), any(), any(), any(), anyLong(), any(), any()))
                .thenReturn(ResponseEntity.ok("ok".getBytes(StandardCharsets.UTF_8)));

        var configuration = baseConfig("POST", "https://prosuna.test/api", "text", "200");
        configuration.additionalSettings = new HttpActionNodeV1Config.AdditionalSettings();
        configuration.additionalSettings.additionalHeaders = List.of(
                Map.of("field", "X-Antrag-{{ $.typ }}", "value", "{{ $.person.vorname }}")
        );
        configuration.requestData = new HttpActionNodeV1Config.RequestData();
        configuration.requestData.requestContentType = HttpActionNodeV1Config.RequestData.REQUEST_CONTENT_TYPE_OPT_MULTIPARTFORMDATA;
        configuration.requestData.requestFormFields = List.of(
                Map.of("name", "feld-{{ $.typ }}", "value", "{{ $.nachricht }}")
        );

        node.init(context(configuration));

        // Header lines must not be split, while the HTTP client encodes form fields, line breaks included.
        assertEquals(TemplateOutputFormat.SingleLineText, templateRenderService.outputFormats.get("X-Antrag-{{ $.typ }}"));
        assertEquals(TemplateOutputFormat.SingleLineText, templateRenderService.outputFormats.get("{{ $.person.vorname }}"));
        assertEquals(TemplateOutputFormat.SingleLineText, templateRenderService.outputFormats.get("feld-{{ $.typ }}"));
        assertEquals(TemplateOutputFormat.PlainText, templateRenderService.outputFormats.get("{{ $.nachricht }}"));
    }

    @Test
    void init_ShouldBuildJsonBodyFromProcessDataKey() throws Exception {
        when(httpService.request(eq(HttpMethod.POST), any(), any(), any(), anyLong(), any(), any()))
                .thenReturn(ResponseEntity.ok("ok".getBytes(StandardCharsets.UTF_8)));

        var configuration = baseConfig("POST", "https://prosuna.test/api", "text", "200");
        configuration.requestData = new HttpActionNodeV1Config.RequestData();
        configuration.requestData.requestContentType = HttpActionNodeV1Config.RequestData.REQUEST_CONTENT_TYPE_OPT_JSON;
        configuration.requestData.requestContentTypeJsonConfig = new HttpActionNodeV1Config.RequestData.RequestContentTypeJsonConfig();
        configuration.requestData.requestContentTypeJsonConfig.requestJsonSource = HttpActionNodeV1Config.RequestData.RequestContentTypeJsonConfig.REQUEST_JSON_SOURCE_OPT_VORGANGSDATEN;
        configuration.requestData.requestContentTypeJsonConfig.requestJsonProcessDataKey = "person";

        var result = assertInstanceOf(
                ProcessNodeExecutionResultTaskCompleted.class,
                node.init(context(configuration))
        );

        assertEquals("success", result.getViaPort());

        var bodyCaptor = ArgumentCaptor.forClass(Object.class);
        verify(httpService).request(eq(HttpMethod.POST), any(), bodyCaptor.capture(), any(), anyLong(), any(), any());
        assertEquals("{\"vorname\":\"Anna\"}", new String((byte[]) bodyCaptor.getValue(), StandardCharsets.UTF_8));
    }

    @ParameterizedTest
    @ValueSource(strings = {"text", "file", "json"})
    void init_ShouldKeepRejectionDetailsInTechnicalLogOnly(String responseType) throws Exception {
        var responseBody = "{\"error\":\"customerNumber is required (100%)\"}";
        when(httpService.request(eq(HttpMethod.GET), any(), any(), any(), anyLong(), any(), any()))
                .thenReturn(ResponseEntity
                        .status(HttpStatus.UNPROCESSABLE_ENTITY)
                        .header("X-Error-Code", "unprocessable")
                        .body(responseBody.getBytes(StandardCharsets.UTF_8)));

        var configuration = baseConfig("GET", "https://prosuna.test/api", responseType, "200");

        var exception = assertThrows(
                ProcessNodeExecutionExceptionIO.class,
                () -> node.init(context(configuration))
        );
        assertEquals("Die HTTP-Schnittstelle hat mit dem Statuscode 422 geantwortet. Für diese Aufgabe sind folgende Statuscodes zugelassen: [200].", exception.getMessage());
        assertNotNull(exception.getCause());
        assertTrue(exception.getCause().getMessage().contains(responseBody));

        var repository = mock(ProcessInstanceHistoryEventRepository.class);
        new ProcessNodeExecutionLogger(PROCESS_INSTANCE_ID, TASK_ID, null, null, repository).logException(exception);
        var eventCaptor = ArgumentCaptor.forClass(ProcessInstanceEventEntity.class);
        verify(repository).save(eventCaptor.capture());
        var event = eventCaptor.getValue();
        assertTrue(event.getTechnical());
        assertEquals(exception.getMessage(), event.getMessage());
        assertEquals(exception.getCause().getMessage(), event.getDetails().get("causeMessage"));
        // A file response only reads the size limit of the attachment storage; nothing is stored.
        verify(processInstanceAttachmentService, never()).create(any(), any());
        verifyNoInteractions(processInstanceAttachmentSetService);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "https://user:private-password@prosuna.test/private path?token=private-token",
            "https://user:private-password@prosuna.test/private-path?token=private token",
            // The JDK client accepts no underscore in a host name.
            "http://user:private-password@fach_system:9/private-path?token=private-token"
    })
    void init_ShouldReportInvalidUriWithoutExposingTheOriginalUrl(String url) {
        var exception = assertThrows(ProcessNodeExecutionExceptionInvalidConfiguration.class,
                () -> nodeWithRealHttpService().init(context(baseConfig("GET", url, "text", "200"))));

        assertEquals("Die Zieladresse (URL) für den HTTP-Aufruf ist ungültig. Prüfen Sie Protokoll und Hostnamen und ob Leerzeichen und Sonderzeichen kodiert sind.", exception.getMessage());
        assertNoMessageContains("private", exception);
    }

    @Test
    void init_ShouldReportConnectionFailuresWithoutTheUrl() {
        var configuration = baseConfig("GET", "http://user:private-password@127.0.0.1:9/private-path?token=private-token", "text", "200");

        var exception = assertThrows(ProcessNodeExecutionExceptionIO.class,
                () -> nodeWithRealHttpService("127.0.0.1").init(context(configuration)));

        assertInstanceOf(ConnectException.class, exception.getCause().getCause());
        assertNotSent(exception);
        assertNoMessageContains("private", exception);
    }

    private static List<IOException> failuresWithoutAConnection() {
        return List.of(new ConnectException("unknown host"), new HttpConnectTimeoutException("timeout"), new SSLHandshakeException("certificate"));
    }

    @ParameterizedTest
    @MethodSource("failuresWithoutAConnection")
    void init_ShouldNotAskToCheckTheTargetSystemWithoutAConnection(IOException cause) throws Exception {
        when(httpService.request(eq(HttpMethod.GET), any(), any(), any(), anyLong(), any(), any())).thenThrow(new HttpConnectionException(cause));

        assertNotSent(assertThrows(ProcessNodeExecutionExceptionIO.class,
                () -> node.init(context(baseConfig("GET", "https://prosuna.test/api", "text", "200")))));
    }

    @Test
    void init_ShouldAskToCheckTheTargetSystemIfItDoesNotAnswerInTime() throws Exception {
        var answer = new CountDownLatch(1);
        var server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            try {
                answer.await();
            } catch (InterruptedException ignored) {
                // The test has ended.
            }
            exchange.close();
        });
        server.start();
        try {
            var configuration = baseConfig("GET", "http://127.0.0.1:" + server.getAddress().getPort(), "text", "200");

            var exception = assertThrows(ProcessNodeExecutionExceptionIO.class,
                    () -> nodeWithRealHttpService("127.0.0.1").init(context(configuration)));

            assertInstanceOf(HttpTimeoutException.class, exception.getCause().getCause());
            assertCommunicationOutcomeUnknown(exception);
        } finally {
            answer.countDown();
            server.stop(0);
        }
    }

    @Test
    void init_ShouldReportAnInvalidRedirectTargetWithoutQuotingIt() throws Exception {
        var server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            exchange.getResponseHeaders().add("Location", "/private path");
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });
        server.start();
        try {
            var configuration = baseConfig("GET", "http://127.0.0.1:" + server.getAddress().getPort(), "text", "200");

            var exception = assertThrows(ProcessNodeExecutionExceptionIO.class,
                    () -> nodeWithRealHttpService("127.0.0.1").init(context(configuration)));

            assertCommunicationOutcomeUnknown(exception);
            assertNoMessageContains("private", exception);
        } finally {
            server.stop(0);
        }
    }

    /** The first server can have processed the request, although the connection to the next one fails. */
    @ParameterizedTest
    @ValueSource(ints = {301, 302, 303, 307, 308})
    void init_ShouldAskToCheckTheTargetSystemIfARedirectCannotBeFollowed(int status) throws Exception {
        var requests = new CopyOnWriteArrayList<String>();

        var exception = initWithRedirect(ProcessNodeExecutionExceptionIO.class, status, "http://127.0.0.1:9/private", requests);

        assertInstanceOf(ConnectException.class, exception.getCause().getCause());
        assertCommunicationOutcomeUnknown(exception);
        assertNoMessageContains("private", exception);
        assertEquals(List.of("POST /"), requests);
    }

    @Test
    void init_ShouldAskToCheckTheTargetSystemIfItRedirectsToABlockedAddress() throws Exception {
        var requests = new CopyOnWriteArrayList<String>();

        var exception = initWithRedirect(ProcessNodeExecutionExceptionInvalidConfiguration.class, 303, "http://127.0.0.2/", requests);

        assertTrue(exception.getMessage().startsWith("Die Adresse „127.0.0.2“ ist für HTTP-Aufrufe aus Prozessen gesperrt"));
        assertAdvice(exception, true);
        assertEquals(List.of("POST /"), requests);
    }

    @Test
    void init_ShouldAskToCheckTheTargetSystemIfTheRedirectIsAnsweredWithAnError() throws Exception {
        var requests = new CopyOnWriteArrayList<String>();

        var exception = initWithRedirect(ProcessNodeExecutionExceptionIO.class, 303, "/missing", requests);

        assertTrue(exception.getMessage().startsWith("Die HTTP-Schnittstelle hat mit dem Statuscode 404 geantwortet."));
        assertAdvice(exception, true);
        assertEquals(List.of("POST /", "GET /missing"), requests);
    }

    /** Sends a POST request to a server that redirects it and answers the next request with 404. */
    private <T extends Exception> T initWithRedirect(Class<T> expected, int status, String location, List<String> requests) throws Exception {
        var server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            requests.add(exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath());
            exchange.getResponseHeaders().add("Location", location);
            exchange.sendResponseHeaders(requests.size() == 1 ? status : 404, -1);
            exchange.close();
        });
        server.start();
        try {
            var configuration = baseConfig("POST", "http://127.0.0.1:" + server.getAddress().getPort() + "/", "text", "200");
            return assertThrows(expected, () -> nodeWithRealHttpService("127.0.0.1").init(context(configuration)));
        } finally {
            server.stop(0);
        }
    }

    /** Staff need the reason and the advice to decide about a repetition. */
    @ParameterizedTest
    @CsvSource({"200, true", "202, true", "302, true", "500, true", "400, false", "404, false"})
    void init_ShouldAskToCheckTheTargetSystemUnlessItRejectsTheRequest(int status, boolean advice) throws Exception {
        when(httpService.request(eq(HttpMethod.POST), any(), any(), any(), anyLong(), any(), any()))
                .thenReturn(ResponseEntity.status(status).body("kein JSON".getBytes(StandardCharsets.UTF_8)));

        var exception = assertThrows(ProcessNodeExecutionException.class,
                () -> node.init(context(baseConfig("POST", "https://prosuna.test/api", "json", "200"))));

        assertEquals(status == 200 ? "Die Antwort der HTTP-Schnittstelle konnte nicht als JSON verarbeitet werden."
                : "Die HTTP-Schnittstelle hat mit dem Statuscode %d geantwortet. Für diese Aufgabe sind folgende Statuscodes zugelassen: [200].".formatted(status),
                exception.getMessage());
        assertAdvice(exception, advice);
    }

    private static void assertAdvice(ProcessNodeExecutionException exception, boolean expected) {
        assertEquals(expected ? exception.getMessage() + " Das Zielsystem kann die Anfrage bereits verarbeitet haben. Prüfen Sie dies, bevor Sie die Aufgabe erneut ausführen." : null,
                exception.getHistoryMessage());
        assertEquals(expected, ProcessHistoryExecutionNotices.isNotice(exception.getHistoryDetails()));
    }

    @Test
    void init_ShouldPreserveConnectionFailureCauseWithoutExposingClientDetails() throws Exception {
        var cause = new HttpConnectionException(new IOException("internal host detail 100%"));
        when(httpService.request(eq(HttpMethod.GET), any(), any(), any(), anyLong(), any(), any())).thenThrow(cause);

        var exception = assertThrows(ProcessNodeExecutionExceptionIO.class,
                () -> node.init(context(baseConfig("GET", "https://prosuna.test/api", "text", "200"))));

        assertCommunicationOutcomeUnknown(exception);
        assertSame(cause, exception.getCause());
    }

    @Test
    void init_ShouldPreserveUnexpectedFailureCauseWithoutExposingClientDetails() throws Exception {
        var cause = new IllegalStateException("internal client detail 100%");
        when(httpService.request(eq(HttpMethod.GET), any(), any(), any(), anyLong(), any(), any())).thenThrow(cause);

        var exception = assertThrows(ProcessNodeExecutionExceptionUnknown.class,
                () -> node.init(context(baseConfig("GET", "https://prosuna.test/api", "text", "200"))));

        assertEquals("Die HTTP-Anfrage konnte nicht vorbereitet oder ausgeführt werden.", exception.getMessage());
        assertSame(cause, exception.getCause());
    }

    @Test
    void init_ShouldPreserveJsonParserCauseWithoutExposingResponseContents() throws Exception {
        when(httpService.request(eq(HttpMethod.GET), any(), any(), any(), anyLong(), any(), any()))
                .thenReturn(ResponseEntity.ok("{\"credential\":\"internal-100%\"".getBytes(StandardCharsets.UTF_8)));

        var exception = assertThrows(ProcessNodeExecutionExceptionInvalidDataType.class,
                () -> node.init(context(baseConfig("GET", "https://prosuna.test/api", "json", "200"))));

        assertEquals("Die Antwort der HTTP-Schnittstelle konnte nicht als JSON verarbeitet werden.", exception.getMessage());
        assertInstanceOf(JacksonException.class, exception.getCause());
    }

    @ParameterizedTest
    @CsvSource({
            "basic, Geben Sie den Nutzernamen und das gespeicherte Passwort für die Basic-Authentifizierung an.",
            "bearer, Geben Sie den Bearer-Token für den Zugang zur HTTP-Schnittstelle an."
    })
    void init_ShouldExplainMissingAuthenticationSettings(String authMethod, String expectedMessage) {
        var configuration = baseConfig("GET", "https://prosuna.test/api", "text", "200");
        configuration.authMethod = authMethod;

        var exception = assertThrows(ProcessNodeExecutionExceptionInvalidConfiguration.class,
                () -> node.init(context(configuration)));

        assertEquals(expectedMessage, exception.getMessage());
        verifyNoInteractions(httpService);
    }

    @Test
    void init_ShouldPreservePasswordDecryptionCauseWithoutExposingSecretDetails() throws Exception {
        var configuration = baseConfig("GET", "https://prosuna.test/api", "text", "200");
        configuration.authMethod = "basic";
        configuration.basicAuthConfig = new HttpActionNodeV1Config.BasicAuthConfig();
        configuration.basicAuthConfig.username = "service-user";
        var secretKey = UUID.randomUUID();
        configuration.basicAuthConfig.passwordSecretKey = secretKey.toString();
        var secret = new SecretEntity();
        secret.setKey(secretKey);
        var cause = new IllegalStateException("internal decryption detail 100%");
        when(secretService.retrieve(secretKey)).thenReturn(Optional.of(secret));
        when(secretService.decrypt(secret)).thenThrow(cause);

        var exception = assertThrows(ProcessNodeExecutionExceptionUnknown.class,
                () -> node.init(context(configuration)));

        assertEquals("Das gespeicherte Passwort für die Basic-Authentifizierung konnte nicht gelesen werden.", exception.getMessage());
        assertSame(cause, exception.getCause());
        verifyNoInteractions(httpService);
    }

    @Test
    void init_ShouldPreserveResponseAttachmentStorageCauseWithoutExposingStorageDetails() throws Exception {
        when(httpService.request(eq(HttpMethod.GET), any(), any(), any(), anyLong(), any(), any()))
                .thenReturn(ResponseEntity.ok("file".getBytes(StandardCharsets.UTF_8)));
        var cause = ResponseException.internalServerError("internal storage detail 100%");
        when(processInstanceAttachmentService.create(any(), any())).thenThrow(cause);

        var exception = assertThrows(ProcessNodeExecutionExceptionUnknown.class,
                () -> node.init(context(baseConfig("GET", "https://prosuna.test/file", "file", "200"))));

        assertEquals("Die als Datei empfangene HTTP-Antwort konnte nicht als Anlage zum Vorgang gespeichert werden.", exception.getMessage());
        assertSame(cause, exception.getCause());
        assertAdvice(exception, true);
    }

    @Test
    void init_ShouldRemoveNulCharactersFromTheFileNameOfTheResponse() throws Exception {
        when(httpService.request(eq(HttpMethod.GET), any(), any(), any(), anyLong(), any(), any()))
                .thenReturn(ResponseEntity.ok()
                        .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename*=UTF-8''ant%00wort.pdf")
                        .body("pdf".getBytes(StandardCharsets.UTF_8)));
        when(processInstanceAttachmentService.create(any(), any()))
                .thenAnswer(invocation -> invocation.getArgument(1, ProcessInstanceAttachmentEntity.class).setKey(UUID.randomUUID()));

        var result = node.init(context(baseConfig("GET", "https://prosuna.test/file", "file", "200")));

        assertEquals("antwort.pdf", result.getNodeData().get("fileName"));
    }

    @Test
    void init_ShouldStoreFileResponseAsAttachment() throws Exception {
        when(httpService.request(eq(HttpMethod.GET), any(), any(), any(), anyLong(), any(), any()))
                .thenReturn(ResponseEntity
                        .status(HttpStatus.OK)
                        .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"fallback.pdf\"")
                        .header(HttpHeaders.CONTENT_TYPE, "application/pdf")
                        .body("pdf".getBytes(StandardCharsets.UTF_8)));

        when(processInstanceAttachmentService.create(any(), any()))
                .thenAnswer(invocation -> {
                    var attachment = invocation.getArgument(1, ProcessInstanceAttachmentEntity.class);
                    return attachment
                            .setKey(UUID.randomUUID())
                            .setStorageProviderId(7)
                            .setStoragePathFromRoot("attachments/document.pdf");
                });

        var configuration = baseConfig("GET", "https://prosuna.test/file", "file", "200");
        configuration.responseConfig.responseFileName = "document.pdf";

        var result = assertInstanceOf(
                ProcessNodeExecutionResultTaskCompleted.class,
                node.init(context(configuration))
        );

        assertEquals("success", result.getViaPort());
        assertEquals("document.pdf", result.getNodeData().get("fileName"));
        assertEquals("application/pdf", result.getNodeData().get("mimeType"));
        assertEquals(3, result.getNodeData().get("sizeBytes"));
        assertNull(result.getNodeData().get("rawBody"));
        assertNull(result.getNodeData().get("processedResponse"));
        assertNotNull(result.getNodeData().get("attachmentKey"));

        @SuppressWarnings("unchecked")
        var files = (List<FileUploadInputElementItem>) result.getNodeData().get("files");
        assertEquals(1, files.size());
        assertEquals("document.pdf", files.getFirst().getName());
        assertEquals("document.pdf", files.getFirst().getOriginalFileName());
        assertEquals(3, files.getFirst().getSize());
        assertTrue(files.getFirst().getUri().startsWith("process-instance-attachment:"));
    }

    @Test
    void getConfigurationLayout_ShouldOfferQueryParametersAllProcessDataAndNoWildcardPaths() throws Exception {
        ReflectionTestUtils.setField(node, "configResource", new ClassPathResource("nodes/configs/HttpActionNodeV1Config.json"));

        var layout = node.getConfigurationLayout(null);

        assertTrue(layout.findChild("queryParameters").isPresent());
        var source = layout.findChild("requestJsonSource", SelectInputElement.class).orElseThrow();
        assertEquals("Alle Vorgangsdaten", source.getOptions().stream()
                .filter(option -> "allProcessData".equals(option.getValue())).findFirst().orElseThrow().getLabel());
        // The JSON source resolves exactly one value, so a wildcard path would only fail at runtime.
        var path = layout.findChild("requestJsonProcessDataKey", ProcessDataKeyInputElement.class).orElseThrow();
        assertEquals(Boolean.TRUE, path.getDisableWildCards());
    }

    @Test
    void init_ShouldEncodeQueryParametersAndKeepTheQueryOfTheUrl() throws Exception {
        when(httpService.request(eq(HttpMethod.GET), any(), any(), any(), anyLong(), any(), any()))
                .thenReturn(ResponseEntity.ok("ok".getBytes(StandardCharsets.UTF_8)));

        var configuration = baseConfig("GET", "https://prosuna.test/api?fix=1", "text", "200");
        configuration.queryParameters = List.of(
                Map.of("name", "suche", "value", "Müller & Söhne+Co"),
                Map.of("name", "a b", "value", "x=y#z")
        );

        node.init(context(configuration));

        var uriCaptor = ArgumentCaptor.forClass(java.net.URI.class);
        verify(httpService).request(eq(HttpMethod.GET), uriCaptor.capture(), any(), any(), anyLong(), any(), any());
        assertEquals(
                "https://prosuna.test/api?fix=1&suche=M%C3%BCller%20%26%20S%C3%B6hne%2BCo&a%20b=x%3Dy%23z",
                uriCaptor.getValue().toString()
        );
        assertEquals(TemplateOutputFormat.SingleLineText, templateRenderService.outputFormats.get("Müller & Söhne+Co"));
    }

    @Test
    void init_ShouldRejectQueryParameterWithoutName() {
        var configuration = baseConfig("GET", "https://prosuna.test/api", "text", "200");
        configuration.queryParameters = List.of(Map.of("name", " ", "value", "1"));

        var exception = assertThrows(ProcessNodeExecutionExceptionInvalidConfiguration.class,
                () -> node.init(context(configuration)));

        assertEquals("Geben Sie für jeden URL-Parameter einen Parameternamen an.", exception.getMessage());
        verifyNoInteractions(httpService);
    }

    @Test
    void init_ShouldReportDisallowedStatusBeforeReadingTheResponse() throws Exception {
        when(httpService.request(eq(HttpMethod.GET), any(), any(), any(), anyLong(), any(), any()))
                .thenReturn(ResponseEntity
                        .status(HttpStatus.INTERNAL_SERVER_ERROR)
                        .body("<html>Interner Fehler</html>".getBytes(StandardCharsets.UTF_8)));

        var exception = assertThrows(ProcessNodeExecutionExceptionIO.class,
                () -> node.init(context(baseConfig("GET", "https://prosuna.test/api", "json", "201", "200"))));

        assertEquals("Die HTTP-Schnittstelle hat mit dem Statuscode 500 geantwortet. Für diese Aufgabe sind folgende Statuscodes zugelassen: [200, 201].", exception.getMessage());
        assertTrue(exception.getCause().getMessage().contains("<html>Interner Fehler</html>"));
    }

    @Test
    void init_ShouldAllowStatus200WithoutConfiguredStatusCodes() throws Exception {
        when(httpService.request(eq(HttpMethod.GET), any(), any(), any(), anyLong(), any(), any()))
                .thenReturn(ResponseEntity.ok("{\"id\":7}".getBytes(StandardCharsets.UTF_8)));

        var result = assertInstanceOf(ProcessNodeExecutionResultTaskCompleted.class,
                node.init(context(baseConfig("GET", "https://prosuna.test/api", "json"))));

        assertEquals("success", result.getViaPort());
        assertEquals(200, result.getNodeData().get("statusCode"));
        assertEquals(Map.of("id", 7), result.getNodeData().get("processedResponse"));
        assertEquals("{\"id\":7}", result.getNodeData().get("rawBody"));
    }

    @Test
    void init_ShouldRejectInvalidStatusCodeConfiguration() {
        var exception = assertThrows(ProcessNodeExecutionExceptionInvalidConfiguration.class,
                () -> node.init(context(baseConfig("GET", "https://prosuna.test/api", "text", "2xx"))));

        assertEquals("Der zugelassene HTTP-Statuscode „2xx“ ist ungültig. Geben Sie eine ganze Zahl von 100 bis 599 an.", exception.getMessage());
        verifyNoInteractions(httpService);
    }

    @Test
    void init_ShouldSendAllProcessDataAsJson() throws Exception {
        when(httpService.request(eq(HttpMethod.POST), any(), any(), any(), anyLong(), any(), any()))
                .thenReturn(ResponseEntity.ok("ok".getBytes(StandardCharsets.UTF_8)));

        var configuration = baseConfig("POST", "https://prosuna.test/api", "text", "200");
        configuration.requestData = new HttpActionNodeV1Config.RequestData();
        configuration.requestData.requestContentType = HttpActionNodeV1Config.RequestData.REQUEST_CONTENT_TYPE_OPT_JSON;
        configuration.requestData.requestContentTypeJsonConfig = new HttpActionNodeV1Config.RequestData.RequestContentTypeJsonConfig();
        configuration.requestData.requestContentTypeJsonConfig.requestJsonSource = HttpActionNodeV1Config.RequestData.RequestContentTypeJsonConfig.REQUEST_JSON_SOURCE_OPT_ALLE_VORGANGSDATEN;

        node.init(context(configuration));

        var bodyCaptor = ArgumentCaptor.forClass(Object.class);
        verify(httpService).request(eq(HttpMethod.POST), any(), bodyCaptor.capture(), any(), anyLong(), any(), any());
        assertEquals("{\"person\":{\"vorname\":\"Anna\"}}", new String((byte[]) bodyCaptor.getValue(), StandardCharsets.UTF_8));
    }

    @Test
    void init_ShouldEncodeFormUrlEncodedBody() throws Exception {
        when(httpService.request(eq(HttpMethod.POST), any(), any(), any(), anyLong(), any(), any()))
                .thenReturn(ResponseEntity.ok("ok".getBytes(StandardCharsets.UTF_8)));

        var configuration = baseConfig("POST", "https://prosuna.test/api", "text", "200");
        configuration.requestData = new HttpActionNodeV1Config.RequestData();
        configuration.requestData.requestContentType = HttpActionNodeV1Config.RequestData.REQUEST_CONTENT_TYPE_OPT_FORMURLENCODED;
        configuration.requestData.requestFormFields = List.of(
                Map.of("name", "name", "value", "Anna Maria"),
                Map.of("name", "notiz", "value", "a&b=c")
        );

        node.init(context(configuration));

        var bodyCaptor = ArgumentCaptor.forClass(Object.class);
        var headersCaptor = ArgumentCaptor.forClass(HttpServiceHeaders.class);
        verify(httpService).request(eq(HttpMethod.POST), any(), bodyCaptor.capture(), headersCaptor.capture(), anyLong(), any(), any());
        assertEquals("name=Anna+Maria&notiz=a%26b%3Dc", bodyCaptor.getValue());
        assertEquals("application/x-www-form-urlencoded", headersOf(headersCaptor.getValue()).get("Content-Type"));
    }

    @Test
    void init_ShouldSendNoBodyWithoutRequestContent() throws Exception {
        when(httpService.request(eq(HttpMethod.POST), any(), any(), any(), anyLong(), any(), any()))
                .thenReturn(ResponseEntity.ok("ok".getBytes(StandardCharsets.UTF_8)));

        var configuration = baseConfig("POST", "https://prosuna.test/api", "text", "200");
        configuration.requestData = new HttpActionNodeV1Config.RequestData();
        configuration.requestData.requestContentType = HttpActionNodeV1Config.RequestData.REQUEST_CONTENT_TYPE_OPT_MANUELL;

        node.init(context(configuration));

        verify(httpService).request(eq(HttpMethod.POST), any(), isNull(), any(), anyLong(), isNull(), any());
    }

    @Test
    void init_ShouldSendBearerToken() throws Exception {
        when(httpService.request(eq(HttpMethod.GET), any(), any(), any(), anyLong(), any(), any()))
                .thenReturn(ResponseEntity.ok("ok".getBytes(StandardCharsets.UTF_8)));

        var configuration = baseConfig("GET", "https://prosuna.test/api", "text", "200");
        configuration.authMethod = "bearer";
        configuration.bearerAuthConfig = new HttpActionNodeV1Config.BearerAuthConfig();
        configuration.bearerAuthConfig.bearerToken = " token-123 ";

        node.init(context(configuration));

        var headersCaptor = ArgumentCaptor.forClass(HttpServiceHeaders.class);
        verify(httpService).request(eq(HttpMethod.GET), any(), any(), headersCaptor.capture(), anyLong(), any(), any());
        assertEquals("Bearer token-123", headersOf(headersCaptor.getValue()).get("Authorization"));
    }

    @Test
    void cleanConfigurationForExport_ShouldRemoveTheStoredPasswordReference() {
        var configuration = new AuthoredElementValues()
                .putLiteral("username", "service-user")
                .putLiteral("passwordSecretKey", UUID.randomUUID().toString());

        var cleaned = node.cleanConfigurationForExport(configuration);

        assertFalse(cleaned.containsKey("passwordSecretKey"));
        assertTrue(cleaned.containsKey("username"));
    }

    @Test
    void getConfigurationLayout_ShouldOfferSecretsClientCertificateFreeBodyXmlAndFileFieldNames() throws Exception {
        ReflectionTestUtils.setField(node, "configResource", new ClassPathResource("nodes/configs/HttpActionNodeV1Config.json"));

        var layout = node.getConfigurationLayout(null);

        var authMethod = layout.findChild("authMethod", SelectInputElement.class).orElseThrow();
        assertEquals("Bearer-Token (gespeichertes Geheimnis)", optionLabel(authMethod, "bearerSecret"));
        assertTrue(layout.findChild("bearerTokenSecretKey", SecretSelectInputElement.class).isPresent());
        var certificate = layout.findChild("clientCertificateAssetKey", AssetSelectInputElement.class).orElseThrow();
        // A PKCS#12 file holds the private key, so public assets must not be offered.
        assertEquals(AssetVisibility.Private, certificate.getAssetVisibility());
        assertTrue(layout.findChild("clientCertificateSecretKey", SecretSelectInputElement.class).isPresent());
        var contentType = layout.findChild("requestContentType", SelectInputElement.class).orElseThrow();
        assertEquals("Freier Inhalt mit Low-Code", optionLabel(contentType, "lowCodeText"));
        assertTrue(layout.findChild("requestBodyLowCode").isPresent());
        assertTrue(layout.findChild("requestBodyContentType", TextInputElement.class).isPresent());
        var responseType = layout.findChild("responseBodyType", SelectInputElement.class).orElseThrow();
        assertEquals("XML (als JSON-Struktur)", optionLabel(responseType, "xml"));
        var secretHeaders = layout.findChild("secretHeaders", ReplicatingContainerLayoutElement.class).orElseThrow();
        assertTrue(secretHeaders.findChild("secretHeaderSecretKey", SecretSelectInputElement.class).isPresent());
        var parts = layout.findChild("requestFormAttachmentParts", ReplicatingContainerLayoutElement.class).orElseThrow();
        assertTrue(parts.findChild("attachmentPartFieldName", TextInputElement.class).isPresent());
        // None of the new fields may run scripts or read process data on their own.
        for (var fieldId : List.of("bearerTokenSecretKey", "clientCertificateSecretKey", "requestBodyContentType", "secretHeaderName", "attachmentPartFieldName")) {
            assertNull(assertInstanceOf(BaseInputElement.class, layout.findChild(fieldId).orElseThrow()).getInputModePolicy(), fieldId);
        }
    }

    @Test
    void init_ShouldSendBearerTokenFromStoredSecret() throws Exception {
        stubOkResponse(HttpMethod.GET);
        var configuration = baseConfig("GET", "https://prosuna.test/api", "text", "200");
        configuration.authMethod = "bearerSecret";
        configuration.bearerSecretAuthConfig = new HttpActionNodeV1Config.BearerSecretAuthConfig();
        configuration.bearerSecretAuthConfig.bearerTokenSecretKey = storedSecret(" token-aus-geheimnis \n");

        node.init(context(configuration));

        assertEquals("Bearer token-aus-geheimnis", headersOf(capturedHeaders(HttpMethod.GET)).get("Authorization"));
    }

    @Test
    void init_ShouldRequireTheSecretOfTheStoredBearerToken() {
        var configuration = baseConfig("GET", "https://prosuna.test/api", "text", "200");
        configuration.authMethod = "bearerSecret";

        var exception = assertThrows(ProcessNodeExecutionExceptionMissingValue.class, () -> node.init(context(configuration)));

        assertEquals("Wählen Sie das gespeicherte Geheimnis mit dem Bearer-Token aus.", exception.getMessage());
        verifyNoInteractions(httpService);
    }

    @Test
    void init_ShouldSendHeadersFromStoredSecrets() throws Exception {
        stubOkResponse(HttpMethod.GET);
        var configuration = baseConfig("GET", "https://prosuna.test/api", "text", "200");
        configuration.additionalSettings = new HttpActionNodeV1Config.AdditionalSettings();
        configuration.additionalSettings.additionalHeaders = List.of(Map.of("field", "X-API-Key", "value", "wird ersetzt"));
        configuration.additionalSettings.secretHeaders = List.of(secretHeader(" X-API-Key ", storedSecret("api-key-123")));

        node.init(context(configuration));

        assertEquals(Map.of("X-API-Key", "api-key-123"), headersOf(capturedHeaders(HttpMethod.GET)));
        // The client would forward the header to another origin.
        assertFalse(capturedFollowRedirects());
    }

    @Test
    void init_ShouldFollowRedirectsWithoutSecretHeadersOrClientCertificate() throws Exception {
        stubOkResponse(HttpMethod.GET);
        var configuration = baseConfig("GET", "https://prosuna.test/api", "text", "200");
        configuration.additionalSettings = new HttpActionNodeV1Config.AdditionalSettings();
        configuration.additionalSettings.additionalHeaders = List.of(Map.of("field", "Accept", "value", "text/plain"));
        configuration.additionalSettings.secretHeaders = List.of();

        node.init(context(configuration));

        assertTrue(capturedFollowRedirects());
    }

    @Test
    void init_ShouldRejectSecretHeaderWithoutName() {
        var configuration = baseConfig("GET", "https://prosuna.test/api", "text", "200");
        configuration.additionalSettings = new HttpActionNodeV1Config.AdditionalSettings();
        configuration.additionalSettings.secretHeaders = List.of(secretHeader(" ", UUID.randomUUID().toString()));

        var exception = assertThrows(ProcessNodeExecutionExceptionInvalidConfiguration.class, () -> node.init(context(configuration)));

        assertEquals("Geben Sie für jeden HTTP-Header aus einem Geheimnis einen Headernamen an.", exception.getMessage());
    }

    @Test
    void init_ShouldSendFreeBodyFromLowCodeInTheCharsetOfItsContentType() throws Exception {
        stubOkResponse(HttpMethod.POST);
        var configuration = baseConfig("POST", "https://prosuna.test/api", "text", "200");
        configuration.requestData = new HttpActionNodeV1Config.RequestData();
        configuration.requestData.requestContentType = HttpActionNodeV1Config.RequestData.REQUEST_CONTENT_TYPE_OPT_FREIER_INHALT;
        configuration.requestData.requestBodyLowCode = "'<antrag><name>' + $.person.vorname + ' Müller</name></antrag>'";
        configuration.requestData.requestBodyContentType = "application/xml; charset=ISO-8859-1";

        node.init(context(configuration));

        var body = (byte[]) capturedBody(HttpMethod.POST);
        assertEquals("<antrag><name>Anna Müller</name></antrag>", new String(body, StandardCharsets.ISO_8859_1));
        assertEquals("application/xml;charset=ISO-8859-1", headersOf(capturedHeaders(HttpMethod.POST)).get("Content-Type"));
    }

    @Test
    void init_ShouldSendFreeBodyAsUtf8TextWithoutContentType() throws Exception {
        stubOkResponse(HttpMethod.PUT);
        var configuration = baseConfig("PUT", "https://prosuna.test/api", "text", "200");
        configuration.requestData = new HttpActionNodeV1Config.RequestData();
        configuration.requestData.requestContentType = HttpActionNodeV1Config.RequestData.REQUEST_CONTENT_TYPE_OPT_FREIER_INHALT;
        configuration.requestData.requestBodyLowCode = "'Grüße'";

        node.init(context(configuration));

        assertEquals("Grüße", new String((byte[]) capturedBody(HttpMethod.PUT), StandardCharsets.UTF_8));
        assertEquals("text/plain;charset=UTF-8", headersOf(capturedHeaders(HttpMethod.PUT)).get("Content-Type"));
    }

    @Test
    void init_ShouldRejectFreeBodyThatIsNoText() {
        var configuration = baseConfig("POST", "https://prosuna.test/api", "text", "200");
        configuration.requestData = new HttpActionNodeV1Config.RequestData();
        configuration.requestData.requestContentType = HttpActionNodeV1Config.RequestData.REQUEST_CONTENT_TYPE_OPT_FREIER_INHALT;
        configuration.requestData.requestBodyLowCode = "42";

        var exception = assertThrows(ProcessNodeExecutionExceptionInvalidDataType.class, () -> node.init(context(configuration)));

        assertTrue(exception.getMessage().startsWith("Das Low-Code-Skript für den Anfrageinhalt muss einen Text zurückgeben"));
        verifyNoInteractions(httpService);
    }

    @Test
    void init_ShouldRejectFreeBodyThatTheCharsetCannotRepresent() {
        var configuration = baseConfig("POST", "https://prosuna.test/api", "text", "200");
        configuration.requestData = new HttpActionNodeV1Config.RequestData();
        configuration.requestData.requestContentType = HttpActionNodeV1Config.RequestData.REQUEST_CONTENT_TYPE_OPT_FREIER_INHALT;
        configuration.requestData.requestBodyLowCode = "'100 €'";
        configuration.requestData.requestBodyContentType = "text/plain; charset=ISO-8859-1";

        var exception = assertThrows(ProcessNodeExecutionExceptionInvalidConfiguration.class, () -> node.init(context(configuration)));

        assertEquals("Der Anfrageinhalt enthält Zeichen, die sich im Zeichensatz ISO-8859-1 nicht darstellen lassen. Geben Sie im Content-Type einen anderen Zeichensatz an, zum Beispiel UTF-8.", exception.getMessage());
        verifyNoInteractions(httpService);
    }

    @Test
    void init_ShouldUseTheConfiguredContentTypeForJson() throws Exception {
        stubOkResponse(HttpMethod.POST);
        var configuration = jsonConfig("person");
        configuration.requestData.requestBodyContentType = "application/fhir+json";

        node.init(context(configuration));

        assertEquals("application/fhir+json", headersOf(capturedHeaders(HttpMethod.POST)).get("Content-Type"));
        assertEquals("{\"vorname\":\"Anna\"}", new String((byte[]) capturedBody(HttpMethod.POST), StandardCharsets.UTF_8));
    }

    @Test
    void init_ShouldRejectAnInvalidContentType() {
        var configuration = jsonConfig("person");
        configuration.requestData.requestBodyContentType = "json";

        var exception = assertThrows(ProcessNodeExecutionExceptionInvalidConfiguration.class, () -> node.init(context(configuration)));

        assertEquals("Der Content-Type „json“ ist ungültig. Geben Sie ihn zum Beispiel als „application/xml“ an.", exception.getMessage());
        verifyNoInteractions(httpService);
    }

    @Test
    void init_ShouldStopWhenTheSelectedProcessDataIsMissing() {
        var exception = assertThrows(ProcessNodeExecutionExceptionMissingValue.class,
                () -> node.init(context(jsonConfig("antrag.aktenzeichen"))));

        assertEquals("Unter dem Vorgangsdatenpfad „antrag.aktenzeichen“ ist kein Wert für den JSON-Anfrageinhalt vorhanden.", exception.getMessage());
        verifyNoInteractions(httpService);
    }

    @Test
    void init_ShouldConvertXmlResponsesToAJsonStructure() throws Exception {
        when(httpService.request(eq(HttpMethod.GET), any(), any(), any(), anyLong(), any(), any()))
                .thenReturn(ResponseEntity.ok()
                        .header(HttpHeaders.CONTENT_TYPE, "application/xml")
                        .body("<?xml version=\"1.0\" encoding=\"ISO-8859-1\"?><antwort status=\"ok\"><name>Müller</name></antwort>"
                                .getBytes(StandardCharsets.ISO_8859_1)));

        var result = assertInstanceOf(ProcessNodeExecutionResultTaskCompleted.class,
                node.init(context(baseConfig("GET", "https://prosuna.test/api", "xml", "200"))));

        assertEquals(Map.of("status", "ok", "name", "Müller"), result.getNodeData().get("processedResponse"));
    }

    @ParameterizedTest
    @CsvSource({
            // Java's UTF-16 encoder writes a byte order mark, the others do not.
            "UTF-16, application/xml",
            "UTF-16LE, application/xml",
            "ISO-8859-1, application/xml",
            // The charset of the Content-Type wins over a declaration that was not updated.
            "UTF-16LE, application/xml;charset=UTF-16LE",
    })
    void init_ShouldStoreXmlTextInTheEncodingTheParserUses(String encoding, String contentType) throws Exception {
        var xml = "<?xml version=\"1.0\" encoding=\"%s\"?><antwort><name>Müller</name></antwort>"
                .formatted(contentType.contains("charset") ? "UTF-8" : encoding);
        when(httpService.request(eq(HttpMethod.GET), any(), any(), any(), anyLong(), any(), any()))
                .thenReturn(ResponseEntity.ok()
                        .header(HttpHeaders.CONTENT_TYPE, contentType)
                        .body(xml.getBytes(encoding)));

        var result = assertInstanceOf(ProcessNodeExecutionResultTaskCompleted.class,
                node.init(context(baseConfig("GET", "https://prosuna.test/api", "xml", "200"))));

        assertEquals(xml, result.getNodeData().get("rawBody"));
        assertEquals(Map.of("name", "Müller"), result.getNodeData().get("processedResponse"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "<?xml version=\"1.0\" encoding=\"unbekannt\"?><antwort/>",
            // Sent as ISO-8859-1 without saying so; storing it with replacement characters would hide the error.
            "<antwort>Müller</antwort>",
            // XML does not allow NUL characters, which could not be stored either.
            "<antwort>&#0;</antwort>",
    })
    void init_ShouldReportXmlThatDoesNotMatchItsEncoding(String xml) throws Exception {
        when(httpService.request(eq(HttpMethod.GET), any(), any(), any(), anyLong(), any(), any()))
                .thenReturn(ResponseEntity.ok(xml.getBytes(StandardCharsets.ISO_8859_1)));

        var exception = assertThrows(ProcessNodeExecutionExceptionInvalidDataType.class,
                () -> node.init(context(baseConfig("GET", "https://prosuna.test/api", "xml", "200"))));

        assertEquals("Die Antwort der HTTP-Schnittstelle konnte nicht als XML verarbeitet werden.", exception.getMessage());
    }

    @Test
    void init_ShouldReportXmlThatCannotBeRead() throws Exception {
        when(httpService.request(eq(HttpMethod.GET), any(), any(), any(), anyLong(), any(), any()))
                .thenReturn(ResponseEntity.ok("<antwort>".getBytes(StandardCharsets.UTF_8)));

        var exception = assertThrows(ProcessNodeExecutionExceptionInvalidDataType.class,
                () -> node.init(context(baseConfig("GET", "https://prosuna.test/api", "xml", "200"))));

        assertEquals("Die Antwort der HTTP-Schnittstelle konnte nicht als XML verarbeitet werden.", exception.getMessage());
    }

    @Test
    void init_ShouldReadAtMostTheConfiguredSizeForJsonAndTheAttachmentLimitForFiles() throws Exception {
        stubOkResponse(HttpMethod.GET);
        when(processInstanceAttachmentService.getEffectiveMaxFileSizeInBytes()).thenReturn(50L * 1024 * 1024);
        when(processInstanceAttachmentService.create(any(), any()))
                .thenAnswer(invocation -> invocation.getArgument(1, ProcessInstanceAttachmentEntity.class).setKey(UUID.randomUUID()));

        node.init(context(baseConfig("GET", "https://prosuna.test/api", "text", "200")));
        node.init(context(baseConfig("GET", "https://prosuna.test/file.pdf", "file", "200")));

        verify(httpService).request(eq(HttpMethod.GET), any(), any(), any(), eq(10L * 1024 * 1024), any(), any());
        verify(httpService).request(eq(HttpMethod.GET), any(), any(), any(), eq(50L * 1024 * 1024), any(), any());
    }

    @Test
    void init_ShouldReportResponsesAboveTheLimit() throws Exception {
        var cause = new HttpResponseTooLargeException(10L * 1024 * 1024);
        when(httpService.request(eq(HttpMethod.GET), any(), any(), any(), anyLong(), any(), any())).thenThrow(cause);

        var exception = assertThrows(ProcessNodeExecutionExceptionIO.class,
                () -> node.init(context(baseConfig("GET", "https://prosuna.test/api", "json", "200"))));

        assertEquals("Die Antwort der HTTP-Schnittstelle ist größer als die zulässigen 10 MB. Das Zielsystem kann die Anfrage bereits verarbeitet haben. Prüfen Sie dies, bevor Sie die Aufgabe erneut ausführen.", exception.getMessage());
        assertTrue(ProcessHistoryExecutionNotices.isNotice(exception.getHistoryDetails()));
        assertSame(cause, exception.getCause());
    }

    @Test
    void init_ShouldExplainABlockedAddress() {
        var exception = assertThrows(ProcessNodeExecutionExceptionInvalidConfiguration.class,
                () -> nodeWithRealHttpService().init(context(baseConfig("GET", "http://127.0.0.1:9/intern", "text", "200"))));

        assertEquals("Die Adresse „127.0.0.1“ ist für HTTP-Aufrufe aus Prozessen gesperrt, weil sie auf den Prosuna-Server selbst oder ein besonderes Netz verweist. Der Betrieb kann Adressbereiche mit PROSUNA_HTTP_ALLOWED_ADDRESSES freigeben.", exception.getMessage());
    }

    @Test
    void init_ShouldNotStoreCookiesOfTheTargetSystem() throws Exception {
        when(httpService.request(eq(HttpMethod.GET), any(), any(), any(), anyLong(), any(), any()))
                .thenReturn(ResponseEntity.ok()
                        .header("set-cookie", "session=geheim")
                        .header("X-Request-Id", "7")
                        .body("ok".getBytes(StandardCharsets.UTF_8)));

        var result = assertInstanceOf(ProcessNodeExecutionResultTaskCompleted.class,
                node.init(context(baseConfig("GET", "https://prosuna.test/api", "text", "200"))));

        assertEquals(Map.of("X-Request-Id", List.of("7")), result.getNodeData().get("headers"));
    }

    @Test
    void init_ShouldRecordTheRequestWithoutItsContents() throws Exception {
        stubOkResponse(HttpMethod.POST);
        var configuration = jsonConfig("person");
        // Webhook addresses often carry their credential in the path.
        configuration.url = "https://nutzer:passwort@prosuna.test:8443/hooks/geheim-im-pfad?token=geheim-in-url&geheim-ohne-namen";
        configuration.queryParameters = List.of(Map.of("name", "aktenzeichen", "value", "AZ-1"));
        configuration.authMethod = "bearer";
        configuration.bearerAuthConfig = new HttpActionNodeV1Config.BearerAuthConfig();
        configuration.bearerAuthConfig.bearerToken = "geheimer-token";

        var result = assertInstanceOf(ProcessNodeExecutionResultTaskCompleted.class, node.init(context(configuration)));

        var request = recordedRequest(result);
        assertEquals("POST", request.get("method"));
        assertEquals("https://prosuna.test:8443", request.get("origin"));
        assertEquals(List.of("token", "aktenzeichen"), request.get("queryParameterNames"));
        assertEquals(List.of("Authorization", "Content-Type"), request.get("headerNames"));
        assertEquals("application/json", request.get("contentType"));
        assertEquals(18, request.get("bodySizeBytes"));
        assertFalse(request.toString().contains("geheim"), request.toString());
        assertFalse(request.toString().contains("Anna"), request.toString());
        assertEquals(ExecutionSummaryMarkdown.withMetadata(null, Map.of("endpoint", "https://prosuna\\.test:8443")), result.getRuntimeData());
    }

    @Test
    void init_ShouldRecordTheContentTypeOfTheBodyConfigurationInsteadOfASecretHeader() throws Exception {
        stubOkResponse(HttpMethod.POST);
        var configuration = jsonConfig("person");
        configuration.requestData.requestBodyContentType = "application/fhir+json";
        configuration.additionalSettings = new HttpActionNodeV1Config.AdditionalSettings();
        configuration.additionalSettings.secretHeaders = List.of(secretHeader("content-type", storedSecret("geheim/typ")));

        var withBody = recordedRequest(node.init(context(configuration)));

        assertEquals("application/fhir+json", withBody.get("contentType"));
        assertFalse(withBody.toString().contains("geheim"), withBody.toString());

        configuration.requestData.requestContentType = HttpActionNodeV1Config.RequestData.REQUEST_CONTENT_TYPE_OPT_MANUELL;

        var withoutBody = recordedRequest(node.init(context(configuration)));

        assertNull(withoutBody.get("contentType"));
        assertEquals(List.of("content-type"), withoutBody.get("headerNames"));
        assertFalse(withoutBody.toString().contains("geheim"), withoutBody.toString());
    }

    @Test
    void init_ShouldNotQuoteASecretThatIsNoValidHeaderValue() throws Exception {
        var configuration = baseConfig("GET", "http://127.0.0.1:9/intern", "text", "200");
        configuration.additionalSettings = new HttpActionNodeV1Config.AdditionalSettings();
        configuration.additionalSettings.secretHeaders = List.of(secretHeader("X-API-Key", storedSecret("geheim€")));

        var exception = assertThrows(ProcessNodeExecutionException.class,
                () -> nodeWithRealHttpService().init(context(configuration)));

        assertNoMessageContains("geheim", exception);
        assertEquals("Der Wert des HTTP-Headers „X-API-Key“ enthält Zeichen, die in HTTP-Headern nicht zulässig sind. Prüfen Sie den Wert oder das gewählte Geheimnis.", exception.getMessage());
    }

    @Test
    void init_ShouldSendAttachmentSetsUnderTheirOwnFieldNames() throws Exception {
        stubOkResponse(HttpMethod.POST);
        stubAttachmentSet("nachweise", 11, "nachweis.pdf", "pdf");
        stubAttachmentSet("fotos", 12, "foto.jpg", "jpeg");
        var configuration = baseConfig("POST", "https://prosuna.test/api", "text", "200");
        configuration.requestData = new HttpActionNodeV1Config.RequestData();
        configuration.requestData.requestContentType = HttpActionNodeV1Config.RequestData.REQUEST_CONTENT_TYPE_OPT_MULTIPARTFORMDATA;
        configuration.requestData.requestFormFields = List.of(Map.of("name", "betreff", "value", "Antrag"));
        configuration.requestData.requestFormAttachmentSetDataKeys = List.of("fotos");
        var part = new HttpActionNodeV1Config.RequestData.AttachmentPart();
        part.fieldName = " file ";
        part.attachmentSetDataKeys = List.of("nachweise");
        configuration.requestData.requestFormAttachmentParts = List.of(part);

        var result = assertInstanceOf(ProcessNodeExecutionResultTaskCompleted.class, node.init(context(configuration)));

        @SuppressWarnings("unchecked")
        var body = (MultiValueMap<String, Object>) capturedBody(HttpMethod.POST);
        assertEquals(List.of("betreff", "files", "file"), List.copyOf(body.keySet()));
        @SuppressWarnings("unchecked")
        var request = (Map<String, Object>) result.getNodeData().get("request");
        assertEquals(List.of("betreff"), request.get("formFieldNames"));
        assertEquals(List.of(
                Map.of("fieldName", "files", "fileName", "foto.jpg", "sizeBytes", 4),
                Map.of("fieldName", "file", "fileName", "nachweis.pdf", "sizeBytes", 3)
        ), request.get("attachments"));
    }

    @Test
    void init_ShouldSendAttachmentSetsWithoutFormFields() throws Exception {
        stubOkResponse(HttpMethod.POST);
        stubAttachmentSet("nachweise", 11, "nachweis.pdf", "pdf");

        node.init(context(fileOnlyConfig()));

        @SuppressWarnings("unchecked")
        var body = (MultiValueMap<String, Object>) capturedBody(HttpMethod.POST);
        assertEquals(List.of("file"), List.copyOf(body.keySet()));
    }

    @Test
    void validateConfiguration_ShouldRequireFormFieldsUnlessAMultipartRequestSendsFiles() throws Exception {
        var layout = node.loadConfigLayoutFromResource(new ClassPathResource("nodes/configs/HttpActionNodeV1Config.json"));
        // Otherwise the layout itself would reject a request that only sends files.
        assertNotEquals(true, layout.findChild("requestFormFields", BaseInputElement.class).orElseThrow().getRequired());

        assertNull(validate(baseConfig("GET", "https://prosuna.test/api", "text", "200")));
        assertNull(validate(jsonConfig("person")));
        assertNull(validate(fileOnlyConfig()));

        var sharedFieldName = fileOnlyConfig();
        sharedFieldName.requestData.requestFormAttachmentParts = null;
        sharedFieldName.requestData.requestFormAttachmentSetDataKeys = List.of("nachweise");
        assertNull(validate(sharedFieldName));

        var emptyMultipart = fileOnlyConfig();
        emptyMultipart.requestData.requestFormAttachmentParts = List.of();
        assertEquals(Map.of("requestFormFields", List.of("Geben Sie mindestens ein Formularfeld an oder wählen Sie Anlagensätze aus.")), validate(emptyMultipart));

        // Attachments chosen before switching the format are not sent as URL-encoded form data.
        var urlEncoded = fileOnlyConfig();
        urlEncoded.requestData.requestContentType = HttpActionNodeV1Config.RequestData.REQUEST_CONTENT_TYPE_OPT_FORMURLENCODED;
        assertEquals(Map.of("requestFormFields", List.of("Geben Sie mindestens ein Formularfeld an.")), validate(urlEncoded));
        urlEncoded.requestData.requestFormFields = List.of(Map.of("name", "betreff", "value", "Antrag"));
        assertNull(validate(urlEncoded));
    }

    @Test
    void init_ShouldRejectAnAttachmentFieldWithoutName() {
        var configuration = baseConfig("POST", "https://prosuna.test/api", "text", "200");
        configuration.requestData = new HttpActionNodeV1Config.RequestData();
        configuration.requestData.requestContentType = HttpActionNodeV1Config.RequestData.REQUEST_CONTENT_TYPE_OPT_MULTIPARTFORMDATA;
        var part = new HttpActionNodeV1Config.RequestData.AttachmentPart();
        part.attachmentSetDataKeys = List.of("nachweise");
        configuration.requestData.requestFormAttachmentParts = List.of(part);

        var exception = assertThrows(ProcessNodeExecutionExceptionInvalidConfiguration.class, () -> node.init(context(configuration)));

        assertEquals("Geben Sie für jeden Eintrag unter „Anlagensätze mit eigenem Feldnamen“ einen Feldnamen an.", exception.getMessage());
    }

    @Test
    void init_ShouldSendTheClientCertificateOfAPkcs12Asset() throws Exception {
        stubOkResponse(HttpMethod.GET);
        var keyPair = keyPair();
        var keyStore = KeyStore.getInstance("PKCS12");
        keyStore.load(null, null);
        keyStore.setKeyEntry("client", keyPair.getPrivate(), "geheim".toCharArray(), new Certificate[]{selfSignedCertificate(keyPair)});
        var file = new ByteArrayOutputStream();
        keyStore.store(file, "geheim".toCharArray());
        var configuration = certificateConfig(file.toByteArray(), storedSecret("geheim"));

        node.init(context(configuration));

        var bundle = capturedClientCertificate();
        assertTrue(bundle.getStores().getKeyStore().isKeyEntry("client"));
        assertFalse(capturedFollowRedirects());
    }

    @Test
    void init_ShouldSendAPemCertificateWithThePrivateKeyFromAOneLineSecret() throws Exception {
        stubOkResponse(HttpMethod.GET);
        var keyPair = keyPair();
        var certificate = pem("CERTIFICATE", selfSignedCertificate(keyPair).getEncoded());
        // The value field of a secret has one line, so pasted line breaks get lost.
        var privateKey = new String(pem("PRIVATE KEY", keyPair.getPrivate().getEncoded()), StandardCharsets.US_ASCII).replace("\n", "");
        var configuration = certificateConfig(certificate, storedSecret(privateKey));

        node.init(context(configuration));

        var keyStore = capturedClientCertificate().getStores().getKeyStore();
        assertEquals(keyPair.getPrivate(), keyStore.getKey(keyStore.aliases().nextElement(), null));
    }

    @Test
    void init_ShouldReportAClientCertificateThatCannotBeRead() throws Exception {
        var keyPair = keyPair();
        var keyStore = KeyStore.getInstance("PKCS12");
        keyStore.load(null, null);
        keyStore.setKeyEntry("client", keyPair.getPrivate(), "richtig".toCharArray(), new Certificate[]{selfSignedCertificate(keyPair)});
        var file = new ByteArrayOutputStream();
        keyStore.store(file, "richtig".toCharArray());

        var exception = assertThrows(ProcessNodeExecutionExceptionInvalidConfiguration.class,
                () -> node.init(context(certificateConfig(file.toByteArray(), storedSecret("falsch")))));

        assertEquals("Das Client-Zertifikat konnte nicht gelesen werden. Prüfen Sie die Datei und das gewählte Geheimnis mit dem Passwort oder privaten Schlüssel.", exception.getMessage());
        verifyNoInteractions(httpService);
    }

    @Test
    void init_ShouldNotQuoteASecretThatIsNoPrivateKeyOfAPemCertificate() throws Exception {
        var certificate = pem("CERTIFICATE", selfSignedCertificate(keyPair()).getEncoded());
        var configuration = certificateConfig(certificate, storedSecret("geheimes-passwort"));

        var exception = assertThrows(ProcessNodeExecutionExceptionInvalidConfiguration.class,
                () -> node.init(context(configuration)));

        assertNoMessageContains("geheimes-passwort", exception);
    }

    @Test
    void init_ShouldReportAClientCertificateThatIsNotAPrivateAsset() throws Exception {
        var configuration = baseConfig("GET", "https://prosuna.test/api", "text", "200");
        configuration.clientCertificateAssetKey = UUID.randomUUID().toString();
        when(assetContentResolverService.resolveContent(configuration.clientCertificateAssetKey, AssetVisibility.Private, "Das Client-Zertifikat"))
                .thenThrow(ResponseException.internalServerError("Das Client-Zertifikat muss als private Datei hinterlegt sein."));

        var exception = assertThrows(ProcessNodeExecutionExceptionInvalidConfiguration.class, () -> node.init(context(configuration)));

        assertEquals("Das Client-Zertifikat muss als private Datei hinterlegt sein.", exception.getMessage());
    }

    @Test
    void cleanConfigurationForExport_ShouldRemoveSecretsAndTheClientCertificate() {
        var configuration = new AuthoredElementValues()
                .putLiteral("url", "https://prosuna.test/api")
                .putLiteral("bearerTokenSecretKey", UUID.randomUUID().toString())
                .putLiteral("clientCertificateAssetKey", UUID.randomUUID().toString())
                .putLiteral("clientCertificateSecretKey", UUID.randomUUID().toString())
                .putLiteral("secretHeaders", List.of());

        var cleaned = node.cleanConfigurationForExport(configuration);

        assertEquals(List.of("url"), List.copyOf(cleaned.keySet()));
    }

    @Test
    void init_ShouldRecordTheRequestBeforeSendingItAndReportItsSteps() throws Exception {
        var recorded = new ArrayList<Map<String, Object>>();
        var steps = new ArrayList<ProcessTaskExecutionStep>();
        when(httpService.request(eq(HttpMethod.POST), any(), any(), any(), anyLong(), any(), any())).thenAnswer(invocation -> {
            assertEquals(1, recorded.size());
            return ResponseEntity.ok("ok".getBytes(StandardCharsets.UTF_8));
        });
        stubAttachmentSet("nachweise", 7, "nachweis.pdf", "Inhalt");
        var withAttachment = fileOnlyConfig();
        withAttachment.authMethod = "bearer";
        withAttachment.bearerAuthConfig = new HttpActionNodeV1Config.BearerAuthConfig();
        withAttachment.bearerAuthConfig.bearerToken = "geheim";

        var result = node.init(context(withAttachment, (nodeData, call) -> {
            recorded.add(nodeData);
            call.run();
        }, (step, current, total) -> steps.add(step)));

        assertTrue(node.runsOutsideTransaction());
        assertEquals(List.of(Map.of("request", recordedRequest(result))), recorded);
        assertFalse(recorded.toString().contains("geheim"));
        assertEquals(List.of(ProcessTaskExecutionStep.PreparingAttachments, ProcessTaskExecutionStep.WaitingForResponse,
                ProcessTaskExecutionStep.ProcessingResponse), steps);

        steps.clear();
        node.init(context(jsonConfig("person"), (nodeData, call) -> call.run(), (step, current, total) -> steps.add(step)));
        assertEquals(List.of(ProcessTaskExecutionStep.WaitingForResponse, ProcessTaskExecutionStep.ProcessingResponse), steps);
    }

    @Test
    void init_ShouldSendNothingIfTheTaskHasEnded() {
        var ended = new ProcessNodeExecutionExceptionTaskConflict("ended", "ended");

        assertSame(ended, assertThrows(ProcessNodeExecutionExceptionTaskConflict.class, () -> node.init(context(
                baseConfig("GET", "https://prosuna.test/api", "text", "200"),
                (nodeData, call) -> { throw ended; }, (step, current, total) -> {}))));

        verifyNoInteractions(httpService);
    }

    /** At shutdown, the listener interrupts the element. The target system may have processed the request already. */
    @Test
    void init_ShouldAskToCheckTheTargetSystemIfItIsInterrupted() throws Exception {
        var caller = Thread.currentThread();
        when(httpService.request(eq(HttpMethod.GET), any(), any(), any(), anyLong(), any(), any())).thenAnswer(invocation -> {
            caller.interrupt();
            new CountDownLatch(1).await();
            return null;
        });

        var exception = assertThrows(ProcessNodeExecutionExceptionIO.class,
                () -> node.init(context(baseConfig("GET", "https://prosuna.test/api", "text", "200"))));

        assertTrue(Thread.interrupted());
        assertOutcomeUnknown(exception);
        assertInstanceOf(InterruptedException.class, exception.getCause());
    }

    /** The client also limits its requests, unless the read timeout is 0. The limit must not end them earlier. */
    @ParameterizedTest
    @CsvSource({"2, 60, PT1M12S", "2, 0, P1DT12S"})
    void init_ShouldAskToCheckTheTargetSystemIfTheLimitExpires(long connectionTimeout, long readTimeout, Duration limit) throws Exception {
        var properties = new HttpServiceProperties();
        properties.setConnectionTimeoutSeconds(connectionTimeout);
        properties.setReadTimeoutSeconds(readTimeout);
        ReflectionTestUtils.setField(node, "httpServiceProperties", properties);
        var context = spy(context(baseConfig("GET", "https://prosuna.test/api", "text", "200")));
        doThrow(new TimeoutException()).when(context).runExternalCall(any(), any(), any(), any());

        var exception = assertThrows(ProcessNodeExecutionExceptionIO.class, () -> node.init(context));

        verify(context).runExternalCall(any(), any(), eq(limit), any());
        assertOutcomeUnknown(exception);
    }

    private static void assertOutcomeUnknown(ProcessNodeExecutionExceptionIO exception) {
        assertEquals("Die HTTP-Anfrage wurde unterbrochen. Das Zielsystem kann sie bereits verarbeitet haben. Prüfen Sie dies, bevor Sie die Aufgabe erneut ausführen.",
                exception.getMessage());
        assertTrue(ProcessHistoryExecutionNotices.isNotice(exception.getHistoryDetails()));
    }

    private static void assertCommunicationOutcomeUnknown(ProcessNodeExecutionExceptionIO exception) {
        assertEquals("Bei der Kommunikation mit der HTTP-Schnittstelle ist ein Fehler aufgetreten. Das Zielsystem kann die Anfrage bereits verarbeitet haben. Prüfen Sie dies, bevor Sie die Aufgabe erneut ausführen.",
                exception.getMessage());
        assertTrue(ProcessHistoryExecutionNotices.isNotice(exception.getHistoryDetails()));
    }

    private static void assertNotSent(ProcessNodeExecutionExceptionIO exception) {
        assertEquals("Bei der Kommunikation mit der HTTP-Schnittstelle ist ein Fehler aufgetreten.", exception.getMessage());
        assertFalse(ProcessHistoryExecutionNotices.isNotice(exception.getHistoryDetails()));
    }

    /** The history stores the message of the cause, the application log those of the whole chain. */
    private static void assertNoMessageContains(String secret, Throwable exception) {
        for (var cause = exception; cause != null; cause = cause.getCause()) {
            assertFalse(String.valueOf(cause.getMessage()).contains(secret), cause.toString());
        }
    }

    private HttpActionNodeV1 nodeWithRealHttpService(String... allowedAddresses) {
        var properties = new HttpServiceProperties();
        properties.setAllowedAddresses(List.of(allowedAddresses));
        properties.setConnectionTimeoutSeconds(2);
        properties.setReadTimeoutSeconds(2);
        return new HttpActionNodeV1(
                new AuthoredTargetHttpService(properties),
                new HttpServiceProperties(),
                templateRenderService,
                new JavascriptEngineFactoryService(List.of()),
                processInstanceAttachmentService,
                processInstanceAttachmentSetService,
                storageService,
                secretService,
                assetContentResolverService
        );
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> recordedRequest(ProcessNodeExecutionResult result) {
        return (Map<String, Object>) result.getNodeData().get("request");
    }

    private void stubOkResponse(HttpMethod method) throws Exception {
        when(httpService.request(eq(method), any(), any(), any(), anyLong(), any(), any()))
                .thenReturn(ResponseEntity.ok("ok".getBytes(StandardCharsets.UTF_8)));
    }

    private HttpServiceHeaders capturedHeaders(HttpMethod method) throws Exception {
        var captor = ArgumentCaptor.forClass(HttpServiceHeaders.class);
        verify(httpService).request(eq(method), any(), any(), captor.capture(), anyLong(), any(), any());
        return captor.getValue();
    }

    private Object capturedBody(HttpMethod method) throws Exception {
        var captor = ArgumentCaptor.forClass(Object.class);
        verify(httpService).request(eq(method), any(), captor.capture(), any(), anyLong(), any(), any());
        return captor.getValue();
    }

    private boolean capturedFollowRedirects() throws Exception {
        var captor = ArgumentCaptor.forClass(Runnable.class);
        verify(httpService).request(eq(HttpMethod.GET), any(), any(), any(), anyLong(), any(), captor.capture());
        return captor.getValue() != null;
    }

    private Map<String, List<String>> validate(HttpActionNodeV1Config configuration) {
        return node.validateConfiguration(new ProcessNodeConfigurationValidationContext<>(
                processNode(),
                configuration,
                new DerivedRuntimeElementData(),
                ProcessNodeConfigurationValidationPhase.Authoring
        ));
    }

    private static HttpActionNodeV1Config fileOnlyConfig() {
        var configuration = baseConfig("POST", "https://prosuna.test/api", "text", "200");
        configuration.requestData = new HttpActionNodeV1Config.RequestData();
        configuration.requestData.requestContentType = HttpActionNodeV1Config.RequestData.REQUEST_CONTENT_TYPE_OPT_MULTIPARTFORMDATA;
        var part = new HttpActionNodeV1Config.RequestData.AttachmentPart();
        part.fieldName = "file";
        part.attachmentSetDataKeys = List.of("nachweise");
        configuration.requestData.requestFormAttachmentParts = List.of(part);
        return configuration;
    }

    private SslBundle capturedClientCertificate() throws Exception {
        var captor = ArgumentCaptor.forClass(SslBundle.class);
        verify(httpService).request(eq(HttpMethod.GET), any(), any(), any(), anyLong(), captor.capture(), any());
        return captor.getValue();
    }

    private String storedSecret(String value) throws Exception {
        var key = UUID.randomUUID();
        var secret = new SecretEntity();
        secret.setKey(key);
        when(secretService.retrieve(key)).thenReturn(Optional.of(secret));
        when(secretService.decrypt(secret)).thenReturn(value);
        return key.toString();
    }

    private void stubAttachmentSet(String dataKey, int setId, String fileName, String content) throws Exception {
        when(processInstanceAttachmentSetService.findAllByProcessInstanceIdAndDataKey(PROCESS_INSTANCE_ID, dataKey))
                .thenReturn(List.of(new ProcessInstanceAttachmentSetEntity().setId(setId)));
        var path = "attachments/" + fileName;
        when(processInstanceAttachmentService.findAllByAttachmentSetId(setId))
                .thenReturn(List.of(new ProcessInstanceAttachmentEntity().setFileName(fileName).setStorageProviderId(1).setStoragePathFromRoot(path)));
        when(storageService.getDocumentContent(1, path))
                .thenAnswer(invocation -> new ByteArrayInputStream(content.getBytes(StandardCharsets.UTF_8)));
    }

    private HttpActionNodeV1Config certificateConfig(byte[] certificate, String secretKey) throws Exception {
        var configuration = baseConfig("GET", "https://prosuna.test/api", "text", "200");
        configuration.clientCertificateAssetKey = UUID.randomUUID().toString();
        configuration.clientCertificateSecretKey = secretKey;
        when(assetContentResolverService.resolveContent(configuration.clientCertificateAssetKey, AssetVisibility.Private, "Das Client-Zertifikat"))
                .thenReturn(certificate);
        return configuration;
    }

    private static HttpActionNodeV1Config jsonConfig(String processDataKey) {
        var configuration = baseConfig("POST", "https://prosuna.test/api", "text", "200");
        configuration.requestData = new HttpActionNodeV1Config.RequestData();
        configuration.requestData.requestContentType = HttpActionNodeV1Config.RequestData.REQUEST_CONTENT_TYPE_OPT_JSON;
        configuration.requestData.requestContentTypeJsonConfig = new HttpActionNodeV1Config.RequestData.RequestContentTypeJsonConfig();
        configuration.requestData.requestContentTypeJsonConfig.requestJsonSource = HttpActionNodeV1Config.RequestData.RequestContentTypeJsonConfig.REQUEST_JSON_SOURCE_OPT_VORGANGSDATEN;
        configuration.requestData.requestContentTypeJsonConfig.requestJsonProcessDataKey = processDataKey;
        return configuration;
    }

    private static HttpActionNodeV1Config.AdditionalSettings.SecretHeader secretHeader(String name, String secretKey) {
        var header = new HttpActionNodeV1Config.AdditionalSettings.SecretHeader();
        header.name = name;
        header.secretKey = secretKey;
        return header;
    }

    private static String optionLabel(SelectInputElement select, String value) {
        return select.getOptions().stream()
                .filter(option -> value.equals(option.getValue()))
                .findFirst()
                .orElseThrow()
                .getLabel();
    }

    private static KeyPair keyPair() throws Exception {
        var generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        return generator.generateKeyPair();
    }

    private static X509Certificate selfSignedCertificate(KeyPair keyPair) throws Exception {
        var subject = new X500Name("CN=Prosuna Test");
        var now = Instant.now();
        var certificate = new JcaX509v3CertificateBuilder(
                subject,
                BigInteger.ONE,
                Date.from(now.minus(1, ChronoUnit.DAYS)),
                Date.from(now.plus(1, ChronoUnit.DAYS)),
                subject,
                keyPair.getPublic()
        ).build(sha256WithRsaSigner(keyPair.getPrivate()));
        return new JcaX509CertificateConverter().getCertificate(certificate);
    }

    // Signs with the JDK because BouncyCastle's JcaContentSignerBuilder fails to load with the transitively mixed bcprov/bcpkix versions.
    private static ContentSigner sha256WithRsaSigner(PrivateKey privateKey) {
        var content = new ByteArrayOutputStream();
        return new ContentSigner() {
            @Override
            public AlgorithmIdentifier getAlgorithmIdentifier() {
                return new AlgorithmIdentifier(PKCSObjectIdentifiers.sha256WithRSAEncryption, DERNull.INSTANCE);
            }

            @Override
            public OutputStream getOutputStream() {
                return content;
            }

            @Override
            public byte[] getSignature() {
                try {
                    var signature = Signature.getInstance("SHA256withRSA");
                    signature.initSign(privateKey);
                    signature.update(content.toByteArray());
                    return signature.sign();
                } catch (GeneralSecurityException e) {
                    throw new IllegalStateException(e);
                }
            }
        };
    }

    private static byte[] pem(String type, byte[] der) {
        var body = Base64.getMimeEncoder(64, new byte[]{'\n'}).encodeToString(der);
        return "-----BEGIN %s-----\n%s\n-----END %s-----\n".formatted(type, body, type).getBytes(StandardCharsets.UTF_8);
    }

    private static Map<String, String> headersOf(HttpServiceHeaders headers) {
        var values = new HashMap<String, String>();
        headers.forEach(values::put);
        return values;
    }

    private static HttpActionNodeV1Config baseConfig(String method,
                                                     String url,
                                                     String responseBodyType,
                                                     String... allowedStatusCodes) {
        var configuration = new HttpActionNodeV1Config();
        configuration.httpMethod = method;
        configuration.url = url;
        configuration.responseConfig = new HttpActionNodeV1Config.ResponseConfig();
        configuration.responseConfig.responseBodyType = responseBodyType;
        configuration.responseConfig.responseStatusCode = List.of(allowedStatusCodes);
        return configuration;
    }

    private static ProcessNodeExecutionInitContext<HttpActionNodeV1Config> context(HttpActionNodeV1Config configuration) {
        return context(configuration, (nodeData, call) -> call.run(), (step, current, total) -> {});
    }

    private static ProcessNodeExecutionInitContext<HttpActionNodeV1Config> context(HttpActionNodeV1Config configuration,
                                                                                   ProcessNodeExecutionInitContext.ExternalCallStarter externalCallStarter,
                                                                                   ProcessNodeExecutionInitContext.StepReporter stepReporter) {
        var processData = new ProcessExecutionData();
        processData.put("$", Map.of(
                "person", Map.of("vorname", "Anna")
        ));
        processData.put("_", Map.of(
                "nodeA", Map.of("status", "done")
        ));
        processData.put("$$", Map.of());

        return new ProcessNodeExecutionInitContext<>(
                logger(),
                processNode(),
                processInstance(),
                task(),
                null,
                processData,
                configuration,
                new EffectiveElementValues(),
                externalCallStarter,
                stepReporter
        );
    }

    private static ProcessNodeEntity processNode() {
        return new ProcessNodeEntity()
                .setId(NODE_ID)
                .setProcessId(PROCESS_ID)
                .setProcessVersion(PROCESS_VERSION)
                .setName("HTTP")
                .setDataKey("httpNode")
                .setProcessNodeDefinitionKey("de.aivot.core.http_request")
                .setProcessNodeDefinitionVersion(1)
                .setConfiguration(new AuthoredElementValues())
                .setOutputMappings(Map.of());
    }

    private static ProcessInstanceEntity processInstance() {
        var now = Instant.now();

        return new ProcessInstanceEntity()
                .setId(PROCESS_INSTANCE_ID)
                .setAccessKey(UUID.randomUUID().toString())
                .setProcessId(PROCESS_ID)
                .setInitialProcessVersion(PROCESS_VERSION)
                .setStatus(ProcessInstanceStatus.Running)
                .setAssignedFileNumbers(List.of())
                .setIdentities(new IdentityDataMap())
                .setStarted(now)
                .setUpdated(now)
                .setInitialPayload(Map.of())
                .setInitialNodeId(1);
    }

    private static ProcessInstanceTaskEntity task() {
        var now = Instant.now();

        return new ProcessInstanceTaskEntity()
                .setId(TASK_ID)
                .setAccessKey(UUID.randomUUID().toString())
                .setProcessInstanceId(PROCESS_INSTANCE_ID)
                .setProcessId(PROCESS_ID)
                .setProcessVersion(PROCESS_VERSION)
                .setProcessNodeId(NODE_ID)
                .setPreviousProcessInstanceTaskId(null)
                .setPreviousProcessNodePortKey(null)
                .setStatus(ProcessTaskStatus.Running)
                .setStarted(now)
                .setUpdated(now)
                .setRuntimeData(Map.of())
                .setNodeData(Map.of())
                .setProcessData(Map.of());
    }

    private static ProcessNodeExecutionLogger logger() {
        return new ProcessNodeExecutionLogger(
                PROCESS_INSTANCE_ID,
                TASK_ID,
                null,
                null,
                proxy(ProcessInstanceHistoryEventRepository.class, (methodName, args) -> switch (methodName) {
                    case "save" -> args[0];
                    default -> unsupported(methodName);
                })
        );
    }

    private static class PassthroughTemplateRenderService extends TemplateRenderService {
        private final Map<String, TemplateOutputFormat> outputFormats = new HashMap<>();

        private PassthroughTemplateRenderService() {
            super(null);
        }

        @Override
        public String interpolate(ProcessExecutionData foldedProcessData, String template, TemplateOutputFormat outputFormat) {
            outputFormats.put(template, outputFormat);
            return template;
        }
    }

    @SuppressWarnings("unchecked")
    private static <T> T proxy(Class<T> type, Invocation invocation) {
        return (T) Proxy.newProxyInstance(
                type.getClassLoader(),
                new Class<?>[]{type},
                (proxy, method, args) -> invocation.invoke(method.getName(), args)
        );
    }

    private static UnsupportedOperationException unsupported(String methodName) {
        return new UnsupportedOperationException("Unexpected invocation: " + methodName);
    }

    @FunctionalInterface
    private interface Invocation {
        Object invoke(String methodName, Object[] args) throws Throwable;
    }
}
