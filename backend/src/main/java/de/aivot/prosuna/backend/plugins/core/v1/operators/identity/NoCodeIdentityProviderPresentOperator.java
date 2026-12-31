package de.aivot.prosuna.backend.plugins.core.v1.operators.identity;

import de.aivot.prosuna.backend.elements.models.DerivedRuntimeElementData;
import de.aivot.prosuna.backend.nocode.enums.NoCodeDataType;
import de.aivot.prosuna.backend.nocode.exceptions.NoCodeException;
import de.aivot.prosuna.backend.nocode.models.NoCodeOperand;
import de.aivot.prosuna.backend.nocode.models.NoCodeOperator;
import de.aivot.prosuna.backend.nocode.models.NoCodeParameter;
import de.aivot.prosuna.backend.nocode.models.NoCodeResult;
import de.aivot.prosuna.backend.nocode.models.NoCodeSignatur;
import de.aivot.prosuna.backend.nocode.models.NoCodeStaticValue;
import de.aivot.prosuna.backend.process.models.ProcessExecutionData;
import jakarta.annotation.Nonnull;

import java.util.List;
import java.util.Map;

/**
 * Checks whether an identity comes from the given identity provider. The provider is named by its metadata identifier,
 * because its key differs between installations and between the test and production configuration.
 */
public final class NoCodeIdentityProviderPresentOperator extends NoCodeOperator {
    @Nonnull
    @Override
    public String getIdentifier() {
        return "identity-provider-present";
    }

    @Nonnull
    @Override
    public String getLabel() {
        return "Bestimmte Identität vorhanden";
    }

    @Nonnull
    @Override
    public String getAbstract() {
        return "Prüft, ob eine Identität von einem bestimmten Identitätsanbieter vorhanden ist.";
    }

    @Nonnull
    @Override
    public String getDescription() {
        return """
                # Wofür verwenden Sie diese Funktion?

                Prüfen Sie, mit welchem Konto sich Beteiligte angemeldet haben, beispielsweise mit der BundID oder mit „Mein Unternehmenskonto“. So können Sie Werte passend vorbelegen oder Formularelemente ein- und ausblenden.

                # Welche Werte werden benötigt?

                - **Identitätsanbieter:** Der Identitätsanbieter, über den die Anmeldung erfolgt sein soll. Verfügbare Identitätsanbieter werden vorgeschlagen, wenn Sie diese ansehen dürfen. Gespeichert wird der Metadaten-Identifikator des Identitätsanbieters. Sie können ihn auch direkt eingeben.

                # Welches Ergebnis erhalten Sie?

                Ein Wahrheitswert: `Wahr`, wenn mindestens eine Identität von diesem Identitätsanbieter stammt, andernfalls `Falsch`. Ohne Anmeldung ist das Ergebnis `Falsch`.

                # Beispiel im No-Code-Editor

                Sie möchten ein Formularelement nur anzeigen, wenn die Anmeldung mit „Mein Unternehmenskonto“ erfolgt ist.

                1. Öffnen Sie **„Sichtbarkeit“** beim Formularelement und wählen Sie die Funktion **„Bestimmte Identität vorhanden“**.
                2. Wählen Sie bei **„Identitätsanbieter“** die Option **„Wert selbst festlegen“** und anschließend **„Mein Unternehmenskonto“**.

                Der fertige Ausdruck liest sich so: `eine Identität von „Mein Unternehmenskonto“ ist vorhanden`.

                # Was ist zu beachten?

                Bei mehreren Identitäten genügt es, wenn eine davon vom gewählten Identitätsanbieter stammt. Eine direkt angegebene E-Mail-Adresse gehört zu keinem Identitätsanbieter. Haben die produktive und die Testkonfiguration denselben Metadaten-Identifikator, gilt die Prüfung für beide.

                Die Funktion berücksichtigt beim Ausfüllen eines Formulars die Identitäten dieses Formulars und nach dem Start die Identitäten des Vorgangs. Der Testlauf im Editor führt sie nicht aus.
                """;
    }

    @Nonnull
    @Override
    public String[] getTags() {
        return new String[]{"Identität", "Identitätsanbieter", "Anmeldung", "Konto", "BundID", "Unternehmenskonto"};
    }

    @Nonnull
    @Override
    public String getSentenceLead() {
        return "ergibt wahr";
    }

    @Nonnull
    @Override
    public NoCodeSignatur[] getSignatures() {
        return NoCodeSignatur.of(NoCodeSignatur.of(NoCodeDataType.Boolean,
                new NoCodeParameter(NoCodeDataType.String, "Identitätsanbieter",
                        "Der Identitätsanbieter, über den die Anmeldung erfolgt sein soll. Gespeichert wird sein Metadaten-Identifikator."
                ).withSentence("wenn eine Identität von", "vorhanden ist")
        ));
    }

    @Nonnull
    @Override
    public String getHumanReadableTemplate() {
        return "eine Identität von #0 ist vorhanden";
    }

    @Override
    protected void validateLiteralArguments(@Nonnull List<NoCodeOperand> operands) throws NoCodeException {
        if (operands.getFirst() instanceof NoCodeStaticValue literal && castToString(literal.getValue()).isBlank()) {
            throw new NoCodeException("Wählen Sie einen Identitätsanbieter aus.");
        }
    }

    @Nonnull
    @Override
    public NoCodeResult evaluateWithProcessData(@Nonnull DerivedRuntimeElementData data,
                                                @Nonnull ProcessExecutionData processData,
                                                @Nonnull Object... args) throws NoCodeException {
        requireValidArguments(data, args);
        // An identity with only an email address has no metadata identifier, so a missing argument must not match it.
        var metadataIdentifier = castToString(args[0]).trim();
        return new NoCodeResult(!metadataIdentifier.isEmpty() && processData
                .getIdentities()
                .values()
                .stream()
                .anyMatch(identity -> identity instanceof Map<?, ?> fields
                        && metadataIdentifier.equals(fields.get("metadataIdentifier"))));
    }

    @Nonnull
    @Override
    protected NoCodeResult performEvaluation(@Nonnull DerivedRuntimeElementData data, @Nonnull Object... args) {
        // Without process data, there are no identities.
        return new NoCodeResult(false);
    }
}
