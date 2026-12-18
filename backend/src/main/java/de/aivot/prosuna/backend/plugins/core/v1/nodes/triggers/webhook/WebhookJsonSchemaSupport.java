package de.aivot.prosuna.backend.plugins.core.v1.nodes.triggers.webhook;

import com.networknt.schema.InputFormat;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import de.aivot.prosuna.backend.core.services.JsonMapperFactory;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Validates webhook payloads against the JSON Schema of a webhook trigger and derives the process data keys it
 * describes.
 */
final class WebhookJsonSchemaSupport {
    // A $ref may only resolve the official meta-schemas, so a schema cannot make the server read classpath resources
    // or fetch other URLs.
    private static final SchemaRegistry SCHEMA_REGISTRY = SchemaRegistry.withDefaultDialect(
            SpecificationVersion.DRAFT_2020_12,
            builder -> builder.schemaLoader(loader -> loader.allow(iri -> isMetaSchema(iri.toString())))
    );
    private static final int MAX_DEPTH = 16;

    private WebhookJsonSchemaSupport() {
    }

    /**
     * Compiles the schema including its references, so an unusable schema fails here and not only for some payloads.
     *
     * @throws RuntimeException if the schema is not valid JSON or cannot be used as a JSON Schema
     */
    @Nonnull
    static Schema compile(@Nonnull String schema) {
        var compiled = SCHEMA_REGISTRY.getSchema(schema, InputFormat.JSON);
        compiled.initializeValidators();
        return compiled;
    }

    /**
     * @return the violations of the payload, empty if it matches the schema
     */
    @Nonnull
    static List<String> validate(@Nonnull Schema schema, @Nullable Object payload) {
        var payloadNode = JsonMapperFactory
                .getInstance()
                .valueToTree(payload);

        return schema
                .validate(payloadNode)
                .stream()
                .map(Object::toString)
                .toList();
    }

    /**
     * Derives the leaves of the schema's properties. Objects contribute their properties, arrays of objects the
     * properties of their items with {@code [*]}, and everything else is a key of its own. Only local references
     * ({@code #/...}) are followed.
     */
    @Nonnull
    static List<WebhookProcessDataKey> deriveProcessDataKeys(@Nonnull String schema) {
        Map<?, ?> root = JsonMapperFactory
                .getInstance()
                .readValue(schema, Map.class);

        var keys = new LinkedHashMap<String, WebhookProcessDataKey>();
        collectProperties(root, root, "", keys, 0);
        return List.copyOf(keys.values());
    }

    private static void collectProperties(@Nonnull Map<?, ?> root,
                                          @Nullable Object schemaObject,
                                          @Nonnull String path,
                                          @Nonnull Map<String, WebhookProcessDataKey> keys,
                                          int depth) {
        var schema = resolve(root, schemaObject, depth);
        if (schema == null || depth > MAX_DEPTH) {
            return;
        }

        for (var combinator : List.of("allOf", "anyOf", "oneOf")) {
            if (schema.get(combinator) instanceof List<?> subschemas) {
                for (var subschema : subschemas) {
                    collectProperties(root, subschema, path, keys, depth + 1);
                }
            }
        }

        if (schema.get("properties") instanceof Map<?, ?> properties) {
            for (var property : properties.entrySet()) {
                var name = String.valueOf(property.getKey());
                collectValue(root, property.getValue(), path.isEmpty() ? name : path + "." + name, name, keys, depth + 1);
            }
        }
    }

    private static void collectValue(@Nonnull Map<?, ?> root,
                                     @Nullable Object schemaObject,
                                     @Nonnull String path,
                                     @Nonnull String name,
                                     @Nonnull Map<String, WebhookProcessDataKey> keys,
                                     int depth) {
        var schema = resolve(root, schemaObject, depth);
        var keyCount = keys.size();

        if (schema != null) {
            collectProperties(root, schema, path, keys, depth);
            collectProperties(root, schema.get("items"), path + "[*]", keys, depth + 1);
        }

        // An object without described properties, or an array of plain values, is a single value.
        if (keys.size() == keyCount) {
            keys.putIfAbsent(path, new WebhookProcessDataKey(
                    path,
                    schema != null && schema.get("title") instanceof String title && !title.isBlank() ? title : name,
                    schema != null && schema.get("description") instanceof String description && !description.isBlank() ? description : null
            ));
        }
    }

    @Nullable
    private static Map<?, ?> resolve(@Nonnull Map<?, ?> root, @Nullable Object schemaObject, int depth) {
        var schema = schemaObject instanceof Map<?, ?> map ? map : null;
        for (var hops = 0; schema != null && schema.get("$ref") instanceof String ref && hops + depth <= MAX_DEPTH; hops++) {
            schema = ref.startsWith("#") ? resolvePointer(root, ref.substring(1)) : null;
        }
        return schema;
    }

    @Nullable
    private static Map<?, ?> resolvePointer(@Nonnull Map<?, ?> root, @Nonnull String pointer) {
        Object current = root;
        for (var segment : pointer.split("/")) {
            if (segment.isEmpty()) {
                continue;
            }
            if (!(current instanceof Map<?, ?> map)) {
                return null;
            }
            current = map.get(segment.replace("~1", "/").replace("~0", "~"));
        }
        return current instanceof Map<?, ?> map ? map : null;
    }

    private static boolean isMetaSchema(@Nonnull String iri) {
        return iri.startsWith("https://json-schema.org/") || iri.startsWith("http://json-schema.org/");
    }
}
