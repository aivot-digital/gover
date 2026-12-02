package de.aivot.prosuna.backend.user.services;

import de.aivot.prosuna.backend.config.repositories.UserConfigRepository;
import de.aivot.prosuna.backend.department.repositories.DepartmentMembershipRepository;
import de.aivot.prosuna.backend.search.repositories.SearchRecentItemRepository;
import de.aivot.prosuna.backend.teams.repositories.TeamMembershipRepository;
import de.aivot.prosuna.backend.user.entities.UserEntity;
import de.aivot.prosuna.backend.user.repositories.UserApiKeyRepository;
import de.aivot.prosuna.backend.user.repositories.UserDeputyRepository;
import de.aivot.prosuna.backend.user.repositories.UserRepository;
import jakarta.annotation.Nonnull;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Removes all access and settings of a deleted account and masks its name and email address. The row stays, because
 * case history, process changes and attachments keep referencing it, and the masked name keeps them traceable.
 */
@Service
public class UserPurgeService {
    private final UserRepository userRepository;
    private final UserApiKeyRepository userApiKeyRepository;
    private final UserDeputyRepository userDeputyRepository;
    private final TeamMembershipRepository teamMembershipRepository;
    private final DepartmentMembershipRepository departmentMembershipRepository;
    private final UserConfigRepository userConfigRepository;
    private final SearchRecentItemRepository searchRecentItemRepository;

    public UserPurgeService(
            UserRepository userRepository,
            UserApiKeyRepository userApiKeyRepository,
            UserDeputyRepository userDeputyRepository,
            TeamMembershipRepository teamMembershipRepository,
            DepartmentMembershipRepository departmentMembershipRepository,
            UserConfigRepository userConfigRepository,
            SearchRecentItemRepository searchRecentItemRepository
    ) {
        this.userRepository = userRepository;
        this.userApiKeyRepository = userApiKeyRepository;
        this.userDeputyRepository = userDeputyRepository;
        this.teamMembershipRepository = teamMembershipRepository;
        this.departmentMembershipRepository = departmentMembershipRepository;
        this.userConfigRepository = userConfigRepository;
        this.searchRecentItemRepository = searchRecentItemRepository;
    }

    @Nonnull
    @Transactional
    public UserEntity purge(@Nonnull UserEntity user) {
        var userId = user.getId();

        userApiKeyRepository.deleteAllByUserId(userId);
        // The permission views pass a represented user's roles on to deputies, so both directions must go.
        userDeputyRepository.deleteAllByOriginalUserIdOrDeputyUserId(userId, userId);
        // The database cascade removes the domain role assignments of these memberships.
        teamMembershipRepository.deleteAllByUserId(userId);
        departmentMembershipRepository.deleteAllByUserId(userId);
        userConfigRepository.deleteAllByUserId(userId);
        searchRecentItemRepository.deleteAllByUserId(userId);

        user.clearPersonalData();
        user.setEnabled(false)
                .setDeletedInIdp(true)
                .setSystemRoleId(null);

        return userRepository.save(user);
    }
}
