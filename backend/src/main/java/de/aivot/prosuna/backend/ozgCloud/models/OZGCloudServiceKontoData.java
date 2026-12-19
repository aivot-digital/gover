package de.aivot.prosuna.backend.ozgCloud.models;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.aivot.prosuna.backend.ozgCloud.enums.OZGCloudServiceKontoType;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record OZGCloudServiceKontoData(
        @Nonnull
        OZGCloudServiceKontoType type,
        @Nullable
        String trustLevel, // STORK-QAA-Level-X
        @Nonnull
        OZGCloudPostfachAdresse postfachAddress
) {
}
