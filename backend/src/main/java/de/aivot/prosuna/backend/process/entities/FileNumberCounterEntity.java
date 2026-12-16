package de.aivot.prosuna.backend.process.entities;

import jakarta.annotation.Nonnull;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** The last counter value issued for a file number series, see {@code FileNumberGeneratorService}. */
@Entity
@Table(name = "file_number_counters")
public class FileNumberCounterEntity {
    @Id
    @Nonnull
    private String series;

    @Nonnull
    private Long lastValue;

    public FileNumberCounterEntity() {
        series = "";
        lastValue = 0L;
    }

    public FileNumberCounterEntity(@Nonnull String series, @Nonnull Long lastValue) {
        this.series = series;
        this.lastValue = lastValue;
    }

    @Nonnull
    public String getSeries() {
        return series;
    }

    public FileNumberCounterEntity setSeries(@Nonnull String series) {
        this.series = series;
        return this;
    }

    @Nonnull
    public Long getLastValue() {
        return lastValue;
    }

    public FileNumberCounterEntity setLastValue(@Nonnull Long lastValue) {
        this.lastValue = lastValue;
        return this;
    }
}
