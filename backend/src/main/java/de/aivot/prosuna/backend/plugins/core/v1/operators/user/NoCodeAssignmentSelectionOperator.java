package de.aivot.prosuna.backend.plugins.core.v1.operators.user;

import de.aivot.prosuna.backend.elements.models.DerivedRuntimeElementData;
import de.aivot.prosuna.backend.elements.models.elements.form.input.DomainAndUserSelectInputElement;
import de.aivot.prosuna.backend.nocode.enums.NoCodeDataType;
import de.aivot.prosuna.backend.nocode.exceptions.NoCodeException;
import de.aivot.prosuna.backend.nocode.models.NoCodeOperand;
import de.aivot.prosuna.backend.nocode.models.NoCodeOperator;
import de.aivot.prosuna.backend.nocode.models.NoCodeParameter;
import de.aivot.prosuna.backend.nocode.models.NoCodeParameterOption;
import de.aivot.prosuna.backend.nocode.models.NoCodeResult;
import de.aivot.prosuna.backend.nocode.models.NoCodeSignatur;
import de.aivot.prosuna.backend.nocode.models.NoCodeStaticValue;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import java.util.List;
import java.util.Map;

import static de.aivot.prosuna.backend.elements.models.elements.form.input.AssignmentContextInputElement.ALLOWED_TYPE_ORG_UNIT;
import static de.aivot.prosuna.backend.elements.models.elements.form.input.AssignmentContextInputElement.ALLOWED_TYPE_TEAM;
import static de.aivot.prosuna.backend.elements.models.elements.form.input.AssignmentContextInputElement.ALLOWED_TYPE_USER;

/** Builds references only. The assignee resolver checks membership and permissions at assignment time. */
public final class NoCodeAssignmentSelectionOperator extends NoCodeOperator {
    public static final String OPERATOR_ID = "assignment-selection";

    @Nonnull
    @Override
    public String getIdentifier() {
        return OPERATOR_ID;
    }

    @Nonnull
    @Override
    public String getLabel() {
        return "Personenkreis erstellen";
    }

    @Nonnull
    @Override
    public String getAbstract() {
        return "Erstellt einen Personenkreis aus einer Person, einem Team oder einer Organisationseinheit.";
    }

    @Nonnull
    @Override
    public String getDescription() {
        return """
                # Wofür verwenden Sie diese Funktion?

                Legen Sie fest, welche Person, welches Team oder welche Organisationseinheit für eine Zuweisung infrage kommt.

                # Welche Werte werden benötigt?

                1. Wählen Sie den **Typ**. Eine Variable oder Funktion kann dafür `user` (Person), `team` (Team) oder `orgUnit` (Organisationseinheit) liefern.
                2. Geben Sie die **ID** ein oder übernehmen Sie sie aus einer anderen Wertquelle. Verwenden Sie für eine Person die Konto-ID als Text. Für ein Team oder eine Organisationseinheit benötigen Sie eine positive ganze Zahl.

                # Welches Ergebnis erhalten Sie?

                Sie erhalten eine Liste mit einem Eintrag. Mit „Listen zusammenfügen“ können Sie mehrere Einträge kombinieren.

                # Beispiel im No-Code-Editor

                Wählen Sie „Personenkreis erstellen“, dann „Team“ und geben Sie die ID `17` ein.
                Das Ergebnis ist `[{"type":"team","id":"17"}]`.

                # Was ist zu beachten?

                Die Funktion prüft den Typ und das Format der ID. Erst bei der Zuweisung ermittelt Prosuna, welche Personen berechtigt sind.
                """;
    }

    @Nonnull
    @Override
    public String[] getTags() {
        return new String[]{"Person", "Team", "Organisationseinheit", "Zuweisung"};
    }

    @Nonnull
    @Override
    public String getSentenceLead() {
        return "ergibt den Personenkreis";
    }

    @Nonnull
    @Override
    public String getHumanReadableTemplate() {
        return "Personenkreis für #0 mit der ID #1";
    }

    @Nonnull
    @Override
    public NoCodeSignatur[] getSignatures() {
        return NoCodeSignatur.of(NoCodeSignatur.of(NoCodeDataType.List,
                new NoCodeParameter(NoCodeDataType.String, "Typ",
                        "Wenn Sie den Typ ändern, wird eine fest eingegebene ID zurückgesetzt.",
                        new NoCodeParameterOption("Person", ALLOWED_TYPE_USER),
                        new NoCodeParameterOption("Team", ALLOWED_TYPE_TEAM),
                        new NoCodeParameterOption("Organisationseinheit", ALLOWED_TYPE_ORG_UNIT)
                ).withSentence("für").withOptionsAsSentencePart(),
                new NoCodeParameter(NoCodeDataType.Runtime, "ID",
                        "Verwenden Sie für eine Person die Konto-ID als Text und für ein Team oder eine Organisationseinheit eine positive ganze Zahl."
                ).withSentence("mit der ID")
        ));
    }

    @Override
    protected void validateLiteralArguments(@Nonnull List<NoCodeOperand> operands) throws NoCodeException {
        var type = operands.getFirst() instanceof NoCodeStaticValue literal ? requireType(literal.getValue()) : null;
        if (operands.get(1) instanceof NoCodeStaticValue literal) {
            requireId(type, literal.getValue());
        }
    }

    @Nonnull
    @Override
    public NoCodeResult performEvaluation(@Nonnull DerivedRuntimeElementData data, @Nonnull Object... args) throws NoCodeException {
        var type = requireType(args[0]);
        var id = requireId(type, args[1]);
        return new NoCodeResult(List.of(Map.of("type", type, "id", id)));
    }

    @Nonnull
    private static String requireType(@Nullable Object value) throws NoCodeException {
        if (value instanceof String type && DomainAndUserSelectInputElement.isSupportedType(type)) {
            return type;
        }
        throw new NoCodeException("Wählen Sie als Typ „Person“, „Team“ oder „Organisationseinheit“ aus.");
    }

    @Nonnull
    private String requireId(@Nullable String type, @Nullable Object value) throws NoCodeException {
        if (value == null || value instanceof String text && text.isBlank()) {
            throw new NoCodeException("Geben Sie eine ID für den Personenkreis an.");
        }
        // A dynamic type may resolve to a person, so any non-blank account ID is possible.
        if (value instanceof String text && (type == null || ALLOWED_TYPE_USER.equals(type))) {
            return text.trim();
        }
        if (ALLOWED_TYPE_USER.equals(type)) {
            throw new NoCodeException("Geben Sie die Konto-ID als Text an.");
        }
        var message = "Geben Sie für die ID eine positive ganze Zahl ein.";
        var number = requireInteger(value, message);
        if (number <= 0) {
            throw new NoCodeException(message);
        }
        return Integer.toString(number);
    }
}
