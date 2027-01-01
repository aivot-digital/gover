package de.aivot.prosuna.backend.elements.models.elements.form.input;

import de.aivot.prosuna.backend.elements.models.elements.BaseInputElement;
import de.aivot.prosuna.backend.elements.models.elements.PrintableElement;
import de.aivot.prosuna.backend.enums.ElementType;
import de.aivot.prosuna.backend.enums.TableColumnDataType;
import de.aivot.prosuna.backend.exceptions.RequiredValidationException;
import de.aivot.prosuna.backend.exceptions.ValidationException;
import de.aivot.prosuna.backend.utils.NumberUtils;
import de.aivot.prosuna.backend.utils.StringUtils;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import java.math.BigDecimal;
import java.util.*;
import java.util.stream.Collectors;

public class TableInputElement extends BaseInputElement<List<Map<String, Object>>> implements PrintableElement<List<Map<String, Object>>> {
    /**
     * Names the record that a row shows, as a JSON pointer into the process data, for example {@code /people/0}. Rows have
     * no other identity. Neither people nor the process data see this entry of a row.
     */
    public static final String RECORD_KEY = "$record";

    @Nullable
    private List<TableInputElementColumn> fields;

    @Nullable
    private Integer maximumRows;

    @Nullable
    private Integer minimumRequiredRows;

    public TableInputElement() {
        super(ElementType.Table);
    }

    @Override
    public List<Map<String, Object>> formatValue(Object value) {
        if (fields == null) {
            throw new IllegalStateException("Für die Tabelle wurden keine Spalten konfiguriert.");
        }

        List<Map<String, Object>> res = new LinkedList<>();

        if (value instanceof Collection<?> cValue) {
            for (Object o : cValue) {
                if (o instanceof Map<?, ?> mValue) {
                    for (var field : fields) {
                        var key = field.getKey();
                    }

                    var row = new HashMap<String, Object>();

                    for (var entry : mValue.entrySet()) {
                        if (entry.getKey() instanceof String sValue) {
                            row.put(sValue, entry.getValue());
                        }
                    }

                    res.add(row);
                }
            }
        }

        return res.isEmpty() ? null : res;
    }

    @Nonnull
    @Override
    public String toDisplayValue(@Nullable List<Map<String, Object>> value) {
        if (value == null || value.isEmpty()) {
            return "Keine Zeilen hinzugefügt";
        }

        if (fields == null || fields.isEmpty()) {
            return "Keine Spalten definiert";
        }

        return value.stream()
                .map(row -> fields.stream()
                        .map(column -> column.getLabel() + ": " + displayCell(column, row.get(column.getKey())))
                        .collect(Collectors.joining(", ")))
                .collect(Collectors.joining(" | "));
    }

    @Nonnull
    private static String displayCell(@Nonnull TableInputElementColumn column, @Nullable Object value) {
        if (value == null || value instanceof String text && text.isBlank()) {
            return "Keine Angabe";
        }
        return value instanceof Number number
                ? NumberInputElement.formatGermanNumber(number, Objects.requireNonNullElse(column.getDecimalPlaces(), NumberUtils.DEFAULT_SCALE))
                : value.toString();
    }

    @Override
    public void performValidation(@Nullable List<Map<String, Object>> value) throws ValidationException {
        if (Boolean.TRUE.equals(getRequired()) && (value == null || value.isEmpty())) {
            throw new RequiredValidationException(this);
        }

        if (value == null || value.isEmpty()) {
            return;
        }

        // Optional empty tables are handled above; a minimum must not implicitly make them required.
        if (minimumRequiredRows != null && minimumRequiredRows > 0 && value.size() < minimumRequiredRows) {
            int actualRows = value.size();
            String actualLabel = actualRows == 1 ? "Zeile" : "Zeilen";
            String minLabel = minimumRequiredRows == 1 ? "Zeile" : "Zeilen";

            throw new ValidationException(this, "Die Tabelle benötigt mindestens " + minimumRequiredRows + " " + minLabel + " (derzeit " + actualRows + " " + actualLabel + ").");
        }

        if (maximumRows != null && maximumRows > 0 && value.size() > maximumRows) {
            String maxLabel = maximumRows == 1 ? "Zeile" : "Zeilen";
            String actualLabel = value.size() == 1 ? "Zeile" : "Zeilen";

            throw new ValidationException(this, "Die Tabelle darf höchstens " + maximumRows + " " + maxLabel + " enthalten (derzeit " + value.size() + " " + actualLabel + ").");
        }

        int rowNumber = 1;
        for (Map<String, Object> row : value) {
            for (TableInputElementColumn col : fields) {
                Object val = row.get(col.getKey());

                if (val instanceof String sVal) {
                    if (StringUtils.isNullOrEmpty(sVal)) {
                        val = null;
                    }
                }

                if (!Boolean.TRUE.equals(col.getOptional())) {
                    if (val == null) {
                        var msg = String.format(
                                "In Spalte \"%s\" in Zeile %d wurde kein Wert angegeben. Diese Spalte ist jedoch eine Pflichtangabe.",
                                col.getLabel(),
                                rowNumber
                        );

                        throw new ValidationException(this, msg);
                    } else {
                        if (val instanceof String sVal && sVal.trim().isEmpty()) {
                            var msg = String.format(
                                    "In Spalte \"%s\" in Zeile %d wurde kein Wert angegeben. Diese Spalte ist jedoch eine Pflichtangabe.",
                                    col.getLabel(),
                                    rowNumber
                            );

                            throw new ValidationException(this, msg);
                        }
                    }
                }

                if (TableColumnDataType.Number == col.getDatatype()) {
                    if (val == null) {
                        // Do nothing, as null is allowed
                    } else if (val instanceof Number nValue) {
                        var dValue = BigDecimal.valueOf(nValue.doubleValue());

                        if (dValue.compareTo(NumberInputElement.AbsoluteMinValue) < 0) {
                            var msg = String.format(
                                    "Der Wert in Spalte \"%s\" in Zeile %d muss mindestens %s betragen.",
                                    col.getLabel(),
                                    rowNumber,
                                    NumberInputElement.formatGermanNumber(NumberInputElement.AbsoluteMinValue, 0)
                            );
                            throw new ValidationException(this, msg);
                        }

                        if (dValue.compareTo(NumberInputElement.AbsoluteMaxValue) > 0) {
                            var msg = String.format(
                                    "Der Wert in Spalte %s in Zeile %d darf maximal %s betragen.",
                                    col.getLabel(),
                                    rowNumber,
                                    NumberInputElement.formatGermanNumber(NumberInputElement.AbsoluteMaxValue, 0)
                            );
                            throw new ValidationException(this, msg);
                        }
                    } else {
                        throw new ValidationException(this, "Der Wert in Spalte \"" + col.getLabel() + "\" der Zeile " + rowNumber + " konnte nicht als Zahl interpretiert werden.");
                    }
                }

                if (TableColumnDataType.String == col.getDatatype()) {
                    if (val == null) {
                        // Do nothing, as null is allowed
                    } else if (!(val instanceof String)) {
                        throw new ValidationException(this, "Der Wert in Spalte \"" + col.getLabel() + "\" der Zeile " + rowNumber + " konnte nicht als Text interpretiert werden.");
                    }
                }
            }
            rowNumber++;
        }
    }

    @Nonnull
    @Override
    public Map<String, List<String>> validateConfiguration() {
        var errors = super.validateConfiguration();
        addMinimumExceedsMaximumError(errors, "minimumRequiredRows", minimumRequiredRows, "maximumRows", maximumRows,
                "Sie fordern mehr Zeilen, als Sie maximal zulassen.");
        // formatValue fails without columns, and a table without columns cannot take any input.
        if (fields == null || fields.isEmpty()) {
            addConfigurationError(errors, "fields", "Fügen Sie mindestens eine Spalte hinzu.");
        } else {
            // Row values are stored by column key, so a missing or repeated key loses data. Label rules are editor hints.
            var keys = new HashSet<String>();
            for (var index = 0; index < fields.size(); index++) {
                var column = fields.get(index);
                // Labels are the column headers. Short or repeated labels still work, so the editor only hints at them.
                if (column == null || StringUtils.isNullOrEmpty(column.getLabel())) {
                    addConfigurationError(errors, "fields." + index + ".label", "Geben Sie einen Titel für Spalte " + (index + 1) + " ein.");
                }
                var key = column == null ? null : StringUtils.toNullableTrimmedString(column.getKey());
                var property = "fields." + index + ".key";
                if (key == null) {
                    addConfigurationError(errors, property, "Geben Sie einen Schlüssel für Spalte " + (index + 1) + " ein.");
                } else if (!keys.add(key)) {
                    addConfigurationError(errors, property, "Der Schlüssel von Spalte " + (index + 1) + " wird bereits von einer anderen Spalte verwendet.");
                }
            }
        }
        return errors;
    }

    // region Hash & Equals

    @Override
    public boolean equals(Object o) {
        if (o == null || getClass() != o.getClass()) return false;
        if (!super.equals(o)) return false;

        TableInputElement that = (TableInputElement) o;
        return Objects.equals(fields, that.fields) && Objects.equals(maximumRows, that.maximumRows) && Objects.equals(minimumRequiredRows, that.minimumRequiredRows);
    }

    @Override
    public int hashCode() {
        int result = super.hashCode();
        result = 31 * result + Objects.hashCode(fields);
        result = 31 * result + Objects.hashCode(maximumRows);
        result = 31 * result + Objects.hashCode(minimumRequiredRows);
        return result;
    }

    // endregion

    // region Getters & Setters

    public List<TableInputElementColumn> getFields() {
        return fields;
    }

    public TableInputElement setFields(List<TableInputElementColumn> fields) {
        this.fields = fields;
        return this;
    }

    public Integer getMaximumRows() {
        return maximumRows;
    }

    public TableInputElement setMaximumRows(Integer maximumRows) {
        this.maximumRows = maximumRows;
        return this;
    }

    public Integer getMinimumRequiredRows() {
        return minimumRequiredRows;
    }

    public TableInputElement setMinimumRequiredRows(Integer minimumRequiredRows) {
        this.minimumRequiredRows = minimumRequiredRows;
        return this;
    }

    // endregion
}
