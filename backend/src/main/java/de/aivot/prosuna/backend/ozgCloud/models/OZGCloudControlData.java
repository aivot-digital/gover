package de.aivot.prosuna.backend.ozgCloud.models;

import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import java.util.List;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record OZGCloudControlData(
        @Nonnull
        String transactionId,
        @Nonnull
        String zustaendigeStelle,
        @Nonnull
        List<String> leikaIds,
        @Nonnull
        String formId,
        @Nonnull
        String name,
        @Nullable
        OZGCloudServiceKontoData serviceKonto,
        @Nonnull
        Representations representations
) {
    /** Names of transmitted files with a special meaning. They must match the file names of the request. */
    public record Representations(@Nonnull String formDataPdf) {
    }
}
