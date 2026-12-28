package de.aivot.prosuna.backend.plugins.core.v1.javascript;

import de.aivot.prosuna.backend.core.services.JsonMapperFactory;
import de.aivot.prosuna.backend.dataObject.entities.DataObjectItemEntity;
import de.aivot.prosuna.backend.dataObject.entities.DataObjectItemEntityId;
import de.aivot.prosuna.backend.dataObject.filters.DataObjectItemFilter;
import de.aivot.prosuna.backend.dataObject.services.DataObjectItemService;
import de.aivot.prosuna.backend.dataObject.services.DataObjectSchemaService;
import de.aivot.prosuna.backend.javascript.providers.JavascriptFunctionProvider;
import de.aivot.prosuna.backend.javascript.services.JavascriptEngine;
import de.aivot.prosuna.backend.javascript.services.ScriptChangeGuard;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.plugins.core.CorePlugin;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.graalvm.polyglot.HostAccess;
import org.graalvm.polyglot.Value;
import org.graalvm.polyglot.proxy.ProxyArray;
import org.graalvm.polyglot.proxy.ProxyObject;
import org.springframework.http.HttpStatus;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;

import java.util.*;

/**
 * This class provides JavaScript functions for retrieving data objects.
 * The functions are exposed to the JavaScript environment through the GraalVM Polyglot API.
 */
@Component
public class DataObjectJavascriptV1 implements JavascriptFunctionProvider {
    private static final String LOCK_VERSION_FIELD_NAME = "$lockVersion";

    private final DataObjectSchemaService dataObjectSchemaService;
    private final DataObjectItemService dataObjectItemService;

    @Autowired
    public DataObjectJavascriptV1(DataObjectSchemaService dataObjectSchemaService,
                                  @Lazy DataObjectItemService dataObjectItemService) {
        this.dataObjectSchemaService = dataObjectSchemaService;
        this.dataObjectItemService = dataObjectItemService;
    }

    @Nonnull
    @Override
    public String getComponentKey() {
        return "data_objects";
    }

    @Nonnull
    @Override
    public String getComponentVersion() {
        return "1.0.0";
    }

    @Nonnull
    @Override
    public String getParentPluginKey() {
        return CorePlugin.PLUGIN_KEY;
    }

    @Nonnull
    @Override
    public String getName() {
        return "Datenobjekte";
    }

    @Nonnull
    @Override
    public String getAbstract() {
        return "Diese JavaScript-Funktionsbibliothek ermöglicht die Arbeit mit Datenmodellen und Datenobjekten.";
    }

    @Nonnull
    @Override
    public String getDescription() {
        return """
                Bindet Prosuna-Datenmodelle und ihre Datenobjekte in JavaScript-Ausdrücke ein.

                Die Funktionsbibliothek stellt Funktionen zum Abrufen der Feldstruktur von Datenmodellen sowie zum Auflisten, Erstellen, Laden und Aktualisieren von Datenobjekten bereit. Mit Feldfiltern können Abfragen auf passende Datenobjekte eingegrenzt werden.

                In der Konfiguration von KI-Elementen können Datenobjekte nur gelesen werden. Erstellen und aktualisieren Sie Datenobjekte dafür in einem vorherigen Prozesselement.
                """;
    }

    @Override
    public String[] getMethodTypeDefinitions() {
        return new String[]{
                "getSchema(schemaKey: string | null): Record<string, any> | null;",
                "list(schemaKey: string | null, fieldFilter: Array<{path: string; operator: string; value: string}> | null): Array<Record<string, any>>;",
                "create(schemaKey: string | null, value: Record<string, any> | null): Record<string, any> | null;",
                "retrieve(schemaKey: string | null, itemId: string | null): Record<string, any> | null;",
                "update(schemaKey: string | null, itemId: string | null, value: Record<string, any> | null): Record<string, any> | null;"
        };
    }

    @HostAccess.Export
    public ProxyObject getSchema(@Nullable String schemaKey) {
        if (schemaKey == null) {
            return null;
        }

        var dataObjectSchema = dataObjectSchemaService
                .retrieve(schemaKey)
                .orElse(null);

        if (dataObjectSchema == null) {
            return null;
        }

        var schemaMap = JsonMapperFactory.getInstance()
                .convertValue(dataObjectSchema.getSchema(), Map.class);

        return JavascriptEngine
                .mapToProxyObject(schemaMap);
    }

    @HostAccess.Export
    public ProxyArray list(@Nullable String dataObjectSchemaKey, @Nullable Value fieldFilterValue) {
        if (dataObjectSchemaKey == null) {
            return ProxyArray
                    .fromList(List.of());
        }

        var filter = new DataObjectItemFilter()
                .setSchemaKey(dataObjectSchemaKey);

        var fieldFilter = valueToListOfMaps(fieldFilterValue);
        if (fieldFilter != null) {
            var fields = new LinkedList<DataObjectItemFilter.DataObjectFilterField>();

            for (var fieldMap : fieldFilter) {
                var field = new DataObjectItemFilter.DataObjectFilterField();
                field.setPath(valueToString(fieldMap.get("path")));
                field.setOperator(valueToString(fieldMap.get("operator")));
                field.setValue(valueToString(fieldMap.get("value")));
                fields.add(field);
            }

            filter.setDataFields(fields);
        }

        List<DataObjectItemEntity> page;
        try {
            page = dataObjectItemService
                    .list(filter)
                    .getContent();
        } catch (ResponseException e) {
            return ProxyArray
                    .fromList(List.of());
        }

        var items = page
                .stream()
                .map(DataObjectJavascriptV1::getItemData)
                .toList();

        return JavascriptEngine
                .collectionToProxyArray(items);
    }

    @HostAccess.Export
    public ProxyObject create(@Nullable String schemaKey, @Nullable Value value) {
        ScriptChangeGuard.requireChangesAllowed();

        if (schemaKey == null) {
            return null;
        }

        var valueMap = valueToMap(value);
        if (valueMap == null) {
            valueMap = new HashMap<>();
        }

        var dataObjectSchema = dataObjectSchemaService
                .retrieve(schemaKey)
                .orElse(null);

        if (dataObjectSchema == null) {
            return null;
        }

        var newEntity = new DataObjectItemEntity()
                .setData(valueMap)
                .setSchemaKey(schemaKey);

        DataObjectItemEntity createdEntity;
        try {
            createdEntity = dataObjectItemService
                    .create(newEntity);
        } catch (ResponseException e) {
            return null;
        }

        return JavascriptEngine
                .mapToProxyObject(getItemData(createdEntity));
    }

    @HostAccess.Export
    public ProxyObject retrieve(@Nullable String schemaKey, @Nullable String dataObjectItemId) {
        if (schemaKey == null) {
            return null;
        }

        if (dataObjectItemId == null) {
            return null;
        }

        var id = new DataObjectItemEntityId(schemaKey, dataObjectItemId);

        DataObjectItemEntity item;
        try {
            item = dataObjectItemService
                    .retrieve(id)
                    .orElse(null);
        } catch (ResponseException e) {
            return null;
        }

        if (item == null) {
            return null;
        }

        return JavascriptEngine
                .mapToProxyObject(getItemData(item));
    }

    @HostAccess.Export
    public ProxyObject update(@Nullable String schemaKey, @Nullable String itemId, @Nullable Value value) {
        ScriptChangeGuard.requireChangesAllowed();

        if (schemaKey == null) {
            return null;
        }

        if (itemId == null) {
            return null;
        }

        var valueMap = valueToMap(value);
        if (valueMap == null) {
            return null;
        }

        var dataObjectSchema = dataObjectSchemaService
                .retrieve(schemaKey)
                .orElse(null);

        if (dataObjectSchema == null) {
            return null;
        }

        var dataObjectItemId = new DataObjectItemEntityId(schemaKey, itemId);

        // An item passed back from list() or retrieve() carries the version it was read in, so a change saved meanwhile
        // is rejected instead of overwritten. Without it, the update stays last-write-wins. Derivation against the
        // schema drops the key from the stored data.
        var updatedEntity = new DataObjectItemEntity()
                .setData(valueMap)
                .setSchemaKey(schemaKey)
                .setLockVersion(valueMap.get(LOCK_VERSION_FIELD_NAME) instanceof Number lockVersion ? lockVersion.longValue() : null);

        DataObjectItemEntity updatedItemEntity;
        try {
            updatedItemEntity = dataObjectItemService
                    .update(dataObjectItemId, updatedEntity);
        } catch (ResponseException e) {
            if (e.getStatus() == HttpStatus.CONFLICT) {
                // A conflict must not look like a missing item: the script can catch it, otherwise the step fails.
                throw new IllegalStateException(e.getTitle(), e);
            }
            return null;
        }

        return JavascriptEngine
                .mapToProxyObject(getItemData(updatedItemEntity));
    }

    @Nonnull
    private static Map<String, Object> getItemData(@Nonnull DataObjectItemEntity entity) {
        // A copy: the entity may be managed, so changing its map would store the keys and raise its lock version.
        var data = new HashMap<>(entity.getData());
        data.put("$id", entity.getId());
        data.put("$created", entity.getCreated());
        data.put("$updated", entity.getUpdated());
        data.put(LOCK_VERSION_FIELD_NAME, entity.getLockVersion());
        return data;
    }

    @Nullable
    private static List<Map<String, Object>> valueToListOfMaps(@Nullable Value value) {
        if (isNullValue(value) || !value.hasArrayElements()) {
            return null;
        }

        var list = new ArrayList<Map<String, Object>>();
        for (var i = 0L; i < value.getArraySize(); i++) {
            var item = valueToMap(value.getArrayElement(i));
            if (item != null) {
                list.add(item);
            }
        }
        return list;
    }

    @Nullable
    private static Map<String, Object> valueToMap(@Nullable Value value) {
        if (isNullValue(value) || !value.hasMembers()) {
            return null;
        }

        var map = new HashMap<String, Object>();
        for (var key : value.getMemberKeys()) {
            map.put(key, valueToJavaObject(value.getMember(key)));
        }
        return map;
    }

    @Nullable
    private static Object valueToJavaObject(@Nullable Value value) {
        if (isNullValue(value)) {
            return null;
        }

        if (value.hasArrayElements()) {
            var list = new ArrayList<>();
            for (var i = 0L; i < value.getArraySize(); i++) {
                list.add(valueToJavaObject(value.getArrayElement(i)));
            }
            return list;
        }

        if (value.isString()) {
            return value.asString();
        }

        if (value.isBoolean()) {
            return value.asBoolean();
        }

        if (value.isNumber()) {
            if (value.fitsInInt()) {
                return value.asInt();
            }
            if (value.fitsInLong()) {
                return value.asLong();
            }
            return value.asDouble();
        }

        if (value.hasMembers()) {
            return valueToMap(value);
        }

        return value.as(Object.class);
    }

    @Nullable
    private static String valueToString(@Nullable Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private static boolean isNullValue(@Nullable Value value) {
        return value == null || value.isNull();
    }
}
