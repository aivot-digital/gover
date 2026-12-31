package de.aivot.prosuna.backend.plugins.core.v1.operators.codelist;

import de.aivot.prosuna.backend.codeLists.entities.CodeListEntity;
import de.aivot.prosuna.backend.codeLists.entities.CodeListItemEntity;
import de.aivot.prosuna.backend.codeLists.models.CodeListColumnMapping;
import de.aivot.prosuna.backend.codeLists.services.CodeListService;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.nocode.exceptions.NoCodeException;
import de.aivot.prosuna.backend.plugins.core.v1.javascript.CodeListJavascriptV1;
import de.aivot.prosuna.backend.plugins.core.v1.operators.CodeListOperatorsV1;
import de.aivot.prosuna.backend.plugins.core.v1.operators.codelist.NoCodeCodeListOperator.Mode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static de.aivot.prosuna.backend.TestData.runtime;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class NoCodeCodeListOperatorTest {
    private final CodeListService codeListService = mock(CodeListService.class);
    private CodeListEntity codeList;

    @BeforeEach
    void setUp() throws ResponseException {
        // The name column is stored in front of the key column, and one mapping lost its source column.
        codeList = new CodeListEntity()
                .setKey("districts")
                .setName("Bezirke")
                .setKeyColumnKey("code")
                .setColumnMappings(List.of(
                        new CodeListColumnMapping("code", "Code", 2),
                        new CodeListColumnMapping("name", "Name", 1),
                        new CodeListColumnMapping("removed", "Entfernt", null)
                ));
        when(codeListService.retrieve("districts")).thenReturn(Optional.of(codeList));
        when(codeListService.listAllItems(codeList)).thenReturn(List.of(
                new CodeListItemEntity().setColumns(List.of("Mitte ", "01")),
                new CodeListItemEntity().setColumns(List.of("", "12"))
        ));
    }

    @Test
    void shouldListRowsByColumnKey() throws NoCodeException {
        assertEquals(
                List.of(Map.of("code", "01", "name", "Mitte"), Map.of("code", "12", "name", "")),
                evaluate(Mode.ALL_COLUMNS, "districts")
        );
    }

    @Test
    void shouldListOneValuePerRowOfTheColumn() throws NoCodeException {
        assertEquals(List.of("Mitte", ""), evaluate(Mode.ONE_COLUMN, "districts", "name"));
    }

    @Test
    void shouldReadTheRowWithTheKeyValue() throws NoCodeException {
        assertEquals(Map.of("code", "01", "name", "Mitte"), evaluate(Mode.ROW, "districts", " 01 "));
        assertNull(evaluate(Mode.ROW, "districts", "Mitte"));
        assertNull(evaluate(Mode.ROW, "districts", null));
    }

    @Test
    void shouldReadTheCellOfTheRowWithTheKeyValue() throws NoCodeException {
        assertEquals("Mitte", evaluate(Mode.CELL, "districts", "01", "name"));
        assertEquals("", evaluate(Mode.CELL, "districts", new BigDecimal("12"), "name"));
        assertNull(evaluate(Mode.CELL, "districts", "1", "name"));
    }

    @Test
    void shouldFindValuesInTheKeyColumnOnly() throws NoCodeException {
        assertEquals(true, evaluate(Mode.CONTAINS_KEY, "districts", "01"));
        assertEquals(true, evaluate(Mode.CONTAINS_KEY, "districts", new BigDecimal("12.00")));
        assertEquals(false, evaluate(Mode.CONTAINS_KEY, "districts", "1"));
        assertEquals(false, evaluate(Mode.CONTAINS_KEY, "districts", "Mitte"));
    }

    @Test
    void shouldFindValuesInTheGivenColumnOnly() throws NoCodeException {
        assertEquals(true, evaluate(Mode.CONTAINS_VALUE, "districts", "name", "Mitte"));
        assertEquals(false, evaluate(Mode.CONTAINS_VALUE, "districts", "name", "mitte"));
        assertEquals(false, evaluate(Mode.CONTAINS_VALUE, "districts", "name", "01"));
    }

    @Test
    void shouldNotFindMissingValuesInEmptyCells() throws NoCodeException {
        assertEquals(false, evaluate(Mode.CONTAINS_VALUE, "districts", "name", null));
        assertEquals(false, evaluate(Mode.CONTAINS_VALUE, "districts", "name", " "));
    }

    @Test
    void shouldDistinguishEmptyCellsFromFalseAndEmptyCollections() throws Exception {
        for (var emptyValue : List.of(false, List.of(), Map.of())) {
            assertEquals(false, evaluate(Mode.CONTAINS_VALUE, "districts", "name", emptyValue));
        }

        setRows(List.of("Mitte", ""), List.of(" ", "01"), List.of("false", "02"));
        assertEquals(true, evaluate(Mode.CONTAINS_VALUE, "districts", "name", false));
        assertEquals(false, evaluate(Mode.CONTAINS_KEY, "districts", false));
        assertNull(evaluate(Mode.ROW, "districts", false));
        assertNull(evaluate(Mode.CELL, "districts", false, "name"));
    }

    @Test
    void shouldPreferTheKeyWithTheTextOfTheNumber() throws Exception {
        setRows(List.of("Nord", "01"), List.of("Mitte", "1"), List.of("Ost", "2.0"), List.of("West", "2.00"));

        for (var one : List.of(1, 1L, 1.0, BigDecimal.ONE, new BigDecimal("1.00"))) {
            assertEquals("Mitte", evaluate(Mode.CELL, "districts", one, "name"));
            assertEquals(Map.of("code", "1", "name", "Mitte"), evaluate(Mode.ROW, "districts", one));
        }
        assertEquals("West", evaluate(Mode.CELL, "districts", new BigDecimal("2.00"), "name"));
        assertEquals("Nord", evaluate(Mode.CELL, "districts", "01", "name"));
    }

    @Test
    void shouldNotReadARowForANumberThatFitsSeveralKeys() throws Exception {
        setRows(List.of("Nord", "01"), List.of("Mitte", "001"), List.of("Ost", "02"));

        assertNull(evaluate(Mode.CELL, "districts", 1, "name"));
        assertNull(evaluate(Mode.ROW, "districts", 1));
        assertEquals("Ost", evaluate(Mode.CELL, "districts", 2, "name"));
        assertEquals(true, evaluate(Mode.CONTAINS_KEY, "districts", 1));
    }

    @Test
    void shouldNotExpandHugeNumbersInKeys() throws Exception {
        setRows(List.of("Nord", "1e999999999"), List.of("Mitte", "10e999999998"));

        assertTimeoutPreemptively(Duration.ofSeconds(5), () ->
                assertNull(evaluate(Mode.CELL, "districts", new BigDecimal("1e999999999"), "name")));
    }

    @Test
    void shouldRejectUnknownCodeListsAndColumns() {
        for (var mode : Mode.values()) {
            var args = mode == Mode.ALL_COLUMNS ? new Object[]{"unknown"}
                    : mode == Mode.CONTAINS_VALUE || mode == Mode.CELL ? new Object[]{"unknown", "name", "name"}
                    : new Object[]{"unknown", "name"};
            var error = assertThrows(NoCodeException.class, () -> evaluate(mode, args));
            assertEquals("Die Codeliste mit dem Schlüssel „unknown“ ist nicht vorhanden.", error.getMessage());
        }

        var unknownColumn = assertThrows(NoCodeException.class, () -> evaluate(Mode.ONE_COLUMN, "districts", "unknown"));
        assertEquals("Die Spalte „unknown“ ist in der Codeliste „Bezirke“ nicht vorhanden.", unknownColumn.getMessage());
        assertThrows(NoCodeException.class, () -> evaluate(Mode.CONTAINS_VALUE, "districts", "removed", "Mitte"));
        // A mistyped column is reported even if no row has the key value.
        assertThrows(NoCodeException.class, () -> evaluate(Mode.CELL, "districts", "99", "unknown"));

        codeList.setKeyColumnKey(null);
        for (var mode : List.of(Mode.ROW, Mode.CONTAINS_KEY)) {
            var missingKeyColumn = assertThrows(NoCodeException.class, () -> evaluate(mode, "districts", "01"));
            assertEquals("Die Codeliste „Bezirke“ hat keine gültige Schlüsselspalte.", missingKeyColumn.getMessage());
        }
    }

    @Test
    void providerShouldOfferTheOperatorsWithoutDryRun() {
        var provider = new CodeListOperatorsV1(codeListService);

        assertEquals(
                List.of(
                        "Hole Einträge aus Codeliste (Alle Spalten)",
                        "Hole Einträge aus Codeliste (Eine Spalte)",
                        "Hole Codelisten-Zeile mit Schlüssel-Wert",
                        "Hole Codelisten-Zelle mit Schlüssel-Wert",
                        "Ist Schlüssel-Wert in Codeliste",
                        "Ist Wert in Codeliste (Spalte)"
                ),
                Arrays.stream(provider.getOperators()).map(operator -> operator.getLabel()).toList()
        );
        for (var operator : provider.getOperators()) {
            assertFalse(provider.supportsDryRun(operator), operator.getIdentifier());
            assertFalse(operator.getDescription().contains("#0"), operator.getIdentifier());
            for (var parameter : operator.getSignatures()[0].parameters()) {
                assertNotNull(parameter.sentencePhrase(), operator.getIdentifier());
            }
        }
        // Duplicate component keys prevent the application from starting.
        assertNotEquals(new CodeListJavascriptV1(null, null).getKey(), provider.getKey());
    }

    @SafeVarargs
    private void setRows(List<String>... rows) throws ResponseException {
        when(codeListService.listAllItems(codeList)).thenReturn(Arrays.stream(rows)
                .map(columns -> new CodeListItemEntity().setColumns(columns))
                .toList());
    }

    private Object evaluate(Mode mode, Object... args) throws NoCodeException {
        return new NoCodeCodeListOperator(mode, codeListService).evaluate(runtime(), args).getValue();
    }
}
