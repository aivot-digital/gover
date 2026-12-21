package de.aivot.prosuna.backend.process.workers;

import jakarta.annotation.Nonnull;

enum HandoffInvitationFailure {
    RecipientMissing("Die für die Einladung vorgesehene Identität ist im Vorgang nicht verfügbar."),
    SendingDepartmentMissing("Eine für den Versand benötigte Organisationseinheit ist nicht mehr verfügbar."),
    SignatureDepartmentMissing("Die für die E-Mail-Signatur ausgewählte Organisationseinheit ist nicht mehr verfügbar."),
    DeliveryFailed("Der Versand ist nach mehreren Versuchen fehlgeschlagen. Prüfen Sie die Empfängerangaben und die Versandkonfiguration."),
    ProcessingFailed("Beim Verarbeiten der Einladung ist ein technischer Fehler aufgetreten.");

    private final String historyMessage;

    HandoffInvitationFailure(@Nonnull String historyMessage) {
        this.historyMessage = historyMessage;
    }

    @Nonnull
    String historyMessage() {
        return historyMessage;
    }
}
