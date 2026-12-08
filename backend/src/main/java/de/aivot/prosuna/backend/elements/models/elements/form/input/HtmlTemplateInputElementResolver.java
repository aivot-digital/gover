package de.aivot.prosuna.backend.elements.models.elements.form.input;

import de.aivot.prosuna.backend.asset.entities.AssetEntity;
import de.aivot.prosuna.backend.asset.services.AssetService;
import de.aivot.prosuna.backend.javascript.enums.JavascriptExecutionContext;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.markdown.utils.MarkdownRenderer;
import de.aivot.prosuna.backend.process.enums.TemplateOutputFormat;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionException;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionIO;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionInvalidConfiguration;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionMissingValue;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionUnknown;
import de.aivot.prosuna.backend.process.models.ProcessExecutionData;
import de.aivot.prosuna.backend.process.services.TemplateRenderService;
import de.aivot.prosuna.backend.storage.services.StorageService;
import de.aivot.prosuna.backend.utils.StringUtils;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.graalvm.polyglot.PolyglotException;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.stereotype.Service;
import org.springframework.web.util.HtmlUtils;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
public class HtmlTemplateInputElementResolver {
    private static final String SLOT_ATTRIBUTE = "data-slot";
    private static final String SLOT_TYPE_ATTRIBUTE = "data-slot-type";
    private static final String SLOT_ALLOW_EMPTY_ATTRIBUTE = "data-slot-allow-empty";
    private static final String SLOT_MARKDOWN_DEFAULT_ATTRIBUTE = "data-slot-markdown-default";
    private static final String SLOT_TYPE_IMAGE = "image";
    private static final String SLOT_TYPE_TEXT = "text";
    private static final String SLOT_TYPE_RICHTEXT = "richtext";
    // Slot values are rendered for their slot type first; the slot then escapes text or renders Markdown to HTML.
    private static final Map<String, TemplateOutputFormat> SLOT_OUTPUT_FORMATS = Map.of(
            SLOT_TYPE_IMAGE, TemplateOutputFormat.Html,
            SLOT_TYPE_TEXT, TemplateOutputFormat.PlainText,
            SLOT_TYPE_RICHTEXT, TemplateOutputFormat.Markdown
    );
    private static final Set<String> VOID_ELEMENTS = Set.of(
            "area",
            "base",
            "br",
            "col",
            "embed",
            "hr",
            "img",
            "input",
            "link",
            "meta",
            "param",
            "source",
            "track",
            "wbr"
    );

    private final AssetService assetService;
    private final StorageService storageService;
    private final TemplateRenderService templateRenderService;

    public HtmlTemplateInputElementResolver(AssetService assetService, StorageService storageService, TemplateRenderService templateRenderService) {
        this.assetService = assetService;
        this.storageService = storageService;
        this.templateRenderService = templateRenderService;
    }

    /** Optional label for a completed execution; missing assets must not hide its summary. */
    @Nullable
    public String getTemplateName(@Nullable HtmlTemplateInputElementValue value) {
        if (value == null || value.getAssetKey() == null) {
            return null;
        }
        try {
            var asset = assetService.retrieve(UUID.fromString(value.getAssetKey())).orElse(null);
            if (asset == null) {
                return value.getAssetKey();
            }
            var path = asset.getStoragePathFromRoot();
            return path.substring(path.lastIndexOf('/') + 1);
        } catch (Exception ignored) {
            return value.getAssetKey();
        }
    }

    /**
     * Renders the full asset template and its slot templates. The result is final HTML and must not be interpolated again.
     */
    @Nonnull
    public String resolve(@Nullable HtmlTemplateInputElementValue value, @Nonnull ProcessExecutionData processExecutionData) throws ProcessNodeExecutionException {
        return resolve(value, processExecutionData, JavascriptExecutionContext.Default);
    }

    @Nonnull
    public String resolvePreview(@Nonnull HtmlTemplateInputElementValue value,
                                 @Nonnull ProcessExecutionData sampleData) throws ProcessNodeExecutionException {
        // The preview takes draft values from the request and restricts their function providers too.
        return resolve(value, sampleData, JavascriptExecutionContext.AssetTemplate);
    }

    @Nonnull
    private String resolve(@Nullable HtmlTemplateInputElementValue value,
                           @Nonnull ProcessExecutionData processExecutionData,
                           @Nonnull JavascriptExecutionContext slotContext) throws ProcessNodeExecutionException {
        if (value == null) {
            throw new ProcessNodeExecutionExceptionInvalidConfiguration(
                    "Wählen Sie eine HTML-Dokumentvorlage aus."
            );
        }

        var htmlTemplateAssetKeyStr = value.getAssetKey();
        if (StringUtils.isNullOrEmpty(htmlTemplateAssetKeyStr)) {
            throw new ProcessNodeExecutionExceptionMissingValue(
                    "Wählen Sie eine HTML-Dokumentvorlage aus."
            );
        }
        UUID htmlTemplateAssetKey;
        try {
            htmlTemplateAssetKey = UUID.fromString(htmlTemplateAssetKeyStr);
        } catch (IllegalArgumentException e) {
            throw new ProcessNodeExecutionExceptionInvalidConfiguration(
                    e,
                    "Der Schlüssel %s für die HTML-Dokumentvorlage ist ungültig.",
                    StringUtils.quote(htmlTemplateAssetKeyStr)
            );
        }

        AssetEntity asset;
        try {
            asset = assetService
                    .retrieve(htmlTemplateAssetKey)
                    .orElseThrow(() -> new ProcessNodeExecutionExceptionMissingValue(
                            "Die ausgewählte HTML-Dokumentvorlage wurde nicht gefunden."
                    ));
        } catch (ResponseException e) {
            throw new ProcessNodeExecutionExceptionInvalidConfiguration(
                    e,
                    "Die HTML-Dokumentvorlage %s konnte nicht geladen werden.",
                    StringUtils.quote(htmlTemplateAssetKeyStr)
            );
        }

        String templateHtml;
        try (InputStream docStream = storageService.getDocumentContent(asset.getStorageProviderId(), asset.getStoragePathFromRoot())) {
            templateHtml = new String(docStream.readAllBytes(), StandardCharsets.UTF_8);
        } catch (ResponseException | IOException e) {
            var message = "Der Inhalt der HTML-Dokumentvorlage %s konnte nicht geladen werden.";
            var templateKey = StringUtils.quote(htmlTemplateAssetKeyStr);
            if (e instanceof ResponseException response && response.getStatus().is4xxClientError()) {
                throw new ProcessNodeExecutionExceptionInvalidConfiguration(e, message, templateKey);
            }
            throw new ProcessNodeExecutionExceptionIO(e, message, templateKey);
        }

        var slotTemplates = value.getSlots() == null ? Map.<String, String>of() : value.getSlots();
        var clearedSlots = value.getClearedSlots() == null ? Set.<String>of() : value.getClearedSlots();

        // Replace slot defaults before rendering, but keep the already rendered slot contents out of the parser.
        // Otherwise template delimiters originating in process data would become executable template expressions.
        var slotContents = new LinkedHashMap<String, String>();
        var preparedTemplate = applySlotValues(templateHtml, slotTemplates, clearedSlots, processExecutionData, slotContents, slotContext);

        // Unlike the slot values, which are part of the process configuration, the template content can be changed with
        // the asset permissions alone. Only function providers that opted in to asset templates are available to it.
        String renderedHtml;
        try {
            renderedHtml = templateRenderService.interpolate(
                    processExecutionData,
                    preparedTemplate,
                    JavascriptExecutionContext.AssetTemplate
            );
        } catch (IllegalArgumentException e) {
            // TemplateRenderService reports syntax and expression errors with the template line. Show the JavaScript error, e.g. of a blocked
            // provider, but not the raw message of a host exception thrown inside a provider.
            var detail = NestedExceptionUtils.getMostSpecificCause(e) instanceof PolyglotException polyglotException && polyglotException.isGuestException()
                    ? polyglotException.getMessage()
                    : e.getMessage();
            throw new ProcessNodeExecutionExceptionInvalidConfiguration(
                    e,
                    "Die HTML-Dokumentvorlage %s konnte nicht verarbeitet werden: %s",
                    StringUtils.quote(htmlTemplateAssetKeyStr),
                    detail
            );
        } catch (RuntimeException e) {
            // Not an error of the template, so the message may be internal or missing.
            throw new ProcessNodeExecutionExceptionUnknown(
                    e,
                    "Die HTML-Dokumentvorlage %s konnte wegen eines unerwarteten Fehlers nicht verarbeitet werden.",
                    StringUtils.quote(htmlTemplateAssetKeyStr)
            );
        }
        return restoreSlotContents(renderedHtml, slotContents);
    }

    @Nonnull
    private String applySlotValues(@Nonnull String templateHtml,
                                   @Nonnull Map<String, String> slotTemplates,
                                   @Nonnull Set<String> clearedSlots,
                                   @Nonnull ProcessExecutionData processExecutionData,
                                   @Nonnull Map<String, String> slotContents,
                                   @Nonnull JavascriptExecutionContext slotContext) throws ProcessNodeExecutionExceptionInvalidConfiguration {
        var resolvedHtml = new StringBuilder(templateHtml.length());
        var cursor = 0;

        while (cursor < templateHtml.length()) {
            var tagStart = templateHtml.indexOf('<', cursor);
            if (tagStart < 0) {
                resolvedHtml.append(templateHtml, cursor, templateHtml.length());
                break;
            }

            var startTag = parseStartTag(templateHtml, tagStart);
            if (startTag == null) {
                var tagEnd = findTagEnd(templateHtml, tagStart);
                if (tagEnd < 0) {
                    resolvedHtml.append(templateHtml, cursor, templateHtml.length());
                    break;
                }
                resolvedHtml.append(templateHtml, cursor, tagEnd + 1);
                cursor = tagEnd + 1;
                continue;
            }

            var slotId = startTag.attributeValue(SLOT_ATTRIBUTE);
            if (StringUtils.isNullOrEmpty(slotId)) {
                resolvedHtml.append(templateHtml, cursor, startTag.end() + 1);
                cursor = startTag.end() + 1;
                continue;
            }

            var slotTypeAttribute = startTag.attributeValue(SLOT_TYPE_ATTRIBUTE);
            var slotType = slotTypeAttribute == null ? null : slotTypeAttribute.trim().toLowerCase(Locale.ROOT);
            var allowEmpty = SLOT_TYPE_TEXT.equals(slotType) && startTag.attribute(SLOT_ALLOW_EMPTY_ATTRIBUTE) != null;
            var richText = SLOT_TYPE_RICHTEXT.equals(slotType);
            var useMarkdownDefault = richText && startTag.attribute(SLOT_MARKDOWN_DEFAULT_ATTRIBUTE) != null;
            var slotKey = slotId.trim();
            var slotTemplate = slotTemplates.get(slotKey);
            var cleared = clearedSlots.contains(slotKey);
            var hasOverride = slotTemplate != null && (allowEmpty || StringUtils.isNotNullOrEmpty(slotTemplate));
            if (!cleared && !hasOverride && !useMarkdownDefault) {
                resolvedHtml.append(templateHtml, cursor, startTag.end() + 1);
                cursor = startTag.end() + 1;
                continue;
            }

            var slotOutputFormat = slotType == null ? null : SLOT_OUTPUT_FORMATS.get(slotType);
            if (slotOutputFormat == null) {
                resolvedHtml.append(templateHtml, cursor, startTag.end() + 1);
                cursor = startTag.end() + 1;
                continue;
            }

            var slotValue = cleared || !hasOverride
                    ? ""
                    : renderSlot(slotKey, slotTemplate, slotOutputFormat, processExecutionData, slotContext);
            if (StringUtils.isNullOrEmpty(slotValue)) {
                if (!cleared && !allowEmpty && !useMarkdownDefault) {
                    resolvedHtml.append(templateHtml, cursor, startTag.end() + 1);
                    cursor = startTag.end() + 1;
                    continue;
                }
                slotValue = "";
            }

            if (SLOT_TYPE_IMAGE.equals(slotType)) {
                if (cleared) {
                    var closeTag = startTag.selfClosing() ? null : findMatchingCloseTag(templateHtml, startTag);
                    resolvedHtml.append(templateHtml, cursor, startTag.start());
                    cursor = closeTag == null ? startTag.end() + 1 : closeTag.end() + 1;
                    continue;
                }
                var imageUrl = HtmlUtils.htmlEscape(createAssetUrl(slotId, slotValue));
                var placeholder = protectSlotContent(templateHtml, imageUrl, slotContents);
                resolvedHtml.append(templateHtml, cursor, startTag.start());
                resolvedHtml.append(replaceImageSource(templateHtml, startTag, placeholder));
                cursor = startTag.end() + 1;
                continue;
            }

            if (SLOT_TYPE_TEXT.equals(slotType) || richText) {
                var closeTag = findMatchingCloseTag(templateHtml, startTag);
                if (closeTag == null) {
                    resolvedHtml.append(templateHtml, cursor, startTag.end() + 1);
                    cursor = startTag.end() + 1;
                    continue;
                }

                if (useMarkdownDefault && !cleared && slotValue.isEmpty()) {
                    // The editor reads this source as HTML text. Keep asset defaults in the asset execution context.
                    var source = HtmlUtils.htmlUnescape(templateHtml.substring(startTag.end() + 1, closeTag.start())).strip();
                    slotValue = renderSlot(slotKey, source, slotOutputFormat, processExecutionData, JavascriptExecutionContext.AssetTemplate);
                }

                resolvedHtml.append(templateHtml, cursor, startTag.end() + 1);
                var slotContent = SLOT_TYPE_TEXT.equals(slotType)
                        ? HtmlUtils.htmlEscape(slotValue)
                        : MarkdownRenderer.renderHtml(slotValue);
                resolvedHtml.append(protectSlotContent(templateHtml, slotContent, slotContents));
                cursor = closeTag.start();
                continue;
            }

            resolvedHtml.append(templateHtml, cursor, startTag.end() + 1);
            cursor = startTag.end() + 1;
        }

        return resolvedHtml.toString();
    }

    @Nullable
    private String renderSlot(@Nonnull String slotId,
                              @Nonnull String slotTemplate,
                              @Nonnull TemplateOutputFormat outputFormat,
                              @Nonnull ProcessExecutionData processExecutionData,
                              @Nonnull JavascriptExecutionContext slotContext) throws ProcessNodeExecutionExceptionInvalidConfiguration {
        try {
            return templateRenderService.interpolate(processExecutionData, slotTemplate, outputFormat, slotContext);
        } catch (RuntimeException e) {
            throw new ProcessNodeExecutionExceptionInvalidConfiguration(
                    e,
                    "Der Wert für den Platzhalter (Slot) %s konnte nicht verarbeitet werden.",
                    StringUtils.quote(slotId)
            );
        }
    }

    @Nonnull
    private String protectSlotContent(@Nonnull String templateHtml,
                                      @Nonnull String slotContent,
                                      @Nonnull Map<String, String> slotContents) {
        String placeholder;
        do {
            placeholder = "PROSUNA_SLOT_" + UUID.randomUUID() + "_END";
        } while (templateHtml.contains(placeholder) || slotContent.contains(placeholder) || slotContents.containsKey(placeholder));
        slotContents.put(placeholder, slotContent);
        return placeholder;
    }

    @Nonnull
    private String restoreSlotContents(@Nonnull String renderedHtml,
                                       @Nonnull Map<String, String> slotContents) {
        if (slotContents.isEmpty()) {
            return renderedHtml;
        }

        var pattern = Pattern.compile(String.join("|", slotContents.keySet().stream().map(Pattern::quote).toList()));
        var matcher = pattern.matcher(renderedHtml);
        var result = new StringBuilder();
        // Match only the rendered template, never replacement contents, even if a value contains another placeholder.
        while (matcher.find()) {
            matcher.appendReplacement(result, Matcher.quoteReplacement(slotContents.get(matcher.group())));
        }
        matcher.appendTail(result);
        return result.toString();
    }

    @Nonnull
    private String createAssetUrl(@Nonnull String slotId,
                                  @Nonnull String assetKeyValue) throws ProcessNodeExecutionExceptionInvalidConfiguration {
        try {
            return assetService.createUrl(UUID.fromString(assetKeyValue.trim()));
        } catch (IllegalArgumentException e) {
            throw new ProcessNodeExecutionExceptionInvalidConfiguration(
                    e,
                    "Der Bildplatzhalter (Slot) %s enthält einen ungültigen Dateischlüssel.",
                    StringUtils.quote(slotId)
            );
        }
    }

    @Nullable
    private StartTag parseStartTag(@Nonnull String html, int start) {
        if (start + 1 >= html.length() || html.charAt(start) != '<') {
            return null;
        }

        var nextChar = html.charAt(start + 1);
        if (nextChar == '/' || nextChar == '!' || nextChar == '?') {
            return null;
        }

        var end = findTagEnd(html, start);
        if (end < 0) {
            return null;
        }

        var tagNameStart = start + 1;
        while (tagNameStart < end && Character.isWhitespace(html.charAt(tagNameStart))) {
            tagNameStart++;
        }

        var tagNameEnd = tagNameStart;
        while (tagNameEnd < end && isTagNameCharacter(html.charAt(tagNameEnd))) {
            tagNameEnd++;
        }

        if (tagNameEnd == tagNameStart) {
            return null;
        }

        var tagName = html
                .substring(tagNameStart, tagNameEnd)
                .toLowerCase(Locale.ROOT);
        var selfClosingSlash = findSelfClosingSlash(html, tagNameEnd, end);
        var selfClosing = selfClosingSlash >= 0 || VOID_ELEMENTS.contains(tagName);
        var attributes = parseAttributes(html, tagNameEnd, end);

        return new StartTag(
                start,
                end,
                tagName,
                selfClosing,
                selfClosingSlash,
                attributes
        );
    }

    private int findTagEnd(@Nonnull String html, int tagStart) {
        Character quote = null;
        for (var i = tagStart + 1; i < html.length(); i++) {
            var ch = html.charAt(i);
            if (quote != null) {
                if (ch == quote) {
                    quote = null;
                }
                continue;
            }

            if (ch == '"' || ch == '\'') {
                quote = ch;
                continue;
            }

            if (ch == '>') {
                return i;
            }
        }
        return -1;
    }

    private int findSelfClosingSlash(@Nonnull String html, int tagNameEnd, int tagEnd) {
        var cursor = tagEnd - 1;
        while (cursor >= tagNameEnd && Character.isWhitespace(html.charAt(cursor))) {
            cursor--;
        }
        return cursor >= tagNameEnd && html.charAt(cursor) == '/' ? cursor : -1;
    }

    @Nonnull
    private Map<String, Attribute> parseAttributes(@Nonnull String html, int start, int end) {
        var attributes = new LinkedHashMap<String, Attribute>();
        var cursor = start;

        while (cursor < end) {
            while (cursor < end && Character.isWhitespace(html.charAt(cursor))) {
                cursor++;
            }

            if (cursor >= end || html.charAt(cursor) == '/') {
                cursor++;
                continue;
            }

            var nameStart = cursor;
            while (
                    cursor < end &&
                            !Character.isWhitespace(html.charAt(cursor)) &&
                            html.charAt(cursor) != '=' &&
                            html.charAt(cursor) != '/'
            ) {
                cursor++;
            }
            var nameEnd = cursor;

            if (nameEnd == nameStart) {
                cursor++;
                continue;
            }

            while (cursor < end && Character.isWhitespace(html.charAt(cursor))) {
                cursor++;
            }

            int valueStart = -1;
            int valueEnd = -1;
            String value = null;

            if (cursor < end && html.charAt(cursor) == '=') {
                cursor++;
                while (cursor < end && Character.isWhitespace(html.charAt(cursor))) {
                    cursor++;
                }

                if (cursor < end && (html.charAt(cursor) == '"' || html.charAt(cursor) == '\'')) {
                    var quote = html.charAt(cursor);
                    cursor++;
                    valueStart = cursor;
                    while (cursor < end && html.charAt(cursor) != quote) {
                        cursor++;
                    }
                    valueEnd = cursor;
                    if (cursor < end) {
                        cursor++;
                    }
                } else {
                    valueStart = cursor;
                    while (cursor < end && !Character.isWhitespace(html.charAt(cursor))) {
                        cursor++;
                    }
                    valueEnd = cursor;
                }

                value = HtmlUtils.htmlUnescape(html.substring(valueStart, valueEnd));
            }

            var name = html.substring(nameStart, nameEnd);
            attributes.put(
                    name.toLowerCase(Locale.ROOT),
                    new Attribute(name, value, nameStart, nameEnd, valueStart, valueEnd, cursor)
            );
        }

        return attributes;
    }

    @Nullable
    private CloseTag findMatchingCloseTag(@Nonnull String html,
                                          @Nonnull StartTag startTag) {
        if (startTag.selfClosing()) {
            return null;
        }

        var depth = 1;
        var cursor = startTag.end() + 1;

        while (cursor < html.length()) {
            var nextTagStart = html.indexOf('<', cursor);
            if (nextTagStart < 0) {
                return null;
            }

            if (isCommentStart(html, nextTagStart)) {
                var commentEnd = html.indexOf("-->", nextTagStart + 4);
                cursor = commentEnd < 0 ? html.length() : commentEnd + 3;
                continue;
            }

            var tagEnd = findTagEnd(html, nextTagStart);
            if (tagEnd < 0) {
                return null;
            }

            var closingTagName = parseClosingTagName(html, nextTagStart, tagEnd);
            if (startTag.tagName().equals(closingTagName)) {
                depth--;
                if (depth == 0) {
                    return new CloseTag(nextTagStart, tagEnd);
                }
                cursor = tagEnd + 1;
                continue;
            }

            var nestedStartTag = parseStartTag(html, nextTagStart);
            if (
                    nestedStartTag != null &&
                            startTag.tagName().equals(nestedStartTag.tagName()) &&
                            !nestedStartTag.selfClosing()
            ) {
                depth++;
            }

            cursor = tagEnd + 1;
        }

        return null;
    }

    private boolean isCommentStart(@Nonnull String html, int index) {
        return index + 3 < html.length() && html.startsWith("<!--", index);
    }

    @Nullable
    private String parseClosingTagName(@Nonnull String html, int tagStart, int tagEnd) {
        if (tagStart + 2 >= html.length() || html.charAt(tagStart + 1) != '/') {
            return null;
        }

        var nameStart = tagStart + 2;
        while (nameStart < tagEnd && Character.isWhitespace(html.charAt(nameStart))) {
            nameStart++;
        }

        var nameEnd = nameStart;
        while (nameEnd < tagEnd && isTagNameCharacter(html.charAt(nameEnd))) {
            nameEnd++;
        }

        if (nameEnd == nameStart) {
            return null;
        }

        return html
                .substring(nameStart, nameEnd)
                .toLowerCase(Locale.ROOT);
    }

    private boolean isTagNameCharacter(char ch) {
        return Character.isLetterOrDigit(ch) || ch == '-' || ch == '_' || ch == ':';
    }

    @Nonnull
    private String replaceImageSource(@Nonnull String html, @Nonnull StartTag image, @Nonnull String value) {
        var srcset = image.attribute("srcset");
        if (srcset == null) {
            return setAttribute(html, image, "src", value);
        }

        // The browser prefers candidates from srcset over the selected asset in src.
        var tag = html.substring(image.start(), srcset.nameStart()) + html.substring(srcset.end(), image.end() + 1);
        var tagWithoutSrcset = Objects.requireNonNull(parseStartTag(tag, 0));
        return setAttribute(tag, tagWithoutSrcset, "src", value);
    }

    @Nonnull
    private String setAttribute(@Nonnull String html,
                                @Nonnull StartTag startTag,
                                @Nonnull String attributeName,
                                @Nonnull String value) {
        var escapedValue = HtmlUtils.htmlEscape(value);
        var existingAttribute = startTag.attribute(attributeName);
        if (existingAttribute != null) {
            if (existingAttribute.valueStart() >= 0 && existingAttribute.valueEnd() >= 0) {
                return html.substring(startTag.start(), existingAttribute.valueStart()) +
                        escapedValue +
                        html.substring(existingAttribute.valueEnd(), startTag.end() + 1);
            }

            return html.substring(startTag.start(), existingAttribute.nameStart()) +
                    existingAttribute.name() +
                    "=\"" +
                    escapedValue +
                    "\"" +
                    html.substring(existingAttribute.nameEnd(), startTag.end() + 1);
        }

        var insertIndex = startTag.selfClosingSlash() >= 0 ? startTag.selfClosingSlash() : startTag.end();
        var prefix = insertIndex > startTag.start() && Character.isWhitespace(html.charAt(insertIndex - 1)) ? "" : " ";

        return html.substring(startTag.start(), insertIndex) +
                prefix +
                attributeName +
                "=\"" +
                escapedValue +
                "\"" +
                html.substring(insertIndex, startTag.end() + 1);
    }

    private record StartTag(int start,
                            int end,
                            @Nonnull String tagName,
                            boolean selfClosing,
                            int selfClosingSlash,
                            @Nonnull Map<String, Attribute> attributes) {
        @Nullable
        private Attribute attribute(@Nonnull String name) {
            return attributes.get(name.toLowerCase(Locale.ROOT));
        }

        @Nullable
        private String attributeValue(@Nonnull String name) {
            var attribute = attribute(name);
            return attribute == null ? null : attribute.value();
        }
    }

    private record Attribute(@Nonnull String name,
                             @Nullable String value,
                             int nameStart,
                             int nameEnd,
                             int valueStart,
                             int valueEnd,
                             int end) {
    }

    private record CloseTag(int start, int end) {
    }
}
