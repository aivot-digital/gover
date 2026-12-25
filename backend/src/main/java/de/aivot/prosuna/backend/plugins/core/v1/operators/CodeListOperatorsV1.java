package de.aivot.prosuna.backend.plugins.core.v1.operators;

import de.aivot.prosuna.backend.codeLists.services.CodeListService;
import de.aivot.prosuna.backend.nocode.models.NoCodeOperator;
import de.aivot.prosuna.backend.nocode.providers.NoCodeOperatorsProvider;
import de.aivot.prosuna.backend.plugins.core.CorePlugin;
import de.aivot.prosuna.backend.plugins.core.v1.operators.codelist.NoCodeCodeListOperator;
import jakarta.annotation.Nonnull;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;

import java.util.Arrays;

/**
 * This class provides the no code operators for code lists. They read protected server-side data, so they keep the
 * default of not supporting dry runs.
 */
@Component
public class CodeListOperatorsV1 implements NoCodeOperatorsProvider {
    private final CodeListService codeListService;

    @Autowired
    public CodeListOperatorsV1(@Lazy CodeListService codeListService) {
        this.codeListService = codeListService;
    }

    // Component keys are unique across all component types, and the JavaScript functions already use "code_lists".
    @Nonnull
    @Override
    public String getComponentKey() {
        return "code_list_operators";
    }

    @Nonnull
    @Override
    public String getComponentVersion() {
        return "1.0.0";
    }

    @Nonnull
    @Override
    public String getParentPluginKey() {
        return CorePlugin.PLUGIN_KEY;
    }

    @Nonnull
    @Override
    public String getName() {
        return "No-Code-Funktionen für Codelisten";
    }

    @Nonnull
    @Override
    public String getAbstract() {
        return "Diese Sammlung enthält No-Code-Funktionen zum Abfragen von Codelisten.";
    }

    @Nonnull
    @Override
    public String getDescription() {
        return """
                Diese Sammlung stellt Funktionen bereit, mit denen No-Code-Ausdrücke in Prosuna hinterlegte Codelisten abfragen.

                Sie können alle Einträge einer Codeliste, nur die Werte einer Spalte oder über den Schlüssel-Wert einen einzelnen Eintrag oder dessen Wert in einer Spalte lesen. Außerdem können Sie prüfen, ob ein Wert in der Schlüsselspalte oder in einer anderen Spalte vorkommt.
                """;
    }

    @Override
    public NoCodeOperator[] getOperators() {
        return Arrays
                .stream(NoCodeCodeListOperator.Mode.values())
                .map(mode -> new NoCodeCodeListOperator(mode, codeListService))
                .toArray(NoCodeOperator[]::new);
    }
}
