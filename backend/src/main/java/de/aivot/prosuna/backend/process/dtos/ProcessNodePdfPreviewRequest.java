package de.aivot.prosuna.backend.process.dtos;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import jakarta.validation.constraints.NotNull;

import java.util.Map;
import java.util.Set;
import java.util.UUID;

public record ProcessNodePdfPreviewRequest(
        @Nonnull @NotNull UUID assetKey,
        @Nullable Map<String, String> slots,
        @Nullable Set<String> clearedSlots,
        @Nonnull @NotNull ProcessNodePdfPreviewTestValues testData
) {
}
