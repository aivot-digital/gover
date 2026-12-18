package de.aivot.prosuna.backend.ozgCloud.models;

import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import java.util.List;

/** OZG-Cloud rejects the whole request if an item has neither a value nor {@link #formItems}. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record OZGCloudFormDataItem(
        @Nonnull
        String name,
        @Nonnull
        String label,
        @Nullable
        String stringValue,
        @Nullable
        Number numberValue,
        @Nullable
        String dateValue,
        @Nullable
        Boolean booleanValue,
        @Nullable
        List<OZGCloudFormDataItem> formItems
) {
    @Nonnull
    public static OZGCloudFormDataItem text(@Nonnull String name, @Nonnull String label, @Nonnull String value) {
        return new OZGCloudFormDataItem(name, label, value, null, null, null, null);
    }

    @Nonnull
    public static OZGCloudFormDataItem section(@Nonnull String name, @Nonnull String label, @Nonnull List<OZGCloudFormDataItem> items) {
        return new OZGCloudFormDataItem(name, label, null, null, null, null, items);
    }
}
