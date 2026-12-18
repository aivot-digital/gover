package de.aivot.prosuna.backend.plugins.ai.v1.nodes;

import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionException;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionInvalidConfiguration;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionMissingValue;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeConfigurationValidationContext;
import de.aivot.prosuna.backend.secrets.services.SecretService;
import de.aivot.prosuna.backend.utils.StringUtils;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import java.math.BigDecimal;
import java.net.URI;
import java.util.*;

import static de.aivot.prosuna.backend.plugins.ai.v1.nodes.AiRequestConfig.*;

final class AiRequestValidation {
    private AiRequestValidation() {
    }

    @Nonnull
    static URI baseUri(@Nullable String url) throws ProcessNodeExecutionException {
        if (StringUtils.isNullOrEmpty(url)) {
            throw new ProcessNodeExecutionExceptionMissingValue("Für die KI-Anfrage fehlt die API-Basis-URL.");
        }
        try {
            var base = url.trim().replaceFirst("/+$", "");
            var uri = URI.create(base);
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || uri.getUserInfo() != null
                    || uri.getQuery() != null || uri.getFragment() != null || uri.getPort() > 65535 || uri.getPort() == 0) {
                throw new ProcessNodeExecutionExceptionInvalidConfiguration(
                        "Geben Sie eine vollständige HTTPS-Basis-URL mit Hostnamen ohne Zugangsdaten, Abfrageparameter oder Fragment an.");
            }
            if (uri.getPath().endsWith("/chat/completions")) {
                throw new ProcessNodeExecutionExceptionInvalidConfiguration(
                        "Geben Sie nur die API-Basis-URL ein. Prosuna ergänzt /chat/completions automatisch.");
            }
            return URI.create(base + "/");
        } catch (IllegalArgumentException e) {
            throw new ProcessNodeExecutionExceptionInvalidConfiguration("Die API-Basis-URL des KI-Dienstes ist ungültig.");
        }
    }

    @Nonnull
    static UUID secretId(@Nullable String key) throws ProcessNodeExecutionException {
        if (StringUtils.isNullOrEmpty(key)) {
            throw new ProcessNodeExecutionExceptionMissingValue("Wählen Sie ein Geheimnis mit dem API-Schlüssel aus.");
        }
        try {
            return UUID.fromString(key.trim());
        } catch (IllegalArgumentException e) {
            throw new ProcessNodeExecutionExceptionInvalidConfiguration("Das ausgewählte Geheimnis für den API-Schlüssel ist ungültig.");
        }
    }

    @Nonnull
    static String token(@Nonnull SecretService secrets, @Nullable String key) throws ProcessNodeExecutionException {
        var secret = secrets.retrieve(secretId(key))
                .orElseThrow(() -> new ProcessNodeExecutionExceptionInvalidConfiguration("Das ausgewählte Geheimnis für den API-Schlüssel wurde nicht gefunden."));
        String value;
        try {
            value = secrets.decrypt(secret);
        } catch (Exception e) {
            throw new ProcessNodeExecutionExceptionInvalidConfiguration("Der API-Schlüssel konnte nicht aus dem ausgewählten Geheimnis gelesen werden.");
        }
        // Reject malformed bearer values before the HTTP client can include them in an exception.
        if (StringUtils.isNullOrEmpty(value) || value.chars().anyMatch(c -> c < 0x20 || c > 0x7e) || value.trim().contains(" ")) {
            throw new ProcessNodeExecutionExceptionInvalidConfiguration("Prüfen Sie den API-Schlüssel im ausgewählten Geheimnis.");
        }
        return value.trim();
    }

    /** Direct invocations of init have no validation context. Only the editor may defer values. */
    @Nonnull
    static Map<String, List<String>> errors(@Nonnull AiRequestConfig config, int limit,
                                             @Nullable ProcessNodeConfigurationValidationContext<?> context) {
        var errors = new LinkedHashMap<String, List<String>>();
        URI base = null;
        try {
            base = baseUri(config.endpointUrl);
        } catch (ProcessNodeExecutionException e) {
            errors.put(ENDPOINT_URL_FIELD_ID, List.of(e.getMessage()));
        }
        boolean modelDeferred = context != null && context.isDeferred(MODEL_FIELD_ID);
        if (!modelDeferred && StringUtils.isNullOrEmpty(config.model)) {
            errors.put(MODEL_FIELD_ID, List.of("Geben Sie eine Modellkennung an."));
        }
        if ((context == null || !context.isDeferred(PROMPT_FIELD_ID)) && StringUtils.isNullOrEmpty(config.prompt)) {
            errors.put(PROMPT_FIELD_ID, List.of("Beschreiben Sie, was die KI tun soll."));
        }
        if (config.contextMode != null && !Set.of(NONE, SELECTED, ALL).contains(config.contextMode)) {
            errors.put(CONTEXT_MODE_FIELD_ID, List.of("Wählen Sie den Umfang der Kontextdaten aus."));
        }
        if (SELECTED.equals(config.contextMode)) {
            var names = new HashSet<String>();
            if (config.contextFields == null || config.contextFields.isEmpty()) {
                errors.put(CONTEXT_FIELDS_FIELD_ID, List.of("Fügen Sie mindestens eine Angabe hinzu."));
            } else {
                for (int i = 0; i < config.contextFields.size(); i++) {
                    var field = config.contextFields.get(i);
                    if (field == null || StringUtils.isNullOrEmpty(field.name) || !names.add(field.name.trim())) {
                        errors.put(CONTEXT_FIELDS_FIELD_ID, List.of("Geben Sie für jede Angabe eine eindeutige Bezeichnung ein."));
                        break;
                    }
                    if (context != null && context.isAuthoring() && !context.isDeferred(CONTEXT_FIELDS_FIELD_ID, i, ContextField.VALUE_FIELD_ID)
                            && StringUtils.isNullOrEmpty(field.value)) {
                        errors.put(CONTEXT_FIELDS_FIELD_ID, List.of("Prüfen Sie den Wert der Angabe %d.".formatted(i + 1)));
                        break;
                    }
                }
            }
        }
        if (config.attachmentMode != null && !Set.of(TEXT, IMAGES, BOTH).contains(config.attachmentMode)) {
            errors.put(ATTACHMENT_MODE_FIELD_ID, List.of("Wählen Sie die Verarbeitung der Anlagen aus."));
        }
        if (config.attachmentSetDataKeys != null && config.attachmentSetDataKeys.stream().anyMatch(StringUtils::isNullOrEmpty)) {
            errors.put(ATTACHMENTS_FIELD_ID, List.of("Prüfen Sie die Auswahl der Anlagensätze."));
        }
        if (config.maxTokens != null && (config.maxTokens.signum() <= 0 || config.maxTokens.stripTrailingZeros().scale() > 0
                || config.maxTokens.compareTo(BigDecimal.valueOf(limit)) > 0)) {
            errors.put(MAX_TOKENS_FIELD_ID, List.of("Geben Sie für das Antwortlimit eine ganze Zahl zwischen 1 und %d ein.".formatted(limit)));
        }
        var effort = config.explicitReasoningEffort();
        if (effort != null) {
            if (REASONING_LEVELS.stream().noneMatch(level -> level.value().equals(effort))) {
                errors.put(REASONING_EFFORT_FIELD_ID, List.of("Wählen Sie eine gültige Stufe für den Denkaufwand aus."));
            } else if (base != null && !modelDeferred && config.model != null) {
                var efforts = AiModelCapabilities.documented(base, config.model).efforts();
                if (efforts != null && !efforts.contains(effort)) {
                    errors.put(REASONING_EFFORT_FIELD_ID, List.of("Das Modell unterstützt die gewählte Stufe für den Denkaufwand nicht. Wählen Sie „Automatisch (empfohlen)“, „Modellstandard“ oder eine verfügbare Stufe."));
                }
            }
        }
        if (config.temperature != null && (config.temperature.signum() < 0 || config.temperature.compareTo(BigDecimal.TWO) > 0)) {
            errors.put(TEMPERATURE_FIELD_ID, List.of("Geben Sie eine Temperatur zwischen 0 und 2 ein."));
        }
        if (config.topP != null && (config.topP.signum() <= 0 || config.topP.compareTo(BigDecimal.ONE) > 0)) {
            errors.put(TOP_P_FIELD_ID, List.of("Geben Sie für Top-P einen Wert größer als 0 und höchstens 1 ein."));
        }
        if (config.temperature != null && config.topP != null) {
            errors.put(TOP_P_FIELD_ID, List.of("Legen Sie entweder die Temperatur oder Top-P fest."));
        }
        return errors;
    }
}
