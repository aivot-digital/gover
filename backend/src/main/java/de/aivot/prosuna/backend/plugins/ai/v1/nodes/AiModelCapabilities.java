package de.aivot.prosuna.backend.plugins.ai.v1.nodes;

import de.aivot.prosuna.backend.plugins.ai.properties.AiPluginProperties;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import tools.jackson.databind.JsonNode;

import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/** An absent property means unknown. Efforts start with the lowest supported level, or are empty for a fixed default. */
record AiModelCapabilities(@Nullable Boolean chat, @Nullable Boolean vision, @Nullable Boolean jsonSchema,
                           @Nullable String contextWindow, @Nullable List<String> efforts) {
    private static final AiModelCapabilities UNKNOWN = new AiModelCapabilities(null, null, null, null, null);
    private static final AiModelCapabilities OTHER = new AiModelCapabilities(false, null, null, null, null);

    // Keep documented fallbacks specific to the provider. The same ID on a private server may behave differently.
    // IONOS publishes rounded context sizes and lists reasoning levels on each linked model page.
    // https://docs.ionos.com/cloud/ai/ai-model-hub/models/models-comparison
    private static final Map<String, AiModelCapabilities> IONOS = Map.ofEntries(
            Map.entry("baai/bge-m3", OTHER),
            Map.entry("qwen/qwen3-vl-embedding-8b", OTHER),
            Map.entry("qwen/qwen3-vl-reranker-8b", OTHER),
            Map.entry("sentence-transformers/paraphrase-multilingual-mpnet-base-v2", OTHER),
            Map.entry("openai/whisper-large-v3", OTHER),
            Map.entry("black-forest-labs/flux.1-schnell", OTHER),
            Map.entry("black-forest-labs/flux.2-klein-4b", OTHER),
            Map.entry("lightonai/lightonocr-2-1b", OTHER),
            Map.entry("qwen/qwen3.5-9b", new AiModelCapabilities(true, true, true, "ca. 262.000", List.of("none"))),
            Map.entry("qwen/qwen3.5-397b-a17b", new AiModelCapabilities(true, true, null, "ca. 262.000", List.of("none"))),
            Map.entry("qwen/qwen3.8-27b", new AiModelCapabilities(true, true, null, "ca. 262.000", List.of("none", "low", "medium", "xhigh"))),
            Map.entry("mistralai/mistral-small-24b-instruct", new AiModelCapabilities(true, true, null, "ca. 128.000", List.of())),
            Map.entry("meta-llama/llama-3.3-70b-instruct", new AiModelCapabilities(true, false, null, "ca. 128.000", List.of())),
            Map.entry("qwen/qwen3-coder-next", new AiModelCapabilities(true, false, null, "ca. 128.000", List.of())),
            Map.entry("openai/gpt-oss-120b", new AiModelCapabilities(true, false, null, "ca. 128.000", List.of("low", "medium", "high")))
    );

    // https://docs.hetzner.com/ai/inference-api/models/models-and-licences/
    // https://docs.hetzner.com/ai/inference-api/api-usage/limits/
    private static final AiModelCapabilities QWEN4 = new AiModelCapabilities(true, true, true, "1.048.576", List.of("none", "low", "high", "xhigh"));
    private static final AiModelCapabilities GLM = new AiModelCapabilities(true, false, true, "1.048.576", List.of("low", "high", "max"));
    private static final AiModelCapabilities GLM_FLASH = new AiModelCapabilities(true, true, true, GLM.contextWindow, GLM.efforts);
    private static final Map<String, AiModelCapabilities> HETZNER = Map.of(
            "baai/bge-m3", OTHER,
            "qwen/qwen4-35b-a3b", QWEN4,
            "qwen/qwen4-35b-a3b-fp8", QWEN4,
            "zai-org/glm-5.3-flash", GLM_FLASH,
            "z-ai/glm-5.3-flash", GLM_FLASH,
            "zai-org/glm-5.3", GLM,
            "z-ai/glm-5.3", GLM,
            "aleph-alpha/kolibri-1", new AiModelCapabilities(true, false, true, null, null),
            "aleph-alpha/bienenelfe-1", new AiModelCapabilities(true, false, null, "262.144",
                    List.of("none", "minimal", "low", "medium", "high", "xhigh", "max"))
    );
    private static final Map<URI, Map<String, AiModelCapabilities>> PROVIDERS = Map.of(
            URI.create(AiPluginProperties.IONOS_BASE_URL + "/"), IONOS,
            URI.create(AiPluginProperties.HETZNER_BASE_URL + "/"), HETZNER);

    enum Suitability {
        Confirmed, UnverifiedChat, Unknown, Incompatible
    }

    @Nonnull
    Suitability forRequest(boolean images, boolean structured) {
        if (Boolean.FALSE.equals(chat) || (images && Boolean.FALSE.equals(vision)) || (structured && Boolean.FALSE.equals(jsonSchema))) {
            return Suitability.Incompatible;
        }
        if (chat == null) return Suitability.Unknown;
        if ((images && vision == null) || (structured && jsonSchema == null)) {
            return Suitability.UnverifiedChat;
        }
        return Suitability.Confirmed;
    }

    @Nonnull
    static AiModelCapabilities from(@Nonnull URI base, @Nonnull String id, @Nonnull JsonNode entry) {
        var known = documented(base, id);
        var flags = entry.path("capabilities");
        var chat = flag(flags, "completion_chat", flag(flags, "chat", known.chat));
        var schema = flag(flags, "json_schema", known.jsonSchema);

        // A chat request always contains text, including when all attachments are images.
        var architecture = entry.path("architecture");
        var inputs = architecture.path("input_modalities");
        var outputs = architecture.path("output_modalities");
        if (Boolean.FALSE.equals(supports(inputs, "text")) || Boolean.FALSE.equals(supports(outputs, "text"))) {
            return OTHER;
        }
        var imageInput = supports(inputs, "image");
        // The API can disable vision even if the underlying model architecture accepts images.
        var vision = Boolean.FALSE.equals(imageInput) ? Boolean.FALSE
                : flag(flags, "vision", imageInput != null ? imageInput : known.vision);
        return new AiModelCapabilities(chat, vision, schema,
                contextWindow(entry, known.contextWindow), known.efforts);
    }

    @Nullable
    private static Boolean flag(@Nonnull JsonNode flags, @Nonnull String key, @Nullable Boolean fallback) {
        var flag = flags.path(key);
        return flag.isBoolean() ? Boolean.valueOf(flag.booleanValue()) : fallback;
    }

    @Nullable
    private static Boolean supports(@Nonnull JsonNode modalities, @Nonnull String value) {
        if (!modalities.isArray() || modalities.isEmpty()) return null;
        for (var item : modalities) {
            if (!item.isString() || item.stringValue().isBlank()) return null;
            if (value.equalsIgnoreCase(item.stringValue().trim())) return true;
        }
        return false;
    }

    @Nullable
    private static String contextWindow(@Nonnull JsonNode entry, @Nullable String fallback) {
        for (var key : List.of("max_model_len", "context_length", "context_window")) {
            var value = entry.path(key);
            if (value.isIntegralNumber() && value.canConvertToInt() && value.intValue() > 0) {
                return String.format(Locale.GERMANY, "%,d", value.intValue());
            }
        }
        return fallback;
    }

    @Nonnull
    static AiModelCapabilities documented(@Nonnull URI base, @Nonnull String id) {
        return PROVIDERS.getOrDefault(base, Map.of()).getOrDefault(id.trim().toLowerCase(Locale.ROOT), UNKNOWN);
    }

    @Nullable
    String automaticEffort() {
        return efforts == null || efforts.isEmpty() ? null : efforts.getFirst();
    }

    @Nonnull
    static Map<String, Map<String, List<String>>> effortOptions() {
        var result = new TreeMap<String, Map<String, List<String>>>();
        PROVIDERS.forEach((url, models) -> {
            var options = new TreeMap<String, List<String>>();
            models.forEach((id, model) -> {
                if (model.efforts != null) options.put(id, model.efforts);
            });
            result.put(url.toString(), options);
        });
        return result;
    }
}
