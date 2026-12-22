package de.aivot.prosuna.backend.elements.models.elements.form.input;

import com.fasterxml.jackson.annotation.JsonIgnore;
import de.aivot.prosuna.backend.elements.models.elements.BaseInputElement;
import de.aivot.prosuna.backend.elements.models.elements.DynamicTextElement;
import de.aivot.prosuna.backend.elements.models.elements.PrintableElement;
import de.aivot.prosuna.backend.elements.models.input.DynamicTextPolicy;
import de.aivot.prosuna.backend.enums.ConditionOperator;
import de.aivot.prosuna.backend.elements.enums.OptionsSourceType;
import de.aivot.prosuna.backend.enums.ElementType;
import de.aivot.prosuna.backend.exceptions.ValidationException;
import de.aivot.prosuna.backend.utils.StringUtils;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import java.time.LocalDate;
import java.time.Year;
import java.time.YearMonth;
import java.time.ZonedDateTime;
import java.time.temporal.TemporalAccessor;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

public class TextInputElement extends BaseInputElement<String> implements PrintableElement<String>, DynamicTextElement {
    public static final String COPY_VALUE_TEMPLATE_PLACEHOLDER = "{value}";

    @Nullable
    private DynamicTextPolicy dynamicTextPolicy;

    // Only the backend definition can allow a required expression to yield empty text.
    @JsonIgnore
    private boolean allowEmptyResolvedValue;

    @Nullable
    private String placeholder;

    @Nullable
    private String autocomplete;

    @Nullable
    private Boolean isMultiline;

    @Nullable
    private Integer maxCharacters;

    @Nullable
    private Integer minCharacters;

    @Nullable
    private String prefix;

    @Nullable
    private Boolean copyable;

    @Nullable
    private String copyValueTemplate;

    @Nullable
    private List<String> suggestions;

    @Nullable
    private OptionsSourceType optionsSource;

    @Nullable
    private String codeListKey;

    // Key of the code list column whose cells are suggested; the text itself is stored.
    @Nullable
    private String codeListLabelColumnKey;

    public TextInputElement() {
        super(ElementType.Text);
    }

    @Override
    public String formatValue(Object value) {
        return switch (value) {
            case null -> null;
            case String sValue -> sValue;
            case Number nValue -> NumberInputElement
                    .formatGermanNumber(nValue);
            case LocalDate dateValue -> formatDateValue(dateValue);
            case YearMonth dateValue -> formatDateValue(dateValue);
            case Year dateValue -> formatDateValue(dateValue);
            case ZonedDateTime dateValue -> formatDateValue(DateInputElement._formatValue(dateValue));
            default -> null;
        };
    }

    @Nonnull
    private static String formatDateValue(@Nonnull TemporalAccessor value) {
        return new DateInputElement().toDisplayValue(value);
    }

    @Override
    public void performValidation(String value) throws ValidationException {
        if (maxCharacters != null && maxCharacters > 0 && value.length() > maxCharacters) {
            throw new ValidationException(this, "Zu viele Zeichen. Maximal " + maxCharacters + " Zeichen erlaubt.");
        }

        if (minCharacters != null && minCharacters > 0 && value.length() < minCharacters) {
            throw new ValidationException(this, "Zu wenige Zeichen. Mindestens " + minCharacters + " Zeichen erforderlich.");
        }
    }

    @Nonnull
    @Override
    public Map<String, List<String>> validateConfiguration() {
        var errors = super.validateConfiguration();
        addMinimumExceedsMaximumError(errors, "minCharacters", minCharacters, "maxCharacters", maxCharacters,
                "Sie fordern mehr Zeichen, als Sie maximal zulassen.");
        // Like the editor, suggestions only apply to single-line fields without a dynamic text policy.
        if (!Boolean.TRUE.equals(isMultiline) && dynamicTextPolicy == null
                && optionsSource == OptionsSourceType.CodeList && StringUtils.isNullOrEmpty(codeListKey)) {
            addConfigurationError(errors, "codeListKey", "Wählen Sie eine Codeliste aus.");
        }
        return errors;
    }

    @Nonnull
    public String toDisplayValue(@Nullable String value) {
        return value != null ? value : "Keine Angabe";
    }

    @Nonnull
    @Override
    public Boolean evaluate(ConditionOperator operator, Object referencedValue, Object comparedValue) {
        if (referencedValue == null) {
            return switch (operator) {
                case Equals -> comparedValue == null;
                case NotEquals -> comparedValue != null;
                case Empty -> true;
                default -> false;
            };
        }

        if (operator == ConditionOperator.NotEmpty) {
            return true;
        }

        if (referencedValue instanceof String valA && comparedValue instanceof String valB) {
            return switch (operator) {
                case Equals -> valA.equals(valB);
                case NotEquals -> !valA.equals(valB);

                case EqualsIgnoreCase -> valA.equalsIgnoreCase(valB);
                case NotEqualsIgnoreCase -> !valA.equalsIgnoreCase(valB);

                case Includes -> valA.contains(valB);
                case NotIncludes -> !valA.contains(valB);

                case StartsWith -> valA.startsWith(valB);
                case NotStartsWith -> !valA.startsWith(valB);

                case EndsWith -> valA.endsWith(valB);
                case NotEndsWith -> !valA.endsWith(valB);

                case MatchesPattern -> {
                    try {
                        yield valA.matches("^" + valB + "$");
                    } catch (PatternSyntaxException ex) {
                        yield false;
                    }
                }
                case NotMatchesPattern -> {
                    try {
                        yield !valA.matches("^" + valB + "$");
                    } catch (PatternSyntaxException ex) {
                        yield false;
                    }
                }

                case IncludesPattern -> {
                    try {
                        var pattern = Pattern.compile(valB);
                        var matcher = pattern.matcher(valA);
                        yield matcher.find();
                    } catch (PatternSyntaxException ex) {
                        yield false;
                    }
                }
                case NotIncludesPattern -> {
                    try {
                        var pattern = Pattern.compile(valB);
                        var matcher = pattern.matcher(valA);
                        yield !matcher.find();
                    } catch (PatternSyntaxException ex) {
                        yield false;
                    }
                }

                default -> false;
            };
        }

        return false;
    }

    // region Hash & Equals

    @Override
    public boolean equals(Object object) {
        if (object == null || getClass() != object.getClass()) return false;
        if (!super.equals(object)) return false;

        TextInputElement textField = (TextInputElement) object;
        return Objects.equals(placeholder, textField.placeholder)
                && Objects.equals(autocomplete, textField.autocomplete)
                && Objects.equals(isMultiline, textField.isMultiline)
                && Objects.equals(maxCharacters, textField.maxCharacters)
                && Objects.equals(minCharacters, textField.minCharacters)
                && Objects.equals(prefix, textField.prefix)
                && Objects.equals(copyable, textField.copyable)
                && Objects.equals(copyValueTemplate, textField.copyValueTemplate)
                && optionsSource == textField.optionsSource
                && Objects.equals(codeListKey, textField.codeListKey)
                && Objects.equals(codeListLabelColumnKey, textField.codeListLabelColumnKey)
                && Objects.equals(suggestions, textField.suggestions)
                && Objects.equals(dynamicTextPolicy, textField.dynamicTextPolicy)
                && allowEmptyResolvedValue == textField.allowEmptyResolvedValue;
    }

    @Override
    public int hashCode() {
        int result = super.hashCode();
        result = 31 * result + Objects.hashCode(placeholder);
        result = 31 * result + Objects.hashCode(autocomplete);
        result = 31 * result + Objects.hashCode(isMultiline);
        result = 31 * result + Objects.hashCode(maxCharacters);
        result = 31 * result + Objects.hashCode(minCharacters);
        result = 31 * result + Objects.hashCode(prefix);
        result = 31 * result + Objects.hashCode(copyable);
        result = 31 * result + Objects.hashCode(copyValueTemplate);
        result = 31 * result + Objects.hashCode(suggestions);
        result = 31 * result + Objects.hashCode(optionsSource);
        result = 31 * result + Objects.hashCode(codeListKey);
        result = 31 * result + Objects.hashCode(codeListLabelColumnKey);
        result = 31 * result + Objects.hashCode(dynamicTextPolicy);
        result = 31 * result + Boolean.hashCode(allowEmptyResolvedValue);
        return result;
    }


    // endregion

    // region Getters & Setters

    @Override
    @Nullable
    public DynamicTextPolicy getDynamicTextPolicy() {
        return dynamicTextPolicy;
    }

    @Override
    @Nonnull
    public TextInputElement setDynamicTextPolicy(@Nullable DynamicTextPolicy dynamicTextPolicy) {
        this.dynamicTextPolicy = dynamicTextPolicy;
        return this;
    }

    public boolean allowsEmptyResolvedValue() {
        return allowEmptyResolvedValue;
    }

    @Nonnull
    public TextInputElement setAllowEmptyResolvedValue(boolean allowEmptyResolvedValue) {
        this.allowEmptyResolvedValue = allowEmptyResolvedValue;
        return this;
    }

    @Nullable
    public String getPlaceholder() {
        return placeholder;
    }

    public TextInputElement setPlaceholder(@Nullable String placeholder) {
        this.placeholder = placeholder;
        return this;
    }

    @Nullable
    public String getAutocomplete() {
        return autocomplete;
    }

    public TextInputElement setAutocomplete(@Nullable String autocomplete) {
        this.autocomplete = autocomplete;
        return this;
    }

    @Nullable
    public Boolean getIsMultiline() {
        return isMultiline;
    }

    public TextInputElement setIsMultiline(@Nullable Boolean multiline) {
        isMultiline = multiline;
        return this;
    }

    @Nullable
    public Integer getMaxCharacters() {
        return maxCharacters;
    }

    public TextInputElement setMaxCharacters(@Nullable Integer maxCharacters) {
        this.maxCharacters = maxCharacters;
        return this;
    }

    @Nullable
    public Integer getMinCharacters() {
        return minCharacters;
    }

    public TextInputElement setMinCharacters(@Nullable Integer minCharacters) {
        this.minCharacters = minCharacters;
        return this;
    }

    @Nullable
    public List<String> getSuggestions() {
        return suggestions;
    }

    public TextInputElement setSuggestions(@Nullable List<String> suggestions) {
        this.suggestions = suggestions;
        return this;
    }

    @Nullable
    public String getPrefix() {
        return prefix;
    }

    public TextInputElement setPrefix(@Nullable String prefix) {
        this.prefix = prefix;
        return this;
    }

    @Nullable
    public Boolean getCopyable() {
        return copyable;
    }

    public TextInputElement setCopyable(@Nullable Boolean copyable) {
        this.copyable = copyable;
        return this;
    }

    @Nullable
    public String getCopyValueTemplate() {
        return copyValueTemplate;
    }

    public TextInputElement setCopyValueTemplate(@Nullable String copyValueTemplate) {
        this.copyValueTemplate = copyValueTemplate;
        return this;
    }

    @Nullable
    public OptionsSourceType getOptionsSource() {
        return optionsSource;
    }

    @Nonnull
    public TextInputElement setOptionsSource(@Nullable OptionsSourceType optionsSource) {
        this.optionsSource = optionsSource;
        return this;
    }

    @Nullable
    public String getCodeListKey() {
        return codeListKey;
    }

    @Nonnull
    public TextInputElement setCodeListKey(@Nullable String codeListKey) {
        this.codeListKey = codeListKey;
        return this;
    }

    @Nullable
    public String getCodeListLabelColumnKey() {
        return codeListLabelColumnKey;
    }

    @Nonnull
    public TextInputElement setCodeListLabelColumnKey(@Nullable String codeListLabelColumnKey) {
        this.codeListLabelColumnKey = codeListLabelColumnKey;
        return this;
    }

    // endregion
}
