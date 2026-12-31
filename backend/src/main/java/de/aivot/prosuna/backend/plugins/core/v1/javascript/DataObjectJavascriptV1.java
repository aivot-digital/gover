package de.aivot.prosuna.backend.plugins.core.v1.javascript;

import de.aivot.prosuna.backend.core.services.JsonMapperFactory;
import de.aivot.prosuna.backend.dataObject.entities.DataObjectItemEntity;
import de.aivot.prosuna.backend.dataObject.entities.DataObjectItemEntityId;
import de.aivot.prosuna.backend.dataObject.filters.DataObjectItemFilter;
import de.aivot.prosuna.backend.dataObject.services.DataObjectItemService;
import de.aivot.prosuna.backend.dataObject.services.DataObjectSchemaService;
import de.aivot.prosuna.backend.javascript.models.JavascriptResult;
import de.aivot.prosuna.backend.javascript.providers.JavascriptFunctionProvider;
import de.aivot.prosuna.backend.javascript.services.JavascriptEngine;
import de.aivot.prosuna.backend.javascript.services.ScriptChangeGuard;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.plugins.core.CorePlugin;
import de.aivot.prosuna.backend.utils.StringUtils;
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
    private static final String FIELD_FILTER_PATH = "path";
    private static final String FIELD_FILTER_OPERATOR = "operator";
    private static final String FIELD_FILTER_VALUE = "value";
    private static final Set<String> FIELD_FILTER_PROPERTIES = Set.of(FIELD_FILTER_PATH, FIELD_FILTER_OPERATOR, FIELD_FILTER_VALUE);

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

                Ein Feldfilter vergleicht den Wert eines Feldes mit „eq“ (gleich) oder „ne“ (ungleich). Passt kein Datenobjekt, liefert die Abfrage eine leere Liste. Bei einem ungültigen Feldfilter oder einem unbekannten Datenmodell endet sie mit einer Fehlermeldung.

                In der Konfiguration von Prozesselementen, die auf einen externen Dienst warten, zum Beispiel KI-Elementen, „HTTP-Schnittstelle aufrufen“, „Dokument erstellen (PDF)“ und „E-Mail versenden“, können Datenobjekte nur gelesen werden. Erstellen und aktualisieren Sie Datenobjekte dafür in einem vorherigen Prozesselement.
                """;
    }

    @Override
    public String[] getMethodTypeDefinitions() {
        return new String[]{
                "getSchema(schemaKey: string | null): Record<string, any> | null;",
                "list(schemaKey: string, fieldFilter: Array<{path: string; operator: 'eq' | 'ne'; value: string | number | boolean}> | null): Array<Record<string, any>>;",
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

    /**
     * Lists the data objects of a data model. An empty list only ever means that no data object matches: whatever
     * keeps the question from being answered fails with its reason instead, so a script cannot mistake a rejected
     * request for "nothing found". The script can catch the failure, otherwise its step fails.
     */
    @HostAccess.Export
    public ProxyArray list(@Nullable String dataObjectSchemaKey, @Nullable Value fieldFilterValue) {
        if (dataObjectSchemaKey == null || dataObjectSchemaKey.isBlank()) {
            throw new IllegalArgumentException("Für die Abfrage von Datenobjekten muss der Schlüssel des Datenmodells übergeben werden.");
        }

        var filter = new DataObjectItemFilter()
                .setSchemaKey(dataObjectSchemaKey)
                .setDataFields(toFieldFilters(fieldFilterValue));

        if (!dataObjectSchemaService.exists(dataObjectSchemaKey)) {
            throw new IllegalArgumentException(
                    "Es gibt kein Datenmodell mit dem Schlüssel %s.".formatted(StringUtils.quote(dataObjectSchemaKey))
            );
        }

        List<DataObjectItemEntity> page;
        try {
            page = dataObjectItemService
                    .list(filter)
                    .getContent();
        } catch (ResponseException e) {
            throw e.getStatus() == HttpStatus.BAD_REQUEST
                    ? new IllegalArgumentException(e.getTitle(), e)
                    : new IllegalStateException(e.getTitle(), e);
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
            createdEntity = ScriptChangeGuard.change(() -> dataObjectItemService
                    .create(newEntity));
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

        // Deleted items stay in the database to keep their ID reserved. Like the list and the API, scripts no longer
        // receive them.
        if (item == null || item.getDeleted() != null) {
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
            updatedItemEntity = ScriptChangeGuard.change(() -> dataObjectItemService
                    .update(dataObjectItemId, updatedEntity));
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

    /**
     * Reads the field filters of a script. Only a missing argument and an empty list mean "no field filter".
     * Anything else that is not a list of field filter objects is rejected and never skipped, because a skipped
     * field filter returns more data objects than the script asked for. Missing parts of a field filter stay null
     * here; {@link DataObjectItemFilter#validate()} names them before the list is read.
     */
    @Nullable
    private static List<DataObjectItemFilter.DataObjectFilterField> toFieldFilters(@Nullable Value value) {
        if (isNullValue(value)) {
            return null;
        }

        if (!value.hasArrayElements()) {
            // The message names only the kind of the argument, because the argument itself can be process data.
            throw new IllegalArgumentException(
                    "Die Feldfilter müssen als Liste übergeben werden, zum Beispiel [{path: \"ort\", operator: \"eq\", value: \"Musterstadt\"}]. Übergeben wurde: %s."
                            .formatted(new JavascriptResult(value, "", "").describeType())
            );
        }

        var fields = new ArrayList<DataObjectItemFilter.DataObjectFilterField>();
        for (var i = 0L; i < value.getArraySize(); i++) {
            fields.add(toFieldFilter(value.getArrayElement(i), i + 1));
        }
        return fields;
    }

    @Nonnull
    private static DataObjectItemFilter.DataObjectFilterField toFieldFilter(@Nullable Value value, long position) {
        if (isNullValue(value) || !value.hasMembers() || value.hasArrayElements() || value.canExecute()) {
            throw new IllegalArgumentException(
                    "Der Feldfilter an Position %d muss ein Objekt mit „path“, „operator“ und „value“ sein.".formatted(position)
            );
        }

        // An unknown property is a typo or an option that does not exist. Ignoring it would apply another field
        // filter than the one the script describes.
        for (var property : value.getMemberKeys()) {
            if (!FIELD_FILTER_PROPERTIES.contains(property)) {
                throw new IllegalArgumentException(
                        "Der Feldfilter an Position %d enthält die unbekannte Angabe %s. Unterstützt werden „path“, „operator“ und „value“."
                                .formatted(position, StringUtils.quote(property))
                );
            }
        }

        var field = new DataObjectItemFilter.DataObjectFilterField();
        field.setPath(fieldFilterText(value, FIELD_FILTER_PATH, position));
        field.setOperator(fieldFilterText(value, FIELD_FILTER_OPERATOR, position));
        field.setValue(fieldFilterComparisonValue(value, position));
        return field;
    }

    @Nullable
    private static String fieldFilterText(@Nonnull Value fieldFilter, @Nonnull String property, long position) {
        var value = fieldFilter.getMember(property);
        if (isNullValue(value)) {
            return null;
        }

        if (!value.isString()) {
            throw new IllegalArgumentException(
                    "Im Feldfilter an Position %d muss %s ein Text sein.".formatted(position, StringUtils.quote(property))
            );
        }

        return value.asString();
    }

    @Nullable
    private static String fieldFilterComparisonValue(@Nonnull Value fieldFilter, long position) {
        var value = fieldFilter.getMember(FIELD_FILTER_VALUE);
        if (isNullValue(value)) {
            return null;
        }

        // Field values are compared as text. The text of a list or an object equals no stored value, so such a
        // comparison would find nothing without saying why.
        if (!value.isString() && !value.isNumber() && !value.isBoolean()) {
            throw new IllegalArgumentException(
                    "Im Feldfilter an Position %d muss „value“ ein Text, eine Zahl oder ein Wahrheitswert sein.".formatted(position)
            );
        }

        return valueToString(valueToJavaObject(value));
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
