package de.aivot.prosuna.backend.process.models;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import java.util.Map;

public interface ProcessInterventionAttachmentProjection {
    @Nonnull
    Long getProcessInstanceId();

    @Nonnull
    Map<String, Object> getDetails();

    @Nullable
    String getActor();
}
