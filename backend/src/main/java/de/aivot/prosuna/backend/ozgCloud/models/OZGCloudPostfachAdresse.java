package de.aivot.prosuna.backend.ozgCloud.models;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.aivot.prosuna.backend.ozgCloud.enums.OZGCloudPostfachAdresseType;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

public record OZGCloudPostfachAdresse(
        @Nonnull
        Identifier identifier,
        @Nonnull
        OZGCloudPostfachAdresseType type
) {
    /** At least one value is required. OZG-Cloud rejects explicit null values. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Identifier(@Nullable String postfachId, @Nullable String inboxReference) {
    }
}
