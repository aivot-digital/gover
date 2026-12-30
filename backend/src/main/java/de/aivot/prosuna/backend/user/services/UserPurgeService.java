package de.aivot.prosuna.backend.user.services;

import de.aivot.prosuna.backend.config.repositories.UserConfigRepository;
import de.aivot.prosuna.backend.department.repositories.DepartmentMembershipRepository;
import de.aivot.prosuna.backend.process.enums.ProcessInstanceStatus;
import de.aivot.prosuna.backend.process.enums.ProcessTaskStatus;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceTaskRepository;
import de.aivot.prosuna.backend.search.repositories.SearchRecentItemRepository;
import de.aivot.prosuna.backend.teams.repositories.TeamMembershipRepository;
import de.aivot.prosuna.backend.user.entities.UserEntity;
import de.aivot.prosuna.backend.user.repositories.UserApiKeyRepository;
import de.aivot.prosuna.backend.user.repositories.UserDeputyRepository;
import de.aivot.prosuna.backend.user.repositories.UserRepository;
import jakarta.annotation.Nonnull;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Arrays;
import java.util.List;

/**
 * Removes all access and settings of a deleted account and masks its name and email address. The row stays, because
 * case history, process changes and attachments keep referencing it, and the masked name keeps them traceable.
 * Callers must not purge an account that still has open tasks or instances.
 */
@Service
public class UserPurgeService {
    // Every status that is not finished; failed cases can still be restarted.
    private static final List<ProcessInstanceStatus> OPEN_INSTANCE_STATUSES = List.of(
            ProcessInstanceStatus.Created,
            ProcessInstanceStatus.Running,
            ProcessInstanceStatus.Paused,
            ProcessInstanceStatus.Locked,
            ProcessInstanceStatus.Failed
    );

    // Includes executing tasks, because they return to their assignee if the call of a staff action fails.
    private static final List<ProcessTaskStatus> OPEN_TASK_STATUSES = Arrays.stream(ProcessTaskStatus.values())
            .filter(status -> !status.isTerminal())
            .toList();

    private final UserRepository userRepository;
    private final UserApiKeyRepository userApiKeyRepository;
    private final UserDeputyRepository userDeputyRepository;
    private final TeamMembershipRepository teamMembershipRepository;
    private final DepartmentMembershipRepository departmentMembershipRepository;
    private final UserConfigRepository userConfigRepository;
    private final SearchRecentItemRepository searchRecentItemRepository;
    private final ProcessInstanceRepository processInstanceRepository;
    private final ProcessInstanceTaskRepository processInstanceTaskRepository;

    public UserPurgeService(
            UserRepository userRepository,
            UserApiKeyRepository userApiKeyRepository,
            UserDeputyRepository userDeputyRepository,
            TeamMembershipRepository teamMembershipRepository,
            DepartmentMembershipRepository departmentMembershipRepository,
            UserConfigRepository userConfigRepository,
            SearchRecentItemRepository searchRecentItemRepository,
            ProcessInstanceRepository processInstanceRepository,
            ProcessInstanceTaskRepository processInstanceTaskRepository
    ) {
        this.userRepository = userRepository;
        this.userApiKeyRepository = userApiKeyRepository;
        this.userDeputyRepository = userDeputyRepository;
        this.teamMembershipRepository = teamMembershipRepository;
        this.departmentMembershipRepository = departmentMembershipRepository;
        this.userConfigRepository = userConfigRepository;
        this.searchRecentItemRepository = searchRecentItemRepository;
        this.processInstanceRepository = processInstanceRepository;
        this.processInstanceTaskRepository = processInstanceTaskRepository;
    }

    public boolean hasOpenTasks(@Nonnull String userId) {
        return processInstanceTaskRepository.countByAssignedUserIdAndStatusIn(userId, OPEN_TASK_STATUSES) > 0;
    }

    public boolean hasOpenInstances(@Nonnull String userId) {
        return processInstanceRepository.countByAssignedUserIdAndStatusIn(userId, OPEN_INSTANCE_STATUSES) > 0;
    }

    @Nonnull
    @Transactional
    public UserEntity purge(@Nonnull UserEntity user) {
        removeAccess(user);
        user.clearPersonalData();
        // Only the original address was confirmed, not the masked one that remains.
        user.setVerified(false)
                .setDeletedInIdp(true);

        return userRepository.save(user);
    }

    /**
     * Removes all access and settings but keeps the name, so open tasks and instances still show who they belong to.
     *
     * @return whether the account still had any access; settings do not count
     */
    @Transactional
    public boolean revokeAccess(@Nonnull UserEntity user) {
        var hadAccess = removeAccess(user);
        userRepository.save(user);

        return hadAccess;
    }

    private boolean removeAccess(@Nonnull UserEntity user) {
        var userId = user.getId();

        var removedGrants = userApiKeyRepository.deleteAllByUserId(userId);
        // The permission views pass a represented user's roles on to deputies, so both directions must go.
        removedGrants += userDeputyRepository.deleteAllByOriginalUserIdOrDeputyUserId(userId, userId);
        // The database cascade removes the domain role assignments of these memberships.
        removedGrants += teamMembershipRepository.deleteAllByUserId(userId);
        removedGrants += departmentMembershipRepository.deleteAllByUserId(userId);
        userConfigRepository.deleteAllByUserId(userId);
        searchRecentItemRepository.deleteAllByUserId(userId);

        var hadAccess = removedGrants > 0 || Boolean.TRUE.equals(user.getEnabled()) || user.getSystemRoleId() != null;

        user.setEnabled(false)
                .setSystemRoleId(null);

        return hadAccess;
    }
}
