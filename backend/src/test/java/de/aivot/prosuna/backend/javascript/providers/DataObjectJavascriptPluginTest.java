package de.aivot.prosuna.backend.javascript.providers;

import de.aivot.prosuna.backend.dataObject.entities.DataObjectItemEntity;
import de.aivot.prosuna.backend.dataObject.entities.DataObjectItemEntityId;
import de.aivot.prosuna.backend.dataObject.entities.DataObjectSchemaEntity;
import de.aivot.prosuna.backend.dataObject.filters.DataObjectItemFilter;
import de.aivot.prosuna.backend.dataObject.services.DataObjectItemService;
import de.aivot.prosuna.backend.dataObject.services.DataObjectSchemaService;
import de.aivot.prosuna.backend.elements.models.elements.layout.GroupLayoutElement;
import de.aivot.prosuna.backend.javascript.exceptions.JavascriptException;
import de.aivot.prosuna.backend.javascript.exceptions.ScriptChangeRejectedException;
import de.aivot.prosuna.backend.javascript.models.JavascriptCode;
import de.aivot.prosuna.backend.javascript.services.JavascriptEngine;
import de.aivot.prosuna.backend.javascript.services.ScriptChangeGuard;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.lib.models.LockVersioned;
import de.aivot.prosuna.backend.plugins.core.v1.javascript.DataObjectJavascriptV1;
import de.aivot.prosuna.backend.utils.IsoTimestampUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.PageImpl;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class DataObjectJavascriptPluginTest {
    private static final Instant CREATED = Instant.parse("2024-05-01T10:15:30Z");
    private static final Instant UPDATED = Instant.parse("2024-05-02T11:16:31Z");

    private DataObjectSchemaService dataObjectSchemaService;
    private DataObjectItemService dataObjectItemService;

    @BeforeEach
    void setUp() {
        dataObjectSchemaService = mock(DataObjectSchemaService.class);
        dataObjectItemService = mock(DataObjectItemService.class);
        when(dataObjectSchemaService.exists("contacts")).thenReturn(true);
    }

    @Test
    void getSchema() {
        try (var jsService = new JavascriptEngine(new DataObjectJavascriptV1(dataObjectSchemaService, dataObjectItemService))) {
            when(dataObjectSchemaService.retrieve("contacts"))
                    .thenReturn(Optional.of(schemaEntity()));

            var result = jsService.evaluateCode(new JavascriptCode().setCode("_data_objects_v1.getSchema('contacts').id;"));

            assertEquals("contact-schema", result.asString());
        } catch (Exception e) {
            fail(e);
        }
    }

    @Test
    void list() {
        try (var jsService = new JavascriptEngine(new DataObjectJavascriptV1(dataObjectSchemaService, dataObjectItemService))) {
            when(dataObjectItemService.list(any(DataObjectItemFilter.class)))
                    .thenReturn(new PageImpl<>(List.of(item("contacts", "item-1", mapOf("name", "Ada", "status", "active")))));

            var result = jsService.evaluateCode(new JavascriptCode().setCode("""
                    _data_objects_v1.list('contacts', [
                        {path: 'status', operator: 'eq', value: 'active'}
                    ]);
                    """));
            var values = assertInstanceOf(List.class, result.asObject());
            var item = assertInstanceOf(Map.class, values.getFirst());
            var filterCaptor = ArgumentCaptor.forClass(DataObjectItemFilter.class);

            assertEquals("Ada", item.get("name"));
            assertEquals("active", item.get("status"));
            assertEquals("item-1", item.get("$id"));
            assertEquals(instantWithApplicationOffset(CREATED), item.get("$created"));
            assertEquals(instantWithApplicationOffset(UPDATED), item.get("$updated"));

            verify(dataObjectItemService).list(filterCaptor.capture());
            assertEquals("contacts", filterCaptor.getValue().getSchemaKey());
            assertEquals(1, filterCaptor.getValue().getDataFields().size());
            assertEquals("status", filterCaptor.getValue().getDataFields().getFirst().getPath());
            assertEquals("eq", filterCaptor.getValue().getDataFields().getFirst().getOperator());
            assertEquals("active", filterCaptor.getValue().getDataFields().getFirst().getValue());
        } catch (Exception e) {
            fail(e);
        }
    }

    @Test
    void rejectsChangesWhileAnElementRunsOutsideATransaction() throws Exception {
        when(dataObjectSchemaService.retrieve("contacts")).thenReturn(Optional.of(schemaEntity()));
        when(dataObjectItemService.retrieve(any(DataObjectItemEntityId.class)))
                .thenReturn(Optional.of(item("contacts", "item-1", mapOf("name", "Ada"))));

        try (var jsService = new JavascriptEngine(new DataObjectJavascriptV1(dataObjectSchemaService, dataObjectItemService));
             var ignored = ScriptChangeGuard.readOnly()) {
            assertEquals("Ada", jsService.evaluateCode(new JavascriptCode().setCode("_data_objects_v1.retrieve('contacts', 'item-1').name")).asString());
            for (var code : List.of("_data_objects_v1.create('contacts', {name: 'Ada'})", "_data_objects_v1.update('contacts', 'item-1', {name: 'Ada'})")) {
                var error = assertThrows(JavascriptException.class, () -> jsService.evaluateCode(new JavascriptCode().setCode(code)), code);
                assertTrue(ScriptChangeRejectedException.isCauseOf(error), code);
            }
        }
        verify(dataObjectItemService, never()).create(any());
        verify(dataObjectItemService, never()).update(any(), any());
    }

    @Test
    void create() {
        try (var jsService = new JavascriptEngine(new DataObjectJavascriptV1(dataObjectSchemaService, dataObjectItemService))) {
            when(dataObjectSchemaService.retrieve("contacts"))
                    .thenReturn(Optional.of(schemaEntity()));
            when(dataObjectItemService.create(any(DataObjectItemEntity.class)))
                    .thenAnswer(invocation -> {
                        var entity = invocation.getArgument(0, DataObjectItemEntity.class);
                        return item(entity.getSchemaKey(), "created-item", entity.getData());
                    });

            var result = jsService.evaluateCode(new JavascriptCode().setCode("_data_objects_v1.create('contacts', {name: 'Ada', status: 'active'});"));
            var created = assertInstanceOf(Map.class, result.asObject());
            var entityCaptor = ArgumentCaptor.forClass(DataObjectItemEntity.class);

            assertEquals("Ada", created.get("name"));
            assertEquals("active", created.get("status"));
            assertEquals("created-item", created.get("$id"));

            verify(dataObjectItemService).create(entityCaptor.capture());
            assertEquals("contacts", entityCaptor.getValue().getSchemaKey());
            assertEquals("Ada", entityCaptor.getValue().getData().get("name"));
            assertEquals("active", entityCaptor.getValue().getData().get("status"));
        } catch (Exception e) {
            fail(e);
        }
    }

    @Test
    void retrieve() {
        try (var jsService = new JavascriptEngine(new DataObjectJavascriptV1(dataObjectSchemaService, dataObjectItemService))) {
            var stored = item("contacts", "item-1", mapOf("name", "Ada"));
            when(dataObjectItemService.retrieve(new DataObjectItemEntityId("contacts", "item-1")))
                    .thenReturn(Optional.of(stored));

            var result = jsService.evaluateCode(new JavascriptCode().setCode("_data_objects_v1.retrieve('contacts', 'item-1');"));
            var item = assertInstanceOf(Map.class, result.asObject());
            // Reading must not change the stored item, which a transaction would otherwise write back.
            assertEquals(Map.of("name", "Ada"), stored.getData());

            assertEquals("Ada", item.get("name"));
            assertEquals("item-1", item.get("$id"));
            assertEquals(instantWithApplicationOffset(CREATED), item.get("$created"));
            assertEquals(instantWithApplicationOffset(UPDATED), item.get("$updated"));
        } catch (Exception e) {
            fail(e);
        }
    }

    private static String instantWithApplicationOffset(Instant value) {
        return IsoTimestampUtils.toOffsetString(value);
    }

    @Test
    void retrieveDoesNotReturnDeletedItems() {
        try (var jsService = new JavascriptEngine(new DataObjectJavascriptV1(dataObjectSchemaService, dataObjectItemService))) {
            when(dataObjectItemService.retrieve(new DataObjectItemEntityId("contacts", "item-1")))
                    .thenReturn(Optional.of(item("contacts", "item-1", mapOf("name", "Ada")).setDeleted(UPDATED)));

            var result = jsService.evaluateCode(new JavascriptCode().setCode("_data_objects_v1.retrieve('contacts', 'item-1');"));

            assertTrue(result.isNull());
        } catch (Exception e) {
            fail(e);
        }
    }

    @Test
    void update() {
        try (var jsService = new JavascriptEngine(new DataObjectJavascriptV1(dataObjectSchemaService, dataObjectItemService))) {
            var id = new DataObjectItemEntityId("contacts", "item-1");

            when(dataObjectSchemaService.retrieve("contacts"))
                    .thenReturn(Optional.of(schemaEntity()));
            when(dataObjectItemService.update(eq(id), any(DataObjectItemEntity.class)))
                    .thenReturn(item("contacts", "item-1", mapOf("name", "Grace")));

            var result = jsService.evaluateCode(new JavascriptCode().setCode("_data_objects_v1.update('contacts', 'item-1', {name: 'Grace'});"));
            var updated = assertInstanceOf(Map.class, result.asObject());
            var entityCaptor = ArgumentCaptor.forClass(DataObjectItemEntity.class);

            assertEquals("Grace", updated.get("name"));
            assertEquals("item-1", updated.get("$id"));

            verify(dataObjectItemService).update(eq(id), entityCaptor.capture());
            assertEquals("contacts", entityCaptor.getValue().getSchemaKey());
            assertEquals("Grace", entityCaptor.getValue().getData().get("name"));
        } catch (Exception e) {
            fail(e);
        }
    }

    @Test
    void retrieveReturnsNullForMissingInput() {
        try (var jsService = new JavascriptEngine(new DataObjectJavascriptV1(dataObjectSchemaService, dataObjectItemService))) {
            var nullResult = jsService.evaluateCode(new JavascriptCode().setCode("_data_objects_v1.retrieve(null, 'item-1');"));

            assertTrue(nullResult.isNull());
        } catch (Exception e) {
            fail(e);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"null", "undefined", "[]"})
    void listWithoutFieldFilterReturnsAllItemsOfTheModel(String noFieldFilter) throws Exception {
        listValidatesTheFilterAndReturns(
                item("contacts", "item-1", mapOf("name", "Ada")),
                item("contacts", "item-2", mapOf("name", "Grace"))
        );

        var result = evaluate("_data_objects_v1.list('contacts', " + noFieldFilter + ").map(item => item.$id);");
        var filterCaptor = ArgumentCaptor.forClass(DataObjectItemFilter.class);

        assertEquals(List.of("item-1", "item-2"), result);
        verify(dataObjectItemService).list(filterCaptor.capture());
        assertEquals("contacts", filterCaptor.getValue().getSchemaKey());
        assertTrue(filterCaptor.getValue().getDataFields() == null || filterCaptor.getValue().getDataFields().isEmpty());
    }

    @Test
    void listReturnsAnEmptyListWhenNoItemMatches() throws Exception {
        listValidatesTheFilterAndReturns();

        var result = evaluate("_data_objects_v1.list('contacts', [{path: 'status', operator: 'eq', value: 'archived'}]);");

        assertEquals(List.of(), result);
    }

    @Test
    void listComparesNumbersAndBooleansAsText() throws Exception {
        listValidatesTheFilterAndReturns();

        evaluate("""
                _data_objects_v1.list('contacts', [
                    {path: 'age', operator: 'eq', value: 5},
                    {path: 'score', operator: 'ne', value: 1.5},
                    {path: 'active', operator: 'eq', value: true},
                    {path: 'note', operator: 'eq', value: ''}
                ]);
                """);
        var filterCaptor = ArgumentCaptor.forClass(DataObjectItemFilter.class);

        verify(dataObjectItemService).list(filterCaptor.capture());
        assertEquals(
                List.of("5", "1.5", "true", ""),
                filterCaptor.getValue().getDataFields().stream().map(DataObjectItemFilter.DataObjectFilterField::getValue).toList()
        );
    }

    // A field filter that is not a list used to count as "no field filter", so the script received all items of the model.
    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            {path: "status", operator: "eq", value: "active"} | Object
            "status=active"                                   | Text
            5                                                 | Zahl
            true                                              | Wahrheitswert
            () => []                                          | Funktion
            new Map()                                         | Map
            """)
    void listRejectsAFieldFilterArgumentThatIsNoList(String fieldFilter, String receivedType) throws Exception {
        var message = listFailure("'contacts', " + fieldFilter);

        assertEquals(
                "Die Feldfilter müssen als Liste übergeben werden, zum Beispiel "
                        + "[{path: \"ort\", operator: \"eq\", value: \"Musterstadt\"}]. Übergeben wurde: " + receivedType + ".",
                message
        );
        verifyNoInteractions(dataObjectItemService);
    }

    // Entries that are no field filter used to be dropped, so the list was restricted less than the script asked for.
    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            ["status"]                                                     | 1
            [null]                                                         | 1
            [undefined]                                                    | 1
            [["status", "eq", "active"]]                                   | 1
            [() => ({path: "status", operator: "eq", value: "active"})]    | 1
            [{path: "status", operator: "eq", value: "active"}, 5]         | 2
            [{path: "status", operator: "eq", value: "active"}, null]      | 2
            """)
    void listRejectsListEntriesThatAreNoFieldFilter(String fieldFilter, int position) throws Exception {
        var message = listFailure("'contacts', " + fieldFilter);

        assertEquals(
                "Der Feldfilter an Position " + position + " muss ein Objekt mit „path“, „operator“ und „value“ sein.",
                message
        );
        verifyNoInteractions(dataObjectItemService);
    }

    // An option that does not exist would be ignored without notice, like a typo in the name of a property.
    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            [{field: "status", op: "eq", val: "active"}]                                                              | 1 | field
            [{path: "status", operator: "eq", value: "active", ignoreCase: true}]                                     | 1 | ignoreCase
            [{path: "status", operator: "eq", value: "active"}, {path: "status", operator: "eq", wert: "active"}]     | 2 | wert
            """)
    void listRejectsUnknownPropertiesOfAFieldFilter(String fieldFilter, int position, String property) throws Exception {
        var message = listFailure("'contacts', " + fieldFilter);

        assertEquals(
                "Der Feldfilter an Position " + position + " enthält die unbekannte Angabe „" + property + "“. "
                        + "Unterstützt werden „path“, „operator“ und „value“.",
                message
        );
        verifyNoInteractions(dataObjectItemService);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            [{path: 5, operator: "eq", value: "active"}]              | Im Feldfilter an Position 1 muss „path“ ein Text sein.
            [{path: ["status"], operator: "eq", value: "active"}]     | Im Feldfilter an Position 1 muss „path“ ein Text sein.
            [{path: "status", operator: 5, value: "active"}]          | Im Feldfilter an Position 1 muss „operator“ ein Text sein.
            [{path: "status", operator: "eq", value: {a: 1}}]         | Im Feldfilter an Position 1 muss „value“ ein Text, eine Zahl oder ein Wahrheitswert sein.
            [{path: "status", operator: "eq", value: ["active"]}]     | Im Feldfilter an Position 1 muss „value“ ein Text, eine Zahl oder ein Wahrheitswert sein.
            [{path: "status", operator: "eq", value: () => "active"}] | Im Feldfilter an Position 1 muss „value“ ein Text, eine Zahl oder ein Wahrheitswert sein.
            """)
    void listRejectsFieldFilterPartsOfTheWrongType(String fieldFilter, String expectedMessage) throws Exception {
        var message = listFailure("'contacts', " + fieldFilter);

        assertEquals(expectedMessage, message);
        verifyNoInteractions(dataObjectItemService);
    }

    // An empty list must only mean that no item matches. A rejected field filter therefore fails with its reason.
    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            [{path: "status", operator: "equals", value: "active"}] | Der Feldfilter für „status“ verwendet den unbekannten Vergleich „equals“. Unterstützt werden „eq“ und „ne“.
            [{path: "status", operator: "EQ", value: "active"}]     | Der Feldfilter für „status“ verwendet den unbekannten Vergleich „EQ“. Unterstützt werden „eq“ und „ne“.
            [{path: "status", value: "active"}]                     | Der Feldfilter für „status“ enthält keinen Vergleich. Unterstützt werden „eq“ und „ne“.
            [{path: "status", operator: "eq"}]                      | Der Feldfilter für „status“ enthält keinen Vergleichswert. Eine Suche nach leeren Feldern wird nicht unterstützt.
            [{path: "status", operator: "eq", value: null}]         | Der Feldfilter für „status“ enthält keinen Vergleichswert. Eine Suche nach leeren Feldern wird nicht unterstützt.
            [{path: "status", operator: "eq", value: undefined}]    | Der Feldfilter für „status“ enthält keinen Vergleichswert. Eine Suche nach leeren Feldern wird nicht unterstützt.
            [{operator: "eq", value: "active"}]                     | Ein Feldfilter für Datenobjekte enthält keinen Feldpfad.
            [{path: " ", operator: "eq", value: "active"}]          | Ein Feldfilter für Datenobjekte enthält keinen Feldpfad.
            [{}]                                                    | Ein Feldfilter für Datenobjekte enthält keinen Feldpfad.
            [{path: "status", operator: "eq", value: "active"}, {path: "status", operator: "equals", value: "active"}] | Der Feldfilter für „status“ verwendet den unbekannten Vergleich „equals“. Unterstützt werden „eq“ und „ne“.
            """)
    void listFailsWithTheReasonOfARejectedFieldFilter(String fieldFilter, String expectedMessage) throws Exception {
        listValidatesTheFilterAndReturns(item("contacts", "item-1", mapOf("name", "Ada")));

        var message = listFailure("'contacts', " + fieldFilter);

        assertEquals(expectedMessage, message);
    }

    @Test
    void listFailsWhenTheServiceRejectsTheRequestForAnotherReason() throws Exception {
        when(dataObjectItemService.list(any(DataObjectItemFilter.class)))
                .thenThrow(ResponseException.forbidden("Die Datenobjekte dürfen nicht gelesen werden."));

        var message = listFailure("'contacts', null");

        assertEquals("Die Datenobjekte dürfen nicht gelesen werden.", message);
    }

    @Test
    void aScriptCanCatchARejectedFieldFilter() throws Exception {
        var result = evaluate("""
                var reason = null;
                try {
                    _data_objects_v1.list('contacts', {path: 'status', operator: 'eq', value: 'active'});
                } catch (error) {
                    reason = error.message;
                }
                reason;
                """);

        assertEquals(
                "Die Feldfilter müssen als Liste übergeben werden, zum Beispiel "
                        + "[{path: \"ort\", operator: \"eq\", value: \"Musterstadt\"}]. Übergeben wurde: Object.",
                result
        );
    }

    // A typo in the key of the data model used to look like a model without matching items.
    @Test
    void listRejectsAnUnknownDataModel() throws Exception {
        var message = listFailure("'kontakte', [{path: 'status', operator: 'eq', value: 'active'}]");

        assertEquals("Es gibt kein Datenmodell mit dem Schlüssel „kontakte“.", message);
        verifyNoInteractions(dataObjectItemService);
    }

    @ParameterizedTest
    @ValueSource(strings = {"null", "undefined", "''", "'  '"})
    void listRejectsAMissingDataModelKey(String schemaKey) throws Exception {
        var message = listFailure(schemaKey + ", null");

        assertEquals("Für die Abfrage von Datenobjekten muss der Schlüssel des Datenmodells übergeben werden.", message);
        verifyNoInteractions(dataObjectItemService);
    }

    @Test
    void typeDefinitionOfListNamesTheSupportedOperatorsAndValueTypes() {
        var provider = new DataObjectJavascriptV1(dataObjectSchemaService, dataObjectItemService);

        assertTrue(List.of(provider.getMethodTypeDefinitions()).contains(
                "list(schemaKey: string, fieldFilter: Array<{path: string; operator: 'eq' | 'ne'; value: string | number | boolean}> | null): Array<Record<string, any>>;"
        ));
    }

    /** The service of the tests applies the real validation of the filter, like the real service does before it reads the list. */
    private void listValidatesTheFilterAndReturns(DataObjectItemEntity... items) throws ResponseException {
        when(dataObjectItemService.list(any(DataObjectItemFilter.class))).thenAnswer(invocation -> {
            invocation.getArgument(0, DataObjectItemFilter.class).validate();
            return new PageImpl<>(List.of(items));
        });
    }

    private Object evaluate(String code) throws Exception {
        try (var jsService = new JavascriptEngine(new DataObjectJavascriptV1(dataObjectSchemaService, dataObjectItemService))) {
            return jsService.evaluateCode(new JavascriptCode().setCode(code)).asObject();
        }
    }

    /** Runs list with the given arguments, expects the script to fail and returns the reason the function gave. */
    private String listFailure(String arguments) throws Exception {
        try (var jsService = new JavascriptEngine(new DataObjectJavascriptV1(dataObjectSchemaService, dataObjectItemService))) {
            var exception = assertThrows(
                    JavascriptException.class,
                    () -> jsService.evaluateCode(new JavascriptCode().setCode("_data_objects_v1.list(" + arguments + ");"))
            );
            return exception.getCause().getMessage();
        }
    }

    private static DataObjectSchemaEntity schemaEntity() {
        return new DataObjectSchemaEntity()
                .setKey("contacts")
                .setName("Contacts")
                .setDescription("Contact data")
                .setIdGen(DataObjectItemService.ID_GEN_UUID)
                .setSchema(schemaElement())
                .setCreated(CREATED)
                .setUpdated(UPDATED)
                .setDisplayFields(List.of("name"));
    }

    @Test
    void updateOfAnItemReadBeforeSendsItsLockVersion() {
        try (var jsService = new JavascriptEngine(new DataObjectJavascriptV1(dataObjectSchemaService, dataObjectItemService))) {
            var id = new DataObjectItemEntityId("contacts", "item-1");
            when(dataObjectSchemaService.retrieve("contacts")).thenReturn(Optional.of(schemaEntity()));
            when(dataObjectItemService.retrieve(id)).thenReturn(Optional.of(item("contacts", "item-1", mapOf("name", "Ada")).setLockVersion(3L)));
            when(dataObjectItemService.update(eq(id), any(DataObjectItemEntity.class)))
                    .thenReturn(item("contacts", "item-1", mapOf("name", "Grace")).setLockVersion(4L));

            jsService.evaluateCode(new JavascriptCode().setCode(
                    "var item = _data_objects_v1.retrieve('contacts', 'item-1');"
                            + " item.name = 'Grace';"
                            + " _data_objects_v1.update('contacts', item.$id, item);"));

            var entityCaptor = ArgumentCaptor.forClass(DataObjectItemEntity.class);
            verify(dataObjectItemService).update(eq(id), entityCaptor.capture());
            assertEquals(3L, entityCaptor.getValue().getLockVersion());
        } catch (Exception e) {
            fail(e);
        }
    }

    @Test
    void updateConflictFailsInsteadOfReturningNull() throws Exception {
        var id = new DataObjectItemEntityId("contacts", "item-1");
        when(dataObjectSchemaService.retrieve("contacts")).thenReturn(Optional.of(schemaEntity()));
        when(dataObjectItemService.update(eq(id), any(DataObjectItemEntity.class)))
                .thenThrow(ResponseException.conflictWithDetails(LockVersioned.CONFLICT_MESSAGE, LockVersioned.CONFLICT_DETAILS));

        try (var jsService = new JavascriptEngine(new DataObjectJavascriptV1(dataObjectSchemaService, dataObjectItemService))) {
            assertThrows(Exception.class, () -> jsService.evaluateCode(new JavascriptCode()
                    .setCode("_data_objects_v1.update('contacts', 'item-1', {name: 'Grace', $lockVersion: 2});")));
        }
    }

    private static GroupLayoutElement schemaElement() {
        var schema = new GroupLayoutElement();
        schema.setId("contact-schema");
        return schema;
    }

    private static DataObjectItemEntity item(String schemaKey, String id, Map<String, Object> data) {
        return new DataObjectItemEntity()
                .setSchemaKey(schemaKey)
                .setId(id)
                .setData(data)
                .setCreated(CREATED)
                .setUpdated(UPDATED);
    }

    private static Map<String, Object> mapOf(String keyA, Object valueA) {
        var map = new LinkedHashMap<String, Object>();
        map.put(keyA, valueA);
        return map;
    }

    private static Map<String, Object> mapOf(String keyA, Object valueA, String keyB, Object valueB) {
        var map = mapOf(keyA, valueA);
        map.put(keyB, valueB);
        return map;
    }
}
