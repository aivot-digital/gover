package de.aivot.prosuna.backend.elements.models.elements.form.input;

import de.aivot.prosuna.backend.elements.models.elements.BaseInputElement;
import de.aivot.prosuna.backend.elements.models.elements.PrintableElement;
import de.aivot.prosuna.backend.enums.ConditionOperator;
import de.aivot.prosuna.backend.enums.ElementType;
import de.aivot.prosuna.backend.exceptions.ValidationException;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import java.util.Objects;
import java.util.regex.Pattern;

/** Store only the catalog key so labels and artwork can change independently of saved selections. */
public class IconSelectInputElement extends BaseInputElement<String> implements PrintableElement<String> {
    private static final Pattern ICON_ID = Pattern.compile("[a-zA-Z][a-zA-Z0-9_-]{0,63}");

    public IconSelectInputElement() {
        super(ElementType.IconSelectInput);
    }

    @Override
    @Nullable
    public String formatValue(@Nullable Object value) {
        return value instanceof String id && !id.isBlank() ? id.strip() : null;
    }

    @Override
    public void performValidation(@Nullable String value) throws ValidationException {
        // A stored key must remain replaceable even if a newer frontend no longer offers the icon.
        if (value != null && !ICON_ID.matcher(value).matches()) {
            throw new ValidationException(this, "Wählen Sie ein gültiges Symbol aus.");
        }
    }

    @Override
    @Nonnull
    public String toDisplayValue(@Nullable String value) {
        return value == null || value.isBlank() ? "Keine Angabe" : value;
    }

    @Override
    @Nonnull
    public Boolean evaluate(@Nonnull ConditionOperator operator, @Nullable Object referencedValue, @Nullable Object comparedValue) {
        var value = formatValue(referencedValue);
        return switch (operator) {
            case Equals -> Objects.equals(value, formatValue(comparedValue));
            case NotEquals -> !Objects.equals(value, formatValue(comparedValue));
            case Empty -> value == null;
            case NotEmpty -> value != null;
            default -> false;
        };
    }
}
