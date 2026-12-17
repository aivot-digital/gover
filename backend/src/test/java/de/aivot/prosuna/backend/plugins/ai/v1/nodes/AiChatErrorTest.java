package de.aivot.prosuna.backend.plugins.ai.v1.nodes;

import de.aivot.prosuna.backend.process.enums.ProcessTaskExecutionStep;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionException;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionIO;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionTimeout;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpTimeoutException;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AiChatErrorTest {
    private final AiNodeTestFixture f = new AiNodeTestFixture();
    private final AiCompletionActionNodeV1 node = new AiCompletionActionNodeV1(f.chat);
    private final AiCompletionActionNodeV1Config config = new AiCompletionActionNodeV1Config();

    @BeforeEach
    void configure() throws Exception {
        f.configure(config.request);
    }

    private String rejection(int status, String body) throws Exception {
        f.respond(status, body);
        var error = assertThrows(ProcessNodeExecutionException.class, () -> node.init(f.context(config)));
        if (status == 408 || status == 504) assertInstanceOf(ProcessNodeExecutionExceptionTimeout.class, error);
        else assertInstanceOf(ProcessNodeExecutionExceptionIO.class, error);
        assertNull(error.getCause());
        assertTrue(error.getMessage().contains("HTTP " + status));
        assertFalse(error.getMessage().contains("private"));
        assertFalse(error.getMessage().contains("secret-token"));
        verify(f.http).sendAsync(any(), any());
        return error.getMessage();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"error\":{\"code\":\"context_length_exceeded\",\"message\":\"private secret-token\"}}",
            "{\"message\":\"This model's maximum context length is 8192 tokens. private\"}",
            "{\"detail\":\"max_tokens=1337 cannot be greater than max_model_len=1024 private\"}",
            "{\"error\":{\"type\":\"context_window_exceeded\",\"param\":\"max_tokens\"}}",
            "Input is too long: private"
    })
    void recognizesContextEvenWhenAnEffortWasSent(String body) throws Exception {
        config.request.reasoningEffort = "low";
        var message = rejection(400, body);
        assertTrue(message.contains("Kontextfenster"));
        assertTrue(message.contains("1337"));
        assertFalse(message.contains("Modellstandard"));
        assertFalse(message.contains("erhöhen"));
    }

    @ParameterizedTest
    @CsvSource({"307,Weiterleitung", "308,Weiterleitung", "401,API-Schlüssel", "403,Zugriff", "404,Modellkennung", "408,Zeitüberschreitung",
            "413,Datengröße", "429,Kontingent", "503,Verfügbarkeit", "504,Zeitüberschreitung"})
    void distinguishesStatusCodesFromTokenErrors(int status, String expected) throws Exception {
        var message = rejection(status, "{\"error\":{\"message\":\"context length private secret-token\"}}");
        assertTrue(message.contains(expected), message);
        assertFalse(message.contains("Kontextfenster"));
    }

    @Test
    void distinguishesAnExcessiveOutputLimitFromAnOversizedInput() throws Exception {
        var message = rejection(422, """
                {"detail":[{"loc":["body","max_tokens"],"msg":"must be smaller","input":"context_length_exceeded private"}]}
                """);
        assertTrue(message.contains("Verringern Sie das Antwortlimit"));
        assertTrue(message.contains("1337"));
    }

    @Test
    void explainsIncompatibleTokenParametersWithoutSuggestingALowerLimitOrRetrying() throws Exception {
        var message = rejection(400, """
                {"error":{"code":"unsupported_parameter","param":"max_tokens","message":"Use max_completion_tokens instead. private"}}
                """);
        assertTrue(message.contains("max_tokens"));
        assertTrue(message.contains("Chatmodell"));
        assertFalse(message.contains("Verringern"));
    }

    @Test
    void pointsToTheRejectedReasoningSetting() throws Exception {
        config.request.reasoningEffort = "low";
        var message = rejection(400, """
                {"error":{"param":"reasoning_effort","message":"private secret-token"}}
                """);
        assertTrue(message.contains("Denkaufwand abgelehnt"));
        assertTrue(message.contains("Modellstandard"));
    }

    @Test
    void rejectedAutomaticSettingOffersTheProviderDefaultWithoutRetrying() throws Exception {
        config.request.model = "Qwen/Qwen4-35B-A3B";
        config.request.reasoningEffort = "auto";
        var message = rejection(422, "{\"error\":{\"param\":\"reasoning_effort\",\"message\":\"private\"}}");
        assertTrue(message.contains("Modellstandard"));
        assertEquals("none", f.request().path("reasoning_effort").asString());
    }

    @ParameterizedTest
    @CsvSource({"408,auto", "504,none"})
    void timeoutWithReasoningOffDoesNotSuggestLoweringIt(int status, String effort) throws Exception {
        config.request.model = "Qwen/Qwen4-35B-A3B";
        config.request.reasoningEffort = effort;
        var message = rejection(status, "private");
        assertTrue(message.contains("zusätzliche Kosten"));
        assertTrue(message.contains("Kürzen Sie die Anfrage"));
        assertFalse(message.contains("Denkaufwand"));
        assertFalse(message.contains("Denkschritte"));
    }

    @Test
    void preservesStructuredRequestErrorsWithoutLeakingTheSchema() throws Exception {
        var structured = new AiProcessDataTransformationActionNodeV1Config();
        f.configure(structured.request);
        var field = new AiProcessDataTransformationActionNodeV1Config.ResultField();
        field.key = "stadt";
        field.type = "text";
        structured.fields = java.util.List.of(field);
        f.respond(400, "{\"error\":{\"param\":\"response_format\",\"message\":\"private\"}}");
        var error = assertThrows(ProcessNodeExecutionExceptionIO.class,
                () -> new AiProcessDataTransformationActionNodeV1(f.chat).init(f.context(structured)));
        assertTrue(error.getMessage().contains("JSON-Schema"));
        assertFalse(error.getMessage().contains("private"));
    }

    @Test
    void ignoresMalformedAndOversizedDiagnostics() throws Exception {
        var budget = new AiChatService.TokenBudget(4096, 16384, null,
                AiModelCapabilities.documented(AiRequestValidation.baseUri(config.request.endpointUrl), config.request.model));
        for (var body : new String[]{"{context_length_exceeded private", "private context length".repeat(4096), "<html>private</html>"}) {
            var error = AiChatError.rejected(400, body.getBytes(UTF_8), budget);
            assertFalse(error.getMessage().contains("Kontextfenster"));
            assertFalse(error.getMessage().contains("private"));
        }
    }

    @Test
    void distinguishesConnectionTimeoutFromConfiguredReadTimeout() throws Exception {
        f.properties.setReadTimeoutSeconds(123);
        config.request.model = "Qwen/Qwen4-35B-A3B";
        config.request.reasoningEffort = "default";
        when(f.http.<byte[]>sendAsync(any(), any()))
                .thenReturn(CompletableFuture.failedFuture(new HttpConnectTimeoutException("private")))
                .thenReturn(CompletableFuture.failedFuture(new HttpTimeoutException("private")));
        var connection = assertThrows(ProcessNodeExecutionExceptionTimeout.class, () -> node.init(f.context(config)));
        assertTrue(connection.getMessage().contains("Verbindung"));
        assertFalse(connection.getMessage().contains("Denkaufwand"));
        assertFalse(connection.getMessage().contains("123"));
        var read = assertThrows(ProcessNodeExecutionExceptionTimeout.class, () -> node.init(f.context(config)));
        assertTrue(read.getMessage().contains("123 Sekunden"));
        assertTrue(read.getMessage().contains("Automatisch (empfohlen)"));
        assertTrue(read.getMessage().contains("zusätzliche Kosten"));
        assertFalse(read.getMessage().contains("Denkschritte"));
        assertFalse(read.getMessage().contains("private"));
        assertNull(read.getCause());
        assertNull(connection.getCause());
        assertEquals(List.of(ProcessTaskExecutionStep.AwaitingResponse, ProcessTaskExecutionStep.AwaitingResponse), f.steps);
    }
}
