package de.aivot.prosuna.backend.plugins.ai.v1.nodes;

import de.aivot.prosuna.backend.audit.services.AuditService;
import de.aivot.prosuna.backend.core.models.HttpResponseImpl;
import de.aivot.prosuna.backend.core.services.JsonMapperFactory;
import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.elements.form.input.TextInputElement;
import de.aivot.prosuna.backend.elements.models.input.LowCodeAuthoredInputValue;
import de.aivot.prosuna.backend.identity.services.IdentityService;
import de.aivot.prosuna.backend.permissions.services.PermissionService;
import de.aivot.prosuna.backend.process.controllers.ProcessNodeController;
import de.aivot.prosuna.backend.process.entities.ProcessEntity;
import de.aivot.prosuna.backend.process.entities.ProcessVersionEntity;
import de.aivot.prosuna.backend.process.entities.ProcessVersionEntityId;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeDefinitionConfigurationLayoutContext;
import de.aivot.prosuna.backend.process.permissions.ProcessPermissionProvider;
import de.aivot.prosuna.backend.process.repositories.ProcessNodeRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessTestClaimRepository;
import de.aivot.prosuna.backend.process.services.*;
import de.aivot.prosuna.backend.secrets.permissions.SecretPermissionProvider;
import de.aivot.prosuna.backend.user.entities.UserEntity;
import de.aivot.prosuna.backend.user.services.UserService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.servlet.HandlerMapping;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AiModelCatalogTest {
    private static final String ALL_SUPPORTED = "Textchat möglich · Bildeingabe möglich · Strukturierte Ausgaben möglich";
    private static final String UNKNOWN = "Textchat unklar · Bildeingabe unklar · Strukturierte Ausgaben unklar";
    private final AiNodeTestFixture f = new AiNodeTestFixture();
    private final HttpClient client = mock(HttpClient.class);
    private final PermissionService permissions = mock(PermissionService.class);
    private final AiModelCatalog catalog = new AiModelCatalog(permissions, f.secrets, f.properties, client);
    private final AiChatService chat = new AiChatService(f.http, f.secrets, f.properties, f.attachments, catalog);
    private final ProcessNodeDefinitionConfigurationLayoutContext context = new ProcessNodeDefinitionConfigurationLayoutContext(
            new UserEntity().setId("editor"), new ProcessEntity(), new ProcessVersionEntity(), f.node);
    private final MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/process-nodes/7/configuration/");
    private final AuthoredElementValues values = new AuthoredElementValues();

    @BeforeEach
    void configure() throws Exception {
        f.configure(new AiRequestConfig());
        f.node.setId(7).setProcessId(42).setConfiguration(values);
        values.putLiteral("endpointUrl", "https://inference.hetzner.com/v1/")
                .putLiteral("apiKeySecret", f.secretId.toString())
                .putLiteral("suggestModels", true)
                .putLiteral("model", "custom-model");
        when(permissions.hasProcessPermission("editor", 42, ProcessPermissionProvider.PROCESS_DEFINITION_UPDATE)).thenReturn(true);
        when(permissions.hasSystemPermission("editor", SecretPermissionProvider.SECRET_READ)).thenReturn(true);
        request.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, "/api/process-nodes/{id}/configuration/");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    @AfterEach
    void clearRequest() {
        RequestContextHolder.resetRequestAttributes();
    }

    private void reply(int status, String body) {
        when(client.sendAsync(any(), org.mockito.ArgumentMatchers.<HttpResponse.BodyHandler<byte[]>>any()))
                .thenReturn(CompletableFuture.completedFuture(new HttpResponseImpl<>(status, body.getBytes(UTF_8))));
    }

    private TextInputElement model(boolean structured) throws Exception {
        var layout = structured
                ? new AiProcessDataTransformationActionNodeV1(chat).getConfigurationLayout(context)
                : new AiCompletionActionNodeV1(chat).getConfigurationLayout(context);
        var serialized = JsonMapperFactory.getInstance().writeValueAsString(layout);
        assertFalse(serialized.contains("secret-token"));
        assertFalse(serialized.contains("internal-error"));
        return layout.findChild("model", TextInputElement.class).orElseThrow();
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://openai.inference.de-txl.ionos.com/v1", "https://inference.hetzner.com/v1"})
    void bothNodesOfferDistinctIdsAndPreserveCustomValues(String url) throws Exception {
        values.putLiteral("endpointUrl", url + "/");
        reply(200, """
                {"data":[{"id":"z-last"},{"id":" Chat/One "},{"id":"Chat/One"},{"id":"secret-token"},
                         {"id":123},null,{"id":""},{"id":"bad\\nname"},{"id":"a:first"}]}
                """);
        for (boolean structured : List.of(false, true)) {
            var field = model(structured);
            assertEquals(List.of("Chat/One", "a:first", "z-last"), field.getSuggestions());
            assertEquals("custom-model", values.getLiteral("model"));
            assertDoesNotThrow(() -> field.performValidation("custom-model"));
        }
        var sent = ArgumentCaptor.forClass(HttpRequest.class);
        verify(client, times(2)).sendAsync(sent.capture(), any());
        var get = sent.getValue();
        assertEquals(URI.create(url + "/models"), get.uri());
        assertEquals("GET", get.method());
        assertEquals("Bearer secret-token", get.headers().firstValue("Authorization").orElseThrow());
        assertTrue(get.bodyPublisher().isEmpty());
        assertEquals(Duration.ofSeconds(3), get.timeout().orElseThrow());
        verifyNoInteractions(f.http, f.sets, f.files, f.storage);
    }

    @Test
    void filtersIonosSpecializedModelsAndRanksConfirmedSchemaSupportFirst() throws Exception {
        values.putLiteral("endpointUrl", "https://openai.inference.de-txl.ionos.com/v1/")
                .putLiteral("model", "BAAI/bge-m3");
        reply(200, """
                {"data":[{"id":"BAAI/bge-m3"},{"id":"Qwen/Qwen3-VL-Embedding-8B"},{"id":"Qwen/Qwen3-VL-Reranker-8B"},
                         {"id":"black-forest-labs/FLUX.1-schnell"},{"id":"black-forest-labs/FLUX.2-klein-4B"},
                         {"id":"sentence-transformers/paraphrase-multilingual-mpnet-base-v2"},{"id":"lightonai/LightOnOCR-2-1B"},
                         {"id":"openai/whisper-large-v3"},{"id":"A/new-model"},{"id":"Qwen/Qwen3-Coder-Next"},
                         {"id":"Qwen/Qwen3.5-9B"},{"id":"mistralai/Mistral-Small-24B-Instruct"}]}
                """);
        var text = model(false);
        assertEquals(List.of("Qwen/Qwen3-Coder-Next", "Qwen/Qwen3.5-9B", "mistralai/Mistral-Small-24B-Instruct", "A/new-model"),
                text.getSuggestions());
        var mapper = JsonMapperFactory.getInstance();
        var textOptions = mapper.valueToTree(text).path("suggestions");
        assertTrue(textOptions.at("/0/subLabel").asString().startsWith("Textchat möglich · Keine Bildeingabe · Strukturierte Ausgaben unklar"));
        assertEquals(UNKNOWN, textOptions.at("/3/subLabel").asString());
        var structured = model(true);
        assertEquals(List.of("Qwen/Qwen3.5-9B", "Qwen/Qwen3-Coder-Next", "mistralai/Mistral-Small-24B-Instruct", "A/new-model"),
                structured.getSuggestions());
        var structuredOptions = mapper.valueToTree(structured).path("suggestions");
        assertEquals(ALL_SUPPORTED + " · Kontextfenster mit ca. 262.000 Tokens",
                structuredOptions.at("/0/subLabel").asString());
        assertEquals("Textchat möglich · Keine Bildeingabe · Strukturierte Ausgaben unklar · Kontextfenster mit ca. 128.000 Tokens",
                structuredOptions.at("/1/subLabel").asString());
        assertTrue(structured.getHint().contains("strukturierte") && structured.getHint().contains("JSON-Schema"));
        assertFalse(text.getHint().contains("JSON-Schema"));
        assertTrue(text.getHint().contains("gespeicherten Einstellungen"));
        assertTrue(text.getHint().contains("selbst eingeben"));
        assertFalse(text.getHint().contains("erste"));
        assertEquals("BAAI/bge-m3", values.getLiteral("model"));
        assertDoesNotThrow(() -> text.performValidation("BAAI/bge-m3"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"images", "both"})
    void considersSavedAttachmentsAndPreservesUnclassifiedModelsAndCaseSensitiveAliases(String mode) throws Exception {
        reply(200, """
                {"data":[{"id":"BAAI/bge-m3"},{"id":"baai/bge-m3"},{"id":"Aleph-Alpha/Kolibri-1"},
                         {"id":"Qwen/Qwen4-35B-A3B"},{"id":"qwen/qwen4-35b-a3b"},{"id":"z-ai/glm-5.3"},
                         {"id":"zai-org/GLM-5.3-Flash"},{"id":"A/unknown"}]}
                """);
        values.putLiteral("attachmentMode", mode).putLiteral("attachmentSetDataKeys", List.of());
        var all = List.of("Aleph-Alpha/Kolibri-1", "Qwen/Qwen4-35B-A3B", "qwen/qwen4-35b-a3b",
                "z-ai/glm-5.3", "zai-org/GLM-5.3-Flash", "A/unknown");
        var withoutAttachments = model(false);
        assertEquals(all, withoutAttachments.getSuggestions());
        assertFalse(withoutAttachments.getHint().contains("Bildeingabe"));
        values.putLiteral("attachmentSetDataKeys", List.of("docs"));
        var withImages = List.of("Qwen/Qwen4-35B-A3B", "qwen/qwen4-35b-a3b", "zai-org/GLM-5.3-Flash", "A/unknown");
        for (boolean structured : List.of(false, true)) {
            var field = model(structured);
            assertEquals(withImages, field.getSuggestions());
            assertTrue(field.getHint().contains(mode.equals("both") ? "„Text und Bilder“" : "„Nur Bilder“"));
            assertTrue(field.getHint().contains("Bildeingaben"));
            assertEquals(structured, field.getHint().contains("JSON-Schema"));
        }
        values.putLiteral("attachmentMode", "text");
        var textOnly = model(true);
        assertEquals(all, textOnly.getSuggestions());
        assertTrue(textOnly.getHint().contains("„Nur Text“"));
        values.remove("attachmentMode");
        var defaultMode = model(true);
        assertEquals(withImages, defaultMode.getSuggestions());
        assertTrue(defaultMode.getHint().contains("„Text und Bilder“"));
    }

    @Test
    void explicitCapabilitiesOverrideProviderDefaultsWithoutGuessingFromNames() throws Exception {
        values.putLiteral("attachmentMode", "both").putLiteral("attachmentSetDataKeys", List.of("docs"));
        reply(200, """
                {"data":[{"id":"Qwen/Qwen4-35B-A3B","capabilities":{"vision":false}},
                         {"id":"A","capabilities":{"completion_chat":false}},
                         {"id":"B","capabilities":{"completion_chat":true,"vision":true,"json_schema":false}},
                         {"id":"C","capabilities":{"chat":true,"vision":true,"json_schema":true}},
                         {"id":"Alias/embedding-chat","capabilities":{"vision":"false"}},
                         {"id":"BAAI/bge-m3","capabilities":{"completion_chat":true,"vision":true,"json_schema":true}}]}
                """);
        var text = model(false);
        assertEquals(List.of("B", "BAAI/bge-m3", "C", "Alias/embedding-chat"), text.getSuggestions());
        assertEquals("Textchat möglich · Bildeingabe möglich · Keine strukturierten Ausgaben",
                JsonMapperFactory.getInstance().valueToTree(text).at("/suggestions/0/subLabel").asString());
        assertEquals(List.of("BAAI/bge-m3", "C", "Alias/embedding-chat"), model(true).getSuggestions());
    }

    @Test
    void excludesModelsWhenEitherTheServiceOrTheArchitectureRulesOutImages() throws Exception {
        values.putLiteral("attachmentMode", "both").putLiteral("attachmentSetDataKeys", List.of("docs"));
        reply(200, """
                {"data":[{"id":"disabled","capabilities":{"vision":false},"architecture":{"input_modalities":["text","image"]}},
                         {"id":"text-only","capabilities":{"vision":true},"architecture":{"input_modalities":["text"]}},
                         {"id":"available","capabilities":{"vision":true},"architecture":{"input_modalities":["text","image"]}}]}
                """);
        assertEquals(List.of("available"), model(false).getSuggestions());
        assertEquals(List.of("available"), model(true).getSuggestions());
        values.putLiteral("attachmentMode", "text");
        assertEquals(List.of("available", "disabled", "text-only"), model(false).getSuggestions());
    }

    @Test
    void identifiesMissingSupportPerSuggestionEvenWithoutContextSizes() throws Exception {
        values.putLiteral("attachmentMode", "both").putLiteral("attachmentSetDataKeys", List.of("docs"));
        reply(200, """
                {"data":[{"id":"a","capabilities":{"chat":true}},
                         {"id":"b","capabilities":{"chat":true,"json_schema":true}},
                         {"id":"c","capabilities":{"chat":true,"vision":true}},
                         {"id":"d","capabilities":{"chat":true,"vision":true,"json_schema":true}},
                         {"id":"e","capabilities":{"chat":true,"vision":false}}]}
                """);
        var mapper = JsonMapperFactory.getInstance();
        var structured = model(true);
        assertEquals(List.of("d", "a", "b", "c"), structured.getSuggestions());
        var options = mapper.valueToTree(structured).path("suggestions");
        assertEquals(ALL_SUPPORTED, options.at("/0/subLabel").asString());
        assertEquals("Textchat möglich · Bildeingabe unklar · Strukturierte Ausgaben unklar", options.at("/1/subLabel").asString());
        assertEquals("Textchat möglich · Bildeingabe unklar · Strukturierte Ausgaben möglich", options.at("/2/subLabel").asString());
        assertEquals("Textchat möglich · Bildeingabe möglich · Strukturierte Ausgaben unklar", options.at("/3/subLabel").asString());

        var text = model(false);
        assertEquals(List.of("c", "d", "a", "b"), text.getSuggestions());
        var textOptions = mapper.valueToTree(text).path("suggestions");
        assertEquals(options.get(3), textOptions.get(0));
        assertEquals(options.get(1), textOptions.get(2));
    }

    @Test
    void privateEndpointsUseOnlyTheirOwnMetadataAndIgnoreMalformedLists() throws Exception {
        f.properties.setModelCatalogBaseUrls(List.of("https://custom.example/v1"));
        values.putLiteral("endpointUrl", "https://custom.example/v1")
                .putLiteral("attachmentMode", "images").putLiteral("attachmentSetDataKeys", List.of("docs"));
        reply(200, """
                {"data":[{"id":"BAAI/bge-m3"},{"id":"image-only","architecture":{"input_modalities":["image"]}},
                         {"id":"vector","architecture":{"output_modalities":["embedding"]}},
                         {"id":"text-only","architecture":{"input_modalities":["text"]}},
                         {"id":"broken","architecture":{"input_modalities":[null],"output_modalities":[]}},
                         {"id":"vision","capabilities":{"completion_chat":true},
                          "architecture":{"input_modalities":["text","image"],"output_modalities":["text"]}}]}
                """);
        assertEquals(List.of("vision", "BAAI/bge-m3", "broken"), model(false).getSuggestions());
    }

    @Test
    void offersContextWindowsWithoutChangingTheIdsForEitherNode() throws Exception {
        reply(200, """
                {"data":[{"id":"Qwen/Qwen4-35B-A3B","max_model_len":65536,"context_length":128},
                         {"id":"zai-org/GLM-5.3-Flash"},{"id":"a","context_length":131072},
                         {"id":"b","max_model_len":-1,"context_window":32768},
                         {"id":"c","max_model_len":0,"context_length":1.5,"context_window":"internal-error"}]}
                """);
        for (boolean structured : List.of(false, true)) {
            var field = model(structured);
            var ids = List.of("Qwen/Qwen4-35B-A3B", "zai-org/GLM-5.3-Flash", "a", "b", "c");
            assertEquals(ids, field.getSuggestions());
            var options = JsonMapperFactory.getInstance().valueToTree(field).path("suggestions");
            for (var i = 0; i < ids.size(); i++) {
                assertEquals(ids.get(i), options.get(i).path("id").asString(""));
                assertEquals(ids.get(i), options.get(i).path("label").asString(""));
            }
            assertEquals(ALL_SUPPORTED + " · Kontextfenster mit 65.536 Tokens", options.at("/0/subLabel").asString());
            assertEquals(ALL_SUPPORTED + " · Kontextfenster mit 1.048.576 Tokens", options.at("/1/subLabel").asString());
            assertEquals(UNKNOWN + " · Kontextfenster mit 131.072 Tokens", options.at("/2/subLabel").asString());
            assertEquals(UNKNOWN + " · Kontextfenster mit 32.768 Tokens", options.at("/3/subLabel").asString());
            assertEquals(UNKNOWN, options.at("/4/subLabel").asString());
            assertDoesNotThrow(() -> field.performValidation("custom-model"));
        }
    }

    @Test
    void onlyShowsRoundedIonosWindowsForTheOriginalProvider() throws Exception {
        reply(200, """
                {"data":[{"id":"Qwen/Qwen3.5-9B"},{"id":"openai/gpt-oss-120b","max_model_len":99999999999}]}
                """);
        values.putLiteral("endpointUrl", "https://openai.inference.de-txl.ionos.com/v1");
        var mapper = JsonMapperFactory.getInstance();
        var options = mapper.valueToTree(model(false)).path("suggestions");
        assertTrue(options.at("/0/subLabel").asString().endsWith("Kontextfenster mit ca. 262.000 Tokens"));
        assertTrue(options.at("/1/subLabel").asString().endsWith("Kontextfenster mit ca. 128.000 Tokens"));
        values.putLiteral("endpointUrl", "https://custom.example/v1");
        f.properties.setModelCatalogBaseUrls(List.of("https://custom.example/v1"));
        assertEquals(UNKNOWN, mapper.valueToTree(model(false)).at("/suggestions/0/subLabel").asString());
    }

    @Test
    void allFilteredStillAllowsManualInput() throws Exception {
        reply(200, """
                {"data":[{"id":"BAAI/bge-m3"}]}
                """);
        var field = model(false);
        assertNull(field.getSuggestions());
        assertTrue(field.getHint().contains("selbst"));
        values.putLiteral("attachmentSetDataKeys", List.of("docs")).putLiteral("attachmentMode", "both");
        var structured = model(true);
        assertNull(structured.getSuggestions());
        assertTrue(structured.getHint().contains("„Text und Bilder“"));
        assertTrue(structured.getHint().contains("JSON-Schema"));
        assertTrue(structured.getHint().contains("selbst"));
        assertDoesNotThrow(() -> field.performValidation("custom-model"));
    }

    @Test
    void servesSuggestionsOnlyInTheSavedEditorLayoutWithoutExposingTheToken() throws Exception {
        RequestContextHolder.resetRequestAttributes();
        var users = mock(UserService.class);
        var nodes = mock(ProcessNodeService.class);
        var definitions = mock(ProcessNodeDefinitionService.class);
        var processes = mock(ProcessService.class);
        var versions = mock(ProcessVersionService.class);
        var definition = new AiCompletionActionNodeV1(chat);
        f.node.setProcessVersion(3).setProcessNodeDefinitionKey(definition.getKey()).setProcessNodeDefinitionVersion(1);
        when(users.fromJWT(null)).thenReturn(Optional.of(context.user()));
        when(nodes.retrieve(7)).thenReturn(Optional.of(f.node));
        when(definitions.getProcessNodeDefinition(definition.getKey(), 1)).thenReturn(Optional.of(definition));
        when(processes.retrieve(42)).thenReturn(Optional.of(new ProcessEntity().setId(42)));
        when(versions.retrieve(ProcessVersionEntityId.of(42, 3))).thenReturn(Optional.of(new ProcessVersionEntity()));
        var controller = new ProcessNodeController(mock(AuditService.class, RETURNS_DEEP_STUBS), users, nodes,
                processes, permissions, definitions, mock(ProcessNodeExportService.class), versions,
                mock(ProcessTestClaimRepository.class), JsonMapperFactory.getInstance(), mock(ProcessNodeRepository.class),
                mock(IdentityService.class));
        var mvc = MockMvcBuilders.standaloneSetup(controller)
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver()).build();
        reply(200, "{\"data\":[{\"id\":\"my-chat-model\"}]}");
        var json = mvc.perform(get("/api/process-nodes/7/configuration/")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(UTF_8);
        var withoutWindow = JsonMapperFactory.getInstance().readTree(json).findValues("suggestions").stream()
                .filter(options -> options.isArray() && !options.isEmpty()).findFirst().orElseThrow().get(0);
        assertEquals("my-chat-model", withoutWindow.path("id").asString());
        assertEquals(UNKNOWN, withoutWindow.path("subLabel").asString());
        reply(200, "{\"data\":[{\"id\":\"my-chat-model\",\"max_model_len\":8192}]}");
        json = mvc.perform(get("/api/process-nodes/7/configuration/")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(UTF_8);
        var suggestion = JsonMapperFactory.getInstance().readTree(json).findValues("suggestions").stream()
                .filter(options -> options.isArray() && !options.isEmpty()).findFirst().orElseThrow().get(0);
        assertEquals("my-chat-model", suggestion.path("id").asString());
        assertEquals(UNKNOWN + " · Kontextfenster mit 8.192 Tokens", suggestion.path("subLabel").asString());
        assertFalse(json.contains("secret-token"));
        assertFalse(json.contains(f.secretId.toString()));
    }

    @Test
    void loadsForAnUnfilledModelAndAllowsAnInstallationSpecificBaseUrl() throws Exception {
        values.remove("model");
        f.properties.setModelCatalogBaseUrls(List.of("https://custom.example/api/v2/"));
        values.putLiteral("endpointUrl", "https://custom.example/api/v2");
        reply(200, "{\"data\":[{\"id\":\"model-A\"}]}");
        assertEquals(List.of("model-A"), model(false).getSuggestions());
        verify(client).sendAsync(argThat(q -> q.uri().equals(URI.create("https://custom.example/api/v2/models"))), any());
        assertFalse(values.containsKey("model"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"http://inference.hetzner.com/v1", "https://inference.hetzner.com.example.org/v1",
            "https://inference.hetzner.com/v1/other", "https://inference.hetzner.com:444/v1",
            "https://inference.hetzner.com@other.example/v1", "https://inference.hetzner.com/v1?foo=x"})
    void ignoresUntrustedSavedUrlsBeforeReadingSecrets(String url) throws Exception {
        values.putLiteral("endpointUrl", url);
        assertNull(model(true).getSuggestions());
        verifyNoInteractions(f.secrets, client);
    }

    @Test
    void disabledIncompleteOrDynamicConfigurationsDoNotQueryTheCatalog() throws Exception {
        for (String id : List.of("suggestModels", "endpointUrl", "apiKeySecret")) {
            var old = values.remove(id);
            assertNull(model(false).getSuggestions());
            values.put(id, old);
        }
        values.putLiteral("suggestModels", false);
        assertNull(model(false).getSuggestions());
        assertTrue(model(false).getHint().contains("Chatmodell"));
        assertTrue(model(true).getHint().contains("JSON-Schema"));
        values.putLiteral("suggestModels", true);
        values.put("model", new LowCodeAuthoredInputValue("'dynamic'"));
        assertNull(model(true).getSuggestions());
        verifyNoInteractions(permissions, f.secrets, client);
    }

    @Test
    void requiresBothProcessEditAndSecretReadPermissions() throws Exception {
        when(permissions.hasProcessPermission("editor", 42, ProcessPermissionProvider.PROCESS_DEFINITION_UPDATE)).thenReturn(false);
        assertNull(model(false).getSuggestions());
        when(permissions.hasProcessPermission("editor", 42, ProcessPermissionProvider.PROCESS_DEFINITION_UPDATE)).thenReturn(true);
        when(permissions.hasSystemPermission("editor", SecretPermissionProvider.SECRET_READ)).thenReturn(false);
        assertNull(model(false).getSuggestions());
        verifyNoInteractions(f.secrets, client);
    }

    @Test
    void neverFetchesDuringDerivationSavingValidationOrExecution() throws Exception {
        request.setMethod("POST");
        assertNull(model(true).getSuggestions());
        request.setMethod("GET");
        request.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, "/api/process-nodes/{id}/validate/");
        assertNull(model(false).getSuggestions());
        RequestContextHolder.resetRequestAttributes();
        assertNull(model(false).getSuggestions());
        verifyNoInteractions(permissions, f.secrets, client);
        var live = new AiCompletionActionNodeV1Config();
        f.configure(live.request);
        live.request.suggestModels = true;
        live.request.model = "not-in-list";
        f.reply("OK");
        var node = new AiCompletionActionNodeV1(chat);
        node.init(f.context(live));
        assertEquals("not-in-list", f.request().get("model").asString());
        assertFalse(f.bodyText().contains("suggestModels"));
        verifyNoInteractions(client);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "invalid", "null", "{\"data\":[]}", "{\"data\":{}}", "{\"data\":[{\"id\":null}]}"})
    void invalidOrEmptyCatalogKeepsFreeText(String response) throws Exception {
        reply(200, response);
        var field = model(false);
        assertNull(field.getSuggestions());
        assertTrue(field.getHint().contains("selbst"));
        assertEquals("custom-model", values.getLiteral("model"));
    }

    @Test
    void accessErrorsAndTimeoutsAreRedactedAndDoNotPreventEditing() throws Exception {
        reply(401, "internal-error secret-token");
        assertNull(model(false).getSuggestions());
        when(client.sendAsync(any(), org.mockito.ArgumentMatchers.<HttpResponse.BodyHandler<byte[]>>any()))
                .thenReturn(CompletableFuture.failedFuture(new HttpTimeoutException("internal-error")));
        var unavailable = model(true);
        assertNull(unavailable.getSuggestions());
        assertTrue(unavailable.getHint().contains("JSON-Schema"));
        assertTrue(unavailable.getHint().contains("Geben Sie die Modellkennung selbst ein"));
        assertDoesNotThrow(() -> unavailable.performValidation("custom-model"));
        when(f.secrets.retrieve(f.secretId)).thenReturn(Optional.empty());
        assertNull(model(false).getSuggestions());
        verify(client, times(2)).sendAsync(any(), any());
    }
}
