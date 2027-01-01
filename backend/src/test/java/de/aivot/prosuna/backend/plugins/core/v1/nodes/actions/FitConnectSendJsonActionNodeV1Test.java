package de.aivot.prosuna.backend.plugins.core.v1.nodes.actions;

import com.sun.net.httpserver.HttpServer;
import de.aivot.prosuna.backend.core.services.ExternalRequestGuard;
import de.aivot.prosuna.backend.elements.models.DerivedRuntimeElementData;
import de.aivot.prosuna.backend.elements.models.EffectiveElementValues;
import de.aivot.prosuna.backend.elements.models.elements.BaseInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.ProcessDataKeyInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.SelectInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.SelectInputElementOption;
import de.aivot.prosuna.backend.process.entities.*;
import de.aivot.prosuna.backend.process.enums.ProcessNodeConfigurationValidationPhase;
import de.aivot.prosuna.backend.process.enums.ProcessTaskExecutionStep;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionInvalidConfiguration;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionTaskConflict;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionTimeout;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionUnknown;
import de.aivot.prosuna.backend.process.models.ProcessExecutionData;
import de.aivot.prosuna.backend.process.models.ProcessNodeExecutionLogger;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskCompleted;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeConfigurationValidationContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeDefinitionConfigurationLayoutContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionInitContext;
import de.aivot.prosuna.backend.process.utils.ProcessHistoryExecutionNotices;
import de.aivot.prosuna.backend.secrets.entities.SecretEntity;
import de.aivot.prosuna.backend.secrets.services.SecretService;
import dev.fitko.fitconnect.core.http.api.HttpService;
import dev.fitko.fitconnect.core.http.api.RestApiException;
import dev.fitko.fitconnect.rest.client.config.FitConnectEnvironment;
import dev.fitko.fitconnect.rest.model.event.Event;
import dev.fitko.fitconnect.rest.model.event.problems.Problem;
import dev.fitko.fitconnect.rest.model.submission.PublicService;
import dev.fitko.fitconnect.rest.model.submission.SentSubmission;
import dev.fitko.fitconnect.sdk.api.OutgoingSubmission;
import dev.fitko.fitconnect.sdk.api.event.CaseEvent;
import dev.fitko.fitconnect.sdk.api.event.TransferLog;
import dev.fitko.fitconnect.sdk.clients.OnlineService;
import dev.fitko.fitconnect.sdk.clients.OnlineServiceCases;
import dev.fitko.fitconnect.sdk.exceptions.FitConnectSenderException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class FitConnectSendJsonActionNodeV1Test {
    private static final UUID DESTINATION_ID = UUID.fromString("22cc92dc-6145-4d29-ab18-4e8b4baaf3a8");
    private static final UUID SENDER_DESTINATION_ID = UUID.fromString("6396c078-0ab0-4aa6-ac78-386fd8e21dd7");
    private static final UUID SECRET_ID = UUID.fromString("114b3dcc-a8e4-43cc-a7d7-017bfe13b432");

    @Test
    void configurationLayoutExplainsFitConnectSettingsAndKeepsEnvironmentWithoutDefault() throws Exception {
        var node = new FitConnectSendJsonActionNodeV1(mock(SecretService.class), mock(JsonMapper.class));
        var layout = node.getConfigurationLayout(new ProcessNodeDefinitionConfigurationLayoutContext(
                null,
                mock(ProcessEntity.class),
                mock(ProcessVersionEntity.class),
                mock(ProcessNodeEntity.class)
        ));

        var environment = layout
                .findChild(
                        FitConnectSendJsonActionNodeV1.SendDataFitConnectActionNodeV1Config.ENVIRONMENT_FIELD_ID,
                        SelectInputElement.class
                )
                .orElseThrow();

        assertTrue(environment.getRequired());
        assertNull(environment.getValue());
        assertEquals("Daten über FIT-Connect senden", node.getName());
        assertTrue(environment.getHint().contains("Der Prosuna-Testmodus ändert diese Auswahl nicht."));
        assertEquals(
                List.of(
                        SelectInputElementOption.of("TEST", "TEST"),
                        SelectInputElementOption.of("STAGE", "STAGE"),
                        SelectInputElementOption.of("PROD", "PROD")
                ),
                environment.getOptions()
        );

        var serviceName = assertInstanceOf(BaseInputElement.class, layout.findChild("serviceName").orElseThrow());
        assertEquals("Bezeichnung der Verwaltungsleistung", serviceName.getLabel());
        var senderDestination = assertInstanceOf(BaseInputElement.class, layout.findChild("senderDestinationId").orElseThrow());
        assertEquals("Zustellpunkt-ID des Onlinedienstes", senderDestination.getLabel());
        var secret = assertInstanceOf(BaseInputElement.class, layout.findChild("senderClientSecret").orElseThrow());
        assertEquals("Client-Secret", secret.getLabel());
        assertTrue(secret.getHint().contains("in Prosuna hinterlegte Geheimnis"));
        var path = layout.findChild("jsonDatasetProcessKey", ProcessDataKeyInputElement.class).orElseThrow();
        assertEquals("Vorgangsdatenpfad der JSON-Daten", path.getLabel());
        assertTrue(path.getHint().contains("Präfix $. steht für die Vorgangsdatenebene"));
        var schema = assertInstanceOf(BaseInputElement.class, layout.findChild("jsonSchemaLink").orElseThrow());
        assertEquals("JSON-Schema-Referenz (URI)", schema.getLabel());

        var port = node.getPorts(validConfig("TEST")).getFirst();
        assertEquals("success", port.key());
        assertEquals("Einreichung gesendet", port.label());
        assertTrue(port.description().contains("Eingereicht (SUBMITTED)"));
        assertTrue(port.description().contains("Angenommen (ACCEPTED)"));
    }

    @Test
    void configurationValidationAcceptsOnlySupportedEnvironmentsAndValidDestinationIds() {
        var node = new FitConnectSendJsonActionNodeV1(mock(SecretService.class), mock(JsonMapper.class));
        var processNode = mock(ProcessNodeEntity.class);

        for (var value : List.of("TEST", "STAGE", "PROD", " stage ")) {
            assertNull(node.validateConfiguration(new ProcessNodeConfigurationValidationContext<>(processNode, validConfig(value), DerivedRuntimeElementData.empty(), ProcessNodeConfigurationValidationPhase.Authoring)));
        }

        for (var value : new String[]{null, "", "STAGING", "unknown"}) {
            var errors = node.validateConfiguration(new ProcessNodeConfigurationValidationContext<>(processNode, validConfig(value), DerivedRuntimeElementData.empty(), ProcessNodeConfigurationValidationPhase.Authoring));
            assertEquals(
                    List.of("Wählen Sie eine unterstützte FIT-Connect-Umgebung aus."),
                    errors.get(FitConnectSendJsonActionNodeV1.SendDataFitConnectActionNodeV1Config.ENVIRONMENT_FIELD_ID)
            );
        }

        var config = validConfig("TEST");
        config.destinationId = "invalid";
        config.senderDestinationId = "invalid";
        var errors = node.validateConfiguration(new ProcessNodeConfigurationValidationContext<>(processNode, config, DerivedRuntimeElementData.empty(), ProcessNodeConfigurationValidationPhase.Authoring));
        assertEquals(
                List.of("Geben Sie eine gültige Empfänger-Zustellpunkt-ID im UUID-Format an."),
                errors.get(FitConnectSendJsonActionNodeV1.SendDataFitConnectActionNodeV1Config.DESTINATION_ID_FIELD_ID)
        );
        assertEquals(
                List.of("Geben Sie eine gültige Zustellpunkt-ID des Onlinedienstes im UUID-Format an."),
                errors.get(FitConnectSendJsonActionNodeV1.SendDataFitConnectActionNodeV1Config.SENDER_DESTINATION_ID_FIELD_ID)
        );
    }

    @Test
    void usesConfiguredEnvironmentAndCompletesViaSuccessPort() throws Exception {
        var fixture = fixture();
        when(fixture.cases().logOf(fixture.sentSubmission())).thenReturn(
                transferLog(Event.SUBMIT_SUBMISSION),
                transferLog(Event.ACCEPT_SUBMISSION),
                transferLog(Event.ACCEPT_SUBMISSION)
        );
        var createdEnvironments = new ArrayList<FitConnectEnvironment>();
        doAnswer(invocation -> {
            createdEnvironments.add(invocation.getArgument(2));
            assertEquals(SENDER_DESTINATION_ID, invocation.getArgument(3));
            return fixture.onlineService();
        }).when(fixture.node()).createOnlineService(
                anyString(), anyString(), any(FitConnectEnvironment.class), any(UUID.class), any()
        );

        for (var environment : List.of("TEST", "STAGE", "PROD")) {
            var processData = new ProcessExecutionData().addProcessData("payload", Map.of("name", "Ada"));
            var result = assertInstanceOf(
                    ProcessNodeExecutionResultTaskCompleted.class,
                    fixture.node().init(context(validConfig(environment), processData))
            );

            assertEquals("success", result.getViaPort());
            // The platform continues from the stored process data and rejects a copy of it.
            assertNull(result.getProcessData());
            assertEquals(Set.of("request"), result.getNodeData().keySet());
        }

        assertEquals(
                List.of(FitConnectEnvironment.TEST, FitConnectEnvironment.STAGE, FitConnectEnvironment.PROD),
                createdEnvironments
        );
    }

    @Test
    void recordsTheRequestBeforeSendingItWithoutCredentialsAndContent() throws Exception {
        var fixture = fixture();
        var config = validConfig("TEST");
        config.jsonSchemaLink = "https://nutzer:geheim@schema.example/submission.json?token=geheim#geheim";
        var recorded = new ArrayList<Map<String, Object>>();
        var steps = new ArrayList<ProcessTaskExecutionStep>();
        doAnswer(invocation -> {
            assertEquals(1, recorded.size());
            return fixture.onlineService();
        }).when(fixture.node()).createOnlineService(anyString(), anyString(), any(FitConnectEnvironment.class), any(UUID.class), any());

        var result = fixture.node().init(context(config, new ProcessExecutionData(), (nodeData, call) -> {
            recorded.add(nodeData);
            call.run();
        }, (step, current, total) -> steps.add(step)));

        assertTrue(fixture.node().runsOutsideTransaction());
        // The status query belongs to the same call, so its failure names the delivery if the task ends in between.
        assertEquals(List.of(Map.of("request", Map.of(
                "environment", "TEST",
                "destinationId", DESTINATION_ID.toString(),
                "senderDestinationId", SENDER_DESTINATION_ID.toString(),
                "serviceIdentifier", "urn:de:service:test",
                "serviceName", "Test service",
                "schemaReference", "https://schema.example/submission.json",
                "processDataPath", "payload",
                "bodySizeBytes", 14
        ))), recorded);
        assertEquals(recorded.getFirst(), result.getNodeData());
        assertEquals(List.of(ProcessTaskExecutionStep.WaitingForResponse), steps);
        verify(fixture.cases()).logOf(fixture.sentSubmission());
    }

    @Test
    void sendsNothingIfTheTaskHasEnded() throws Exception {
        var fixture = fixture();
        var ended = new ProcessNodeExecutionExceptionTaskConflict("ended", "ended");

        assertSame(ended, assertThrows(ProcessNodeExecutionExceptionTaskConflict.class, () -> fixture.node().init(context(
                validConfig("TEST"), new ProcessExecutionData(), (nodeData, call) -> { throw ended; }, (step, current, total) -> {}))));

        verify(fixture.node(), never()).createOnlineService(anyString(), anyString(), any(FitConnectEnvironment.class), any(UUID.class), any());
    }

    /** The SDK fetches a token and the destination before it sends anything, and repeats failed requests. */
    @ParameterizedTest
    @CsvSource({"false, 0", "true, 1"})
    void sendsNoFurtherRequestIfTheTaskEndsWhileTheClientIsPrepared(boolean endsDuringTokenRequest, int expectedRequests) throws Exception {
        var fixture = fixture();
        try (var server = new FitConnectServer(503); var ignored = server.guard()) {
            if (endsDuringTokenRequest) server.onRequest = () -> server.taskEnded.set(true);
            doAnswer(invocation -> {
                server.taskEnded.set(!endsDuringTokenRequest);
                return new FitConnectSendJsonActionNodeV1(null, null).createOnlineService(invocation.getArgument(0),
                        invocation.getArgument(1), server.environment(), invocation.getArgument(3), invocation.getArgument(4));
            }).when(fixture.node()).createOnlineService(anyString(), anyString(), any(FitConnectEnvironment.class), any(UUID.class), any());

            var exception = assertThrows(ProcessNodeExecutionExceptionUnknown.class,
                    () -> fixture.node().init(context(validConfig("TEST"), new ProcessExecutionData())));

            // The worker replaces such a failure by the reason for the refusal.
            assertFalse(ProcessHistoryExecutionNotices.isNotice(exception.getHistoryDetails()));
            assertThrows(ExternalRequestGuard.RefusedException.class, ExternalRequestGuard::requireNoneRefused);
            assertEquals(expectedRequests, server.requests.size());
        }
    }

    /** Only a PUT request hands in the submission. If only its repetition is refused, staff have to check the delivery. */
    @ParameterizedTest
    @CsvSource({"false", "true"})
    void asksToCheckTheDeliveryOnlyIfTheSubmissionWasHandedInBeforeTheTaskEnded(boolean handedIn) throws Exception {
        var fixture = fixture();
        try (var server = new FitConnectServer(503); var ignored = server.guard()) {
            var http = new AtomicReference<HttpService>();
            doAnswer(invocation -> {
                http.set(FitConnectSendJsonActionNodeV1.createHttpService(invocation.getArgument(4)));
                return fixture.onlineService();
            }).when(fixture.node()).createOnlineService(anyString(), anyString(), any(FitConnectEnvironment.class), any(UUID.class), any());
            when(fixture.onlineService().send(any(OutgoingSubmission.class))).thenAnswer(invocation -> {
                if (handedIn) {
                    server.onRequest = () -> server.taskEnded.set(true);
                    return http.get().put(server.url(), Map.of("Content-Type", "application/json"), "{}", Void.class);
                }
                server.taskEnded.set(true);
                return http.get().post(server.url(), Map.of("Content-Type", "application/json"), "{}", Void.class);
            });

            if (handedIn) {
                var exception = assertThrows(ProcessNodeExecutionExceptionUnknown.class,
                        () -> fixture.node().init(context(validConfig("TEST"), new ProcessExecutionData())));
                assertTrue(ProcessHistoryExecutionNotices.isNotice(exception.getHistoryDetails()));
                assertTrue(exception.getMessage().endsWith("Die Einreichung kann trotzdem zugestellt worden sein. Prüfen Sie den Versandstand, bevor Sie die Aufgabe erneut ausführen."));
            } else {
                assertThrows(ExternalRequestGuard.RefusedException.class,
                        () -> fixture.node().init(context(validConfig("TEST"), new ProcessExecutionData())));
            }
            assertEquals(handedIn ? List.of("PUT") : List.of(), server.requests);
        }
    }

    /** The first PUT can have been accepted although its reply was lost, so the rejection of its repetition does not settle the delivery. */
    @Test
    void asksToCheckTheDeliveryIfTheRepetitionAfterALostReplyIsAnsweredWithNotFound() throws Exception {
        var fixture = fixture();
        try (var server = new FitConnectServer(FitConnectServer.LOST_REPLY, 404)) {
            when(fixture.onlineService().send(any(OutgoingSubmission.class))).thenAnswer(invocation -> FitConnectSendJsonActionNodeV1
                    .createHttpService(() -> {}).put(server.url(), Map.of("Content-Type", "application/json"), "{}", Void.class));

            var exception = assertThrows(ProcessNodeExecutionExceptionUnknown.class,
                    () -> fixture.node().init(context(validConfig("TEST"), new ProcessExecutionData())));

            assertEquals(List.of("PUT", "PUT"), server.requests);
            assertTrue(ProcessHistoryExecutionNotices.isNotice(exception.getHistoryDetails()));
            assertTrue(exception.getMessage().endsWith("Die Einreichung kann trotzdem zugestellt worden sein. Prüfen Sie den Versandstand, bevor Sie die Aufgabe erneut ausführen."));
        }
    }

    /** The SDK waits at least 350 ms before its first repetition and ignores that its thread was interrupted. */
    @ParameterizedTest(name = "within an element: {0}")
    @ValueSource(booleans = {true, false})
    void doesNotRepeatARequestOnceTheLimitHasExpired(boolean withinElement) throws Exception {
        try (var server = new FitConnectServer(503); var ignored = withinElement ? server.guard() : null) {
            server.onRequest = () -> assertDoesNotThrow(() -> Thread.sleep(800));
            var ended = new CountDownLatch(1);

            assertThrows(TimeoutException.class, () -> context(validConfig("TEST"), new ProcessExecutionData()).runExternalCall(
                    Map.of(), ProcessTaskExecutionStep.WaitingForResponse, Duration.ofSeconds(1), () -> {
                        try {
                            return FitConnectSendJsonActionNodeV1.createHttpService(() -> {}).put(server.url(), Map.of("Content-Type", "application/json"), "{}", Void.class);
                        } finally {
                            ended.countDown();
                        }
                    }));

            assertTrue(ended.await(5, TimeUnit.SECONDS));
            assertEquals(List.of("PUT"), server.requests);
        }
    }

    @Test
    void repeatsARequestWithinTheLimitAndNamesTheSdk() throws Exception {
        try (var server = new FitConnectServer(503, 200)) {
            var handedIn = new AtomicInteger();

            FitConnectSendJsonActionNodeV1.createHttpService(handedIn::incrementAndGet)
                    .put(server.url(), Map.of("Content-Type", "application/json"), "{}", Void.class);

            assertEquals(List.of("PUT", "PUT"), server.requests);
            assertEquals(2, handedIn.get());
            assertTrue(server.userAgent.startsWith("FIT-Connect SDK :: SDK Client/"), server.userAgent);
        }
    }

    /** OkHttp would answer these replies with a second request on its own, which could still deliver the submission. */
    @ParameterizedTest
    @CsvSource({"503, Retry-After, 0", "307, Location, /next", "308, Location, /next"})
    void handsTheSubmissionInOnlyOnceIfTheTaskEndsMeanwhile(int statusCode, String header, String value) throws Exception {
        try (var server = new FitConnectServer(statusCode); var ignored = server.guard()) {
            server.headers = Map.of(header, value);
            server.onRequest = () -> server.taskEnded.set(true);
            var handedIn = new AtomicInteger();

            assertThrows(RuntimeException.class, () -> FitConnectSendJsonActionNodeV1.createHttpService(handedIn::incrementAndGet)
                    .put(server.url(), Map.of("Content-Type", "application/json"), "{}", Void.class));

            assertEquals(List.of("PUT"), server.requests);
            assertEquals(1, handedIn.get());
        }
    }

    /** The address of a schema can redirect. */
    @ParameterizedTest
    @CsvSource({"false, 2", "true, 1"})
    void checksEachRedirectOfAGetRequest(boolean endsMeanwhile, int expectedRequests) throws Exception {
        try (var server = new FitConnectServer(302, 200); var ignored = server.guard()) {
            server.headers = Map.of("Location", "/next");
            server.onRequest = () -> server.taskEnded.set(endsMeanwhile);
            var http = FitConnectSendJsonActionNodeV1.createHttpService(() -> {});

            if (endsMeanwhile) {
                assertThrows(ExternalRequestGuard.RefusedException.class, () -> http.get(server.url(), Map.of(), byte[].class));
            } else {
                assertEquals(200, http.get(server.url(), Map.of(), byte[].class).statusCode());
            }

            assertEquals(Collections.nCopies(expectedRequests, "GET"), server.requests);
        }
    }

    /** Answers with the given status codes one after another and keeps the last one. */
    private static final class FitConnectServer implements AutoCloseable {
        /** Closes the connection instead of answering. */
        private static final int LOST_REPLY = 0;

        private final List<String> requests = new CopyOnWriteArrayList<>();
        private final AtomicBoolean taskEnded = new AtomicBoolean();
        private final HttpServer server;
        private volatile Runnable onRequest = () -> {};
        private volatile Map<String, String> headers = Map.of();
        private volatile String userAgent;

        private FitConnectServer(int... statusCodes) throws IOException {
            server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            server.createContext("/", exchange -> {
                requests.add(exchange.getRequestMethod());
                userAgent = exchange.getRequestHeaders().getFirst("User-Agent");
                exchange.getRequestBody().readAllBytes();
                onRequest.run();
                var statusCode = statusCodes[Math.min(requests.size(), statusCodes.length) - 1];
                headers.forEach(exchange.getResponseHeaders()::add);
                if (statusCode != LOST_REPLY) exchange.sendResponseHeaders(statusCode, -1);
                exchange.close();
            });
            server.start();
        }

        private String url() {
            return "http://127.0.0.1:" + server.getAddress().getPort() + "/";
        }

        private FitConnectEnvironment environment() {
            return FitConnectEnvironment.builder().name("local").authUrl(url()).routingUrl(url()).submissionApiUrl(url())
                    .portalUrl(url()).destinationApiUrl(url()).build();
        }

        private ExternalRequestGuard.Scope guard() {
            return ExternalRequestGuard.startWith(request -> {
                if (taskEnded.get()) return false;
                request.run();
                return true;
            });
        }

        @Override
        public void close() {
            server.stop(0);
        }
    }

    /** The target system can still complete the last request after the client was interrupted. */
    @Test
    void warnsThatTheSubmissionCanStillBeDeliveredAfterFiveMinutes() throws Exception {
        var fixture = fixture();
        var context = spy(context(validConfig("PROD"), new ProcessExecutionData()));
        doThrow(new TimeoutException()).when(context).runExternalCall(any(), any(), any(), any());

        var exception = assertThrows(ProcessNodeExecutionExceptionTimeout.class, () -> fixture.node().init(context));

        verify(context).runExternalCall(any(), any(), eq(Duration.ofMinutes(5)), any());
        assertDeliveryUnknown("nach 5 Minuten abgebrochen", exception);
    }

    @Test
    void warnsThatTheSubmissionCanStillBeDeliveredIfItIsInterrupted() throws Exception {
        var fixture = fixture();
        var caller = Thread.currentThread();
        when(fixture.onlineService().send(any(OutgoingSubmission.class))).thenAnswer(invocation -> {
            caller.interrupt();
            new CountDownLatch(1).await();
            return fixture.sentSubmission();
        });

        var exception = assertThrows(ProcessNodeExecutionExceptionTimeout.class,
                () -> fixture.node().init(context(validConfig("PROD"), new ProcessExecutionData())));

        assertTrue(Thread.interrupted());
        assertDeliveryUnknown("unterbrochen", exception);
    }

    private static void assertDeliveryUnknown(String reason, ProcessNodeExecutionExceptionTimeout exception) {
        assertEquals("Der FIT-Connect-Versand an den Zustellpunkt „%s“ in der Umgebung „PROD“ wurde %s. Der JSON-Datensatz kann bereits zugestellt sein oder noch zugestellt werden. Prüfen Sie den Versandstand, bevor Sie die Aufgabe erneut ausführen."
                .formatted(DESTINATION_ID, reason), exception.getMessage());
        assertTrue(ProcessHistoryExecutionNotices.isNotice(exception.getHistoryDetails()));
    }

    @Test
    void mapsMissingSdkResourceToInvalidConfigurationAndKeepsCause() throws Exception {
        var fixture = fixture();
        var cause = new FitConnectSenderException(
                "Could not load internal resource with private details",
                new RestApiException("Resource does not exist.", 404, "GET", "https://private.example/destinations", null)
        );
        when(fixture.onlineService().send(any(OutgoingSubmission.class))).thenThrow(cause);

        var exception = assertThrows(
                ProcessNodeExecutionExceptionInvalidConfiguration.class,
                () -> fixture.node().init(context(validConfig("STAGE"), new ProcessExecutionData()))
        );

        assertEquals(
                "Eine für den FIT-Connect-Versand benötigte Ressource wurde nicht gefunden. Empfänger-Zustellpunkt: „%s“. Umgebung: „STAGE“.".formatted(DESTINATION_ID),
                exception.getMessage()
        );
        assertSame(cause, exception.getCause());
    }

    private static Stream<Arguments> sendingFailures() {
        var url = "https://private.example/submissions";
        return Stream.of(
                Arguments.of(new FitConnectSenderException("Senden fehlgeschlagen: private client details"), true),
                Arguments.of(new RestApiException("Network error", new IOException("private client details"), "PUT", url), true),
                // The SDK repeats the request after a lost answer, so the first attempt may have been accepted.
                Arguments.of(new RestApiException("private client details", 409, "PUT", url, null), true),
                Arguments.of(new RestApiException("private client details", 404, "PUT", url, null), true),
                Arguments.of(new FitConnectSenderException("Authentifizierung fehlgeschlagen: private client details",
                        new RestApiException("private client details", 401, "POST", url, null)), false)
        );
    }

    @ParameterizedTest
    @MethodSource("sendingFailures")
    void mapsGeneralSendingFailureToUnknownExecutionError(RuntimeException cause, boolean canBeDelivered) throws Exception {
        var fixture = fixture();
        when(fixture.onlineService().send(any(OutgoingSubmission.class)))
                .thenThrow(cause);

        var exception = assertThrows(
                ProcessNodeExecutionExceptionUnknown.class,
                () -> fixture.node().init(context(validConfig("PROD"), new ProcessExecutionData()))
        );

        assertEquals(
                "Beim Senden des JSON-Datensatzes an den FIT-Connect-Zustellpunkt „%s“ in der Umgebung „PROD“ ist ein Fehler aufgetreten.".formatted(DESTINATION_ID)
                        + (canBeDelivered ? " Die Einreichung kann trotzdem zugestellt worden sein. Prüfen Sie den Versandstand, bevor Sie die Aufgabe erneut ausführen." : ""),
                exception.getMessage()
        );
        assertEquals(canBeDelivered, ProcessHistoryExecutionNotices.isNotice(exception.getHistoryDetails()));
        assertSame(cause, exception.getCause());
    }

    @Test
    void rejectsMissingEnvironmentDuringExecution() throws Exception {
        var fixture = fixture();

        var exception = assertThrows(
                ProcessNodeExecutionExceptionInvalidConfiguration.class,
                () -> fixture.node().init(context(validConfig(null), new ProcessExecutionData()))
        );

        assertEquals("Wählen Sie TEST, STAGE oder PROD als FIT-Connect-Umgebung aus.", exception.getMessage());
    }

    @Test
    void mapsClientInitializationFailureToUnknownExecutionError() throws Exception {
        var fixture = fixture();
        var cause = new IllegalStateException("SDK-Konfiguration ungültig: private client details");
        doThrow(cause)
                .when(fixture.node())
                .createOnlineService(anyString(), anyString(), any(FitConnectEnvironment.class), any(UUID.class), any());

        var exception = assertThrows(
                ProcessNodeExecutionExceptionUnknown.class,
                () -> fixture.node().init(context(validConfig("STAGE"), new ProcessExecutionData()))
        );

        assertEquals(
                "Der FIT-Connect-Versand konnte für den Onlinedienst-Zustellpunkt „%s“ in der Umgebung „STAGE“ nicht vorbereitet werden.".formatted(SENDER_DESTINATION_ID),
                exception.getMessage()
        );
        assertSame(cause, exception.getCause());
    }

    @Test
    void mapsStatusRetrievalFailureToUnknownExecutionError() throws Exception {
        var fixture = fixture();
        var cause = new FitConnectSenderException("Statusdienst nicht erreichbar: private API details");
        when(fixture.cases().logOf(fixture.sentSubmission()))
                .thenThrow(cause);

        var exception = assertThrows(
                ProcessNodeExecutionExceptionUnknown.class,
                () -> fixture.node().init(context(validConfig("TEST"), new ProcessExecutionData()))
        );

        assertEquals(
                "Der JSON-Datensatz wurde an FIT-Connect übergeben. Der Status der Einreichung für den Zustellpunkt „%s“ in der Umgebung „TEST“ konnte nicht abgefragt werden.".formatted(DESTINATION_ID),
                exception.getMessage()
        );
        assertSame(cause, exception.getCause());
        assertTrue(ProcessHistoryExecutionNotices.isNotice(exception.getHistoryDetails()));
        verify(fixture.onlineService()).send(any(OutgoingSubmission.class));
    }

    @ParameterizedTest
    @EnumSource(value = Event.class, names = {"REJECT_SUBMISSION", "NOTIFY_SUBMISSION"})
    void retainsProblemsAsTechnicalCauseForUnsupportedStatus(Event event) throws Exception {
        var fixture = fixture();
        var problem = new Problem("urn:test:problem", "Private problem title", "Private diagnostic detail", "private-instance");
        when(fixture.cases().logOf(fixture.sentSubmission()))
                .thenReturn(new TransferLog(List.of(
                        CaseEvent.builder().event(event).issueTime(Instant.now()).problems(List.of(problem)).build()
                )));

        var exception = assertThrows(
                ProcessNodeExecutionExceptionUnknown.class,
                () -> fixture.node().init(context(validConfig("TEST"), new ProcessExecutionData()))
        );

        assertEquals(
                "FIT-Connect meldet für die Einreichung an den Zustellpunkt „%s“ in der Umgebung „TEST“ den Status „%s“. Dieses Prozesselement setzt den Vorgang nur bei „Eingereicht (SUBMITTED)“ oder „Angenommen (ACCEPTED)“ fort."
                        .formatted(DESTINATION_ID, event.getState()),
                exception.getMessage()
        );
        assertFalse(exception.getMessage().contains(problem.toString()));
        assertNotNull(exception.getCause());
        assertFalse(exception.getMessage().contains("Private diagnostic detail"));
        assertEquals("External service response: Private problem title: Private diagnostic detail (urn:test:problem)",
                exception.getCause().getMessage());
        assertEquals(exception.getMessage() + " Der JSON-Datensatz wurde bereits übergeben. Prüfen Sie den Versandstand, bevor Sie die Aufgabe erneut ausführen.",
                exception.getHistoryMessage());
        assertTrue(ProcessHistoryExecutionNotices.isNotice(exception.getHistoryDetails()));
    }

    @Test
    void rejectsInvalidSchemaReferenceWithoutExposingUriAndKeepsCause() throws Exception {
        var fixture = fixture();
        var config = validConfig("TEST");
        config.jsonSchemaLink = "https://private-user:private-secret@schema.example/%";

        var exception = assertThrows(
                ProcessNodeExecutionExceptionInvalidConfiguration.class,
                () -> fixture.node().init(context(config, new ProcessExecutionData()))
        );

        assertEquals("Die JSON-Schema-Referenz ist keine gültige URI.", exception.getMessage());
        assertInstanceOf(IllegalArgumentException.class, exception.getCause());
        verifyNoInteractions(fixture.onlineService(), fixture.secretService());
    }

    @Test
    void rejectsInvalidSecretReferenceWithPercentSignsAndKeepsCause() throws Exception {
        var fixture = fixture();
        var config = validConfig("TEST");
        config.senderClientSecret = "ungueltiges-geheimnis-%s-%";

        var exception = assertThrows(
                ProcessNodeExecutionExceptionInvalidConfiguration.class,
                () -> fixture.node().init(context(config, new ProcessExecutionData()))
        );

        assertEquals(
                "Wählen Sie ein gültiges gespeichertes Geheimnis mit dem Client-Secret des Onlinedienstes aus.",
                exception.getMessage()
        );
        assertInstanceOf(IllegalArgumentException.class, exception.getCause());
        verifyNoInteractions(fixture.onlineService(), fixture.secretService());
    }

    @Test
    void reportsMissingSelectedSecretWithoutExposingItsReference() throws Exception {
        var fixture = fixture();
        when(fixture.secretService().retrieve(SECRET_ID)).thenReturn(Optional.empty());

        var exception = assertThrows(
                ProcessNodeExecutionExceptionInvalidConfiguration.class,
                () -> fixture.node().init(context(validConfig("TEST"), new ProcessExecutionData()))
        );

        assertEquals("Das ausgewählte Geheimnis mit dem Client-Secret wurde nicht gefunden.", exception.getMessage());
        verifyNoInteractions(fixture.onlineService());
    }

    @Test
    void reportsUnreadableSecretWithoutExposingDetailsAndKeepsCause() throws Exception {
        var fixture = fixture();
        var cause = new IllegalStateException("Private encryption details with 100% content");
        when(fixture.secretService().decrypt(fixture.secret())).thenThrow(cause);

        var exception = assertThrows(
                ProcessNodeExecutionExceptionInvalidConfiguration.class,
                () -> fixture.node().init(context(validConfig("TEST"), new ProcessExecutionData()))
        );

        assertEquals("Das gespeicherte Client-Secret des Onlinedienstes konnte nicht gelesen werden.", exception.getMessage());
        assertSame(cause, exception.getCause());
        verifyNoInteractions(fixture.onlineService());
    }

    private static Fixture fixture() throws Exception {
        var secretService = mock(SecretService.class);
        var secret = mock(SecretEntity.class);
        when(secretService.retrieve(SECRET_ID)).thenReturn(Optional.of(secret));
        when(secretService.decrypt(secret)).thenReturn("sender-secret");

        var jsonMapper = mock(JsonMapper.class);
        when(jsonMapper.writeValueAsString(any())).thenReturn("{\"name\":\"Ada\"}");

        var onlineService = mock(OnlineService.class);
        var cases = mock(OnlineServiceCases.class);
        var sentSubmission = new SentSubmission(
                DESTINATION_ID,
                SENDER_DESTINATION_ID,
                UUID.randomUUID(),
                UUID.randomUUID(),
                List.of(),
                new PublicService("Test service", "urn:de:service:test"),
                null,
                null,
                null
        );
        when(onlineService.send(any(OutgoingSubmission.class))).thenReturn(sentSubmission);
        when(onlineService.cases()).thenReturn(cases);
        when(cases.logOf(sentSubmission)).thenReturn(transferLog(Event.ACCEPT_SUBMISSION));

        var node = spy(new FitConnectSendJsonActionNodeV1(secretService, jsonMapper));
        doReturn(onlineService).when(node).createOnlineService(
                anyString(), anyString(), any(FitConnectEnvironment.class), any(UUID.class), any()
        );

        return new Fixture(node, onlineService, cases, sentSubmission, secretService, secret);
    }

    private static TransferLog transferLog(Event event) {
        return new TransferLog(List.of(
                CaseEvent.builder()
                        .event(event)
                        .issueTime(Instant.now())
                        .problems(List.of())
                        .build()
        ));
    }

    private static FitConnectSendJsonActionNodeV1.SendDataFitConnectActionNodeV1Config validConfig(String environment) {
        var config = new FitConnectSendJsonActionNodeV1.SendDataFitConnectActionNodeV1Config();
        config.environment = environment;
        config.serviceIdentifier = "urn:de:service:test";
        config.serviceName = "Test service";
        config.destinationId = DESTINATION_ID.toString();
        config.senderDestinationId = SENDER_DESTINATION_ID.toString();
        config.senderClientId = "sender-client";
        config.senderClientSecret = SECRET_ID.toString();
        config.jsonDatasetProcessKey = "payload";
        config.jsonSchemaLink = "https://schema.example/submission.json";
        return config;
    }

    private static ProcessNodeExecutionInitContext<FitConnectSendJsonActionNodeV1.SendDataFitConnectActionNodeV1Config> context(
            FitConnectSendJsonActionNodeV1.SendDataFitConnectActionNodeV1Config config,
            ProcessExecutionData processData
    ) {
        return context(config, processData, (nodeData, call) -> call.run(), (step, current, total) -> {});
    }

    private static ProcessNodeExecutionInitContext<FitConnectSendJsonActionNodeV1.SendDataFitConnectActionNodeV1Config> context(
            FitConnectSendJsonActionNodeV1.SendDataFitConnectActionNodeV1Config config,
            ProcessExecutionData processData,
            ProcessNodeExecutionInitContext.ExternalCallStarter externalCallStarter,
            ProcessNodeExecutionInitContext.StepReporter stepReporter
    ) {
        return new ProcessNodeExecutionInitContext<>(
                mock(ProcessNodeExecutionLogger.class),
                mock(ProcessNodeEntity.class),
                mock(ProcessInstanceEntity.class),
                mock(ProcessInstanceTaskEntity.class),
                null,
                processData,
                config,
                new EffectiveElementValues(),
                externalCallStarter,
                stepReporter
        );
    }

    private record Fixture(
            FitConnectSendJsonActionNodeV1 node,
            OnlineService onlineService,
            OnlineServiceCases cases,
            SentSubmission sentSubmission,
            SecretService secretService,
            SecretEntity secret
    ) {
    }
}
