package de.aivot.prosuna.backend.department.services;

import de.aivot.prosuna.backend.department.entities.DepartmentEntity;
import de.aivot.prosuna.backend.department.entities.VDepartmentShadowedEntity;
import de.aivot.prosuna.backend.department.repositories.DepartmentRepository;
import de.aivot.prosuna.backend.department.repositories.VDepartmentShadowedRepository;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.lib.models.Filter;
import de.aivot.prosuna.backend.lib.services.EntityService;
import de.aivot.prosuna.backend.process.repositories.ProcessRepository;
import de.aivot.prosuna.backend.system.services.SystemService;
import de.aivot.prosuna.backend.theme.entities.ThemeEntity;
import de.aivot.prosuna.backend.theme.repositories.ThemeRepository;
import de.aivot.prosuna.backend.utils.PhoneNumberUtils;
import de.aivot.prosuna.backend.utils.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import java.time.Instant;
import java.util.HashSet;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

@Service
public class DepartmentService implements EntityService<DepartmentEntity, Integer> {
    private final DepartmentRepository departmentRepository;
    private final ThemeRepository themeRepository;
    private final SystemService systemService;
    private final ProcessRepository processRepository;
    private final VDepartmentShadowedRepository shadowedDepartmentRepository;

    @Autowired
    public DepartmentService(DepartmentRepository departmentRepository,
                             ThemeRepository themeRepository,
                             SystemService systemService,
                             ProcessRepository processRepository,
                             VDepartmentShadowedRepository shadowedDepartmentRepository) {
        this.departmentRepository = departmentRepository;
        this.themeRepository = themeRepository;
        this.systemService = systemService;
        this.processRepository = processRepository;
        this.shadowedDepartmentRepository = shadowedDepartmentRepository;
    }

    @Nonnull
    @Override
    public DepartmentEntity create(@Nonnull DepartmentEntity entity) throws ResponseException {
        entity.setId(null);
        validateParentHierarchy(null, entity.getParentDepartmentId());

        // Check theme existence and set to null if not exists
        var themeId = entity.getThemeId();
        if (themeId != null) {
            var themeExists = themeRepository
                    .existsById(themeId);

            if (!themeExists) {
                entity.setThemeId(null);
            }
        }

        validateRequiredSettings(entity);
        validateAndNormalizePhoneSettings(entity, null);

        return departmentRepository
                .save(entity);
    }

    @Nonnull
    @Override
    public Page<DepartmentEntity> performList(
            @Nonnull Pageable pageable,
            @Nullable Specification<DepartmentEntity> specification,
            Filter<DepartmentEntity> filter) {
        return departmentRepository
                .findAll(specification, pageable);
    }

    @Nonnull
    @Override
    public Optional<DepartmentEntity> retrieve(@Nonnull Integer id) {
        return departmentRepository
                .findById(id);
    }

    @Nonnull
    @Override
    public Optional<DepartmentEntity> retrieve(
            @Nonnull Specification<DepartmentEntity> specification
    ) {
        return departmentRepository.findOne(specification);
    }

    @Override
    public boolean exists(@Nonnull Integer id) {
        return departmentRepository.existsById(id);
    }

    @Override
    public boolean exists(
            @Nonnull Specification<DepartmentEntity> specification
    ) {
        return departmentRepository.exists(specification);
    }

    @Nonnull
    @Override
    public DepartmentEntity performUpdate(
            @Nonnull Integer id,
            @Nonnull DepartmentEntity entity,
            @Nonnull DepartmentEntity existingDepartment
    ) throws ResponseException {
        // Copy static fields
        entity.setId(existingDepartment.getId());
        entity.setCreated(existingDepartment.getCreated());
        entity.setUpdated(Instant.now());
        entity.setDepth(existingDepartment.getDepth());
        entity.setLockVersion(existingDepartment.getLockVersion());
        validateParentHierarchy(id, entity.getParentDepartmentId());

        // Check theme existence and set to null if not exists
        var themeId = entity.getThemeId();
        if (themeId != null) {
            var themeExists = themeRepository
                    .existsById(themeId);

            if (!themeExists) {
                entity.setThemeId(null);
            }
        }

        validateRequiredSettings(entity);
        validateAndNormalizePhoneSettings(entity, existingDepartment);

        entity.setParentDepartmentId(entity.getParentDepartmentId());

        return departmentRepository
                .save(entity);
    }

    private void validateRequiredSettings(@Nonnull DepartmentEntity entity) throws ResponseException {
        var isRoot = entity.getParentDepartmentId() == null;

        validateRequiredStringSetting(entity.getPostalAddress(), "Anschrift", isRoot);
        validateRequiredStringSetting(entity.getTechnicalSupportEmail(), "Kontaktdaten Technische Hilfe E-Mail", isRoot);
        validateRequiredStringSetting(entity.getSpecialSupportEmail(), "Kontaktdaten Fachliche Hilfe E-Mail", isRoot);
        validateRequiredStringSetting(entity.getImprint(), "Impressum", isRoot);
        validateRequiredStringSetting(entity.getCommonPrivacy(), "Datenschutzerklärung - allgemeiner Teil", isRoot);
        validateRequiredStringSetting(entity.getCommonAccessibility(), "Barrierefreiheitserklärung - allgemeiner Teil", isRoot);
    }

    private void validateRequiredStringSetting(
            @Nullable String value,
            @Nonnull String fieldName,
            boolean isRoot
    ) throws ResponseException {
        if (value == null) {
            if (isRoot) {
                throw ResponseException.badRequest(String.format(
                        "Für Organisationseinheiten der obersten Ebene muss „%s“ konfiguriert sein.",
                        fieldName
                ));
            }
            return;
        }

        if (StringUtils.isNullOrEmpty(value)) {
            throw ResponseException.badRequest(String.format(
                    "„%s“ darf nicht leer überschrieben werden.",
                    fieldName
            ));
        }
    }

    private void validateAndNormalizePhoneSettings(
            @Nonnull DepartmentEntity entity,
            @Nullable DepartmentEntity existingDepartment
    ) throws ResponseException {
        entity.setTechnicalSupportPhone(validateAndNormalizePhoneSetting(
                entity.getTechnicalSupportPhone(),
                "Kontakt-Telefonnummer für technische Unterstützung",
                existingDepartment == null ? null : existingDepartment.getTechnicalSupportPhone()
        ));
        entity.setSpecialSupportPhone(validateAndNormalizePhoneSetting(
                entity.getSpecialSupportPhone(),
                "Kontakt-Telefonnummer für fachliche Unterstützung",
                existingDepartment == null ? null : existingDepartment.getSpecialSupportPhone()
        ));
    }

    @Nullable
    private String validateAndNormalizePhoneSetting(
            @Nullable String value,
            @Nonnull String fieldName,
            @Nullable String unchangedLegacyValue
    ) throws ResponseException {
        if (value == null) {
            return null;
        }

        var trimmedValue = value.trim();
        if (trimmedValue.isEmpty()) {
            return "";
        }

        var normalizedPhoneNumber = PhoneNumberUtils.normalizeValidPhoneNumberToE164(trimmedValue);
        if (normalizedPhoneNumber != null) {
            return normalizedPhoneNumber;
        }

        if (unchangedLegacyValue != null && Objects.equals(trimmedValue, unchangedLegacyValue.trim())) {
            return unchangedLegacyValue;
        }

        throw ResponseException.badRequest(String.format(
                "Bitte geben Sie für „%s“ eine gültige Telefonnummer mit Ländervorwahl ein.",
                fieldName
        ));
    }

    private void validateParentHierarchy(
            @Nullable Integer departmentId,
            @Nullable Integer requestedParentDepartmentId
    ) throws ResponseException {
        if (requestedParentDepartmentId == null) {
            return;
        }

        if (departmentId != null && requestedParentDepartmentId.equals(departmentId)) {
            throw ResponseException.badRequest("Eine Organisationseinheit kann nicht sich selbst als übergeordnete Organisationseinheit haben.");
        }

        var currentParentId = requestedParentDepartmentId;
        Set<Integer> visited = new HashSet<>();

        while (currentParentId != null) {
            if (!visited.add(currentParentId)) {
                throw ResponseException.badRequest("Die Hierarchie der Organisationseinheiten enthält einen Zyklus.");
            }

            if (departmentId != null && currentParentId.equals(departmentId)) {
                throw ResponseException.badRequest("Die ausgewählte übergeordnete Organisationseinheit befindet sich in der Hierarchie unterhalb der zu verschiebenden Organisationseinheit.");
            }

            var currentParent = departmentRepository
                    .findById(currentParentId)
                    .orElseThrow(() -> ResponseException.badRequest("Die ausgewählte übergeordnete Organisationseinheit existiert nicht."));

            currentParentId = currentParent.getParentDepartmentId();
        }
    }

    /**
     * Counts every process the department manages. The count is not limited to the processes an account may read,
     * because each of them keeps the department from being deleted.
     */
    public long countManagedProcesses(@Nonnull Integer departmentId) {
        return processRepository.countByDepartmentId(departmentId);
    }

    // The sub-departments change together with the deletion; neither may take effect without the other.
    @Nonnull
    @Override
    @Transactional(rollbackFor = ResponseException.class)
    public DepartmentEntity delete(@Nonnull Integer id) throws ResponseException {
        return EntityService.super.delete(id);
    }

    @Override
    public void performDelete(@Nonnull DepartmentEntity department) throws ResponseException {
        // The database deletes the processes a department manages together with it, including their instances.
        // The department must therefore hand over or remove its processes first.
        if (processRepository.existsByDepartmentId(department.getId())) {
            throw ResponseException.conflict("Die Organisationseinheit verwaltet noch einen oder mehrere Prozesse und kann deshalb nicht gelöscht werden.");
        }

        moveSubDepartmentsToTopLevel(department);

        departmentRepository
                .delete(department);
    }

    /**
     * Sub-departments of a deleted department move to the top level. There they no longer inherit anything, so the
     * settings they inherited so far become their own, as when a department is moved to the top level explicitly.
     * Without this they would lose these settings, including the ones a top-level department must have.
     */
    private void moveSubDepartmentsToTopLevel(@Nonnull DepartmentEntity department) {
        for (var subDepartment : departmentRepository.findAllByParentDepartmentId(department.getId())) {
            shadowedDepartmentRepository
                    .findById(subDepartment.getId())
                    .ifPresent(effective -> storeInheritedSettings(subDepartment, effective));

            subDepartment
                    .setParentDepartmentId(null)
                    .setUpdated(Instant.now());

            departmentRepository.save(subDepartment);
        }
    }

    private static void storeInheritedSettings(@Nonnull DepartmentEntity department,
                                               @Nonnull VDepartmentShadowedEntity effective) {
        department
                .setPostalAddress(ownOrInherited(department.getPostalAddress(), effective.getPostalAddress()))
                .setTechnicalSupportEmail(ownOrInherited(department.getTechnicalSupportEmail(), effective.getTechnicalSupportEmail()))
                .setTechnicalSupportPhone(ownOrInherited(department.getTechnicalSupportPhone(), effective.getTechnicalSupportPhone()))
                .setTechnicalSupportInfo(ownOrInherited(department.getTechnicalSupportInfo(), effective.getTechnicalSupportInfo()))
                .setSpecialSupportEmail(ownOrInherited(department.getSpecialSupportEmail(), effective.getSpecialSupportEmail()))
                .setSpecialSupportPhone(ownOrInherited(department.getSpecialSupportPhone(), effective.getSpecialSupportPhone()))
                .setSpecialSupportInfo(ownOrInherited(department.getSpecialSupportInfo(), effective.getSpecialSupportInfo()))
                .setImprint(ownOrInherited(department.getImprint(), effective.getImprint()))
                .setCommonPrivacy(ownOrInherited(department.getCommonPrivacy(), effective.getCommonPrivacy()))
                .setCommonAccessibility(ownOrInherited(department.getCommonAccessibility(), effective.getCommonAccessibility()))
                .setDefaultMailSignature(ownOrInherited(department.getDefaultMailSignature(), effective.getDefaultMailSignature()))
                .setThemeId(ownOrInherited(department.getThemeId(), effective.getThemeId()));
    }

    @Nullable
    private static <V> V ownOrInherited(@Nullable V own, @Nullable V inherited) {
        return own != null ? own : inherited;
    }

    /**
     * @deprecated Use shadowed departments
     */
    public ThemeEntity getDepartmentTheme(DepartmentEntity department) {
        if (department.getThemeId() != null) {
            var departmentTheme =  themeRepository
                    .findById(department.getThemeId())
                    .orElse(null);
            if (departmentTheme != null) {
                return departmentTheme;
            }
        }
        return systemService
                .retrieveDefaultTheme();
    }
}
