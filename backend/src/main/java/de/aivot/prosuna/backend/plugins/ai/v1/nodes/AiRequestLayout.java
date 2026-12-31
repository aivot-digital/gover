package de.aivot.prosuna.backend.plugins.ai.v1.nodes;

import de.aivot.prosuna.backend.core.services.JsonMapperFactory;
import de.aivot.prosuna.backend.elements.enums.ValueFunctionType;
import de.aivot.prosuna.backend.elements.exceptions.ElementDataConversionException;
import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.elements.BaseFormElement;
import de.aivot.prosuna.backend.elements.models.elements.ElementOverrideFunctions;
import de.aivot.prosuna.backend.elements.models.elements.ElementValueFunctions;
import de.aivot.prosuna.backend.elements.models.elements.ElementVisibilityFunctions;
import de.aivot.prosuna.backend.elements.models.elements.form.content.AlertContentElement;
import de.aivot.prosuna.backend.elements.models.elements.form.content.HeadlineContentElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.NumberInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.SelectInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.TextInputElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.ConfigLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.GroupLayoutElement;
import de.aivot.prosuna.backend.elements.utils.ElementPOJOMapper;
import de.aivot.prosuna.backend.enums.AlertType;
import de.aivot.prosuna.backend.javascript.models.JavascriptCode;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.nocode.models.NoCodeExpression;
import de.aivot.prosuna.backend.nocode.models.NoCodeReference;
import de.aivot.prosuna.backend.nocode.models.NoCodeStaticValue;
import de.aivot.prosuna.backend.plugins.ai.v1.nodes.AiProcessDataTransformationActionNodeV1Config.ResultField;
import de.aivot.prosuna.backend.plugins.core.v1.operators.bool.NoCodeOrOperator;
import de.aivot.prosuna.backend.plugins.core.v1.operators.common.NoCodeEqualsOperator;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeDefinitionConfigurationLayoutContext;
import jakarta.annotation.Nonnull;

import java.util.ArrayList;
import java.util.List;

import static de.aivot.prosuna.backend.elements.models.elements.form.input.SelectInputElementOption.of;
import static de.aivot.prosuna.backend.plugins.ai.v1.nodes.AiRequestConfig.*;

final class AiRequestLayout {
    static final String REQUEST_HELP = """
            **KI-Dienst und Modell**

            Geben Sie unter **„API-Basis-URL“** die HTTPS-Adresse einer OpenAI-kompatiblen Chat-Completions-API an. Prosuna ergänzt `/chat/completions` automatisch.

            Sie können zum Beispiel die folgenden KI-Dienste verwenden.

            - IONOS CLOUD AI Model Hub – `https://openai.inference.de-txl.ionos.com/v1`
            - Hetzner Inference API – `https://inference.hetzner.com/v1`

            Wählen Sie unter **„API-Schlüssel“** das passende Geheimnis. Die **„Modellkennung“** können Sie jederzeit selbst eingeben. Das Chatmodell muss den Parameter `max_tokens` für das Antwortlimit unterstützen.

            Für Modellvorschläge aktivieren Sie **„Modellkennungen vorschlagen“**, speichern das Prozesselement und öffnen es erneut. Ist der Abruf freigegeben, lädt Prosuna die Modellliste mit dem API-Schlüssel. Steht bei einer benötigten Funktion „unklar“, prüfen Sie die Unterstützung beim Anbieter.

            **Eingaben für die KI**

            Beschreiben Sie unter **„Aufgabe“**, was die KI tun und welche Quellen sie verwenden soll. Prosuna ersetzt eingefügte Variablen durch ihre Werte.

            Mit **„Kontextdaten“** steuern Sie, welche Angaben die KI zusätzlich erhält.

            - **„Keine“** ist voreingestellt. Die KI erhält trotzdem die in der Aufgabe eingesetzten Werte und die ausgewählten Anlagen.
            - Unter **„Ausgewählte Daten“** geben Sie für jeden Wert eine Bezeichnung an. Der Wert muss als Text vorliegen. Bleibt ein optionales Feld leer, erhält die KI die Bezeichnung mit einem leeren Text. Ist die gewählte Variable im Vorgang nicht verfügbar, schlägt die Aufgabe fehl.
            - **„Alle Vorgangsdaten“** schließt Angaben aus vorherigen Prozessschritten ein.

            Wenn Sie **„Anlagensätze“** auswählen, gilt die **„Verarbeitung der Anlagen“** für alle enthaltenen Dateien. Bei **„Text und Bilder“** (Voreinstellung) und **„Nur Bilder“** blendet Prosuna dann Modelle ohne Bildeingabe aus. Für reine Textdateien genügt **„Nur Text“**.
            """.stripTrailing();

    static final String REQUEST_DATA_HELP = """
            Im Vorgangsverlauf finden Sie Links zu den verarbeiteten Anlagen sowie Angaben zu Modell und Token-Verbrauch, soweit der KI-Dienst diese meldet. Fehlt die Modellkennung in der Antwort, sehen Sie das angeforderte Modell. Unter **„Elementdaten“** können Sie die vorbereitete Anfrage nachvollziehen.

            - `prompt` enthält die Aufgabe mit den eingesetzten Werten.
            - `request` enthält Zieladresse, angefordertes Modell, System-Prompt und Einstellungen. Hat Prosuna den Denkaufwand vorgegeben, steht die Stufe unter `request.parameters.reasoningEffort`.
            - Bei **„Ausgewählte Daten“** enthält `request.context` die Bezeichnungen und Werte. Bei **„Alle Vorgangsdaten“** enthält `request.contextKeys` nur die obersten Datenschlüssel.
            - `request.attachments` nennt die Anlagen, ihre Verarbeitung und die Prüfsummen der Originaldateien. `request.sha256` ist die Prüfsumme der vorbereiteten JSON-Anfrage.

            Prosuna speichert in `request` weder den API-Schlüssel noch ausgelesene Anlagentexte oder Bilder. Die Anfrage lässt sich damit nur teilweise rekonstruieren.

            Prosuna speichert die Anfrage unmittelbar vor dem Versand. Sie kann deshalb auch vorliegen, wenn die Aufgabe fehlgeschlagen ist. Die gespeicherte Anfrage allein belegt nicht, dass der KI-Dienst sie erhalten oder verarbeitet hat. Ist das Ergebnis unbekannt, kann eine erneute Ausführung zusätzliche Kosten verursachen.
            """.stripTrailing();

    static final String ATTACHMENT_HELP = """
            **Anlagen**

            Die KI erhält keine Originaldateien. Fehlt ein gewählter Anlagensatz, ist er leer oder passt eine Datei nicht zur Verarbeitung, sendet Prosuna keine Anfrage an die KI. Die Aufgabe schlägt fehl.

            - Bei **„Text und Bilder“** erhält die KI Textdateien als Text und Bilddateien als Bilder. Von PDF- und Office-Dokumenten erhält sie die Seitenbilder und den verfügbaren Text. Das eignet sich auch für Scans.
            - Bei **„Nur Text“** erhält die KI Textdateien und den auslesbaren Text der Dokumente. Eingebettete Bilder entfallen. Bilddateien und Seiten ohne auslesbaren Text sind unzulässig.
            - Bei **„Nur Bilder“** erhält die KI Bilddateien und Seitenbilder ohne separate Textebene. Textdateien sind unzulässig.

            Prosuna unterstützt PDF, PNG, JPG, JPEG sowie TXT, Markdown (MD) und CSV in UTF-8. Welche Formate Sie hochladen können, hängt von den Einstellungen der Instanz und des Uploadfelds ab.

            Office-Dokumente wandelt der PDF-Dienst Gotenberg mit LibreOffice in PDF um. Unterstützt werden Word (DOC, DOCX), Excel (XLS, XLSX), PowerPoint (PPT, PPTX) und OpenDocument (ODT, FODT, ODS, FODS, ODP, FODP, ODG, FODG). Inhalte außerhalb des Druckbereichs können fehlen.

            **Prüfen Sie vor dem Versand, welche Angaben der KI-Dienst erhalten darf.** Ein schwarzer Balken kann Text verdecken, der in der Textebene lesbar bleibt. Auf Seitenbildern sind auch Unterschriften und handschriftliche Notizen sichtbar. Prosuna prüft Bilder vor dem Versand nicht auf Zugangsdaten.
            """.stripTrailing();

    static final String LIMITS_HELP = """
            **Erweiterte Optionen**

            Alle Angaben sind freiwillig. **„Zusätzliche Vorgaben“** ergänzen den System-Prompt von Prosuna, etwa um Regeln zur Sprache.

            - Das **„Antwortlimit“** begrenzt die Antwort in Tokens, etwa Wörtern oder Wortteilen. Eingabe und Antwort müssen gemeinsam ins Kontextfenster des Modells passen. Kürzen Sie bei Platzmangel die Eingabe oder wählen Sie weniger Anlagen.
            - Für den **„Denkaufwand“** wählt Prosuna bei **„Automatisch (empfohlen)“** die niedrigste bekannte Stufe, wenn möglich **„Aus“**. Ist keine Stufe bekannt oder wählen Sie **„Modellstandard“**, entscheidet der KI-Dienst. Interne Denkschritte können das Antwortlimit aufbrauchen.
            - Mit **„Temperatur“** oder **„Top-P“** beeinflussen Sie die Wortwahl. Lassen Sie mindestens eines der beiden Felder leer.

            Ihre Instanz begrenzt Dateianzahl, Seitenzahl, Datengröße und Wartezeit. Bilder können den Token-Verbrauch und die Wartezeit erhöhen. Auch bei einer fehlgeschlagenen Aufgabe kann der KI-Dienst bereits Daten erhalten haben. Eine Wiederholung kann zusätzliche Kosten verursachen.
            """.stripTrailing();

    private AiRequestLayout() {
    }

    @Nonnull
    static AuthoredElementValues defaults() {
        return new AuthoredElementValues()
                .putLiteral(CONTEXT_MODE_FIELD_ID, NONE)
                .putLiteral(ATTACHMENT_MODE_FIELD_ID, DEFAULT_ATTACHMENT_MODE)
                .putLiteral(REASONING_EFFORT_FIELD_ID, AUTOMATIC);
    }

    @Nonnull
    static ConfigLayoutElement create(@Nonnull Class<?> config, @Nonnull ProcessNodeDefinitionConfigurationLayoutContext editor,
                                      @Nonnull AiModelCatalog catalog, int defaultTokens, int maxTokens) throws ResponseException {
        ConfigLayoutElement layout;
        try {
            layout = ElementPOJOMapper.createFromPOJO(config);
        } catch (ElementDataConversionException e) {
            throw ResponseException.internalServerError(e, "Die Einstellungen für die KI-Anfrage konnten nicht geladen werden.");
        }
        var group = layout.findChild(GROUP_ID, GroupLayoutElement.class).orElseThrow();
        catalog.suggest(editor, group.findChild(MODEL_FIELD_ID, TextInputElement.class).orElseThrow(),
                config == AiProcessDataTransformationActionNodeV1Config.class);
        group.insertChildBefore(heading("aiConnectionHeading", "KI-Dienst und Modell"), ENDPOINT_URL_FIELD_ID);
        group.insertChildBefore(heading("aiTaskHeading", "Eingaben für die KI"), PROMPT_FIELD_ID);
        var context = group.findChild(CONTEXT_MODE_FIELD_ID, SelectInputElement.class).orElseThrow();
        context.setValue(new ElementValueFunctions().setType(ValueFunctionType.NoCode).setNoCode(NoCodeStaticValue.of(NONE)));
        context.setOptions(List.of(
                of(NONE, "Keine").setSubLabel("Die KI erhält keine zusätzlichen Kontextdaten."),
                of(SELECTED, "Ausgewählte Daten").setSubLabel("Sie legen für jede Angabe eine Bezeichnung und einen Wert fest."),
                of(ALL, "Alle Vorgangsdaten").setSubLabel("Dazu gehören auch Vorgangsdaten aus vorherigen Prozessschritten.")
        ));
        group.findChild(CONTEXT_FIELDS_FIELD_ID).orElseThrow().setVisibility(when(CONTEXT_MODE_FIELD_ID, SELECTED));

        var warning = new AlertContentElement();
        warning.setId("allProcessDataWarning");
        warning.setAlertType(AlertType.Warning);
        warning.setText("Bei jeder Ausführung übermittelt Prosuna alle zu diesem Zeitpunkt vorhandenen Vorgangsdaten an den KI-Dienst. Prüfen Sie, ob der Dienst diese Daten erhalten darf.");
        warning.setVisibility(when(CONTEXT_MODE_FIELD_ID, ALL));
        group.insertChildAfter(warning, CONTEXT_MODE_FIELD_ID);

        var mode = group.findChild(ATTACHMENT_MODE_FIELD_ID, SelectInputElement.class).orElseThrow();
        mode.setValue(new ElementValueFunctions().setType(ValueFunctionType.NoCode).setNoCode(NoCodeStaticValue.of(DEFAULT_ATTACHMENT_MODE)));
        mode.setOptions(List.of(
                of(TEXT, "Nur Text").setSubLabel("Liest CSV, TXT und MD sowie den Text aus PDF- und Office-Dokumenten. Jede Seite muss auslesbaren Text enthalten. Prosuna sendet keine Bilder. Bilddateien sind nicht zulässig."),
                of(IMAGES, "Nur Bilder").setSubLabel("Für Fotos und gescannte PDFs. Die KI erhält PNG, JPG, JPEG und jede PDF- oder Office-Seite als Bild. Text ist nur im Bild sichtbar. CSV, TXT und MD sind nicht zulässig."),
                of(BOTH, "Text und Bilder").setSubLabel("Auch für gemischte Anlagensätze. Bei PDF- und Office-Dokumenten erhält die KI die Seitenbilder und den verfügbaren Text. Auf den Bildern sind auch Unterschriften, Fotos und handschriftliche Notizen sichtbar.")
        ));
        var hasAttachments = NoCodeExpression.of("is-defined", NoCodeReference.of(ATTACHMENTS_FIELD_ID));
        mode.setVisibility(ElementVisibilityFunctions.of(hasAttachments).recalculateReferencedIds());

        var textWarning = new AlertContentElement();
        textWarning.setId("attachmentTextWarning");
        textWarning.setAlertType(AlertType.Warning);
        textWarning.setText("Die KI kann auch Text erhalten, der im Dokument nur optisch verdeckt ist, etwa durch einen schwarzen Balken. Prüfen Sie vor der Übermittlung, ob vertrauliche Angaben vollständig entfernt wurden.");
        textWarning.setVisibility(ElementVisibilityFunctions.of(NoCodeExpression.of("and", hasAttachments,
                NoCodeExpression.of(NoCodeOrOperator.OPERATOR_ID, equalsValue(ATTACHMENT_MODE_FIELD_ID, TEXT),
                        equalsValue(ATTACHMENT_MODE_FIELD_ID, BOTH)))).recalculateReferencedIds());
        group.insertChildAfter(textWarning, ATTACHMENT_MODE_FIELD_ID);

        var limit = group.findChild(MAX_TOKENS_FIELD_ID, NumberInputElement.class).orElseThrow();
        limit.setPlaceholder(Integer.toString(defaultTokens));
        limit.setHint("Ohne Eingabe gelten %d Tokens. Ein Token kann ein Wort oder ein Wortteil sein. Möglich sind 1 bis %d Tokens."
                .formatted(defaultTokens, maxTokens));
        var effort = group.findChild(REASONING_EFFORT_FIELD_ID, SelectInputElement.class).orElseThrow();
        effort.setValue(new ElementValueFunctions().setType(ValueFunctionType.NoCode).setNoCode(NoCodeStaticValue.of(AUTOMATIC)));
        effort.setOptions(REASONING_LEVELS.stream()
                .map(level -> of(level.value(), level.label()).setSubLabel(level.subLabel()))
                .toList());
        effort.setOverride(reasoningOptions());

        layout.findChild(ResultField.TYPE_FIELD_ID, SelectInputElement.class).ifPresent(type -> type.setOptions(List.of(
                of("text", "Text"), of("number", "Zahl"), of("boolean", "Ja/Nein"),
                of("date", "Datum"), of("selection", "Auswahl"))));
        layout.findChild(ResultField.OPTIONS_FIELD_ID).ifPresent(options ->
                options.setVisibility(when(ResultField.TYPE_FIELD_ID, "selection")));
        // Keep required result fields ahead of optional tuning without changing the saved field paths.
        var advanced = new GroupLayoutElement();
        advanced.setId("aiAdvancedOptions");
        advanced.addChild(heading("aiAdvancedHeading", "Erweiterte Optionen"));
        var mainFields = new ArrayList<>(group.getChildren());
        for (var id : List.of(SYSTEM_PROMPT_FIELD_ID, MAX_TOKENS_FIELD_ID, REASONING_EFFORT_FIELD_ID, TEMPERATURE_FIELD_ID, TOP_P_FIELD_ID)) {
            var field = group.findChild(id, BaseFormElement.class).orElseThrow();
            mainFields.remove(field);
            advanced.addChild(field);
        }
        group.setChildren(mainFields);
        layout.addChild(advanced);
        return layout;
    }

    // Derive from the current input, including unsaved edits. Only built-in profiles are part of the script.
    @Nonnull
    private static ElementOverrideFunctions reasoningOptions() {
        return new ElementOverrideFunctions().setJavascriptCode(JavascriptCode.of("""
                (function() {
                    const providers = %s;
                    const url = (ctx.effectiveValues.%s || '').trim().replace(/\\/+$/, '')
                        .replace(/^https:\\/\\/[^/]+/i, origin => origin.toLowerCase()) + '/';
                    const model = (ctx.effectiveValues.%s || '').trim().toLowerCase();
                    const levels = providers[url]?.[model];
                    if (!Array.isArray(levels)) return null;

                    const automatic = '%s';
                    const minimum = element.options.find(option => option.value === levels[0]);
                    const subLabel = minimum
                        ? 'Wählt für dieses Modell „' + minimum.label + '“.'
                        : 'Ohne einstellbare Stufen gilt der Modellstandard.';
                    return {
                        ...element,
                        options: element.options
                            .filter(option => option.value === automatic || option.value === '%s' || levels.includes(option.value))
                            .map(option => option.value === automatic ? {...option, subLabel} : option)
                    };
                })()
                """, JsonMapperFactory.getInstance().writeValueAsString(AiModelCapabilities.effortOptions()),
                ENDPOINT_URL_FIELD_ID, MODEL_FIELD_ID, AUTOMATIC, MODEL_DEFAULT)).withReferenceIds(ENDPOINT_URL_FIELD_ID, MODEL_FIELD_ID);
    }

    @Nonnull
    private static HeadlineContentElement heading(@Nonnull String id, @Nonnull String title) {
        var heading = new HeadlineContentElement();
        heading.setId(id);
        heading.setContent(title);
        heading.setSmall(true);
        return heading;
    }

    @Nonnull
    private static ElementVisibilityFunctions when(@Nonnull String id, @Nonnull String value) {
        return ElementVisibilityFunctions.of(equalsValue(id, value)).recalculateReferencedIds();
    }

    @Nonnull
    private static NoCodeExpression equalsValue(@Nonnull String id, @Nonnull String value) {
        return NoCodeExpression.of(NoCodeEqualsOperator.OPERATOR_ID, NoCodeReference.of(id), NoCodeStaticValue.of(value));
    }
}
