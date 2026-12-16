package de.aivot.prosuna.backend.elements.models;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import java.util.LinkedList;
import java.util.List;
import java.util.Objects;
import java.util.Set;

public class ElementDerivationOptions {
    public static final String ALL_ELEMENTS = "ALL";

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
     * Elements whose inputs cannot be edited at the moment, although their definition allows it, including everything
     * inside them. They take their values from {@link #trustedAuthoredValues} and are displayed as disabled. Set only
     * on the server.
     */
    @JsonIgnore
    @Nonnull
    private Set<String> lockedElementIds = Set.of();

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

        copy.ignoreAuthoredValuesOfNonEditableInputs = ignoreAuthoredValuesOfNonEditableInputs;
        copy.trustedAuthoredValues = trustedAuthoredValues;
        copy.lockedElementIds = containsLocked(parentId) ? Set.of(ALL_ELEMENTS) : lockedElementIds;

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
    @Nonnull
    public Set<String> getLockedElementIds() {
        return lockedElementIds;
    }

    @JsonIgnore
    public ElementDerivationOptions setLockedElementIds(@Nonnull Set<String> lockedElementIds) {
        this.lockedElementIds = lockedElementIds;
        return this;
    }
}
