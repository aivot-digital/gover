package de.aivot.prosuna.backend.elements.models.elements.form.content;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.aivot.prosuna.backend.elements.models.elements.BaseFormElement;
import de.aivot.prosuna.backend.enums.ElementType;
import de.aivot.prosuna.backend.utils.StringUtils;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import java.util.List;
import java.util.Map;
import java.util.Objects;

public class HeadlineContentElement extends BaseFormElement {
    @Nullable
    private String content;
    @Nullable
    private Boolean small;
    @Nullable
    private Boolean uppercase;
    /** Only generated headings have an origin. Copies keep it even when their element IDs change. */
    @Nullable
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private Origin origin;

    public enum Origin {
        ReviewArea, FormSection
    }

    public HeadlineContentElement() {
        super(ElementType.Headline);
    }

    @Nonnull
    @Override
    public Map<String, List<String>> validateConfiguration() {
        var errors = super.validateConfiguration();
        if (StringUtils.isNullOrEmpty(content) && !hasOverride()) {
            addConfigurationError(errors, "content", "Geben Sie eine Überschrift ein.");
        }
        return errors;
    }

    // region Hash & Equals

    @Override
    public boolean equals(Object o) {
        if (o == null || getClass() != o.getClass()) return false;
        if (!super.equals(o)) return false;

        HeadlineContentElement headline = (HeadlineContentElement) o;
        return Objects.equals(content, headline.content) && Objects.equals(small, headline.small)
                && Objects.equals(uppercase, headline.uppercase) && origin == headline.origin;
    }

    @Override
    public int hashCode() {
        int result = super.hashCode();
        result = 31 * result + Objects.hashCode(content);
        result = 31 * result + Objects.hashCode(small);
        result = 31 * result + Objects.hashCode(uppercase);
        result = 31 * result + Objects.hashCode(origin);
        return result;
    }

    // endregion

    // region Getters & Setters

    @Nullable
    public String getContent() {
        return content;
    }

    @Nonnull
    public String getResolvedContent() {
        if (StringUtils.isNotNullOrEmpty(content)) {
            return content;
        }
        return "Überschrift";
    }

    public HeadlineContentElement setContent(@Nullable String content) {
        this.content = content;
        return this;
    }

    @Nullable
    public Boolean getSmall() {
        return small;
    }

    public HeadlineContentElement setSmall(@Nullable Boolean small) {
        this.small = small;
        return this;
    }

    @Nullable
    public Boolean getUppercase() {
        return uppercase;
    }

    public HeadlineContentElement setUppercase(@Nullable Boolean uppercase) {
        this.uppercase = uppercase;
        return this;
    }

    @Nullable
    public Origin getOrigin() {
        return origin;
    }

    @Nonnull
    public HeadlineContentElement setOrigin(@Nullable Origin origin) {
        this.origin = origin;
        return this;
    }

    // endregion
}
