package de.aivot.prosuna.backend.process.projections;

import jakarta.annotation.Nonnull;

import java.time.LocalDate;

public interface ProcessActivityProjection {
    @Nonnull LocalDate getPeriodStart();
    @Nonnull LocalDate getPeriodEnd();
    long getStarted();
    long getStillRunning();
    long getCompleted();
    long getAborted();
}
