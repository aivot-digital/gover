package de.aivot.prosuna.backend.plugins.ai.v1.nodes;

import de.aivot.prosuna.backend.plugins.ai.v1.nodes.AiProcessDataTransformationActionNodeV1Config.ResultField;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionInvalidConfiguration;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionInvalidDataType;
import de.aivot.prosuna.backend.process.models.ProcessDataValueUtils;
import de.aivot.prosuna.backend.utils.StringUtils;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import tools.jackson.core.StreamWriteConstraints;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The same field definitions constrain the request, the response and variable suggestions. */
final class AiResultSchema {
    // The request wraps the schema in response_format.json_schema.schema. Each nested object
    // adds a property and a properties map. Bound recursion before building an unwritable schema.
    private static final int MAX_PATH_DEPTH = (StreamWriteConstraints.defaults().getMaxNestingDepth() - 5) / 2;
    private static final Map<String, String> TYPES = Map.of(
            "text", "string", "number", "number", "boolean", "boolean", "date", "string", "selection", "string"
    );

    private final Map<String, AiResultSchema> children = new LinkedHashMap<>();
    @Nullable
    private ResultField field;

    private AiResultSchema() {
    }

    static boolean validKey(@Nullable String key) {
        var parts = path(key);
        return !parts.isEmpty() && parts.size() <= MAX_PATH_DEPTH;
    }

    @Nonnull
    private static List<String> path(@Nullable String key) {
        try {
            var parts = ProcessDataValueUtils.parseDestinationKeySegments(key, false);
            // Result fields describe named object properties only, with no array indices or wildcards.
            if (!String.join(".", parts).equals(key) || parts.contains("constructor") || parts.contains("__proto__")) {
                return List.of();
            }
            return parts;
        } catch (IllegalArgumentException e) {
            return List.of();
        }
    }

    @Nonnull
    static String variableType(@Nullable String type) {
        return type == null ? "unknown" : TYPES.getOrDefault(type, "unknown") + " | null";
    }

    @Nonnull
    static AiResultSchema from(@Nullable List<ResultField> fields) throws ProcessNodeExecutionExceptionInvalidConfiguration {
        if (fields == null || fields.isEmpty()) {
            throw new ProcessNodeExecutionExceptionInvalidConfiguration("Legen Sie mindestens ein Ergebnisfeld fest.");
        }
        var root = new AiResultSchema();
        for (var field : fields) {
            if (field == null || field.type == null || !TYPES.containsKey(field.type)) {
                throw new ProcessNodeExecutionExceptionInvalidConfiguration("Wählen Sie für jedes Ergebnisfeld einen Datentyp aus.");
            }
            if ("selection".equals(field.type) && (field.options == null || field.options.isEmpty()
                    || field.options.stream().anyMatch(StringUtils::isNullOrEmpty)
                    || new HashSet<>(field.options).size() != field.options.size())) {
                throw new ProcessNodeExecutionExceptionInvalidConfiguration(
                        "Geben Sie für jede Auswahl mindestens einen Wert an. Die Werte müssen eindeutig und dürfen nicht leer sein.");
            }
            root.add(field);
        }
        return root;
    }

    private void add(@Nonnull ResultField field) throws ProcessNodeExecutionExceptionInvalidConfiguration {
        var parts = path(field.key);
        if (parts.isEmpty()) {
            throw new ProcessNodeExecutionExceptionInvalidConfiguration(
                    "Prüfen Sie die Datenschlüssel der Ergebnisfelder. Verwenden Sie zum Beispiel „betrag“ oder „rechnung.betrag“. Listen, Leerzeichen, „constructor“ und „__proto__“ sind nicht zulässig.");
        }
        if (parts.size() > MAX_PATH_DEPTH) {
            throw new ProcessNodeExecutionExceptionInvalidConfiguration(
                    "Der Datenschlüssel ist zu tief verschachtelt. Verwenden Sie höchstens %d Ebenen.", MAX_PATH_DEPTH);
        }
        var current = this;
        for (var part : parts) {
            if (current.field != null) throw conflict(current.field.key);
            current = current.children.computeIfAbsent(part, ignored -> new AiResultSchema());
        }
        if (!current.children.isEmpty()) throw conflict(field.key);
        if (current.field != null) {
            throw new ProcessNodeExecutionExceptionInvalidConfiguration(
                    "Verwenden Sie den Datenschlüssel %s nur einmal.", StringUtils.quote(field.key));
        }
        current.field = field;
    }

    @Nonnull
    private static ProcessNodeExecutionExceptionInvalidConfiguration conflict(@Nonnull String key) {
        return new ProcessNodeExecutionExceptionInvalidConfiguration(
                "Verwenden Sie den Datenschlüssel %s entweder für ein einzelnes Ergebnisfeld oder als Gruppe für weitere Felder.",
                StringUtils.quote(key));
    }

    @Nonnull
    Map<String, Object> properties() {
        var properties = new LinkedHashMap<String, Object>();
        children.forEach((key, child) -> properties.put(key,
                child.field == null ? objectSchema(child.properties()) : property(child.field)));
        return properties;
    }

    @Nonnull
    private static Map<String, Object> property(@Nonnull ResultField field) {
        var property = new LinkedHashMap<String, Object>();
        property.put("type", List.of(TYPES.get(field.type), "null"));
        if (StringUtils.isNotNullOrEmpty(field.description)) {
            property.put("description", field.description);
        }
        if ("date".equals(field.type)) {
            property.put("format", "date");
        }
        if ("selection".equals(field.type)) {
            var options = new ArrayList<>(field.options);
            options.add(null);
            property.put("enum", options);
        }
        return property;
    }

    @Nonnull
    private static Map<String, Object> objectSchema(@Nonnull Map<String, Object> properties) {
        return Map.of("type", "object", "properties", properties,
                "required", List.copyOf(properties.keySet()), "additionalProperties", false);
    }

    @Nonnull
    static Map<String, Object> responseFormat(@Nonnull Map<String, Object> properties) {
        return Map.of("type", "json_schema", "json_schema",
                Map.of("name", "result", "strict", true, "schema", objectSchema(properties)));
    }

    @Nonnull
    Map<String, Object> parse(@Nonnull JsonMapper mapper, @Nonnull String content) throws ProcessNodeExecutionExceptionInvalidDataType {
        JsonNode object;
        try {
            object = mapper.readerFor(JsonNode.class)
                    .with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                    .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS, DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
                    .readValue(content);
        } catch (tools.jackson.core.JacksonException e) {
            throw new ProcessNodeExecutionExceptionInvalidDataType("Die KI-Antwort enthält kein eindeutiges JSON-Objekt. Prüfen Sie die Modellunterstützung für strukturierte Ausgaben.");
        }
        return readObject(mapper, object);
    }

    @Nonnull
    private Map<String, Object> readObject(@Nonnull JsonMapper mapper, @Nullable JsonNode object)
            throws ProcessNodeExecutionExceptionInvalidDataType {
        if (object == null || !object.isObject() || object.size() != children.size()) {
            throw new ProcessNodeExecutionExceptionInvalidDataType("Die KI-Antwort entspricht nicht den festgelegten Ergebnisfeldern.");
        }
        var result = new LinkedHashMap<String, Object>();
        for (var entry : children.entrySet()) {
            var key = entry.getKey();
            var child = entry.getValue();
            var value = object.get(key);
            var field = child.field;
            if (field == null) {
                result.put(key, child.readObject(mapper, value));
                continue;
            }
            if (value == null || (!value.isNull() && !matches(field, value))) {
                throw new ProcessNodeExecutionExceptionInvalidDataType(
                        "Das Ergebnisfeld %s fehlt oder enthält einen unzulässigen Wert. Prüfen Sie den Datentyp und den Text unter „Aufgabe“.",
                        StringUtils.quote(field.key));
            }
            result.put(key, value.isNumber() ? value.numberValue() : mapper.convertValue(value, Object.class));
        }
        return result;
    }

    private static boolean matches(@Nonnull ResultField field, @Nonnull JsonNode value) {
        if (value.isString() && !AiChatResponse.isStorableText(value.stringValue())) return false;
        return switch (field.type) {
            case "text" -> value.isString();
            case "boolean" -> value.isBoolean();
            // Keep the decimal value precise, but reject overflow or underflow in downstream number fields.
            case "number" -> {
                if (!value.isNumber()) yield false;
                var approximate = value.numberValue().doubleValue();
                yield Double.isFinite(approximate) && (approximate != 0 || value.decimalValue().signum() == 0);
            }
            case "selection" -> value.isString() && field.options.contains(value.stringValue());
            case "date" -> {
                if (!value.isString() || !value.stringValue().matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")) yield false;
                try {
                    LocalDate.parse(value.stringValue());
                    yield true;
                } catch (DateTimeParseException e) {
                    yield false;
                }
            }
            default -> false;
        };
    }
}
