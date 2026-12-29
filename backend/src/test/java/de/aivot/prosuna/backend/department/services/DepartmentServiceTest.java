package de.aivot.prosuna.backend.department.services;

import de.aivot.prosuna.backend.department.entities.DepartmentEntity;
import de.aivot.prosuna.backend.department.entities.VDepartmentShadowedEntity;
import de.aivot.prosuna.backend.department.repositories.DepartmentRepository;
import de.aivot.prosuna.backend.department.repositories.VDepartmentShadowedRepository;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.process.repositories.ProcessRepository;
import de.aivot.prosuna.backend.system.services.SystemService;
import de.aivot.prosuna.backend.theme.repositories.ThemeRepository;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DepartmentServiceTest {
    @Test
    void createShouldRejectMissingParentDepartment() {
        var departmentRepository = mock(DepartmentRepository.class);
        when(departmentRepository.findById(42)).thenReturn(Optional.empty());

        var service = createService(departmentRepository);

        var entity = new DepartmentEntity()
                .setName("Organisationseinheit")
                .setParentDepartmentId(42);

        var exception = assertThrows(ResponseException.class, () -> service.create(entity));

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatus());
        assertEquals("Die ausgewählte übergeordnete Organisationseinheit existiert nicht.", exception.getTitle());
        verify(departmentRepository, never()).save(any(DepartmentEntity.class));
    }

    @Test
    void createShouldNormalizeValidSupportPhoneNumbers() throws ResponseException {
        var departmentRepository = mock(DepartmentRepository.class);
        when(departmentRepository.findById(42)).thenReturn(Optional.of(parentDepartment()));
        when(departmentRepository.save(any(DepartmentEntity.class))).thenAnswer(invocation -> invocation.getArgument(0));

        var service = createService(departmentRepository);

        var entity = childDepartment()
                .setSpecialSupportPhone("+49 30 123456")
                .setTechnicalSupportPhone("+49 40 123456");

        var createdDepartment = service.create(entity);

        assertEquals("+4930123456", createdDepartment.getSpecialSupportPhone());
        assertEquals("+4940123456", createdDepartment.getTechnicalSupportPhone());
    }

    @Test
    void createShouldRejectInvalidSupportPhoneNumbers() {
        var departmentRepository = mock(DepartmentRepository.class);
        when(departmentRepository.findById(42)).thenReturn(Optional.of(parentDepartment()));

        var service = createService(departmentRepository);

        var entity = childDepartment()
                .setSpecialSupportPhone("030 123456");

        var exception = assertThrows(ResponseException.class, () -> service.create(entity));

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatus());
        assertEquals(
                "Bitte geben Sie für „Kontakt-Telefonnummer für fachliche Unterstützung“ eine gültige Telefonnummer mit Ländervorwahl ein.",
                exception.getTitle()
        );
        verify(departmentRepository, never()).save(any(DepartmentEntity.class));
    }

    @Test
    void createShouldRejectPossibleButInvalidSupportPhoneNumbers() {
        var departmentRepository = mock(DepartmentRepository.class);
        when(departmentRepository.findById(42)).thenReturn(Optional.of(parentDepartment()));

        var service = createService(departmentRepository);

        var entity = childDepartment()
                .setSpecialSupportPhone("+49 1234");

        var exception = assertThrows(ResponseException.class, () -> service.create(entity));

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatus());
        assertEquals(
                "Bitte geben Sie für „Kontakt-Telefonnummer für fachliche Unterstützung“ eine gültige Telefonnummer mit Ländervorwahl ein.",
                exception.getTitle()
        );
        verify(departmentRepository, never()).save(any(DepartmentEntity.class));
    }

    @Test
    void createShouldRejectSupportPhoneNumbersWithExtensions() {
        var departmentRepository = mock(DepartmentRepository.class);
        when(departmentRepository.findById(42)).thenReturn(Optional.of(parentDepartment()));

        var service = createService(departmentRepository);

        var entity = childDepartment()
                .setSpecialSupportPhone("+49 30 123456 ext. 7");

        var exception = assertThrows(ResponseException.class, () -> service.create(entity));

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatus());
        verify(departmentRepository, never()).save(any(DepartmentEntity.class));
    }

    @Test
    void updateShouldAllowUnchangedLegacySupportPhoneNumbers() throws ResponseException {
        var departmentRepository = mock(DepartmentRepository.class);
        var existingDepartment = childDepartment()
                .setId(5)
                .setSpecialSupportPhone("030 123456");
        when(departmentRepository.findById(5)).thenReturn(Optional.of(existingDepartment));
        when(departmentRepository.findById(42)).thenReturn(Optional.of(parentDepartment()));
        when(departmentRepository.save(any(DepartmentEntity.class))).thenAnswer(invocation -> invocation.getArgument(0));

        var service = createService(departmentRepository);

        var updatedDepartment = childDepartment()
                .setSpecialSupportPhone("030 123456");

        var savedDepartment = service.update(5, updatedDepartment);

        assertEquals("030 123456", savedDepartment.getSpecialSupportPhone());
    }

    @Test
    void updateShouldAllowTrimmedUnchangedLegacySupportPhoneNumbers() throws ResponseException {
        var departmentRepository = mock(DepartmentRepository.class);
        var existingDepartment = childDepartment()
                .setId(5)
                .setSpecialSupportPhone(" 030 123456 ");
        when(departmentRepository.findById(5)).thenReturn(Optional.of(existingDepartment));
        when(departmentRepository.findById(42)).thenReturn(Optional.of(parentDepartment()));
        when(departmentRepository.save(any(DepartmentEntity.class))).thenAnswer(invocation -> invocation.getArgument(0));

        var service = createService(departmentRepository);

        var updatedDepartment = childDepartment()
                .setSpecialSupportPhone("030 123456");

        var savedDepartment = service.update(5, updatedDepartment);

        assertEquals(" 030 123456 ", savedDepartment.getSpecialSupportPhone());
    }

    @Test
    void updateShouldRejectChangedLegacySupportPhoneNumbers() {
        var departmentRepository = mock(DepartmentRepository.class);
        var existingDepartment = childDepartment()
                .setId(5)
                .setSpecialSupportPhone("030 123456");
        when(departmentRepository.findById(5)).thenReturn(Optional.of(existingDepartment));
        when(departmentRepository.findById(42)).thenReturn(Optional.of(parentDepartment()));

        var service = createService(departmentRepository);

        var updatedDepartment = childDepartment()
                .setSpecialSupportPhone("030 654321");

        var exception = assertThrows(ResponseException.class, () -> service.update(5, updatedDepartment));

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatus());
        verify(departmentRepository, never()).save(any(DepartmentEntity.class));
    }

    @Test
    void deleteShouldRejectDepartmentsThatStillManageProcesses() {
        var departmentRepository = mock(DepartmentRepository.class);
        var processRepository = mock(ProcessRepository.class);
        var department = childDepartment();
        when(departmentRepository.findById(department.getId())).thenReturn(Optional.of(department));
        when(processRepository.existsByDepartmentId(department.getId())).thenReturn(true);

        var service = createService(departmentRepository, processRepository);

        var exception = assertThrows(ResponseException.class, () -> service.delete(department.getId()));

        assertEquals(HttpStatus.CONFLICT, exception.getStatus());
        assertEquals(
                "Die Organisationseinheit verwaltet noch einen oder mehrere Prozesse und kann deshalb nicht gelöscht werden.",
                exception.getTitle()
        );
        verify(departmentRepository, never()).delete(any(DepartmentEntity.class));
    }

    @Test
    void deleteShouldRemoveDepartmentsWithoutProcesses() throws ResponseException {
        var departmentRepository = mock(DepartmentRepository.class);
        var processRepository = mock(ProcessRepository.class);
        var department = childDepartment();
        when(departmentRepository.findById(department.getId())).thenReturn(Optional.of(department));
        when(processRepository.existsByDepartmentId(department.getId())).thenReturn(false);

        createService(departmentRepository, processRepository).delete(department.getId());

        verify(departmentRepository).delete(department);
    }

    @Test
    void countManagedProcessesShouldCountEveryProcessOfTheDepartment() {
        var processRepository = mock(ProcessRepository.class);
        when(processRepository.countByDepartmentId(42)).thenReturn(3L);

        var count = createService(mock(DepartmentRepository.class), processRepository).countManagedProcesses(42);

        assertEquals(3L, count);
    }

    @Test
    void deleteShouldStoreInheritedSettingsOnSubDepartmentsBeforeTheyMoveToTheTopLevel() throws ResponseException {
        var departmentRepository = mock(DepartmentRepository.class);
        var shadowedDepartmentRepository = mock(VDepartmentShadowedRepository.class);
        var department = parentDepartment();
        var subDepartment = new DepartmentEntity()
                .setId(43)
                .setName("Untergeordnete Organisationseinheit")
                .setParentDepartmentId(department.getId())
                .setDepth(1)
                .setPostalAddress("Eigene Anschrift")
                .setTechnicalSupportPhone("+4930111111");
        var effective = new VDepartmentShadowedEntity()
                .setPostalAddress("Geerbte Anschrift")
                .setTechnicalSupportEmail("technik@example.org")
                .setTechnicalSupportPhone("+4930222222")
                .setTechnicalSupportInfo("Geerbter Hinweis zur technischen Hilfe")
                .setSpecialSupportEmail("fach@example.org")
                .setSpecialSupportPhone("+4930333333")
                .setSpecialSupportInfo("Geerbter Hinweis zur fachlichen Hilfe")
                .setImprint("Geerbtes Impressum")
                .setCommonPrivacy("Geerbte Datenschutzerklärung")
                .setCommonAccessibility("Geerbte Barrierefreiheitserklärung")
                .setDefaultMailSignature("Geerbte Signatur")
                .setThemeId(7);
        when(departmentRepository.findById(department.getId())).thenReturn(Optional.of(department));
        when(departmentRepository.findAllByParentDepartmentId(department.getId())).thenReturn(List.of(subDepartment));
        when(shadowedDepartmentRepository.findById(subDepartment.getId())).thenReturn(Optional.of(effective));

        createService(departmentRepository, mock(ProcessRepository.class), shadowedDepartmentRepository)
                .delete(department.getId());

        // Own settings win; everything the sub-department only inherited becomes its own.
        assertEquals("Eigene Anschrift", subDepartment.getPostalAddress());
        assertEquals("+4930111111", subDepartment.getTechnicalSupportPhone());
        assertEquals("technik@example.org", subDepartment.getTechnicalSupportEmail());
        assertEquals("Geerbter Hinweis zur technischen Hilfe", subDepartment.getTechnicalSupportInfo());
        assertEquals("fach@example.org", subDepartment.getSpecialSupportEmail());
        assertEquals("+4930333333", subDepartment.getSpecialSupportPhone());
        assertEquals("Geerbter Hinweis zur fachlichen Hilfe", subDepartment.getSpecialSupportInfo());
        assertEquals("Geerbtes Impressum", subDepartment.getImprint());
        assertEquals("Geerbte Datenschutzerklärung", subDepartment.getCommonPrivacy());
        assertEquals("Geerbte Barrierefreiheitserklärung", subDepartment.getCommonAccessibility());
        assertEquals("Geerbte Signatur", subDepartment.getDefaultMailSignature());
        assertEquals(7, subDepartment.getThemeId());
        assertNull(subDepartment.getParentDepartmentId());

        var order = inOrder(departmentRepository);
        order.verify(departmentRepository).save(subDepartment);
        order.verify(departmentRepository).delete(department);
    }

    @Test
    void deleteShouldLeaveSubDepartmentsUnchangedWhenProcessesBlockTheDeletion() {
        var departmentRepository = mock(DepartmentRepository.class);
        var processRepository = mock(ProcessRepository.class);
        var department = parentDepartment();
        when(departmentRepository.findById(department.getId())).thenReturn(Optional.of(department));
        when(processRepository.existsByDepartmentId(department.getId())).thenReturn(true);

        var service = createService(departmentRepository, processRepository);

        assertThrows(ResponseException.class, () -> service.delete(department.getId()));

        verify(departmentRepository, never()).findAllByParentDepartmentId(any());
        verify(departmentRepository, never()).save(any(DepartmentEntity.class));
    }

    private static DepartmentService createService(DepartmentRepository departmentRepository) {
        return createService(departmentRepository, mock(ProcessRepository.class));
    }

    private static DepartmentService createService(DepartmentRepository departmentRepository,
                                                   ProcessRepository processRepository) {
        return createService(departmentRepository, processRepository, mock(VDepartmentShadowedRepository.class));
    }

    private static DepartmentService createService(DepartmentRepository departmentRepository,
                                                   ProcessRepository processRepository,
                                                   VDepartmentShadowedRepository shadowedDepartmentRepository) {
        return new DepartmentService(
                departmentRepository,
                mock(ThemeRepository.class),
                mock(SystemService.class),
                processRepository,
                shadowedDepartmentRepository
        );
    }

    private static DepartmentEntity parentDepartment() {
        return new DepartmentEntity()
                .setId(42)
                .setName("Parent Department")
                .setDepth(0);
    }

    private static DepartmentEntity childDepartment() {
        return new DepartmentEntity()
                .setName("Organisationseinheit")
                .setParentDepartmentId(42)
                .setDepth(1);
    }
}
