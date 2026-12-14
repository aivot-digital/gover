package de.aivot.prosuna.backend.plugins.core.v1.javascript;

import de.aivot.prosuna.backend.javascript.enums.JavascriptExecutionContext;
import de.aivot.prosuna.backend.javascript.providers.JavascriptFunctionProvider;
import de.aivot.prosuna.backend.markdown.utils.MarkdownRenderer;
import de.aivot.prosuna.backend.plugins.core.CorePlugin;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.graalvm.polyglot.HostAccess;
import org.springframework.stereotype.Service;
import org.springframework.web.util.HtmlUtils;

import java.nio.charset.StandardCharsets;

@Service
public class TextJavascriptV1 implements JavascriptFunctionProvider {
    @Override
    public boolean isAvailableIn(@Nonnull JavascriptExecutionContext context) {
        return context == JavascriptExecutionContext.Default || context == JavascriptExecutionContext.AssetTemplate;
    }

    @Override
    public @Nonnull String getComponentKey() {
        return "text";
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
        return "Textfunktionen";
    }

    @Nonnull
    @Override
    public String getAbstract() {
        return "Dieses Modul stellt Funktionen zur Umwandlung von Texten bereit.";
    }

    @Nonnull
    @Override
    public String getDescription() {
        return """
                Stellt JavaScript-Hilfsfunktionen für Texte bereit.

                Werte aus dem Element „Texteingabe mit Formatierung“ lassen sich in einfachen Text umwandeln. Formatierungszeichen und Escape-Zeichen entfallen, Links werden als Text mit ihrer Adresse geschrieben, Links mit nicht erlaubter Adresse nur als Text. Die Variablenauswahl nutzt diese Funktion, wenn ein Wert aus diesem Element als Text eingefügt wird.

                Die Funktion escapeHtmlText bereitet einfachen Text für die Ausgabe in HTML-Dokumentvorlagen auf und erhält dabei Zeilenumbrüche.
                """;
    }

    @Override
    public String[] getMethodTypeDefinitions() {
        return new String[]{
                "fromMarkdown(markdown: string | null | undefined): string;",
                "escapeHtmlText(text: string | null | undefined): string;"
        };
    }

    /** Returns the text a reader sees, as in the plain-text part of mails. A missing value becomes an empty text. */
    @HostAccess.Export
    @Nonnull
    public String fromMarkdown(@Nullable String markdown) {
        return MarkdownRenderer.renderPlainText(markdown);
    }

    /** Escapes HTML text without escaping line breaks as JavaScript sequences. */
    @HostAccess.Export
    @Nonnull
    public String escapeHtmlText(@Nullable String text) {
        return text == null ? "" : HtmlUtils.htmlEscape(text, StandardCharsets.UTF_8.name());
    }
}
