package de.aivot.prosuna.backend.elements.models.elements.layout;

import de.aivot.prosuna.backend.core.services.JsonMapperFactory;
import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.elements.BaseFormElement;
import de.aivot.prosuna.backend.elements.models.elements.BaseInputElement;
import de.aivot.prosuna.backend.elements.models.elements.LayoutElement;
import de.aivot.prosuna.backend.enums.ConditionOperator;
import de.aivot.prosuna.backend.enums.ElementType;
import de.aivot.prosuna.backend.exceptions.RequiredValidationException;
import de.aivot.prosuna.backend.exceptions.ValidationException;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.util.*;

public class ReplicatingContainerLayoutElement extends BaseInputElement<List<ReplicatingContainerLayoutElementValue>> implements LayoutElement<BaseFormElement> {
    @Nullable
    private Integer minimumRequiredSets;

    @Nullable
    private Integer maximumSets;

    @Nullable
    private String headlineTemplate;

    @Nullable
    private String addLabel;

    @Nullable
    private String removeLabel;

    /**
     * Allows reordering the rows. Elements stored before this option existed have no value and stay unsortable.
     */
    @Nullable
    private Boolean sortable;

    @Nonnull
    private List<BaseFormElement> children = new LinkedList<>();

    public ReplicatingContainerLayoutElement() {
        super(ElementType.ReplicatingContainerLayout);
    }

    @Nonnull
    @Override
    public Map<String, List<String>> validateConfiguration() {
        var errors = super.validateConfiguration();
        addMinimumExceedsMaximumError(errors, "minimumRequiredSets", minimumRequiredSets, "maximumSets", maximumSets,
                "Sie fordern mehr Datensätze, als Sie maximal zulassen.");
        return errors;
    }

    @Override
    public List<ReplicatingContainerLayoutElementValue> formatValue(@Nullable Object value) {
        return _formatValue(value);
    }

    public static List<ReplicatingContainerLayoutElementValue> _formatValue(@Nullable Object value) {
        if (value == null) {
            return null;
        }

        JsonMapper om = JsonMapperFactory.
                getInstance();

        List<ReplicatingContainerLayoutElementValue> res = new LinkedList<>();

        if (value instanceof Collection<?> cValue) {
            for (Object itemObj : cValue) {
                res.add(formatItemValue(om, itemObj));
            }
        }

        return res.isEmpty() ? null : res;
    }

    /**
     * The known rows with the contents that the input has for them. Rows that only the input has are left out, and rows
     * that it lacks keep their known contents.
     */
    @Nonnull
    public static List<ReplicatingContainerLayoutElementValue> keepKnownRows(@Nullable Object knownRows, @Nullable Object inputRows) {
        var known = _formatValue(knownRows);
        var input = Objects.requireNonNullElse(_formatValue(inputRows), List.<ReplicatingContainerLayoutElementValue>of());
        return known == null ? List.of() : known.stream()
                .map(row -> input.stream()
                        .filter(candidate -> row.getId() != null && row.getId().equals(candidate.getId()))
                        .findFirst()
                        .orElse(row))
                .toList();
    }

    private static ReplicatingContainerLayoutElementValue formatItemValue(@Nonnull JsonMapper om, @Nullable Object itemObj) {
        if (itemObj == null) {
            return new ReplicatingContainerLayoutElementValue();
        }

        if (itemObj instanceof ReplicatingContainerLayoutElementValue itemValue) {
            return itemValue;
        }

        if (itemObj instanceof Map<?, ?> itemMap && !isRowWrapperMap(itemMap)) {
            var values = om.convertValue(itemMap, AuthoredElementValues.class);
            return new ReplicatingContainerLayoutElementValue().setValues(values);
        }

        return om.convertValue(itemObj, ReplicatingContainerLayoutElementValue.class);
    }

    private static boolean isRowWrapperMap(@Nonnull Map<?, ?> itemMap) {
        return itemMap.containsKey("values") || (itemMap.size() == 1 && itemMap.containsKey("id"));
    }

    @Override
    public void performValidation(List<ReplicatingContainerLayoutElementValue> value) throws ValidationException {
        if (value == null || value.isEmpty()) {
            if (Boolean.TRUE.equals(getRequired())) {
                throw new RequiredValidationException(this);
            }
        } else {
            // Once rows exist, the configured minimum applies to both optional and required collections.
            var minSets = Math.max(minimumRequiredSets != null ? minimumRequiredSets : 0, Boolean.TRUE.equals(getRequired()) ? 1 : 0);
            if (value.size() < minSets) {
                throw new ValidationException(this, "Es " + pluralize(minSets, "muss", "müssen") + " mindestens " + minSets + " " + pluralize(minSets, "Datensatz", "Datensätze") + " hinzugefügt werden.");
            }

            var hasMaximum = maximumSets != null && maximumSets > 0;
            if (hasMaximum && value.size() > maximumSets) {
                throw new ValidationException(this, "Es " + pluralize(maximumSets, "darf", "dürfen") + " maximal " + maximumSets + " " + pluralize(maximumSets, "Datensatz", "Datensätze") + " hinzugefügt werden.");
            }
        }
    }

    @Nonnull
    private String pluralize(int count, @Nonnull String singular, @Nonnull String plural) {
        return count == 1 ? singular : plural;
    }

    @Nonnull
    @Override
    public Boolean evaluate(ConditionOperator operator, Object referencedValue, Object comparedValue) {
        // Conditions only inspect row counts. Reformatting effective rows would treat plain cells as authored wrappers.
        Collection<?> listVal = referencedValue instanceof Collection<?> rows ? rows : null;
        int listValInt = listVal != null ? listVal.size() : 0;

        var comparedValueInt = switch (comparedValue) {
            case Integer i -> i;
            case String s -> {
                try {
                    yield Integer.parseInt(s);
                } catch (NumberFormatException ignored) {
                    yield 0;
                }
            }
            case BigDecimal bigDecimal -> bigDecimal.intValue();
            case Double v -> v.intValue();
            case Long l -> l.intValue();
            case Float v -> v.intValue();
            case Collection<?> c -> c.size();
            case null, default -> 0;
        };

        return switch (operator) {
            case Empty -> listVal == null || listVal.isEmpty();
            case NotEmpty -> listVal != null && !listVal.isEmpty();

            case ReplicatingListLengthEquals -> listValInt == comparedValueInt;
            case ReplicatingListLengthNotEquals -> listValInt != comparedValueInt;

            case ReplicatingListLengthLessThan -> listValInt < comparedValueInt;
            case ReplicatingListLengthLessThanOrEqual -> listValInt <= comparedValueInt;
            case ReplicatingListLengthGreaterThan -> listValInt > comparedValueInt;
            case ReplicatingListLengthGreaterThanOrEqual -> listValInt >= comparedValueInt;

            default -> false;
        };
    }

    public String getResolvedHeadline(@Nullable Integer index) {
        if (index == null || index < 0) {
            return "";
        }

        if (headlineTemplate == null) {
            return index.toString();
        }

        return headlineTemplate
                .replaceAll("#", "" + (index + 1));
    }

    // region Hash & Equals

    @Override
    public boolean equals(Object o) {
        if (o == null || getClass() != o.getClass()) return false;
        if (!super.equals(o)) return false;

        ReplicatingContainerLayoutElement that = (ReplicatingContainerLayoutElement) o;
        return Objects.equals(minimumRequiredSets, that.minimumRequiredSets) && Objects.equals(maximumSets, that.maximumSets) && Objects.equals(headlineTemplate, that.headlineTemplate) && Objects.equals(addLabel, that.addLabel) && Objects.equals(removeLabel, that.removeLabel) && Objects.equals(sortable, that.sortable) && Objects.equals(children, that.children);
    }

    @Override
    public int hashCode() {
        int result = super.hashCode();
        result = 31 * result + Objects.hashCode(minimumRequiredSets);
        result = 31 * result + Objects.hashCode(maximumSets);
        result = 31 * result + Objects.hashCode(headlineTemplate);
        result = 31 * result + Objects.hashCode(addLabel);
        result = 31 * result + Objects.hashCode(removeLabel);
        result = 31 * result + Objects.hashCode(sortable);
        result = 31 * result + Objects.hashCode(children);
        return result;
    }

    // endregion

    // region Getters & Setters

    @Nullable
    public Integer getMinimumRequiredSets() {
        return minimumRequiredSets;
    }

    public ReplicatingContainerLayoutElement setMinimumRequiredSets(@Nullable Integer minimumRequiredSets) {
        this.minimumRequiredSets = minimumRequiredSets;
        return this;
    }

    @Nullable
    public Integer getMaximumSets() {
        return maximumSets;
    }

    public ReplicatingContainerLayoutElement setMaximumSets(@Nullable Integer maximumSets) {
        this.maximumSets = maximumSets;
        return this;
    }

    @Nullable
    public String getHeadlineTemplate() {
        return headlineTemplate;
    }

    public ReplicatingContainerLayoutElement setHeadlineTemplate(@Nullable String headlineTemplate) {
        this.headlineTemplate = headlineTemplate;
        return this;
    }

    @Nullable
    public String getAddLabel() {
        return addLabel;
    }

    public ReplicatingContainerLayoutElement setAddLabel(@Nullable String addLabel) {
        this.addLabel = addLabel;
        return this;
    }

    @Nullable
    public String getRemoveLabel() {
        return removeLabel;
    }

    public ReplicatingContainerLayoutElement setRemoveLabel(@Nullable String removeLabel) {
        this.removeLabel = removeLabel;
        return this;
    }

    @Nullable
    public Boolean getSortable() {
        return sortable;
    }

    public ReplicatingContainerLayoutElement setSortable(@Nullable Boolean sortable) {
        this.sortable = sortable;
        return this;
    }

    @Override
    @Nonnull
    public List<BaseFormElement> getChildren() {
        if (children == null) {
            children = new LinkedList<>();
        }
        return children;
    }

    /**
     * The elements in the row with this ID. All rows of a definition have the same ones, but the runtime inputs of a list
     * can differ from row to row, see {@code ElementStreamUtils#collectRuntimeInputs}. For an unknown row, these are the
     * elements of all rows.
     */
    @Nonnull
    public List<BaseFormElement> getRowChildren(@Nullable String rowId) {
        return getChildren();
    }

    /**
     * The elements whose values the rows can write, without those that the runtime inputs of a list only contain for
     * finding values.
     */
    @Nonnull
    public List<BaseFormElement> writableChildren() {
        return getChildren();
    }

    /** The elements that all rows have in common before a dynamic structure inside a row changes them. */
    @Nonnull
    public List<BaseFormElement> definedChildren() {
        return getChildren();
    }

    @Nonnull
    @Override
    public ReplicatingContainerLayoutElement setChildren(@Nullable List<BaseFormElement> children) {
        if (children == null) {
            children = new LinkedList<>();
        }
        this.children = children;
        return this;
    }

    // endregion
}
