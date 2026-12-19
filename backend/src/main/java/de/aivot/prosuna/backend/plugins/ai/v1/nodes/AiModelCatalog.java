package de.aivot.prosuna.backend.plugins.ai.v1.nodes;

import com.fasterxml.jackson.annotation.JsonValue;
import de.aivot.prosuna.backend.core.services.JsonMapperFactory;
import de.aivot.prosuna.backend.elements.models.elements.form.input.TextInputElement;
import de.aivot.prosuna.backend.elements.models.input.LiteralAuthoredInputValue;
import de.aivot.prosuna.backend.permissions.services.PermissionService;
import de.aivot.prosuna.backend.plugins.ai.properties.AiPluginProperties;
import de.aivot.prosuna.backend.plugins.ai.v1.nodes.AiModelCapabilities.Suitability;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionException;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeDefinitionConfigurationLayoutContext;
import de.aivot.prosuna.backend.process.permissions.ProcessPermissionProvider;
import de.aivot.prosuna.backend.secrets.permissions.SecretPermissionProvider;
import de.aivot.prosuna.backend.secrets.services.SecretService;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.servlet.HandlerMapping;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.time.Duration;
import java.util.AbstractList;
import java.util.Comparator;
import java.util.List;
import java.util.TreeMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;

import static de.aivot.prosuna.backend.plugins.ai.v1.nodes.AiRequestConfig.*;

/** Optional editor suggestions. Model IDs are never a validation constraint or a runtime dependency. */
@Service
public class AiModelCatalog {
    private static final Duration TIMEOUT = Duration.ofSeconds(3);
    private static final String UNAVAILABLE = "Die Modellliste konnte nicht geladen werden. Geben Sie die Modellkennung selbst ein oder prüfen Sie die Anbindung.";

    private final PermissionService permissions;
    private final SecretService secrets;
    private final AiPluginProperties properties;
    private final HttpClient client;

    @Autowired
    public AiModelCatalog(@Nonnull PermissionService permissions, @Nonnull SecretService secrets, @Nonnull AiPluginProperties properties) {
        this(permissions, secrets, properties, AiProviderHttp.client(TIMEOUT));
    }

    AiModelCatalog(@Nonnull PermissionService permissions, @Nonnull SecretService secrets, @Nonnull AiPluginProperties properties,
                   @Nonnull HttpClient client) {
        this.permissions = permissions;
        this.secrets = secrets;
        this.properties = properties;
        this.client = client;
    }

    @PreDestroy
    void shutdown() {
        client.shutdown();
    }

    void suggest(@Nonnull ProcessNodeDefinitionConfigurationLayoutContext context, @Nonnull TextInputElement model, boolean structured) {
        var requirement = structured
                ? "Sie benötigen ein Chatmodell, das strukturierte Ausgaben nach einem JSON-Schema unterstützt."
                : "Sie benötigen ein Chatmodell.";
        model.setHint(requirement);

        // Layout generation also runs on every derivation, on save and during task execution.
        // Only the explicit editor layout request should ever contact an external service.
        if (context.user() == null || !isEditorRequest()) return;
        var node = context.thisNode();
        var values = node.getConfiguration();
        if (!Boolean.TRUE.equals(values.getLiteral(SUGGEST_MODELS_FIELD_ID))
                || (values.containsKey(MODEL_FIELD_ID) && !(values.get(MODEL_FIELD_ID) instanceof LiteralAuthoredInputValue))
                || !(values.getLiteral(ENDPOINT_URL_FIELD_ID) instanceof String url) || url.isBlank()
                || !(values.getLiteral(API_KEY_SECRET_FIELD_ID) instanceof String key) || key.isBlank()) return;

        var userId = context.user().getId();
        if (!permissions.hasProcessPermission(userId, node.getProcessId(), ProcessPermissionProvider.PROCESS_DEFINITION_UPDATE)
                || !permissions.hasSystemPermission(userId, SecretPermissionProvider.SECRET_READ)) return;

        try {
            var baseUri = AiRequestValidation.baseUri(url);
            // Compare complete validated URLs. A saved or imported URL must not redirect a secret to an arbitrary host.
            if (properties.getModelCatalogBaseUrls().stream().noneMatch(base -> matches(base, baseUri))) {
                model.setHint("Für diese API-Basis-URL ist der Abruf der Modellliste nicht freigegeben. Geben Sie die Modellkennung selbst ein. " + requirement);
                return;
            }
            String mode = null;
            if (values.getLiteral(ATTACHMENTS_FIELD_ID) instanceof List<?> sets && !sets.isEmpty()) {
                mode = values.getLiteral(ATTACHMENT_MODE_FIELD_ID) instanceof String saved ? saved : DEFAULT_ATTACHMENT_MODE;
            }
            boolean images = IMAGES.equals(mode) || BOTH.equals(mode);
            var suggestions = fetch(baseUri, AiRequestValidation.token(secrets, key), images, structured);
            if (!suggestions.isEmpty()) {
                model.setSuggestions(suggestions);
            }
            model.setHint(suggestionHint(requirement, mode, suggestions.isEmpty()));
        } catch (ProcessNodeExecutionException | IOException | ExecutionException | TimeoutException | RuntimeException e) {
            // Neither the response nor a failing request (including its Authorization header) belongs in the layout.
            model.setHint(UNAVAILABLE + " " + requirement);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            model.setHint(UNAVAILABLE + " " + requirement);
        }
    }

    @Nonnull
    private static String suggestionHint(@Nonnull String requirement, @Nullable String mode, boolean empty) {
        var status = empty ? "Für die gespeicherten Einstellungen gibt es keine Modellvorschläge."
                : "Die Vorschläge berücksichtigen die gespeicherten Einstellungen.";
        var attachments = switch (mode) {
            case IMAGES -> " Für „Nur Bilder“ muss das Modell Bildeingaben unterstützen.";
            case BOTH -> " Bei „Text und Bilder“ blendet Prosuna Modelle ohne Bildeingaben aus. Für reine Textdateien können Sie „Nur Text“ wählen.";
            case TEXT -> " Für „Nur Text“ braucht das Modell keine Bildeingabe.";
            case null, default -> "";
        };
        return status + " " + requirement + attachments + " Sie können die Modellkennung auch selbst eingeben.";
    }

    private static boolean isEditorRequest() {
        return RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes
                && "GET".equals(attributes.getRequest().getMethod())
                && "/api/process-nodes/{id}/configuration/".equals(
                        attributes.getRequest().getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE));
    }

    private static boolean matches(@Nonnull String base, @Nonnull URI endpoint) {
        try {
            return AiRequestValidation.baseUri(base).equals(endpoint);
        } catch (ProcessNodeExecutionException ignored) {
            return false;
        }
    }

    private record Model(@Nonnull String id, @Nonnull Suitability suitability, @Nonnull AiModelCapabilities capabilities) {
        @Nonnull
        Suggestion forEditor() {
            var support = String.join(" · ",
                    capability(capabilities.chat(), "Textchat", "Kein Textchat"),
                    capability(capabilities.vision(), "Bildeingabe", "Keine Bildeingabe"),
                    capability(capabilities.jsonSchema(), "Strukturierte Ausgaben", "Keine strukturierten Ausgaben"));
            var window = capabilities.contextWindow();
            return new Suggestion(id, id, window == null ? support : support + " · Kontextfenster mit " + window + " Tokens");
        }

        @Nonnull
        private static String capability(@Nullable Boolean supported, @Nonnull String name, @Nonnull String unavailable) {
            if (supported == null) return name + " unklar";
            return supported ? name + " möglich" : unavailable;
        }
    }

    private record Suggestion(@Nonnull String id, @Nonnull String label, @Nonnull String subLabel) {
    }

    // TextInputElement works with IDs. The editor also accepts structured suggestions and inserts only the ID.
    private static final class Suggestions extends AbstractList<String> {
        private final List<Suggestion> options;

        private Suggestions(@Nonnull List<Suggestion> options) {
            this.options = options;
        }

        @Override
        public String get(int index) {
            return options.get(index).id();
        }

        @Override
        public int size() {
            return options.size();
        }

        @JsonValue
        @Nonnull
        public List<Suggestion> forEditor() {
            return options;
        }
    }

    @Nonnull
    private Suggestions fetch(@Nonnull URI baseUri, @Nonnull String token, boolean images, boolean structured)
            throws IOException, ExecutionException, TimeoutException, InterruptedException {
        var request = HttpRequest.newBuilder(baseUri.resolve("models")).timeout(TIMEOUT)
                .header("Authorization", "Bearer " + token)
                .header("Accept", "application/json")
                .GET().build();
        var response = AiProviderHttp.send(client, request, 1024 * 1024);
        if (response.statusCode() != 200) throw new IOException("Model list unavailable");
        var data = JsonMapperFactory.getInstance().readTree(response.body()).path("data");
        var models = new TreeMap<String, Model>();
        if (data.isArray()) {
            for (var entry : data) {
                var id = entry.path("id");
                if (!id.isString()) continue;
                var value = id.stringValue().trim();
                if (!value.isBlank() && !value.contains(token) && value.chars().noneMatch(Character::isISOControl)) {
                    var capabilities = AiModelCapabilities.from(baseUri, value, entry);
                    models.put(value, new Model(value, capabilities.forRequest(images, structured), capabilities));
                }
            }
        }
        // Stable sorting preserves alphabetical order within each group and the exact casing of each ID.
        return new Suggestions(models.values().stream()
                .filter(model -> model.suitability() != Suitability.Incompatible)
                .sorted(Comparator.comparing(Model::suitability))
                .map(Model::forEditor)
                .toList());
    }
}
