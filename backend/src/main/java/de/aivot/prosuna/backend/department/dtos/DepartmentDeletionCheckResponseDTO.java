package de.aivot.prosuna.backend.department.dtos;

/**
 * What currently keeps a department from being deleted.
 *
 * @param managedProcessCount The number of processes the department manages, including the ones the requesting
 *                            account may not read.
 */
public record DepartmentDeletionCheckResponseDTO(
        long managedProcessCount
) {
}
