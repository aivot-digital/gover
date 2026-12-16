package de.aivot.prosuna.backend.process.projections;

public interface ProcessChangeTableSizeProjection {
    String getTableName();

    /**
     * Disk size of the table in bytes, including its indexes and the compressed storage of large values (TOAST).
     */
    long getBytes();
}
