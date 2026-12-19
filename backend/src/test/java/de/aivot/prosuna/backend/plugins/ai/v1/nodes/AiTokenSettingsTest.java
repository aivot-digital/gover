package de.aivot.prosuna.backend.plugins.ai.v1.nodes;

import de.aivot.prosuna.backend.javascript.services.JavascriptEngineFactoryService;
import de.aivot.prosuna.backend.plugins.ai.properties.AiPluginProperties;
import de.aivot.prosuna.backend.process.enums.TemplateOutputFormat;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionIO;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionInvalidConfiguration;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionInvalidDataType;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionSummaryContext;
import de.aivot.prosuna.backend.process.services.TemplateRenderService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.ClassPathResource;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static de.aivot.prosuna.backend.process.enums.ProcessNodeConfigurationValidationPhase.Authoring;
import static de.aivot.prosuna.backend.process.enums.ProcessNodeConfigurationValidationPhase.Runtime;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AiTokenSettingsTest {
    private final AiNodeTestFixture f = new AiNodeTestFixture();
    private final AiCompletionActionNodeV1 node = new AiCompletionActionNodeV1(f.chat);
    private final AiCompletionActionNodeV1Config config = new AiCompletionActionNodeV1Config();

    @BeforeEach
    void configure() throws Exception {
        f.configure(config.request);
        f.properties.getCompletion().setMaxTokens(null);
    }

    private static AiPluginProperties settings(Map<String, Object> overrides) throws IOException {
        var env = new StandardEnvironment();
        var sources = env.getPropertySources();
        sources.remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
        sources.remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
        sources.addFirst(new MapPropertySource("overrides", overrides));
        new YamlPropertySourceLoader().load("application", new ClassPathResource("application.yml")).forEach(sources::addLast);
        return Binder.get(env).bind("prosuna.ai", AiPluginProperties.class).get();
    }

    @Test
    void limitsTheChatRequestIndependentlyAndDoesNotRedirect() throws Exception {
        try (var client = AiProviderHttp.client(Duration.ofSeconds(4))) {
            assertEquals(Duration.ofSeconds(4), client.connectTimeout().orElseThrow());
            assertEquals(HttpClient.Redirect.NEVER, client.followRedirects());
        }
        assertEquals(300, settings(Map.of()).getReadTimeoutSeconds());
        assertEquals(16 * 1024 * 1024, settings(Map.of()).getMaxResponseBytes());
        var custom = settings(Map.of("PROSUNA_AI_READ_TIMEOUT_SECONDS", "96", "PROSUNA_AI_MAX_RESPONSE_BYTES", "98765"));
        assertEquals(98765, custom.getMaxResponseBytes());
        f.properties.setReadTimeoutSeconds(custom.getReadTimeoutSeconds());
        f.reply("OK");
        node.init(f.context(config));
        f.request();
        assertEquals(Duration.ofSeconds(96), f.outgoing.getValue().timeout().orElseThrow());
    }

    @Test
    void applicationDefaultsAndOverridesAreIndependentOfTheCeiling() throws Exception {
        var defaults = settings(Map.of());
        assertEquals(8192, defaults.getDefaultMaxTokens());
        assertEquals(8192, defaults.getCompletionMaxTokens());
        assertEquals(16384, defaults.getProcessDataTransformationMaxTokens());
        assertEquals(32768, defaults.getMaxOutputTokens());

        var shared = settings(Map.of("PROSUNA_AI_DEFAULT_MAX_TOKENS", "6000"));
        assertEquals(6000, shared.getCompletionMaxTokens());
        assertEquals(6000, shared.getProcessDataTransformationMaxTokens());

        var custom = settings(Map.of("PROSUNA_AI_DEFAULT_MAX_TOKENS", "3000",
                "PROSUNA_AI_COMPLETION_MAX_TOKENS", "2000",
                "PROSUNA_AI_PROCESS_DATA_TRANSFORMATION_MAX_TOKENS", "7000",
                "PROSUNA_AI_MAX_OUTPUT_TOKENS", "5000"));
        assertEquals(2000, custom.getCompletionMaxTokens());
        assertEquals(5000, custom.getProcessDataTransformationMaxTokens());
        assertEquals(5000, custom.getMaxOutputTokens());
    }

    @ParameterizedTest
    @CsvSource({
            "https://openai.inference.de-txl.ionos.com/v1, Qwen/Qwen3.5-9B, none",
            "https://openai.inference.de-txl.ionos.com/v1/, openai/gpt-oss-120b, low",
            "https://INFERENCE.hetzner.com/v1/, ' Qwen/Qwen4-35B-A3B-FP8 ', none",
            "https://inference.hetzner.com/v1, zai-org/GLM-5.3, low",
            "https://inference.hetzner.com/v1, z-ai/glm-5.3-flash, low",
            "https://openai.inference.de-txl.ionos.com/v1, meta-llama/Llama-3.3-70B-Instruct,",
            "https://custom.example/v1, Qwen/Qwen3.5-9B,",
            "https://inference.hetzner.com/v1, new-model,"
    })
    void automaticSendsAndRecordsOnlyTheKnownMinimum(String url, String model, String expected) throws Exception {
        config.request.endpointUrl = url;
        config.request.model = model;
        config.request.reasoningEffort = "auto";
        assertNull(node.validateConfiguration(f.validation(config, Authoring)));
        assertNull(node.validateConfiguration(f.validation(config, Runtime)));
        f.reply("OK");
        var result = node.init(f.context(config));
        var body = f.request();
        var parameters = f.verifySnapshot(result.getNodeData(), body).path("parameters");
        if (expected == null) {
            assertFalse(body.has("reasoning_effort"));
            assertFalse(parameters.has("reasoningEffort"));
        } else {
            assertEquals(expected, body.path("reasoning_effort").asString());
            assertEquals(expected, parameters.path("reasoningEffort").asString());
        }
        assertEquals(8192, body.path("max_tokens").asInt());
        assertEquals(8192, parameters.path("maxTokens").asInt());
    }

    @ParameterizedTest
    @CsvSource({",none", "'',none", "auto,none", "default,"})
    void cityPromptUsesAutomaticReasoningUnlessModelDefaultIsSelected(String effort, String expected) throws Exception {
        f.data.addProcessData("stadt", "Kiel").addProcessData("region", "Schleswig-Holstein");
        config.request.prompt = new TemplateRenderService(new JavascriptEngineFactoryService(List.of())).interpolate(f.data,
                "Gib mir eine Kurzbeschreibung der Stadt {{ $.stadt }} in {{ $.region }}.", TemplateOutputFormat.PlainText);
        config.request.model = "Qwen/Qwen4-35B-A3B";
        config.request.reasoningEffort = effort;
        f.reply("Kiel liegt an der Ostsee.");
        node.init(f.context(config));
        var body = f.request();
        assertEquals(8192, body.path("max_tokens").asInt());
        if (expected == null) assertFalse(body.has("reasoning_effort"));
        else assertEquals(expected, body.path("reasoning_effort").asString());
        assertEquals("Gib mir eine Kurzbeschreibung der Stadt Kiel in Schleswig-Holstein.", body.at("/messages/1/content").asString());
    }

    @ParameterizedTest
    @ValueSource(strings = {"none", "minimal", "low", "medium", "high", "xhigh", "max"})
    void explicitReasoningAndLargerLimitsArePassedToTheProvider(String effort) throws Exception {
        config.request.reasoningEffort = effort;
        config.request.maxTokens = BigDecimal.valueOf(32768);
        assertNull(node.validateConfiguration(f.validation(config, Authoring)));
        f.reply("OK");
        node.init(f.context(config));
        var body = f.request();
        assertEquals(32768, body.path("max_tokens").asInt());
        assertEquals(effort, body.path("reasoning_effort").asString());
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "1.5", "3001", "9999999999999999"})
    void rejectsInvalidOverridesInTheEditorAndAtExecution(String value) throws Exception {
        f.properties.setMaxOutputTokens(3000);
        config.request.maxTokens = new BigDecimal(value);
        config.request.reasoningEffort = "unknown";
        for (var phase : List.of(Authoring, Runtime)) {
            var errors = node.validateConfiguration(f.validation(config, phase));
            assertEquals(Set.of("maxTokens", "reasoningEffort"), errors.keySet());
            assertTrue(errors.get("maxTokens").getFirst().contains("3000"));
        }
        assertThrows(ProcessNodeExecutionExceptionInvalidConfiguration.class, () -> node.init(f.context(config)));
        verifyNoInteractions(f.http);
        verify(f.secrets, never()).decrypt(any());
    }

    @Test
    void explicitEffortOverridesAutomaticOnAKnownModel() throws Exception {
        config.request.model = "Qwen/Qwen4-35B-A3B";
        config.request.reasoningEffort = "high";
        f.reply("OK");
        node.init(f.context(config));
        assertEquals("high", f.request().path("reasoning_effort").asString());
    }

    @Test
    void rejectsUnsupportedEffortBeforeSendingAndKeepsUnknownProvidersOpen() throws Exception {
        config.request.model = "Qwen/Qwen4-35B-A3B";
        config.request.reasoningEffort = "medium";
        for (var phase : List.of(Authoring, Runtime)) {
            var errors = node.validateConfiguration(f.validation(config, phase));
            assertTrue(errors.get("reasoningEffort").getFirst().contains("Modellstandard"));
        }
        var error = assertThrows(ProcessNodeExecutionExceptionInvalidConfiguration.class, () -> node.init(f.context(config)));
        assertTrue(error.getMessage().contains("Denkaufwand"));
        verifyNoInteractions(f.http);
        verify(f.secrets, never()).decrypt(any());
        config.request.endpointUrl = "https://custom.example/v1";
        assertNull(node.validateConfiguration(f.validation(config, Authoring)));
        f.reply("OK");
        node.init(f.context(config));
        assertEquals("medium", f.request().path("reasoning_effort").asString());
    }

    @Test
    void shorterTruncatedResponsePointsToTheContextInsteadOfRaisingTheLimit() throws Exception {
        f.respond("""
                {"choices":[{"finish_reason":"length","message":{"content":"partial"}}],
                 "usage":{"prompt_tokens":7850,"completion_tokens":342,"completion_tokens_details":{"reasoning_tokens":0}}}
                """);
        var error = assertThrows(ProcessNodeExecutionExceptionInvalidDataType.class, () -> node.init(f.context(config)));
        assertTrue(error.getMessage().contains("7850"));
        assertTrue(error.getMessage().contains("342"));
        assertTrue(error.getMessage().contains("8192"));
        assertTrue(error.getMessage().contains("Kontextfenster"));
        assertFalse(error.getMessage().toLowerCase(java.util.Locale.ROOT).contains("erhöhen"));
        assertFalse(error.getMessage().contains("Denkaufwand"));
        assertFalse(error.getMessage().contains("partial"));
    }

    @Test
    void reportsTheActualLimitAndReasoningOnTruncationWithoutExposingContent() throws Exception {
        config.request.maxTokens = BigDecimal.valueOf(1000);
        f.respond("""
                {"choices":[{"finish_reason":"length","message":{"content":"","reasoning":"private"}}],
                 "usage":{"completion_tokens":1000,"completion_tokens_details":{"reasoning_tokens":998}}}
                """);
        var error = assertThrows(ProcessNodeExecutionExceptionInvalidDataType.class, () -> node.init(f.context(config)));
        assertTrue(error.getMessage().contains("1000"));
        assertTrue(error.getMessage().contains("998"));
        assertTrue(error.getMessage().contains("Denkaufwand"));
        assertFalse(error.getMessage().contains("erhöhen"));
        assertFalse(error.getMessage().contains("private"));
        assertEquals(1000, f.request().path("max_tokens").asInt());
    }

    @ParameterizedTest
    @CsvSource({"length,4095", "length,4096", "stop,4096"})
    void ionosReasoningExhaustionSuggestsAutomaticInsteadOfMoreTokens(String finish, int used) throws Exception {
        config.request.endpointUrl = AiPluginProperties.IONOS_BASE_URL;
        config.request.model = "Qwen/Qwen3.5-9B";
        config.request.maxTokens = BigDecimal.valueOf(4096);
        config.request.reasoningEffort = "default";
        f.respond("""
                {"choices":[{"finish_reason":"%s","message":{"content":null,"reasoning":"private"}}],
                 "usage":{"completion_tokens":4096,"completion_tokens_details":{"reasoning_tokens":%d}}}
                """.formatted(finish, used));
        var message = assertThrows(ProcessNodeExecutionExceptionInvalidDataType.class, () -> node.init(f.context(config))).getMessage();
        assertTrue(message.contains(used + " von 4096 Tokens für interne Denkschritte"), message);
        assertTrue(message.contains("Automatisch (empfohlen)"));
        assertTrue(message.contains("„Aus“"));
        assertFalse(message.contains("erhöhen"));
        assertFalse(message.contains("private"));
        assertFalse(f.request().has("reasoning_effort"));
    }

    @Test
    void missingCompletionCountDoesNotTurnTheRequestedLimitIntoReportedUsage() throws Exception {
        config.request.model = "Qwen/Qwen4-35B-A3B";
        f.respond("""
                {"choices":[{"finish_reason":"length","message":{"content":""}}],
                 "usage":{"completion_tokens_details":{"reasoning_tokens":8191}}}
                """);
        var message = assertThrows(ProcessNodeExecutionExceptionInvalidDataType.class, () -> node.init(f.context(config))).getMessage();
        assertTrue(message.contains("bis zu 8192 Tokens"));
        assertTrue(message.contains("8191 Tokens für interne Denkschritte"));
        assertFalse(message.contains("von 8192"));
        assertFalse(message.contains("erhöhen"));
    }

    @ParameterizedTest
    @CsvSource({"95, true", "94, false", "0, false", "101, false", "9223372036854775807, false"})
    void distinguishesPredominantReasoningFromOtherEarlyTruncations(long used, boolean predominant) throws Exception {
        f.respond("""
                {"choices":[{"finish_reason":"length","message":{"content":""}}],
                 "usage":{"completion_tokens":100,"completion_tokens_details":{"reasoning_tokens":%d}}}
                """.formatted(used));
        var message = assertThrows(ProcessNodeExecutionExceptionInvalidDataType.class, () -> node.init(f.context(config))).getMessage();
        assertEquals(predominant, message.contains("von 100 Tokens für interne Denkschritte"), message);
        assertTrue(message.contains("Kontextfenster"));
        assertFalse(message.contains("erhöhen"));
        if (used > 100) assertFalse(message.contains("interne Denkschritte"));
    }

    @Test
    void automaticAtTheLowestSupportedLevelDoesNotSuggestUnsupportedSettings() throws Exception {
        config.request.model = "z-ai/glm-5.3";
        config.request.reasoningEffort = "auto";
        f.respond("""
                {"choices":[{"finish_reason":"length","message":{"content":""}}],
                 "usage":{"completion_tokens":8192,"completion_tokens_details":{"reasoning_tokens":8192}}}
                """);
        var message = assertThrows(ProcessNodeExecutionExceptionInvalidDataType.class, () -> node.init(f.context(config))).getMessage();
        assertTrue(message.contains("niedrigste verfügbare Stufe"));
        assertTrue(message.contains("anderes Modell"));
        assertFalse(message.contains("Automatisch"));
        assertFalse(message.contains("„Aus“"));
        assertFalse(message.contains("erhöhen"));
        assertEquals("low", f.request().path("reasoning_effort").asString());
    }

    @Test
    void truncationAtTheInstallationCeilingDoesNotSuggestAnImpossibleIncrease() throws Exception {
        f.properties.setMaxOutputTokens(2048);
        config.request.reasoningEffort = "none";
        f.respond("""
                {"choices":[{"finish_reason":"length","message":{"content":"partial"}}]}
                """);
        var error = assertThrows(ProcessNodeExecutionExceptionInvalidDataType.class, () -> node.init(f.context(config)));
        assertTrue(error.getMessage().contains("2048"));
        assertTrue(error.getMessage().contains("Obergrenze"));
        assertFalse(error.getMessage().contains("erhöhen"));
        assertFalse(error.getMessage().contains("Denkaufwand"));
        assertFalse(error.getMessage().contains("partial"));
        assertFalse(error.getMessage().contains("meldet"));
        assertEquals(2048, f.request().path("max_tokens").asInt());
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 5})
    void preservesReportedReasoningWithoutDoubleCountingOrStoringReasoningText(int tokens) throws Exception {
        f.respond("""
                {"choices":[{"finish_reason":"stop","message":{"content":"OK","reasoning":"private"}}],
                 "usage":{"prompt_tokens":11,"completion_tokens":7,"total_tokens":18,
                          "completion_tokens_details":{"reasoning_tokens":%d,"other":"private"}}}
                """.formatted(tokens));
        var result = node.init(f.context(config));
        assertEquals(Map.of("prompt_tokens", 11, "completion_tokens", 7, "total_tokens", 18,
                "reasoning_tokens", tokens), result.getNodeData().get("usage"));
        assertFalse(result.getNodeData().toString().contains("private"));
        assertNull(result.getRuntimeData());
        assertEquals(8192, f.verifySnapshot(result.getNodeData(), f.request()).at("/parameters/maxTokens").asInt());
        f.task.setNodeData(result.getNodeData());
        config.request.maxTokens = BigDecimal.TEN;
        config.request.model = "later-model";
        var summary = node.generateExecutionSummary(new ProcessNodeExecutionSummaryContext<>(
                config, f.node, f.instance, f.task, null, null, null, "success"));
        assertEquals("Der KI-Text wurde erstellt.\n\nTextauszug\n:   OK"
                + "\n\nAngefordertes Modell\n:   model\n\nTokens insgesamt\n:   18", summary);
    }

    @ParameterizedTest
    @ValueSource(strings = {"null", "-1", "1.5", "\"42\"", "9223372036854775808"})
    void ignoresInvalidReasoningCounts(String value) throws Exception {
        f.respond("""
                {"choices":[{"finish_reason":"stop","message":{"content":"OK"}}],
                 "usage":{"total_tokens":18,"completion_tokens_details":{"reasoning_tokens":%s}}}
                """.formatted(value));
        var result = node.init(f.context(config));
        var usage = assertInstanceOf(Map.class, result.getNodeData().get("usage"));
        assertEquals(18, usage.get("total_tokens"));
        assertFalse(usage.containsKey("reasoning_tokens"));
    }

    @Test
    void pointsToTheModelDefaultOnBadRequestWithoutLeakingOrRetrying() throws Exception {
        config.request.reasoningEffort = "medium";
        f.respond(400, "private");
        var error = assertThrows(ProcessNodeExecutionExceptionIO.class, () -> node.init(f.context(config)));
        assertTrue(error.getMessage().contains("400"));
        assertTrue(error.getMessage().contains("Modellstandard"));
        assertFalse(error.getMessage().contains("private"));
        verify(f.http).sendAsync(any(), any());
    }
}
