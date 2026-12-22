package de.aivot.prosuna.backend.elements.models.elements.form.content;

import com.fasterxml.jackson.annotation.JsonProperty;
import de.aivot.prosuna.backend.elements.models.elements.BaseFormElement;
import de.aivot.prosuna.backend.enums.ElementType;
import de.aivot.prosuna.backend.utils.StringUtils;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

public class ProcessAttachmentDisplayContentElement extends BaseFormElement {
    @Nullable
    private String attachmentSetKey;
    @Nullable
    private String label;
    @Nullable
    private String hint;
    @Nullable
    private List<Attachment> taskAttachments;

    public ProcessAttachmentDisplayContentElement() {
        super(ElementType.ProcessAttachmentDisplay);
    }

    @Nonnull
    @Override
    public Map<String, List<String>> validateConfiguration() {
        var errors = super.validateConfiguration();
        if (taskAttachments == null && StringUtils.isNullOrEmpty(attachmentSetKey) && !hasOverride()) {
            addConfigurationError(errors, "attachmentSetKey", "Wählen Sie den Anlagensatz aus, dessen Anlagen angezeigt werden sollen.");
        }
        return errors;
    }

    @Override
    public boolean equals(Object o) {
        if (o == null || getClass() != o.getClass()) return false;
        if (!super.equals(o)) return false;

        ProcessAttachmentDisplayContentElement that = (ProcessAttachmentDisplayContentElement) o;
        return Objects.equals(attachmentSetKey, that.attachmentSetKey) &&
               Objects.equals(label, that.label) &&
               Objects.equals(hint, that.hint) &&
               Objects.equals(taskAttachments, that.taskAttachments);
    }

    @Override
    public int hashCode() {
        int result = super.hashCode();
        result = 31 * result + Objects.hashCode(attachmentSetKey);
        result = 31 * result + Objects.hashCode(label);
        result = 31 * result + Objects.hashCode(hint);
        result = 31 * result + Objects.hashCode(taskAttachments);
        return result;
    }

    /**
     * The display is tied to an attachment set key instead of a filename because generated and uploaded
     * files can be renamed, duplicated, or replaced while the set key remains the stable process contract.
     */
    @Nullable
    public String getAttachmentSetKey() {
        return attachmentSetKey;
    }

    public ProcessAttachmentDisplayContentElement setAttachmentSetKey(@Nullable String attachmentSetKey) {
        this.attachmentSetKey = attachmentSetKey;
        return this;
    }

    @Nullable
    public String getLabel() {
        return label;
    }

    public ProcessAttachmentDisplayContentElement setLabel(@Nullable String label) {
        this.label = label;
        return this;
    }

    @Nullable
    public String getHint() {
        return hint;
    }

    public ProcessAttachmentDisplayContentElement setHint(@Nullable String hint) {
        this.hint = hint;
        return this;
    }

    /** A fixed list supplied by the task provider. Authored layouts cannot grant access to individual files. */
    @Nullable
    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    public List<Attachment> getTaskAttachments() {
        return taskAttachments;
    }

    public ProcessAttachmentDisplayContentElement setTaskAttachments(@Nonnull List<Attachment> taskAttachments) {
        this.taskAttachments = List.copyOf(taskAttachments);
        return this;
    }

    public record Attachment(@Nonnull UUID key, @Nonnull String fileName) {
    }
}
