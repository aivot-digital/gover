package de.aivot.prosuna.backend.plugins.core.v1.operators.identity;

import de.aivot.prosuna.backend.elements.models.DerivedRuntimeElementData;
import de.aivot.prosuna.backend.nocode.enums.NoCodeDataType;
import de.aivot.prosuna.backend.nocode.exceptions.NoCodeException;
import de.aivot.prosuna.backend.nocode.models.NoCodeOperator;
import de.aivot.prosuna.backend.nocode.models.NoCodeResult;
import de.aivot.prosuna.backend.nocode.models.NoCodeSignatur;
import de.aivot.prosuna.backend.process.models.ProcessExecutionData;
import jakarta.annotation.Nonnull;

/** Checks whether the form or process instance has any identity, no matter where it comes from. */
public final class NoCodeIdentityPresentOperator extends NoCodeOperator {
    @Nonnull
    @Override
    public String getIdentifier() {
        return "identity-present";
    }

    @Nonnull
    @Override
    public String getLabel() {
        return "Identität vorhanden";
    }

    @Nonnull
    @Override
    public String getAbstract() {
        return "Prüft, ob mindestens eine Identität vorhanden ist.";
    }

    @Nonnull
    @Override
    public String getDescription() {
        return """
                # Wofür verwenden Sie diese Funktion?

                Prüfen Sie, ob Beteiligte eine Identität angegeben haben, beispielsweise um Formularelemente nur nach einer Anmeldung anzuzeigen.

                # Welche Werte werden benötigt?

                Die Funktion benötigt keine Eingabewerte. Nach dem Hinzufügen sind keine weiteren Einstellungen erforderlich.

                # Welches Ergebnis erhalten Sie?

                Ein Wahrheitswert: `Wahr`, wenn mindestens eine Identität vorhanden ist, andernfalls `Falsch`.

                # Beispiel im No-Code-Editor

                Sie möchten einen Hinweis nur anzeigen, wenn eine Identität vorhanden ist.

                1. Öffnen Sie **„Sichtbarkeit“** beim Hinweis.
                2. Wählen Sie die Funktion **„Identität vorhanden“**.

                Der fertige Ausdruck liest sich so: `eine Identität ist vorhanden`.

                # Was ist zu beachten?

                Auch eine direkt angegebene E-Mail-Adresse zählt als Identität. Mit **„Bestimmte Identität vorhanden“** prüfen Sie, ob die Anmeldung über einen bestimmten Identitätsanbieter erfolgt ist.

                Die Funktion berücksichtigt beim Ausfüllen eines Formulars die Identitäten dieses Formulars und nach dem Start die Identitäten des Vorgangs. Der Testlauf im Editor führt sie nicht aus.
                """;
    }

    @Nonnull
    @Override
    public String[] getTags() {
        return new String[]{"Identität", "Anmeldung", "Konto"};
    }

    @Nonnull
    @Override
    public NoCodeSignatur[] getSignatures() {
        return NoCodeSignatur.of(NoCodeSignatur.of(NoCodeDataType.Boolean));
    }

    @Nonnull
    @Override
    public String getHumanReadableTemplate() {
        return "eine Identität ist vorhanden";
    }

    @Nonnull
    @Override
    public NoCodeResult evaluateWithProcessData(@Nonnull DerivedRuntimeElementData data,
                                                @Nonnull ProcessExecutionData processData,
                                                @Nonnull Object... args) throws NoCodeException {
        requireValidArguments(data, args);
        return new NoCodeResult(!processData.getIdentities().isEmpty());
    }

    @Nonnull
    @Override
    protected NoCodeResult performEvaluation(@Nonnull DerivedRuntimeElementData data, @Nonnull Object... args) {
        // Without process data, there are no identities.
        return new NoCodeResult(false);
    }
}
