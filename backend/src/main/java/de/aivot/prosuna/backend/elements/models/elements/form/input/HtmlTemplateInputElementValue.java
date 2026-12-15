package de.aivot.prosuna.backend.elements.models.elements.form.input;

import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.annotation.Nullable;

import java.io.Serializable;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public class HtmlTemplateInputElementValue implements Serializable {
    @Nullable
    private String assetKey;

    @Nullable
    private Map<String, String> slots;

    @Nullable
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    private Set<String> clearedSlots;

    @Nullable
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private HtmlTemplatePreviewTestData previewTestData;

    @Override
    public boolean equals(Object o) {
        if (o == null || getClass() != o.getClass()) return false;
        HtmlTemplateInputElementValue that = (HtmlTemplateInputElementValue) o;
        return Objects.equals(assetKey, that.assetKey) && Objects.equals(slots, that.slots)
                && Objects.equals(clearedSlots, that.clearedSlots)
                && Objects.equals(previewTestData, that.previewTestData);
    }

    @Override
    public int hashCode() {
        return Objects.hash(assetKey, slots, clearedSlots, previewTestData);
    }

    @Nullable
    public String getAssetKey() {
        return assetKey;
    }

    public HtmlTemplateInputElementValue setAssetKey(@Nullable String assetKey) {
        this.assetKey = assetKey;
        return this;
    }

    @Nullable
    public Map<String, String> getSlots() {
        return slots;
    }

    public HtmlTemplateInputElementValue setSlots(@Nullable Map<String, String> slots) {
        this.slots = slots;
        return this;
    }

    @Nullable
    public Set<String> getClearedSlots() {
        return clearedSlots;
    }

    public HtmlTemplateInputElementValue setClearedSlots(@Nullable Set<String> clearedSlots) {
        this.clearedSlots = clearedSlots == null || clearedSlots.isEmpty() ? null : clearedSlots;
        return this;
    }

    @Nullable
    public HtmlTemplatePreviewTestData getPreviewTestData() {
        return previewTestData;
    }

    public HtmlTemplateInputElementValue setPreviewTestData(@Nullable HtmlTemplatePreviewTestData previewTestData) {
        this.previewTestData = previewTestData;
        return this;
    }
}
