package de.aivot.prosuna.backend.elements.dtos;

import de.aivot.prosuna.backend.elements.models.DerivedRuntimeElementData;
import de.aivot.prosuna.backend.elements.models.ElementDerivationLogItem;
import de.aivot.prosuna.backend.elements.services.ElementDerivationLogger;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import java.util.List;

public class ElementDerivationResponse {
    private DerivedRuntimeElementData elementData;
    private List<ElementDerivationLogItem> logItems;

    @Nonnull
    public static ElementDerivationResponse forCustomer(@Nonnull DerivedRuntimeElementData elementData) {
        return new ElementDerivationResponse()
                .setElementData(elementData)
                .setLogItems(List.of());
    }

    @Nonnull
    public static ElementDerivationResponse forEditor(@Nonnull DerivedRuntimeElementData elementData,
                                                      @Nonnull ElementDerivationLogger logger) {
        return new ElementDerivationResponse()
                .setElementData(elementData)
                .setLogItems(logger.getLogItems());
    }

    public static void requireValidCustomerForm(@Nonnull DerivedRuntimeElementData elementData) throws ResponseException {
        requireValidCustomerForm(elementData, null);
    }

    public static void requireValidCustomerForm(@Nonnull DerivedRuntimeElementData elementData,
                                                @Nullable String validationMessage) throws ResponseException {
        if (!elementData.hasAnyError()) {
            return;
        }
        if (elementData.hasDerivationFailure()) {
            throw ResponseException.badRequest(
                    "Bei der Berechnung des Formulars ist ein Fehler aufgetreten. Bitte wenden Sie sich an die verantwortliche Stelle.",
                    elementData
            );
        }
        throw validationMessage == null
                ? ResponseException.badRequest(elementData)
                : ResponseException.badRequest(validationMessage, elementData);
    }

    public DerivedRuntimeElementData getElementData() {
        return elementData;
    }

    public ElementDerivationResponse setElementData(DerivedRuntimeElementData elementData) {
        this.elementData = elementData;
        return this;
    }

    public List<ElementDerivationLogItem> getLogItems() {
        return logItems;
    }

    public ElementDerivationResponse setLogItems(List<ElementDerivationLogItem> logItems) {
        this.logItems = logItems;
        return this;
    }
}
