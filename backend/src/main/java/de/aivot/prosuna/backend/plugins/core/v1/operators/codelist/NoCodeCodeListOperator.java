package de.aivot.prosuna.backend.plugins.core.v1.operators.codelist;

import de.aivot.prosuna.backend.codeLists.entities.CodeListEntity;
import de.aivot.prosuna.backend.codeLists.entities.CodeListItemEntity;
import de.aivot.prosuna.backend.codeLists.models.CodeListColumnMapping;
import de.aivot.prosuna.backend.codeLists.services.CodeListService;
import de.aivot.prosuna.backend.elements.models.DerivedRuntimeElementData;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.nocode.enums.NoCodeDataType;
import de.aivot.prosuna.backend.nocode.exceptions.NoCodeException;
import de.aivot.prosuna.backend.nocode.models.NoCodeOperator;
import de.aivot.prosuna.backend.nocode.models.NoCodeParameter;
import de.aivot.prosuna.backend.nocode.models.NoCodeResult;
import de.aivot.prosuna.backend.nocode.models.NoCodeSignatur;
import de.aivot.prosuna.backend.utils.NumberUtils;
import de.aivot.prosuna.backend.utils.StringUtils;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Reads all rows, one row or one cell of a code list or checks whether a value occurs in it. Columns are referenced by
 * their keys. An unknown code list or column is an error, since an empty result would hide a mistyped key.
 */
public class NoCodeCodeListOperator extends NoCodeOperator {
    public enum Mode {
        ALL_COLUMNS,
        ONE_COLUMN,
        ROW,
        CELL,
        CONTAINS_KEY,
        CONTAINS_VALUE,
    }

    private final Mode mode;
    private final CodeListService codeListService;

    public NoCodeCodeListOperator(@Nonnull Mode mode, @Nonnull CodeListService codeListService) {
        this.mode = mode;
        this.codeListService = codeListService;
    }

    @Override
    public String getIdentifier() {
        return switch (mode) {
            case ALL_COLUMNS -> "code-list-items";
            case ONE_COLUMN -> "code-list-column-values";
            case ROW -> "code-list-row";
            case CELL -> "code-list-cell";
            case CONTAINS_KEY -> "code-list-contains-key";
            case CONTAINS_VALUE -> "code-list-contains-value";
        };
    }

    @Override
    public String getLabel() {
        return switch (mode) {
            case ALL_COLUMNS -> "Hole Einträge aus Codeliste (Alle Spalten)";
            case ONE_COLUMN -> "Hole Einträge aus Codeliste (Eine Spalte)";
            case ROW -> "Hole Codelisten-Zeile mit Schlüssel-Wert";
            case CELL -> "Hole Codelisten-Zelle mit Schlüssel-Wert";
            case CONTAINS_KEY -> "Ist Schlüssel-Wert in Codeliste";
            case CONTAINS_VALUE -> "Ist Wert in Codeliste (Spalte)";
        };
    }

    @Override
    public String getAbstract() {
        return switch (mode) {
            case ALL_COLUMNS -> "Liest alle Einträge einer Codeliste mit den Werten aller Spalten.";
            case ONE_COLUMN -> "Liest die Werte einer Spalte aus allen Einträgen einer Codeliste.";
            case ROW -> "Liest den Eintrag einer Codeliste, dessen Schlüsselspalte einen bestimmten Wert hat.";
            case CELL -> "Liest den Wert einer Spalte aus dem Eintrag, dessen Schlüsselspalte einen bestimmten Wert hat.";
            case CONTAINS_KEY -> "Prüft, ob ein Wert in der Schlüsselspalte einer Codeliste vorkommt.";
            case CONTAINS_VALUE -> "Prüft, ob ein Wert in einer bestimmten Spalte einer Codeliste vorkommt.";
        };
    }

    @Override
    public String getDescription() {
        var columnInput = "- **Spaltenschlüssel:** Der Spaltenschlüssel aus den Spalten der Codeliste, nicht der Anzeigename.\n";
        var keyInput = "- **Schlüssel-Wert:** Der Wert, der in der Schlüsselspalte gesucht wird.\n";
        var keyNotes = "Welche Spalte die Schlüsselspalte ist, legen Sie in der Codeliste fest. ";
        var valueNotes = "Groß- und Kleinschreibung werden unterschieden, Leerzeichen am Anfang und Ende nicht beachtet. Text wird genau verglichen, `1` und `01` sind also verschieden. Eine Zahl, etwa aus einem Zahlenfeld, wird nach ihrem Zahlenwert verglichen. Ein fehlender oder leerer Wert wird nicht gefunden, und leere Zellen passen zu keinem Wert.";
        var rowNotes = " Passen mehrere Schlüssel zu einer Zahl, etwa `1` und `01` zur Zahl 1, gilt nur der Schlüssel mit genau diesem Text, hier `1`. Gibt es ihn nicht, etwa bei `01` und `001`, erhalten Sie keinen Wert.";
        return """
                # Wofür verwenden Sie diese Funktion?

                %s

                # Welche Werte werden benötigt?

                - **Codelisten-Schlüssel:** Der Schlüssel der Codeliste aus dem Bereich **„Codelisten“**, nicht ihr Name.
                %s
                Sie können die Werte frei eingeben oder aus einer anderen Wertquelle beziehungsweise Funktion übernehmen. Eine Auswahl von Codelisten oder Spalten wird hier nicht angeboten.

                # Welches Ergebnis erhalten Sie?

                %s

                # Beispiel im No-Code-Editor

                Die Codeliste `laender` hat die Schlüsselspalte `code` und die Spalte `name` mit den Einträgen `DE`, `Deutschland` und `FR`, `Frankreich`.

                1. Wählen Sie **„%s“**.
                2. %s

                Zugeklappt und in der Vorschau lesen Sie: `%s`. Das Ergebnis ist `%s`.

                # Was ist zu beachten?

                %s Ist die Codeliste oder die benötigte Spalte nicht vorhanden, erhalten Sie eine Fehlermeldung.
                """.formatted(
                switch (mode) {
                    case ALL_COLUMNS -> "Lesen Sie die vollständigen Einträge einer Codeliste, beispielsweise um sie mit Listenfunktionen weiterzuverarbeiten.";
                    case ONE_COLUMN -> "Lesen Sie nur die Werte einer Spalte einer Codeliste, beispielsweise alle Ländernamen.";
                    case ROW -> "Lesen Sie einen einzelnen Eintrag einer Codeliste mit allen Spalten, beispielsweise alle Angaben zu einem ausgewählten Land.";
                    case CELL -> "Lesen Sie einen einzelnen Wert aus einem Eintrag einer Codeliste, beispielsweise den Namen zu einem Ländercode.";
                    case CONTAINS_KEY -> "Prüfen Sie, ob ein Wert einen Eintrag einer Codeliste identifiziert, beispielsweise ob ein Ländercode gültig ist.";
                    case CONTAINS_VALUE -> "Prüfen Sie, ob ein Wert in einer bestimmten Spalte einer Codeliste vorkommt, beispielsweise ein Ländername.";
                },
                switch (mode) {
                    case ALL_COLUMNS -> "";
                    case ONE_COLUMN -> columnInput;
                    case ROW, CONTAINS_KEY -> keyInput;
                    case CELL -> keyInput + columnInput;
                    case CONTAINS_VALUE -> columnInput + "- **Gesuchter Wert:** Der Wert, der in dieser Spalte gesucht wird.\n";
                },
                switch (mode) {
                    case ALL_COLUMNS -> "Eine Liste mit einem Objekt je Eintrag. Jedes Objekt enthält die Werte der Spalten unter ihrem Spaltenschlüssel. Hat die Codeliste keine Einträge, ist die Liste leer.";
                    case ONE_COLUMN -> "Eine Liste mit einem Text je Eintrag. Hat die Codeliste keine Einträge, ist die Liste leer.";
                    case ROW -> "Ein Objekt mit den Werten der Spalten unter ihrem Spaltenschlüssel. Gibt es keinen passenden Eintrag, erhalten Sie keinen Wert (`null`).";
                    case CELL -> "Den Wert der Spalte als Text. Gibt es keinen passenden Eintrag, erhalten Sie keinen Wert (`null`). Ist die Spalte in diesem Eintrag leer, erhalten Sie leeren Text.";
                    case CONTAINS_KEY, CONTAINS_VALUE -> "`Wahr`, wenn der Wert in mindestens einem Eintrag vorkommt; andernfalls `Falsch`.";
                },
                getLabel(),
                switch (mode) {
                    case ALL_COLUMNS -> "Geben Sie als **„Codelisten-Schlüssel“** `laender` ein.";
                    case ONE_COLUMN -> "Geben Sie als **„Codelisten-Schlüssel“** `laender` und als **„Spaltenschlüssel“** `name` ein.";
                    case ROW, CONTAINS_KEY -> "Geben Sie als **„Codelisten-Schlüssel“** `laender` und als **„Schlüssel-Wert“** `DE` ein.";
                    case CELL -> "Geben Sie als **„Codelisten-Schlüssel“** `laender`, als **„Schlüssel-Wert“** `DE` und als **„Spaltenschlüssel“** `name` ein.";
                    case CONTAINS_VALUE -> "Geben Sie als **„Codelisten-Schlüssel“** `laender`, als **„Spaltenschlüssel“** `name` und als **„Gesuchter Wert“** `Frankreich` ein.";
                },
                getHumanReadableTemplate()
                        .replace("#0", "„laender“")
                        .replace("#1", mode == Mode.ONE_COLUMN || mode == Mode.CONTAINS_VALUE ? "„name“" : "„DE“")
                        .replace("#2", mode == Mode.CELL ? "„name“" : "„Frankreich“"),
                switch (mode) {
                    case ALL_COLUMNS -> "[{\"code\": \"DE\", \"name\": \"Deutschland\"}, {\"code\": \"FR\", \"name\": \"Frankreich\"}]";
                    case ONE_COLUMN -> "[\"Deutschland\", \"Frankreich\"]";
                    case ROW -> "{\"code\": \"DE\", \"name\": \"Deutschland\"}";
                    case CELL -> "Deutschland";
                    case CONTAINS_KEY, CONTAINS_VALUE -> "Wahr";
                },
                switch (mode) {
                    case ALL_COLUMNS -> "Alle Werte sind Texte. Spalten ohne zugeordnete Quellspalte sind nicht enthalten.";
                    case ONE_COLUMN -> "Alle Werte sind Texte. Leere und mehrfach vorkommende Werte bleiben erhalten.";
                    case ROW -> "Alle Werte sind Texte. Mit **„Objekteigenschaft lesen“** lesen Sie einzelne Werte des Eintrags. " + keyNotes + valueNotes + rowNotes;
                    case CELL -> keyNotes + valueNotes + rowNotes;
                    case CONTAINS_KEY -> keyNotes + valueNotes;
                    case CONTAINS_VALUE -> valueNotes;
                }
        );
    }

    @Override
    public String getSentenceLead() {
        return switch (mode) {
            case ALL_COLUMNS -> "ergibt alle Einträge";
            case ONE_COLUMN -> "ergibt die Werte";
            case ROW -> "ergibt den Eintrag";
            case CELL -> "ergibt den Wert";
            case CONTAINS_KEY, CONTAINS_VALUE -> "ergibt wahr";
        };
    }

    @Override
    public NoCodeSignatur[] getSignatures() {
        var codeList = new NoCodeParameter(
                NoCodeDataType.String,
                "Codelisten-Schlüssel",
                "Der Schlüssel der Codeliste aus dem Bereich „Codelisten“."
        ).withSentence(switch (mode) {
            case ALL_COLUMNS, ONE_COLUMN, ROW, CELL -> "aus der Codeliste";
            case CONTAINS_KEY, CONTAINS_VALUE -> "wenn die Codeliste";
        });
        var column = new NoCodeParameter(
                NoCodeDataType.String,
                "Spaltenschlüssel",
                "Der Spaltenschlüssel aus den Spalten der Codeliste."
        ).withSentence(mode == Mode.ONE_COLUMN ? "für die Spalte" : "in der Spalte");
        var keyValue = new NoCodeParameter(
                NoCodeDataType.Runtime,
                "Schlüssel-Wert",
                "Der Wert, der in der Schlüsselspalte der Codeliste gesucht werden soll."
        );

        return NoCodeSignatur.of(switch (mode) {
            case ALL_COLUMNS -> NoCodeSignatur.of(NoCodeDataType.List, codeList);
            case ONE_COLUMN -> NoCodeSignatur.of(NoCodeDataType.List, codeList, column);
            case ROW -> NoCodeSignatur.of(NoCodeDataType.Object, codeList, keyValue.withSentence("mit dem Schlüssel-Wert"));
            case CELL -> NoCodeSignatur.of(NoCodeDataType.String, codeList, keyValue.withSentence("mit dem Schlüssel-Wert"), column);
            case CONTAINS_KEY -> NoCodeSignatur.of(NoCodeDataType.Boolean, codeList, keyValue.withSentence("den Schlüssel-Wert", "enthält"));
            case CONTAINS_VALUE -> NoCodeSignatur.of(
                    NoCodeDataType.Boolean,
                    codeList,
                    column,
                    new NoCodeParameter(
                            NoCodeDataType.Runtime,
                            "Gesuchter Wert",
                            "Der Wert, der in der Spalte der Codeliste gesucht werden soll."
                    ).withSentence("den Wert", "enthält")
            );
        });
    }

    @Nonnull
    @Override
    public String getHumanReadableTemplate() {
        return switch (mode) {
            case ALL_COLUMNS -> "Einträge der Codeliste #0";
            case ONE_COLUMN -> "Werte der Spalte #1 aus der Codeliste #0";
            case ROW -> "Eintrag der Codeliste #0 mit dem Schlüssel-Wert #1";
            case CELL -> "Wert der Codeliste #0 mit dem Schlüssel-Wert #1 in der Spalte #2";
            case CONTAINS_KEY -> "Codeliste #0 enthält den Schlüssel-Wert #1";
            case CONTAINS_VALUE -> "Codeliste #0 enthält in der Spalte #1 den Wert #2";
        };
    }

    @Override
    public NoCodeResult performEvaluation(DerivedRuntimeElementData data, Object... args) throws NoCodeException {
        var codeListKey = castToString(args[0]).trim();
        var codeList = codeListService
                .retrieve(codeListKey)
                .orElseThrow(() -> new NoCodeException(
                        "Die Codeliste mit dem Schlüssel " + StringUtils.quote(codeListKey) + " ist nicht vorhanden."
                ));

        return new NoCodeResult(switch (mode) {
            case ALL_COLUMNS -> listItems(codeList).stream().map(item -> toRow(codeList, item)).toList();
            case ONE_COLUMN -> {
                var index = requireColumnIndex(codeList, args[1]);
                yield listItems(codeList).stream().map(item -> cellAt(item, index)).toList();
            }
            case ROW -> findRow(codeList, args[1])
                    .map(item -> toRow(codeList, item))
                    .orElse(null);
            case CELL -> {
                var index = requireColumnIndex(codeList, args[2]);
                yield findRow(codeList, args[1])
                        .map(item -> cellAt(item, index))
                        .orElse(null);
            }
            case CONTAINS_KEY -> !findItems(codeList, requireKeyColumnIndex(codeList), args[1]).isEmpty();
            case CONTAINS_VALUE -> !findItems(codeList, requireColumnIndex(codeList, args[1]), args[2]).isEmpty();
        });
    }

    private int requireColumnIndex(@Nonnull CodeListEntity codeList, @Nullable Object columnKeyOperand) throws NoCodeException {
        var columnKey = castToString(columnKeyOperand).trim();
        return codeList
                .findColumnMapping(columnKey)
                .map(CodeListColumnMapping::index)
                .orElseThrow(() -> new NoCodeException(
                        "Die Spalte " + StringUtils.quote(columnKey) + " ist in der Codeliste " + StringUtils.quote(codeList.getName()) + " nicht vorhanden."
                ));
    }

    private static int requireKeyColumnIndex(@Nonnull CodeListEntity codeList) throws NoCodeException {
        return codeList
                .findColumnMapping(codeList.getKeyColumnKey())
                .map(CodeListColumnMapping::index)
                .orElseThrow(() -> new NoCodeException(
                        "Die Codeliste " + StringUtils.quote(codeList.getName()) + " hat keine gültige Schlüsselspalte."
                ));
    }

    // shortcut: every evaluation reads all rows, search in the database if large code lists become slow.
    @Nonnull
    private List<CodeListItemEntity> listItems(@Nonnull CodeListEntity codeList) throws NoCodeException {
        try {
            return codeListService.listAllItems(codeList);
        } catch (ResponseException e) {
            throw new NoCodeException("Die Einträge der Codeliste " + StringUtils.quote(codeList.getName()) + " konnten nicht gelesen werden.");
        }
    }

    /**
     * Finds the row with the key value. A number can equal several keys, such as "1" and "01". Then only the key with
     * exactly the text of the number identifies the row.
     */
    @Nonnull
    private Optional<CodeListItemEntity> findRow(@Nonnull CodeListEntity codeList, @Nullable Object value) throws NoCodeException {
        var index = requireKeyColumnIndex(codeList);
        var items = findItems(codeList, index, value);
        if (items.size() > 1) {
            for (var text : toExactTexts(value)) {
                var exactItem = items.stream().filter(item -> text.equals(cellAt(item, index))).findFirst();
                if (exactItem.isPresent()) {
                    return exactItem;
                }
            }
            return Optional.empty();
        }
        return items.stream().findFirst();
    }

    @Nonnull
    private List<String> toExactTexts(@Nullable Object value) {
        var text = castToString(value).trim();
        // Number fields keep their configured decimal places, so 1.00 is also the key "1".
        return parseNumber(value) instanceof BigDecimal number && !NumberUtils.exceedsDigitLimit(number)
                ? List.of(text, number.stripTrailingZeros().toPlainString())
                : List.of(text);
    }

    /** Finds all rows with the value in the column. Missing and empty values match nothing, and nothing matches empty cells. */
    @Nonnull
    private List<CodeListItemEntity> findItems(@Nonnull CodeListEntity codeList, int index, @Nullable Object value) throws NoCodeException {
        var searched = value instanceof String text ? text.trim() : value;
        if (searched == null || "".equals(searched)) {
            return List.of();
        }

        return listItems(codeList)
                .stream()
                .filter(item -> !cellAt(item, index).isBlank() && isEqualToReference(searched, cellAt(item, index)))
                .toList();
    }

    @Nonnull
    private static Map<String, String> toRow(@Nonnull CodeListEntity codeList, @Nonnull CodeListItemEntity item) {
        var row = new LinkedHashMap<String, String>();
        for (var mapping : codeList.getColumnMappings()) {
            if (mapping.index() != null) {
                row.put(mapping.key(), cellAt(item, mapping.index()));
            }
        }
        return row;
    }

    /** Cells are trimmed like the options of input elements, so a selected option is found in its code list. */
    @Nonnull
    private static String cellAt(@Nonnull CodeListItemEntity item, int index) {
        return item.cellAt(index).trim();
    }
}
