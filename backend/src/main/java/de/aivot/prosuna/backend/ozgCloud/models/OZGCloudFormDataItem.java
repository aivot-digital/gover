package de.aivot.prosuna.backend.ozgCloud.models;

import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import java.util.List;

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
}
