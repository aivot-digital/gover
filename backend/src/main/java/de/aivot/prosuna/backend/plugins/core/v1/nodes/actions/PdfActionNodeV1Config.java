package de.aivot.prosuna.backend.plugins.core.v1.nodes.actions;

import de.aivot.prosuna.backend.elements.annotations.ElementPOJOBindingProperty;
import de.aivot.prosuna.backend.elements.annotations.InputElementPOJOBinding;
import de.aivot.prosuna.backend.elements.annotations.LayoutElementPOJOBinding;
import de.aivot.prosuna.backend.elements.models.elements.form.input.HtmlTemplateInputElementValue;
import de.aivot.prosuna.backend.enums.ElementType;
import jakarta.annotation.Nullable;

import static de.aivot.prosuna.backend.process.entities.ProcessInstanceAttachmentEntity.MAX_FILE_NAME_LENGTH;

/** Configuration of {@link PdfActionNodeV1}. */
@LayoutElementPOJOBinding(id = PdfActionNodeV1.NODE_KEY, type = ElementType.ConfigLayout)
public class PdfActionNodeV1Config {
    public static final String FILE_NAME_FIELD_ID = "file_name";
    public static final String CONTENT_HTML_SOURCE_FIELD_ID = "content_html_source";
    public static final String CONTENT_HTML_SOURCE_FIELD_OPTION_CODE = "contentHtml";
    public static final String CONTENT_HTML_SOURCE_FIELD_OPTION_ASSET_KEY = "contentHtmlAssetKey";
    public static final String CONTENT_HTML_CODE_FIELD_ID = "content_html_code";
    public static final String CONTENT_HTML_ASSET_KEY_FIELD_ID = "content_html_asset_key";

    /** File name resolved at runtime. A null or blank result prevents execution. */
    @InputElementPOJOBinding(id = FILE_NAME_FIELD_ID, type = ElementType.Text, dynamicText = true, properties = {
            @ElementPOJOBindingProperty(key = "label", strValue = "Dateiname"),
            @ElementPOJOBindingProperty(key = "hint", strValue = "Sie können Variablen in den Dateinamen einfügen. Prosuna ergänzt die Endung .pdf bei Bedarf. Der fertige Dateiname darf einschließlich Endung höchstens " + MAX_FILE_NAME_LENGTH + " Zeichen lang sein."),
            @ElementPOJOBindingProperty(key = "required", boolValue = true)
    })
    @Nullable
    public String fileName;

    /** Selects which template field to use. Existing configurations without a source use inline HTML. */
    @InputElementPOJOBinding(id = CONTENT_HTML_SOURCE_FIELD_ID, type = ElementType.Select, properties = {
            @ElementPOJOBindingProperty(key = "presentation", strValue = "radio"),
            @ElementPOJOBindingProperty(key = "label", strValue = "Quelle der Dokumentvorlage"),
            @ElementPOJOBindingProperty(key = "hint", strValue = "Wählen Sie eine gespeicherte HTML-Dokumentvorlage aus „Dateien und Medien“ oder hinterlegen Sie den HTML-Code direkt."),
            @ElementPOJOBindingProperty(key = "required", boolValue = true),
    })
    @Nullable
    public String contentHtmlSource;

    /** Inline template source. May be null when the template comes from an asset. */
    @InputElementPOJOBinding(id = CONTENT_HTML_CODE_FIELD_ID, type = ElementType.CodeInput, properties = {
            @ElementPOJOBindingProperty(key = "label", strValue = "HTML-Code der Dokumentvorlage"),
            @ElementPOJOBindingProperty(key = "hint", strValue = "Hinterlegen Sie den HTML-Code für das PDF-Dokument. Über „Variable referenzieren“ fügen Sie Angaben aus dem Vorgang ein. Beachten Sie die Hinweise zu Kopf- und Fußzeile in der Elementbeschreibung."),
            @ElementPOJOBindingProperty(key = "required", boolValue = true),
            @ElementPOJOBindingProperty(key = "language", strValue = "html"),
            @ElementPOJOBindingProperty(key = "templateVariables", boolValue = true)
    })
    @Nullable
    public String contentHtml;

    /** Asset selection and authored content overrides. May be null when inline HTML is used. */
    @InputElementPOJOBinding(id = CONTENT_HTML_ASSET_KEY_FIELD_ID, type = ElementType.HtmlTemplateInput, properties = {
            @ElementPOJOBindingProperty(key = "label", strValue = "HTML-Dokumentvorlage"),
            @ElementPOJOBindingProperty(key = "hint", strValue = "Wählen Sie eine HTML-Datei aus „Dateien und Medien“. Über „Inhalte anpassen“ bearbeiten Sie die dafür vorbereiteten Bereiche."),
            @ElementPOJOBindingProperty(key = "required", boolValue = true),
    })
    @Nullable
    public HtmlTemplateInputElementValue contentHtmlTemplate;
}
