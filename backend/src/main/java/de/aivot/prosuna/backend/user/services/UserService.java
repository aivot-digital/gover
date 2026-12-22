package de.aivot.prosuna.backend.user.services;

import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.lib.models.Filter;
import de.aivot.prosuna.backend.lib.services.EntityService;
import de.aivot.prosuna.backend.permissions.services.PermissionService;
import de.aivot.prosuna.backend.process.enums.ProcessInstanceStatus;
import de.aivot.prosuna.backend.process.enums.ProcessTaskStatus;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceTaskRepository;
import de.aivot.prosuna.backend.user.entities.UserEntity;
import de.aivot.prosuna.backend.user.models.KeycloakUser;
import de.aivot.prosuna.backend.user.permissions.UserPermissionProvider;
import de.aivot.prosuna.backend.user.repositories.UserRepository;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

@Service
public class UserService implements EntityService<UserEntity, String> {
    private static final List<ProcessTaskStatus> DELETION_BLOCKING_TASK_STATUSES = List.of(
            ProcessTaskStatus.Running,
            ProcessTaskStatus.InProgress,
            ProcessTaskStatus.AwaitingStaff,
            ProcessTaskStatus.Paused,
            ProcessTaskStatus.Restarted
    );

    // Every status that is not finished; failed cases can still be restarted.
    private static final List<ProcessInstanceStatus> DELETION_BLOCKING_INSTANCE_STATUSES = List.of(
            ProcessInstanceStatus.Created,
            ProcessInstanceStatus.Running,
            ProcessInstanceStatus.Paused,
            ProcessInstanceStatus.Locked,
            ProcessInstanceStatus.Failed
    );

    private final KeyCloakApiService keyCloakApiService;
    private final ImportedUserSystemRoleService importedUserSystemRoleService;
    private final PermissionService permissionService;
    private final ProcessInstanceRepository processInstanceRepository;
    private final ProcessInstanceTaskRepository processInstanceTaskRepository;
    private final UserPurgeService userPurgeService;
    private final UserRepository userRepository;

    @Autowired
    public UserService(
            KeyCloakApiService keyCloakApiService,
            ImportedUserSystemRoleService importedUserSystemRoleService,
            PermissionService permissionService,
            ProcessInstanceRepository processInstanceRepository,
            ProcessInstanceTaskRepository processInstanceTaskRepository,
            UserPurgeService userPurgeService,
            UserRepository userRepository
    ) {
        this.keyCloakApiService = keyCloakApiService;
        this.importedUserSystemRoleService = importedUserSystemRoleService;
        this.permissionService = permissionService;
        this.processInstanceRepository = processInstanceRepository;
        this.processInstanceTaskRepository = processInstanceTaskRepository;
        this.userPurgeService = userPurgeService;
        this.userRepository = userRepository;
    }

    @Nonnull
    public Optional<UserEntity> fromJWT(
            @Nullable Jwt jwt
    ) throws ResponseException {
        if (jwt == null) {
            return Optional.empty();
        }

        var id = getIdFromJWT(jwt);
        if (id == null) {
            return Optional.empty();
        }

        var stored = retrieve(id);
        if (stored.isPresent()) {
            return stored.filter(UserService::isActiveAccount);
        }

        return importUserFromKeycloak(id).filter(UserService::isActiveAccount);
    }

    /**
     * Whether the account may still act. An access token stays valid until it expires, even after its account was
     * deleted or disabled, so requests must check the account itself.
     */
    public static boolean isActiveAccount(@Nonnull UserEntity user) {
        return Boolean.TRUE.equals(user.getEnabled()) && !Boolean.TRUE.equals(user.getDeletedInIdp());
    }

    public UserEntity fromJWTOrThrow(
            @Nullable Jwt jwt
    ) throws ResponseException {
        return fromJWT(jwt)
                .orElseThrow(ResponseException::unauthorized);
    }


    @Nullable
    public static String getIdFromJWT(
            @Nullable Jwt jwt
    ) {
        if (jwt == null) {
            return null;
        }

        return jwt.getClaimAsString("sub");
    }

    @Nonnull
    @Override
    public UserEntity create(@Nonnull UserEntity entity) throws ResponseException {
        return create(entity, null, null);
    }


    @Nonnull
    @Override
    public Page<UserEntity> performList(@Nonnull Pageable pageable,
                                        @Nullable Specification<UserEntity> specification,
                                        @Nullable Filter<UserEntity> filter
    ) throws ResponseException {
        return userRepository
                .findAll(specification, pageable);
    }

    @Nonnull
    @Override
    public Optional<UserEntity> retrieve(@Nonnull String id) throws ResponseException {
        return userRepository.findById(id);
    }

    @Nonnull
    public Optional<UserEntity> importUserFromKeycloak(@Nonnull String id) throws ResponseException {
        // Try to get user from Keycloak
        var keycloakUser = keyCloakApiService
                .retrieveUser(id)
                .orElse(null);

        // If the user is not in Keycloak, return empty optional
        if (keycloakUser == null) {
            return Optional.empty();
        }

        // Create user entity from Keycloak user and roles
        var userFromKeycloak = UserEntity
                .from(keycloakUser)
                .setSystemRoleId(importedUserSystemRoleService
                        .resolveSystemRoleId(keycloakUser.getEmail(), null)
                        .systemRoleId()
                );

        // Save user to database
        userRepository.save(userFromKeycloak);

        // Return user
        return Optional.of(userFromKeycloak);
    }

    @Nonnull
    @Override
    public Optional<UserEntity> retrieve(@Nonnull Specification<UserEntity> specification) {
        return userRepository.findOne(specification);
    }

    @Nonnull
    @Override
    public UserEntity performUpdate(@Nonnull String id,
                                    @Nonnull UserEntity entity,
                                    @Nonnull UserEntity existingEntity) throws ResponseException {

        var authentication = SecurityContextHolder.getContext().getAuthentication();
        var principal = authentication != null ? authentication.getPrincipal() : null;
        var canUpdateAdministrativeFields = principal instanceof Jwt jwt &&
                permissionService.hasSystemPermission(jwt, UserPermissionProvider.USER_UPDATE);

        var keycloakUserToUpdate = KeycloakUser
                .from(existingEntity)
                .setEmail(entity.getEmail())
                .setFirstName(entity.getFirstName())
                .setLastName(entity.getLastName());

        if (canUpdateAdministrativeFields) {
            keycloakUserToUpdate.setEnabled(entity.getEnabled());
        }

        var updatedKeycloakUser = keyCloakApiService
                .updateUser(id, keycloakUserToUpdate);

        var userToUpdate = UserEntity
                .from(updatedKeycloakUser)
                // The rebuilt entity must carry the loaded lock version to update the existing row instead of inserting it.
                .setLockVersion(existingEntity.getLockVersion())
                .setSystemRoleId(canUpdateAdministrativeFields
                        ? entity.getSystemRoleId()
                        : existingEntity.getSystemRoleId());

        return userRepository.save(userToUpdate);
    }

    @Override
    public boolean exists(@Nonnull String id) {
        return userRepository.existsById(id);
    }

    @Override
    public boolean exists(@Nonnull Specification<UserEntity> specification) {
        return userRepository.exists(specification);
    }

    // The purge must be rolled back when the account cannot be deleted in Keycloak. ResponseException is checked,
    // so it needs an explicit rollback rule.
    @Nonnull
    @Override
    @Transactional(rollbackFor = ResponseException.class)
    public UserEntity delete(@Nonnull String id) throws ResponseException {
        return EntityService.super.delete(id);
    }

    @Override
    public void performDelete(@Nonnull UserEntity entity) throws ResponseException {
        if (entity.isArtificialUser()) {
            throw ResponseException.conflict("Beispieldatensätze können nicht gelöscht werden.");
        }

        var blockingAssignedTaskCount = processInstanceTaskRepository.countByAssignedUserIdAndStatusIn(
                entity.getId(),
                DELETION_BLOCKING_TASK_STATUSES
        );

        if (blockingAssignedTaskCount > 0) {
            throw ResponseException.conflict("Das Konto kann nicht gelöscht werden, da noch nicht abgeschlossene Aufgaben zugewiesen sind.");
        }

        var blockingAssignedInstanceCount = processInstanceRepository.countByAssignedUserIdAndStatusIn(
                entity.getId(),
                DELETION_BLOCKING_INSTANCE_STATUSES
        );

        if (blockingAssignedInstanceCount > 0) {
            throw ResponseException.conflict("Das Konto kann nicht gelöscht werden, da noch nicht abgeschlossene Vorgänge zugewiesen sind.");
        }

        // Without an active account in this role nobody can manage the instance anymore.
        var mostPrivilegedSystemRoleId = importedUserSystemRoleService.getMostPrivilegedSystemRoleId();
        if (isActiveAccount(entity) &&
            mostPrivilegedSystemRoleId.equals(entity.getSystemRoleId()) &&
            !userRepository.existsBySystemRoleIdAndIdNotAndEnabledTrueAndDeletedInIdpFalse(mostPrivilegedSystemRoleId, entity.getId())) {
            throw ResponseException.conflict("Das Konto kann nicht gelöscht werden, da es das letzte aktive Konto mit der Systemrolle mit der höchsten Berechtigungsstufe ist.");
        }

        userPurgeService.purge(entity);

        // Keycloak comes last, so a failure there rolls back the purge instead of leaving a usable login behind.
        keyCloakApiService
                .deleteUser(entity.getId());
    }

    public UserEntity updatePassword(String id, String password) throws ResponseException {
        var user = retrieve(id)
                .orElseThrow(() -> ResponseException.notFound("Das Konto wurde nicht gefunden."));

        keyCloakApiService.setUserPassword(id, password, false);

        return user;
    }

    @Nonnull
    public UserEntity create(
            @Nonnull UserEntity entity,
            @Nullable String temporaryPassword,
            @Nullable List<String> requiredActions
    ) throws ResponseException {
        if (userRepository.existsByEmail(entity.getEmail())) {
            throw ResponseException
                    .badRequest("Es existiert bereits eine Mitarbeiter:in mit dieser E-Mail-Adresse.");
        }

        var keycloakUserToCreate = KeycloakUser
                .from(entity)
                .setRequiredActions(requiredActions);

        var createdKeycloakUser = keyCloakApiService
                .createUser(keycloakUserToCreate);

        try {
            if (temporaryPassword != null) {
                keyCloakApiService.setUserPassword(createdKeycloakUser.getId(), temporaryPassword, true);
            }

            var createdUserEntity = UserEntity
                    .from(createdKeycloakUser)
                    .setSystemRoleId(entity.getSystemRoleId());

            return userRepository.save(createdUserEntity);
        } catch (Exception e) {
            try {
                keyCloakApiService.deleteUser(createdKeycloakUser.getId());
            } catch (ResponseException cleanupException) {
                e.addSuppressed(cleanupException);
            }

            if (e instanceof ResponseException responseException) {
                throw responseException;
            }

            throw ResponseException.internalServerError("Das Konto konnte nicht angelegt werden.", e);
        }
    }
}
