package de.aivot.prosuna.backend.elements.models.elements.layout;

import de.aivot.prosuna.backend.elements.models.elements.BaseFormElement;
import de.aivot.prosuna.backend.enums.ElementType;
import de.aivot.prosuna.backend.utils.StringUtils;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Refers to the UI definition of another node of the same process version. The reference is replaced by the current
 * structure of its source whenever a node configuration is derived, so it never reaches tasks or forms.
 */
public class UiStructureReferenceElement extends BaseFormElement {
    /**
     * The data key identifies the node, because node IDs change when a process version is copied.
     */
    @Nullable
    private String sourceNodeDataKey;
    @Nullable
    private String sourceFieldId;
    /**
     * The element of the UI definition to use. The complete UI definition is used if it is missing.
     */
    @Nullable
    private String sourceElementId;

    public UiStructureReferenceElement() {
        super(ElementType.UiStructureReference);
    }

    @Nonnull
    @Override
    public Map<String, List<String>> validateConfiguration() {
        var errors = super.validateConfiguration();
        if (!hasSource()) {
            addConfigurationError(errors, "sourceNodeDataKey", "Wählen Sie die Quelle der UI-Definition aus.");
        }
        return errors;
    }

    public boolean hasSource() {
        return StringUtils.isNotNullOrEmpty(sourceNodeDataKey) && StringUtils.isNotNullOrEmpty(sourceFieldId);
    }

    // region Hash & Equals

    @Override
    public boolean equals(Object o) {
        if (o == null || getClass() != o.getClass()) return false;
        if (!super.equals(o)) return false;

        UiStructureReferenceElement that = (UiStructureReferenceElement) o;
        return Objects.equals(sourceNodeDataKey, that.sourceNodeDataKey) &&
                Objects.equals(sourceFieldId, that.sourceFieldId) &&
                Objects.equals(sourceElementId, that.sourceElementId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(super.hashCode(), sourceNodeDataKey, sourceFieldId, sourceElementId);
    }

    // endregion

    // region Getters & Setters

    @Nullable
    public String getSourceNodeDataKey() {
        return sourceNodeDataKey;
    }

    public UiStructureReferenceElement setSourceNodeDataKey(@Nullable String sourceNodeDataKey) {
        this.sourceNodeDataKey = sourceNodeDataKey;
        return this;
    }

    @Nullable
    public String getSourceFieldId() {
        return sourceFieldId;
    }

    public UiStructureReferenceElement setSourceFieldId(@Nullable String sourceFieldId) {
        this.sourceFieldId = sourceFieldId;
        return this;
    }

    @Nullable
    public String getSourceElementId() {
        return sourceElementId;
    }

    public UiStructureReferenceElement setSourceElementId(@Nullable String sourceElementId) {
        this.sourceElementId = sourceElementId;
        return this;
    }

    // endregion
}
