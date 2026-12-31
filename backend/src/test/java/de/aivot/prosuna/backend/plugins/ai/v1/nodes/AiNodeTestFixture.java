package de.aivot.prosuna.backend.plugins.ai.v1.nodes;

import de.aivot.prosuna.backend.core.models.HttpResponseImpl;
import de.aivot.prosuna.backend.core.services.HttpService;
import de.aivot.prosuna.backend.core.services.JsonMapperFactory;
import de.aivot.prosuna.backend.elements.models.DerivedRuntimeElementData;
import de.aivot.prosuna.backend.elements.models.EffectiveElementValues;
import de.aivot.prosuna.backend.models.config.GotenbergConfig;
import de.aivot.prosuna.backend.plugins.ai.properties.AiPluginProperties;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceTaskEntity;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.process.enums.ProcessNodeConfigurationValidationPhase;
import de.aivot.prosuna.backend.process.models.ProcessExecutionData;
import de.aivot.prosuna.backend.process.models.ProcessNodeExecutionLogger;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeConfigurationValidationContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionInitContext;
import de.aivot.prosuna.backend.process.services.ProcessInstanceAttachmentService;
import de.aivot.prosuna.backend.process.services.ProcessInstanceAttachmentSetService;
import de.aivot.prosuna.backend.secrets.entities.SecretEntity;
import de.aivot.prosuna.backend.secrets.services.SecretService;
import de.aivot.prosuna.backend.storage.services.StorageService;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.JsonNode;

import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Flow;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

final class AiNodeTestFixture {
    final HttpClient http = mock(HttpClient.class);
    final HttpService pdf = mock(HttpService.class);
    final SecretService secrets = mock(SecretService.class);
    final ProcessInstanceAttachmentSetService sets = mock(ProcessInstanceAttachmentSetService.class);
    final ProcessInstanceAttachmentService files = mock(ProcessInstanceAttachmentService.class);
    final StorageService storage = mock(StorageService.class);
    final AiPluginProperties properties = new AiPluginProperties();
    final GotenbergConfig gotenberg = new GotenbergConfig();
    final AiAttachmentService attachments = new AiAttachmentService(sets, files, storage, pdf, gotenberg, properties);
    final AiChatService chat = new AiChatService(http, secrets, properties, attachments, mock(AiModelCatalog.class));
    final ProcessNodeEntity node = new ProcessNodeEntity().setDataKey("auswertung").setOutputMappings(Map.of());
    final ProcessInstanceEntity instance = new ProcessInstanceEntity().setId(99L).setAccessKey("instance-key");
    final ProcessInstanceTaskEntity task = new ProcessInstanceTaskEntity().setAccessKey("task-key");
    final ProcessExecutionData data = new ProcessExecutionData().addProcessData("person", Map.of("name", "Ada"))
            .addProcessMetadata(Map.of("accessKey", "instance-key", "identities", "hidden-identity",
                    "attachmentSets", Map.of("test", Map.of("storagePathFromRoot", "private/path"))))
            .addNodeResults(new ProcessNodeEntity().setDataKey("previous"), Map.of("text", "hidden-result"));
    final UUID secretId = UUID.randomUUID();
    final SecretEntity secret = new SecretEntity();
    final ArgumentCaptor<HttpRequest> outgoing = ArgumentCaptor.forClass(HttpRequest.class);
    final List<String> steps = new ArrayList<>();
    private byte[] body;

    void configure(AiRequestConfig config) throws Exception {
        gotenberg.setHost("pdf.example");
        gotenberg.setPort("3000");
        properties.getCompletion().setMaxTokens(1337);
        properties.getProcessDataTransformation().setMaxTokens(4444);
        config.endpointUrl = "https://inference.hetzner.com/v1/";
        config.apiKeySecret = secretId.toString();
        config.model = "model";
        config.prompt = "Anfrage";
        when(secrets.retrieve(secretId)).thenReturn(Optional.of(secret));
        when(secrets.decrypt(secret)).thenReturn("secret-token");
    }

    <T> ProcessNodeExecutionInitContext<T> context(T config) {
        return context(config, (nodeData, call) -> call.run());
    }

    <T> ProcessNodeExecutionInitContext<T> context(T config, ProcessNodeExecutionInitContext.ExternalCallStarter starter) {
        return new ProcessNodeExecutionInitContext<>(mock(ProcessNodeExecutionLogger.class), node, instance, task, null,
                data, config, new EffectiveElementValues(), starter,
                (step, current, total) -> steps.add(current == null ? step.name() : step + " " + current + "/" + total));
    }

    <T> ProcessNodeConfigurationValidationContext<T> validation(T config, ProcessNodeConfigurationValidationPhase phase) {
        return new ProcessNodeConfigurationValidationContext<>(node, config, DerivedRuntimeElementData.empty(), phase);
    }

    void reply(String text) throws Exception {
        respond("""
                {"choices":[{"finish_reason":"stop","message":{"content":%s}}],"model":"reported-model",
                 "usage":{"prompt_tokens":11,"completion_tokens":7,"total_tokens":18}}
                """.formatted(JsonMapperFactory.getInstance().writeValueAsString(text)));
    }

    void respond(String json) {
        respond(200, json);
    }

    void respond(int status, String json) {
        when(http.<byte[]>sendAsync(any(), any()))
                .thenReturn(CompletableFuture.completedFuture(new HttpResponseImpl<>(status, json.getBytes(StandardCharsets.UTF_8))));
    }

    JsonNode request() {
        verify(http).sendAsync(outgoing.capture(), any());
        var request = outgoing.getValue();
        assertEquals("POST", request.method());
        var subscriber = HttpResponse.BodySubscribers.ofByteArray();
        request.bodyPublisher().orElseThrow().subscribe(new Flow.Subscriber<>() {
            @Override
            public void onSubscribe(Flow.Subscription subscription) {
                subscriber.onSubscribe(subscription);
            }

            @Override
            public void onNext(ByteBuffer item) {
                subscriber.onNext(List.of(item));
            }

            @Override
            public void onError(Throwable error) {
                subscriber.onError(error);
            }

            @Override
            public void onComplete() {
                subscriber.onComplete();
            }
        });
        body = subscriber.getBody().toCompletableFuture().join();
        return JsonMapperFactory.getInstance().readTree(body);
    }

    String bodyText() {
        return new String(body, StandardCharsets.UTF_8);
    }

    JsonNode verifySnapshot(Map<String, Object> nodeData, JsonNode sent) throws Exception {
        var mapper = JsonMapperFactory.getInstance();
        var stored = mapper.readTree(mapper.writeValueAsBytes(nodeData)).path("request");
        assertEquals(outgoing.getValue().uri().toString(), stored.path("endpoint").asString());
        assertEquals(sent.get("model"), stored.get("model"));
        assertEquals(sent.at("/messages/0/content"), stored.get("systemPrompt"));
        assertEquals(sent.get("response_format"), stored.get("responseFormat"));
        assertEquals(checksum(body), stored.path("sha256").asString());
        assertTrue(stored.path("attachments").isArray());
        assertFalse(stored.has("messages"));
        assertFalse(stored.has("headers"));
        assertFalse(stored.toString().contains(secretId.toString()));
        assertFalse(stored.toString().contains("secret-token"));
        return stored;
    }

    static String checksum(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }
}
