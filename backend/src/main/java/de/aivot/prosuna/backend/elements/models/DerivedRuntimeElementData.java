package de.aivot.prosuna.backend.elements.models;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import java.io.Serializable;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.function.Predicate;

public class DerivedRuntimeElementData implements Serializable {
    @Nonnull
    private EffectiveElementValues effectiveValues = new EffectiveElementValues();

    @Nonnull
    private ComputedElementStates elementStates = new ComputedElementStates();

    // Read once, so "today" and "now" agree across all expressions evaluated with this data.
    @Nullable
    private transient Instant evaluationInstant;

    // region Constructors

    public DerivedRuntimeElementData() {
    }

    public DerivedRuntimeElementData(@Nonnull EffectiveElementValues effectiveValues,
                                     @Nonnull ComputedElementStates elementStates) {
        this.effectiveValues = effectiveValues;
        this.elementStates = elementStates;
    }

    public static DerivedRuntimeElementData empty() {
        return new DerivedRuntimeElementData()
                .setEffectiveValues(new EffectiveElementValues())
                .setElementStates(new ComputedElementStates());
    }

    // endregion

    // region Utilities

    /** The current instant of this evaluation. The clock is read on first use only. */
    @Nonnull
    public Instant getEvaluationInstant(@Nonnull Clock clock) {
        if (evaluationInstant == null) {
            evaluationInstant = clock.instant();
        }
        return evaluationInstant;
    }

    /**
     * Put an error by its field.
     *
     * @param field  The field to set the error for.
     * @param format The error message template to set.
     * @param args   The arguments to format the error message template with.
     * @return The current derived runtime element data instance.
     */
    public DerivedRuntimeElementData putError(@Nonnull String field, @Nonnull String format, @Nonnull Object... args) {
        var message = String.format(format, args);
        return putError(field, message);
    }

    /**
     * Put an error by its field.
     *
     * @param field The field to set the error for.
     * @param error The error message to set.
     * @return The current derived runtime element data instance.
     */
    public DerivedRuntimeElementData putError(@Nonnull String field, @Nonnull String error) {
        var s = this
                .elementStates
                .computeIfAbsent(field, k -> new ComputedElementState());

        s.setError(error);

        return this;
    }

    // endregion

    // region Hash & Equals

    @Override
    public boolean equals(Object o) {
        if (o == null || getClass() != o.getClass()) return false;
        DerivedRuntimeElementData that = (DerivedRuntimeElementData) o;
        return Objects.equals(effectiveValues, that.effectiveValues) && Objects.equals(elementStates, that.elementStates);
    }

    @Override
    public int hashCode() {
        return Objects.hash(effectiveValues, elementStates);
    }

    public boolean hasAnyError() {
        return hasError(elementStates, state -> state.getError() != null);
    }

    public boolean hasDerivationFailure() {
        return hasError(elementStates, ComputedElementState::isDerivationFailed);
    }

    public boolean hasError(@Nonnull String error) {
        return hasError(elementStates, state -> error.equals(state.getError()));
    }

    private static boolean hasError(@Nonnull ComputedElementStates computedElementStates,
                                    @Nonnull Predicate<ComputedElementState> matches) {
        return computedElementStates
                .values()
                .stream()
                .anyMatch(elementState -> matches.test(elementState) || (
                        elementState.getSubStates() != null &&
                                elementState.getSubStates().stream().anyMatch(subState -> hasError(subState.getStates(), matches))
                ));
    }

    // endregion

    // region Getters & Setters

    @Nonnull
    public EffectiveElementValues getEffectiveValues() {
        return effectiveValues;
    }

    public DerivedRuntimeElementData setEffectiveValues(@Nonnull EffectiveElementValues effectiveValues) {
        this.effectiveValues = effectiveValues;
        return this;
    }

    @Nonnull
    public ComputedElementStates getElementStates() {
        return elementStates;
    }

    public DerivedRuntimeElementData setElementStates(@Nonnull ComputedElementStates elementStates) {
        this.elementStates = elementStates;
        return this;
    }

    // endregion
}
