package de.aivot.prosuna.backend.elements.models;

import com.fasterxml.jackson.annotation.JsonIgnore;
import de.aivot.prosuna.backend.elements.models.elements.BaseElement;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public class ElementDerivationOptions {
    public static final String ALL_ELEMENTS = "ALL";

    public enum ErrorContext {
        Internal,
        Customer,
        Editor
    }

    // The calling endpoint chooses the audience. A request must never opt into diagnostics.
    @JsonIgnore
    @Nonnull
    private ErrorContext errorContext = ErrorContext.Internal;

    @Nonnull
    private List<String> skipErrorsForElementIds = new LinkedList<>();
    @Nonnull
    private List<String> skipVisibilitiesForElementIds = new LinkedList<>();
    @Nonnull
    private List<String> skipOverridesForElementIds = new LinkedList<>();
    @Nonnull
    private List<String> skipValuesForElementIds = new LinkedList<>();
    /**
     * Ignores values sent for disabled and technical inputs, which customers cannot fill. Set only on the server for
     * input from customers, never from request data, so a client cannot switch it off.
     */
    @JsonIgnore
    private boolean ignoreAuthoredValuesOfNonEditableInputs = false;
    /**
     * Values from stable server sources that disabled and technical inputs take instead of the ignored values, for
     * example the process data a customer task is prefilled with. Without them, those inputs get their computed value
     * or none. Set only on the server.
     */
    @JsonIgnore
    @Nullable
    private AuthoredElementValues trustedAuthoredValues;
    /**
     * The values that the form was prefilled with from the process data. With them, the process data that expressions
     * read keep the other data of each list row with this row, like the process data that are stored on completion. Set
     * only on the server.
     */
    @JsonIgnore
    @Nullable
    private AuthoredElementValues prefilledValues;
    /**
     * Elements whose inputs cannot be edited at the moment, although their definition allows it, including everything
     * inside them. They take their values from {@link #trustedAuthoredValues} and are displayed as disabled. Set only
     * on the server.
     */
    @JsonIgnore
    @Nonnull
    private Set<String> lockedElementIds = Set.of();
    /**
     * Replicating containers whose rows cannot be added, removed or moved at the moment, although their contents can be
     * edited. They take their rows from {@link #trustedAuthoredValues} and the contents of each row from the input. Set
     * only on the server.
     */
    @JsonIgnore
    @Nonnull
    private Set<String> fixedRowContainerIds = Set.of();
    /**
     * Elements that take the place of the elements with the same ID and type, for example to show the state of a single
     * row. Their own override still applies. Set only on the server.
     */
    @JsonIgnore
    @Nonnull
    private Map<String, BaseElement> replacedElements = Map.of();
    /**
     * Options for single rows of replicating containers, by container ID and then row ID, because all rows share one
     * element definition. Row IDs come from the client: a client that changes the ID of a row gets the options of
     * another row or of none, so callers that rely on them must check the row IDs. Set only on the server.
     */
    @JsonIgnore
    @Nonnull
    private Map<String, Map<String, RowOptions>> rowOptions = Map.of();

    /**
     * Options for one row of a replicating container, in addition to those of the container.
     *
     * @param lockedElementIds     see {@link #getLockedElementIds()}
     * @param replacedElements     see {@link #getReplacedElements()}
     * @param fixedRowContainerIds see {@link #getFixedRowContainerIds()}, for the containers inside the row
     * @param rowOptions           see {@link #getRowOptions()}, for the rows of the containers inside the row
     */
    public record RowOptions(@Nonnull Set<String> lockedElementIds,
                             @Nonnull Map<String, BaseElement> replacedElements,
                             @Nonnull Set<String> fixedRowContainerIds,
                             @Nonnull Map<String, Map<String, RowOptions>> rowOptions) {
    }

    @Nonnull
    public static ElementDerivationOptions forCustomer() {
        return new ElementDerivationOptions()
                .setErrorContext(ErrorContext.Customer)
                .setIgnoreAuthoredValuesOfNonEditableInputs(true);
    }

    // region copy

    public ElementDerivationOptions copyForUseInChild(String parentId) {
        ElementDerivationOptions copy = new ElementDerivationOptions();

        if (containsSkipErrors(parentId)) {
            copy.skipErrorsForElementIds.add(ALL_ELEMENTS);
        } else {
            copy.skipErrorsForElementIds.addAll(skipErrorsForElementIds);
        }

        if (containsSkipVisibilities(parentId)) {
            copy.skipVisibilitiesForElementIds.add(ALL_ELEMENTS);
        } else {
            copy.skipVisibilitiesForElementIds.addAll(skipVisibilitiesForElementIds);
        }

        if (containsSkipOverrides(parentId)) {
            copy.skipOverridesForElementIds.add(ALL_ELEMENTS);
        } else {
            copy.skipOverridesForElementIds.addAll(skipOverridesForElementIds);
        }

        if (containsSkipValues(parentId)) {
            copy.skipValuesForElementIds.add(ALL_ELEMENTS);
        } else {
            copy.skipValuesForElementIds.addAll(skipValuesForElementIds);
        }

        copy.errorContext = errorContext;
        copy.ignoreAuthoredValuesOfNonEditableInputs = ignoreAuthoredValuesOfNonEditableInputs;
        copy.trustedAuthoredValues = trustedAuthoredValues;
        copy.prefilledValues = prefilledValues;
        copy.lockedElementIds = containsLocked(parentId) ? Set.of(ALL_ELEMENTS) : lockedElementIds;
        copy.fixedRowContainerIds = fixedRowContainerIds;
        copy.replacedElements = replacedElements;
        copy.rowOptions = rowOptions;

        return copy;
    }

    /** The options for the elements in one row of a replicating container. */
    public ElementDerivationOptions copyForUseInRow(@Nonnull String containerId, @Nullable String rowId) {
        var copy = copyForUseInChild(containerId);
        var row = rowId == null ? null : rowOptions.getOrDefault(containerId, Map.of()).get(rowId);
        // Containers in different rows share their ID, so their options only apply inside the row that they belong to.
        copy.fixedRowContainerIds = row == null ? Set.of() : row.fixedRowContainerIds();
        copy.rowOptions = row == null ? Map.of() : row.rowOptions();
        if (row != null) {
            var locked = new HashSet<>(copy.lockedElementIds);
            locked.addAll(row.lockedElementIds());
            copy.lockedElementIds = locked;
            var replaced = new HashMap<>(copy.replacedElements);
            replaced.putAll(row.replacedElements());
            copy.replacedElements = replaced;
        }
        return copy;
    }

    // endregion

    // region Helpers

    public boolean contains(@Nonnull String id) {
        return containsSkipErrors(id) ||
               containsSkipVisibilities(id) ||
               containsSkipOverrides(id) ||
               containsSkipValues(id);
    }

    public boolean containsSkipErrors(@Nonnull String id) {
        return skipErrorsForElementIds.contains(id) ||
               skipErrorsForElementIds.contains(ALL_ELEMENTS);
    }

    public boolean notContainsSkipErrors(@Nonnull String id) {
        return !containsSkipErrors(id);
    }

    public boolean containsSkipVisibilities(@Nonnull String id) {
        return skipVisibilitiesForElementIds.contains(id) ||
               skipVisibilitiesForElementIds.contains(ALL_ELEMENTS);
    }

    public boolean notContainsSkipVisibilities(@Nonnull String id) {
        return !containsSkipVisibilities(id);
    }

    public boolean containsSkipOverrides(@Nonnull String id) {
        return skipOverridesForElementIds.contains(id) ||
               skipOverridesForElementIds.contains(ALL_ELEMENTS);
    }

    public boolean notContainsSkipOverrides(@Nonnull String id) {
        return !containsSkipOverrides(id);
    }

    public boolean containsSkipValues(@Nonnull String id) {
        return skipValuesForElementIds.contains(id) ||
               skipValuesForElementIds.contains(ALL_ELEMENTS);
    }

    public boolean notContainsSkipValues(@Nonnull String id) {
        return !containsSkipValues(id);
    }

    public boolean containsLocked(@Nonnull String id) {
        return lockedElementIds.contains(id) ||
               lockedElementIds.contains(ALL_ELEMENTS);
    }

    public boolean containsFixedRows(@Nonnull String containerId) {
        return fixedRowContainerIds.contains(containerId);
    }

    @Nullable
    public BaseElement findReplacedElement(@Nonnull String id) {
        return replacedElements.get(id);
    }

    // endregion

    @Nonnull
    public List<String> getSkipErrorsForElementIds() {
        return skipErrorsForElementIds;
    }

    public ElementDerivationOptions setSkipErrorsForElementIds(@Nullable List<String> skipErrorsForElementIds) {
        this.skipErrorsForElementIds = Objects.requireNonNullElseGet(skipErrorsForElementIds, LinkedList::new);
        return this;
    }

    @Nonnull
    public List<String> getSkipVisibilitiesForElementIds() {
        return skipVisibilitiesForElementIds;
    }

    public ElementDerivationOptions setSkipVisibilitiesForElementIds(@Nullable List<String> skipVisibilitiesForElementIds) {
        this.skipVisibilitiesForElementIds = Objects.requireNonNullElseGet(skipVisibilitiesForElementIds, LinkedList::new);
        return this;
    }

    @Nonnull
    public List<String> getSkipOverridesForElementIds() {
        return skipOverridesForElementIds;
    }

    public ElementDerivationOptions setSkipOverridesForElementIds(@Nullable List<String> skipOverridesForElementIds) {
        this.skipOverridesForElementIds = Objects.requireNonNullElseGet(skipOverridesForElementIds, LinkedList::new);
        return this;
    }

    @Nonnull
    public List<String> getSkipValuesForElementIds() {
        return skipValuesForElementIds;
    }

    public ElementDerivationOptions setSkipValuesForElementIds(@Nullable List<String> skipValuesForElementIds) {
        this.skipValuesForElementIds = Objects.requireNonNullElseGet(skipValuesForElementIds, LinkedList::new);
        return this;
    }

    @JsonIgnore
    @Nonnull
    public ErrorContext getErrorContext() {
        return errorContext;
    }

    @JsonIgnore
    @Nonnull
    public ElementDerivationOptions setErrorContext(@Nonnull ErrorContext errorContext) {
        this.errorContext = errorContext;
        return this;
    }

    @JsonIgnore
    public boolean isIgnoreAuthoredValuesOfNonEditableInputs() {
        return ignoreAuthoredValuesOfNonEditableInputs;
    }

    @JsonIgnore
    public ElementDerivationOptions setIgnoreAuthoredValuesOfNonEditableInputs(boolean ignoreAuthoredValuesOfNonEditableInputs) {
        this.ignoreAuthoredValuesOfNonEditableInputs = ignoreAuthoredValuesOfNonEditableInputs;
        return this;
    }

    @JsonIgnore
    @Nullable
    public AuthoredElementValues getTrustedAuthoredValues() {
        return trustedAuthoredValues;
    }

    @JsonIgnore
    public ElementDerivationOptions setTrustedAuthoredValues(@Nullable AuthoredElementValues trustedAuthoredValues) {
        this.trustedAuthoredValues = trustedAuthoredValues;
        return this;
    }

    @JsonIgnore
    @Nullable
    public AuthoredElementValues getPrefilledValues() {
        return prefilledValues;
    }

    @JsonIgnore
    public ElementDerivationOptions setPrefilledValues(@Nullable AuthoredElementValues prefilledValues) {
        this.prefilledValues = prefilledValues;
        return this;
    }

    @JsonIgnore
    @Nonnull
    public Set<String> getLockedElementIds() {
        return lockedElementIds;
    }

    @JsonIgnore
    public ElementDerivationOptions setLockedElementIds(@Nonnull Set<String> lockedElementIds) {
        this.lockedElementIds = lockedElementIds;
        return this;
    }

    @JsonIgnore
    @Nonnull
    public Set<String> getFixedRowContainerIds() {
        return fixedRowContainerIds;
    }

    @JsonIgnore
    public ElementDerivationOptions setFixedRowContainerIds(@Nonnull Set<String> fixedRowContainerIds) {
        this.fixedRowContainerIds = fixedRowContainerIds;
        return this;
    }

    @JsonIgnore
    @Nonnull
    public Map<String, BaseElement> getReplacedElements() {
        return replacedElements;
    }

    @JsonIgnore
    public ElementDerivationOptions setReplacedElements(@Nonnull Map<String, BaseElement> replacedElements) {
        this.replacedElements = replacedElements;
        return this;
    }

    @JsonIgnore
    @Nonnull
    public Map<String, Map<String, RowOptions>> getRowOptions() {
        return rowOptions;
    }

    @JsonIgnore
    public ElementDerivationOptions setRowOptions(@Nonnull Map<String, Map<String, RowOptions>> rowOptions) {
        this.rowOptions = rowOptions;
        return this;
    }
}
