package de.aivot.prosuna.backend.elements.models.elements.form.content;

import de.aivot.prosuna.backend.elements.models.elements.BaseFormElement;
import de.aivot.prosuna.backend.enums.ElementType;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.springframework.web.util.UriUtils;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

public class ImageContentElement extends BaseFormElement {
    private static final Pattern ASSET_KEY_PATH = Pattern.compile(
            "/api/public/assets/[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}/?");
    private static final Pattern ASSET_FILE_PATH = Pattern.compile("/api/public/assets/[0-9]+/files/.+");
    private static final Pattern ASSET_REFERENCE = Pattern.compile("((?:(?i:https?):)?//[^/?#]+)?(/[^?#]*)");
    private static final Pattern ENCODED_PERCENT_ESCAPE = Pattern.compile("%25(?=[0-9a-fA-F]{2})");
    private static final Pattern INLINE_PNG = Pattern.compile("data:image/png;base64,[A-Za-z0-9+/]+={0,2}");

    @Nullable
    private Integer height;
    @Nullable
    private Integer width;
    @Nullable
    private String src;
    @Nullable
    private String caption;
    @Nullable
    private String alt;

    public ImageContentElement() {
        super(ElementType.Image);
    }

    @Nonnull
    @Override
    public Map<String, List<String>> validateConfiguration() {
        var errors = super.validateConfiguration();
        // A missing alternative text stays an editor hint, because purely decorative images do not need one.
        if (!hasOverride() && parseAssetReference(src) == null) {
            addConfigurationError(errors, "src", "Wählen Sie ein öffentliches Bild aus „Dateien und Medien“ aus.");
        }
        return errors;
    }

    @Nullable
    public String resolveImageSource(@Nonnull String prosunaOrigin) {
        var source = parseAssetReference(src);
        if (source == null) {
            // The payment preset builds its QR code entirely in memory.
            return src != null && INLINE_PNG.matcher(src).matches() ? src : null;
        }

        var origin = URI.create(prosunaOrigin).resolve("/");
        var resolved = origin.resolve(source);
        if (origin.getHost() == null || !origin.getHost().equalsIgnoreCase(resolved.getHost())
                || !origin.getScheme().equalsIgnoreCase(resolved.getScheme())
                || getOriginPort(origin) != getOriginPort(resolved)) {
            return null;
        }

        var path = source.getRawPath();
        if (ASSET_KEY_PATH.matcher(path).matches() && !path.endsWith("/")) {
            path += "/";
        }
        return origin.resolve(path).toASCIIString();
    }

    private static int getOriginPort(@Nonnull URI uri) {
        if (uri.getPort() != -1) {
            return uri.getPort();
        }
        if ("https".equalsIgnoreCase(uri.getScheme())) {
            return 443;
        }
        if ("http".equalsIgnoreCase(uri.getScheme())) {
            return 80;
        }
        return -1;
    }

    @Nullable
    private static URI parseAssetReference(@Nullable String src) {
        if (src == null) {
            return null;
        }

        var reference = ASSET_REFERENCE.matcher(src.trim());
        if (!reference.matches()) {
            return null;
        }

        try {
            // Legacy file links can mix raw filename characters with existing URL escapes.
            var encodedPath = UriUtils.encodePath(reference.group(2), StandardCharsets.UTF_8);
            var pathWithEscapes = ENCODED_PERCENT_ESCAPE.matcher(encodedPath).replaceAll("%");
            var prefix = Objects.requireNonNullElse(reference.group(1), "");
            var source = URI.create(prefix + pathWithEscapes).normalize();
            var path = source.getRawPath();
            if (source.getRawUserInfo() == null && path != null
                    && (ASSET_KEY_PATH.matcher(path).matches() || ASSET_FILE_PATH.matcher(path).matches())) {
                return source;
            }
        } catch (IllegalArgumentException ignored) {
            // Legacy image sources were entered as free text.
        }
        return null;
    }

    @Override
    public boolean equals(Object o) {
        if (o == null || getClass() != o.getClass()) return false;
        if (!super.equals(o)) return false;

        ImageContentElement image = (ImageContentElement) o;
        return Objects.equals(height, image.height) && Objects.equals(width, image.width) && Objects.equals(src, image.src) && Objects.equals(caption, image.caption) && Objects.equals(alt, image.alt);
    }

    @Override
    public int hashCode() {
        int result = super.hashCode();
        result = 31 * result + Objects.hashCode(height);
        result = 31 * result + Objects.hashCode(width);
        result = 31 * result + Objects.hashCode(src);
        result = 31 * result + Objects.hashCode(caption);
        result = 31 * result + Objects.hashCode(alt);
        return result;
    }

    @Nullable
    public Integer getHeight() {
        return height;
    }

    public ImageContentElement setHeight(@Nullable Integer height) {
        this.height = height;
        return this;
    }

    @Nullable
    public Integer getWidth() {
        return width;
    }

    public ImageContentElement setWidth(@Nullable Integer width) {
        this.width = width;
        return this;
    }

    @Nullable
    public String getSrc() {
        return src;
    }

    public ImageContentElement setSrc(@Nullable String src) {
        this.src = src;
        return this;
    }

    @Nullable
    public String getCaption() {
        return caption;
    }

    public ImageContentElement setCaption(@Nullable String caption) {
        this.caption = caption;
        return this;
    }

    @Nullable
    public String getAlt() {
        return alt;
    }

    public ImageContentElement setAlt(@Nullable String alt) {
        this.alt = alt;
        return this;
    }
}
