package de.aivot.prosuna.backend.elements.utils;

import de.aivot.prosuna.backend.core.services.JsonMapperFactory;
import de.aivot.prosuna.backend.elements.models.elements.form.input.TableInputElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.ReplicatingContainerLayoutElementValue;
import de.aivot.prosuna.backend.elements.models.input.LiteralAuthoredInputValue;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

/** Finds out whether people see the same in two element values. */
public final class ComparableElementValue {
    private ComparableElementValue() {
    }

    /**
     * Treats values alike that people cannot tell apart, such as a missing and an empty text. Forms send one or the
     * other depending on whether a field was touched.
     *
     * @return plain JSON values that equal each other if people see the same, also between authored and effective values
     */
    @Nullable
    public static Object of(@Nullable Object value) {
        return switch (value) {
            case null -> null;
            case LiteralAuthoredInputValue literal -> of(literal.value());
            // The ID of a row is technical and can change with every form.
            case ReplicatingContainerLayoutElementValue row -> of(row.getValues());
            case Boolean bool -> bool ? true : null;
            // Computed numbers can be infinite or no number at all, which has no decimal form.
            case Number number when !Double.isFinite(number.doubleValue()) -> number.toString();
            case Number number -> new BigDecimal(number.toString()).stripTrailingZeros();
            case String string -> string.isBlank() ? null : string.trim();
            case List<?> list -> list.isEmpty() ? null : list.stream().map(ComparableElementValue::of).collect(Collectors.toCollection(ArrayList::new));
            case Map<?, ?> map -> {
                if (map.size() == 2 && map.containsKey("id") && map.containsKey("values")) {
                    yield of(map.get("values"));
                }
                var comparable = new TreeMap<String, Object>();
                map.forEach((key, entry) -> {
                    var comparableEntry = of(entry);
                    // The record of a table row is technical as well.
                    if (comparableEntry != null && !TableInputElement.RECORD_KEY.equals(key)) {
                        comparable.put(String.valueOf(key), comparableEntry);
                    }
                });
                yield comparable.isEmpty() ? null : comparable;
            }
            default -> {
                var json = JsonMapperFactory.getInstance().convertValue(value, Object.class);
                // Binary data stay as they are.
                yield value.getClass().isInstance(json) ? json : of(json);
            }
        };
    }

    /** The {@link #of comparable value} as a text, for example to derive an ID from the contents of a row. */
    @Nonnull
    public static String toJson(@Nullable Object value) {
        return JsonMapperFactory.getInstance().writeValueAsString(of(value));
    }
}
