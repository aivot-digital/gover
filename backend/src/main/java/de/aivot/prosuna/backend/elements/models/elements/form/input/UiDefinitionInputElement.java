package de.aivot.prosuna.backend.elements.models.elements.form.input;

import de.aivot.prosuna.backend.core.services.JsonMapperFactory;
import de.aivot.prosuna.backend.elements.enums.ElementDisplayContext;
import de.aivot.prosuna.backend.elements.models.ElementConfigurationErrors;
import de.aivot.prosuna.backend.elements.models.elements.BaseElement;
import de.aivot.prosuna.backend.elements.models.elements.BaseInputElement;
import de.aivot.prosuna.backend.elements.models.elements.LayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.PrintableElement;
import de.aivot.prosuna.backend.enums.ConditionOperator;
import de.aivot.prosuna.backend.enums.ElementType;
import de.aivot.prosuna.backend.exceptions.RequiredValidationException;
import de.aivot.prosuna.backend.exceptions.ValidationException;
import jakarta.annotation.Nullable;

import java.util.Map;
import java.util.Objects;

public class UiDefinitionInputElement extends BaseInputElement<BaseElement> implements PrintableElement<BaseElement> {
    @Nullable
    private ElementType elementType;

    @Nullable
    private ElementDisplayContext displayContext;

    @Nullable
    private Boolean openExternalEditor;

    public UiDefinitionInputElement() {
        super(ElementType.UiDefinitionInput);
    }

    @Override
    public BaseElement formatValue(Object value) {
        if (value == null) {
            return null;
        }

        return JsonMapperFactory
                .getInstance()
                .convertValue(value, BaseElement.class);
    }

    @Override
    public void performValidation(BaseElement value) throws ValidationException {
        if (value == null) {
            if (Boolean.TRUE.equals(getRequired())) {
                throw new RequiredValidationException(this);
            }
            return;
        }

        if (elementType != null && value.getType() != elementType) {
            throw new ValidationException(this, "Die UI-Definition muss vom Typ " + elementType.name() + " sein.");
        }
    }

    @Override
    public void validateAuthoring(@Nullable Object rawValue) throws ValidationException {
        // A second conversion would lose validation details about the original section order.
        var value = rawValue instanceof BaseElement element ? element : formatValue(rawValue);
        if (value == null) {
            return;
        }

        var configurationErrors = ElementConfigurationErrors.of(value);
        if (configurationErrors.isEmpty()) {
            return;
        }

        var messages = configurationErrors.describe(value);
        // Keep the error tree for the element editor and add readable summaries for field and node error lists.
        throw new ValidationException(
                this,
                String.join(" ", messages),
                Map.of(
                        "configurationErrors", configurationErrors,
                        "messages", messages
                )
        );
    }

    @Override
    public String toDisplayValue(@Nullable BaseElement value) {
        if (!isFilled(value)) {
            return "Keine Angabe";
        }

        return countElements(value) + " Elemente enthalten";
    }

    @Override
    public Boolean evaluate(ConditionOperator operator, Object referencedValue, Object comparedValue) {
        var value = formatValue(referencedValue);
        var isEmpty = !isFilled(value);

        return switch (operator) {
            case Empty -> isEmpty;
            case NotEmpty -> !isEmpty;
            default -> false;
        };
    }

    private boolean isFilled(@Nullable BaseElement value) {
        return value != null;
    }

    private int countElements(@Nullable BaseElement element) {
        if (element == null) {
            return 0;
        }

        if (element instanceof LayoutElement<?> layoutElement && layoutElement.getChildren() != null) {
            var total = 1;
            for (var child : layoutElement.getChildren()) {
                total += countElements(child);
            }
            return total;
        }

        return 1;
    }

    // region Hash & Equals

    @Override
    public boolean equals(Object o) {
        if (o == null || getClass() != o.getClass()) return false;
        if (!super.equals(o)) return false;
        UiDefinitionInputElement that = (UiDefinitionInputElement) o;
        return elementType == that.elementType && displayContext == that.displayContext && Objects.equals(openExternalEditor, that.openExternalEditor);
    }

    @Override
    public int hashCode() {
        return Objects.hash(super.hashCode(), elementType, displayContext, openExternalEditor);
    }

    // endregion

    // region Getters & Setters

    @Nullable
    public ElementType getElementType() {
        return elementType;
    }

    public UiDefinitionInputElement setElementType(@Nullable ElementType elementType) {
        this.elementType = elementType;
        return this;
    }

    @Nullable
    public ElementDisplayContext getDisplayContext() {
        return displayContext;
    }

    public UiDefinitionInputElement setDisplayContext(@Nullable ElementDisplayContext displayContext) {
        this.displayContext = displayContext;
        return this;
    }

    @Nullable
    public Boolean getOpenExternalEditor() {
        return openExternalEditor;
    }

    public UiDefinitionInputElement setOpenExternalEditor(@Nullable Boolean openExternalEditor) {
        this.openExternalEditor = openExternalEditor;
        return this;
    }

    // endregion
}
