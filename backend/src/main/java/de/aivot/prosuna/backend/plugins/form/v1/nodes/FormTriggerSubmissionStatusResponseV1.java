package de.aivot.prosuna.backend.plugins.form.v1.nodes;

import jakarta.annotation.Nonnull;

public record FormTriggerSubmissionStatusResponseV1(
        @Nonnull String startedProcessAccessKey,
        @Nonnull String caseNumber
) {
}
