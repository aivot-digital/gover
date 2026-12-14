package de.aivot.prosuna.backend.process.services;

import de.aivot.prosuna.backend.elements.models.elements.form.input.AssignmentContextInputElementValue;
import de.aivot.prosuna.backend.elements.models.elements.form.input.DomainAndUserSelectInputElementValue;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceTaskEntity;
import de.aivot.prosuna.backend.process.enums.ProcessTaskStatus;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceTaskRepository;
import de.aivot.prosuna.backend.process.repositories.VPotentialProcessInstanceAccessRepository;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.springframework.stereotype.Service;

import java.sql.Array;
import java.sql.SQLException;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class AssignmentContextAssigneeResolverService {
    private static final List<ProcessTaskStatus> ACTIVE_TASK_STATUSES = List.of(
            ProcessTaskStatus.Running,
            ProcessTaskStatus.InProgress,
            ProcessTaskStatus.AwaitingStaff,
            ProcessTaskStatus.Paused
    );

    private final VPotentialProcessInstanceAccessRepository potentialProcessInstanceAccessRepository;
    private final ProcessInstanceTaskRepository processInstanceTaskRepository;
    private final ProcessAssignmentService processAssignmentService;

    public AssignmentContextAssigneeResolverService(
            VPotentialProcessInstanceAccessRepository potentialProcessInstanceAccessRepository,
            ProcessInstanceTaskRepository processInstanceTaskRepository,
            ProcessAssignmentService processAssignmentService
    ) {
        this.potentialProcessInstanceAccessRepository = potentialProcessInstanceAccessRepository;
        this.processInstanceTaskRepository = processInstanceTaskRepository;
        this.processAssignmentService = processAssignmentService;
    }

    @Nonnull
    public java.util.Optional<String> resolveAssignee(
            @Nonnull Integer processId,
            @Nonnull Integer processVersion,
            @Nonnull Long processInstanceId,
            @Nullable Integer currentProcessNodeId,
            @Nullable Long currentProcessInstanceTaskId,
            @Nullable Long previousProcessInstanceTaskId,
            @Nullable String processInstanceAssignedUserId,
            @Nullable AssignmentContextInputElementValue assignmentContext,
            @Nullable List<String> requiredPermissions
    ) {
        return resolveAssignee(
                processId, processVersion, processInstanceId, currentProcessNodeId,
                currentProcessInstanceTaskId, previousProcessInstanceTaskId, processInstanceAssignedUserId,
                assignmentContext, requiredPermissions, null, true
        );
    }

    /**
     * Uses current instance eligibility when a node needs more than the definition-level access view can express.
     *
     * @param forTask Whether the person receives a task, which requires the task permissions, or becomes responsible
     *                for the instance itself, which requires only own read access.
     */
    @Nonnull
    public java.util.Optional<String> resolveAssignee(
            @Nonnull Integer processId,
            @Nonnull Integer processVersion,
            @Nonnull Long processInstanceId,
            @Nullable Integer currentProcessNodeId,
            @Nullable Long currentProcessInstanceTaskId,
            @Nullable Long previousProcessInstanceTaskId,
            @Nullable String processInstanceAssignedUserId,
            @Nullable AssignmentContextInputElementValue assignmentContext,
            @Nullable List<String> requiredPermissions,
            @Nullable Set<String> currentlyEligibleUserIds,
            boolean forTask
    ) {
        var selection = assignmentContext != null ? assignmentContext.getDomainAndUserSelection() : null;
        if (selection == null || selection.isEmpty()) {
            return java.util.Optional.empty();
        }

        var normalizedRequiredPermissions = normalizePermissions(requiredPermissions);
        var candidateUserIds = collectAssignmentContextMembers(
                processId, processVersion, selection, normalizedRequiredPermissions, currentlyEligibleUserIds);
        // Preserve the configured candidate pool, including permissions through the selected membership.
        // Current instance rights only narrow that pool: rights through another team must not expand it.
        // Filter before preferences/load balancing so an ineligible preferred user cannot hide a valid alternative.
        candidateUserIds.removeIf(userId -> !(forTask
                ? processAssignmentService.canReceiveTaskAssignment(userId, processInstanceId, normalizedRequiredPermissions)
                : processAssignmentService.canReceiveInstanceAssignment(userId, processInstanceId, normalizedRequiredPermissions)));
        if (candidateUserIds.isEmpty()) {
            return java.util.Optional.empty();
        }

        var preferredCandidateIds = applyPreference(
                candidateUserIds,
                assignmentContext,
                processInstanceId,
                currentProcessNodeId,
                currentProcessInstanceTaskId,
                previousProcessInstanceTaskId,
                processInstanceAssignedUserId
        );

        var activeTaskCounts = determineActiveTaskCounts(preferredCandidateIds);

        return preferredCandidateIds
                .stream()
                .sorted(Comparator
                        .comparingLong((String userId) -> activeTaskCounts.getOrDefault(userId, 0L))
                        .thenComparing(Function.identity()))
                .findFirst();
    }

    /**
     * Narrows eligible users to the members of a Personenkreis, with the same membership rules as
     * {@link #resolveAssignee} but without preferences or load balancing. The caller must pass only users who
     * currently have the required permissions for the instance.
     */
    @Nonnull
    public Set<String> filterToAssignmentContext(
            @Nonnull Integer processId,
            @Nonnull Integer processVersion,
            @Nonnull AssignmentContextInputElementValue assignmentContext,
            @Nonnull List<String> requiredPermissions,
            @Nonnull Set<String> eligibleUserIds
    ) {
        var selection = assignmentContext.getDomainAndUserSelection();
        if (selection == null || selection.isEmpty()) {
            return Set.of();
        }

        return collectAssignmentContextMembers(
                processId, processVersion, selection, normalizePermissions(requiredPermissions), eligibleUserIds);
    }

    @Nonnull
    private LinkedHashSet<String> collectAssignmentContextMembers(
            @Nonnull Integer processId,
            @Nonnull Integer processVersion,
            @Nonnull List<DomainAndUserSelectInputElementValue> selection,
            @Nonnull List<String> normalizedRequiredPermissions,
            @Nullable Set<String> currentlyEligibleUserIds
    ) {
        var accessRows = potentialProcessInstanceAccessRepository
                .findRowsByProcessIdAndProcessVersion(processId, processVersion)
                .stream()
                .map(AssignmentContextAssigneeResolverService::toAccessRow)
                .filter(Objects::nonNull)
                .toList();

        var eligibleUserRows = accessRows
                .stream()
                .filter(PotentialAccessRow::isUserRow)
                .filter(row -> Boolean.TRUE.equals(row.userIsEnabled()))
                .filter(row -> Boolean.TRUE.equals(row.userIsDirectMember()))
                .filter(row -> hasRequiredPermissions(row.userDirectPermissions(), normalizedRequiredPermissions))
                .filter(row -> currentlyEligibleUserIds != null
                        ? currentlyEligibleUserIds.contains(row.userId())
                        : hasRequiredPermissions(row.permissions(), normalizedRequiredPermissions))
                .toList();

        var eligibleUserIds = eligibleUserRows
                .stream()
                .map(PotentialAccessRow::userId)
                .filter(Objects::nonNull)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        if (currentlyEligibleUserIds != null) {
            // Explicitly selected users can have system-level or instance-specific access without a view row.
            eligibleUserIds.addAll(currentlyEligibleUserIds);
        }

        return collectCandidateUserIds(selection, eligibleUserRows, eligibleUserIds);
    }

    @Nonnull
    private LinkedHashSet<String> collectCandidateUserIds(
            @Nonnull List<DomainAndUserSelectInputElementValue> selection,
            @Nonnull List<PotentialAccessRow> eligibleUserRows,
            @Nonnull Set<String> eligibleUserIds
    ) {
        var candidateUserIds = new LinkedHashSet<String>();

        for (var item : selection) {
            if (item == null || item.isEmpty()) {
                continue;
            }

            switch (item.getType()) {
                case "user" -> {
                    if (item.getId() != null && eligibleUserIds.contains(item.getId())) {
                        candidateUserIds.add(item.getId());
                    }
                }
                case "orgUnit" -> {
                    var departmentId = parseInteger(item.getId());
                    if (departmentId != null) {
                        eligibleUserRows
                                .stream()
                                .filter(row -> Objects.equals(row.userViaDepartmentId(), departmentId))
                                .map(PotentialAccessRow::userId)
                                .filter(Objects::nonNull)
                                .forEach(candidateUserIds::add);
                    }
                }
                case "team" -> {
                    var teamId = parseInteger(item.getId());
                    if (teamId != null) {
                        eligibleUserRows
                                .stream()
                                .filter(row -> Objects.equals(row.userViaTeamId(), teamId))
                                .map(PotentialAccessRow::userId)
                                .filter(Objects::nonNull)
                                .forEach(candidateUserIds::add);
                    }
                }
                default -> {
                    // Ignore unsupported values defensively.
                }
            }
        }

        return candidateUserIds;
    }

    @Nonnull
    private LinkedHashSet<String> applyPreference(
            @Nonnull LinkedHashSet<String> candidateUserIds,
            @Nullable AssignmentContextInputElementValue assignmentContext,
            @Nonnull Long processInstanceId,
            @Nullable Integer currentProcessNodeId,
            @Nullable Long currentProcessInstanceTaskId,
            @Nullable Long previousProcessInstanceTaskId,
            @Nullable String processInstanceAssignedUserId
    ) {
        if (assignmentContext == null || candidateUserIds.isEmpty()) {
            return candidateUserIds;
        }

        if (assignmentContext.prefersPreviousIterationAssignee()) {
            var previousIterationAssigneeId = resolvePreviousIterationAssignee(
                    processInstanceId,
                    currentProcessNodeId,
                    currentProcessInstanceTaskId
            );
            if (previousIterationAssigneeId != null && candidateUserIds.contains(previousIterationAssigneeId)) {
                return new LinkedHashSet<>(List.of(previousIterationAssigneeId));
            }
        }

        if (assignmentContext.prefersDifferentFromPreviousIterationAssignee()) {
            var previousIterationAssigneeId = resolvePreviousIterationAssignee(
                    processInstanceId,
                    currentProcessNodeId,
                    currentProcessInstanceTaskId
            );
            if (previousIterationAssigneeId != null && candidateUserIds.contains(previousIterationAssigneeId)) {
                var differentCandidateUserIds = candidateUserIds
                        .stream()
                        .filter(userId -> !Objects.equals(userId, previousIterationAssigneeId))
                        .collect(Collectors.toCollection(LinkedHashSet::new));

                if (!differentCandidateUserIds.isEmpty()) {
                    candidateUserIds = differentCandidateUserIds;
                }
            }
        }

        if (assignmentContext.prefersPreviousProcessStepAssignee()) {
            var preferredUserId = resolvePreviousTaskAssignee(previousProcessInstanceTaskId);
            if (preferredUserId != null && candidateUserIds.contains(preferredUserId)) {
                return new LinkedHashSet<>(List.of(preferredUserId));
            }
        }

        if (assignmentContext.prefersProcessInstanceAssignee()) {
            if (processInstanceAssignedUserId != null && candidateUserIds.contains(processInstanceAssignedUserId)) {
                return new LinkedHashSet<>(List.of(processInstanceAssignedUserId));
            }
        }

        if (assignmentContext.prefersUninvolvedUser()) {
            var involvedUserIds = processInstanceTaskRepository
                    .findAllByProcessInstanceId(processInstanceId)
                    .stream()
                    .map(ProcessInstanceTaskEntity::getAssignedUserId)
                    .filter(Objects::nonNull)
                    .collect(Collectors.toSet());

            var uninvolvedUserIds = candidateUserIds
                    .stream()
                    .filter(userId -> !involvedUserIds.contains(userId))
                    .collect(Collectors.toCollection(LinkedHashSet::new));

            if (!uninvolvedUserIds.isEmpty()) {
                return uninvolvedUserIds;
            }
        }

        return candidateUserIds;
    }

    @Nullable
    private String resolvePreviousIterationAssignee(@Nonnull Long processInstanceId,
                                                    @Nullable Integer currentProcessNodeId,
                                                    @Nullable Long currentProcessInstanceTaskId) {
        if (currentProcessNodeId == null || currentProcessInstanceTaskId == null) {
            return null;
        }

        var previousTask = processInstanceTaskRepository
                .findFirstByProcessInstanceIdAndProcessNodeIdAndIdNotOrderByStartedDesc(
                        processInstanceId,
                        currentProcessNodeId,
                        currentProcessInstanceTaskId
                )
                .orElse(null);

        return previousTask != null ? previousTask.getAssignedUserId() : null;
    }

    /**
     * The assignee of the closest preceding task that has one. Tasks of automated process elements and tasks handed over
     * to participants have none, so the path of the instance is followed back past them to the last staff step.
     */
    @Nullable
    private String resolvePreviousTaskAssignee(@Nullable Long previousProcessInstanceTaskId) {
        // Guards against a cycle in inconsistent data; every task normally follows an earlier one.
        var visitedTaskIds = new HashSet<Long>();
        var taskId = previousProcessInstanceTaskId;
        while (taskId != null && visitedTaskIds.add(taskId)) {
            var task = processInstanceTaskRepository.findById(taskId).orElse(null);
            if (task == null) {
                return null;
            }
            if (task.getAssignedUserId() != null) {
                return task.getAssignedUserId();
            }
            taskId = task.getPreviousProcessInstanceTaskId();
        }
        return null;
    }

    @Nonnull
    private Map<String, Long> determineActiveTaskCounts(@Nonnull Set<String> candidateUserIds) {
        if (candidateUserIds.isEmpty()) {
            return Map.of();
        }

        return processInstanceTaskRepository
                .findAllByAssignedUserIdInAndStatusIn(candidateUserIds, ACTIVE_TASK_STATUSES)
                .stream()
                .map(ProcessInstanceTaskEntity::getAssignedUserId)
                .filter(Objects::nonNull)
                .collect(Collectors.groupingBy(Function.identity(), Collectors.counting()));
    }

    @Nullable
    private static PotentialAccessRow toAccessRow(@Nullable Object[] row) {
        if (row == null || row.length < 9) {
            return null;
        }

        return new PotentialAccessRow(
                toInteger(row[0]),
                toInteger(row[1]),
                toStringValue(row[2]),
                toBoolean(row[3]),
                toInteger(row[4]),
                toInteger(row[5]),
                toBoolean(row[6]),
                toStringList(row[7]),
                toStringList(row[8])
        );
    }

    @Nonnull
    private static List<String> normalizePermissions(@Nullable List<String> permissions) {
        if (permissions == null) {
            return List.of();
        }

        return permissions
                .stream()
                .filter(Objects::nonNull)
                .map(String::trim)
                .filter(permission -> !permission.isBlank())
                .distinct()
                .toList();
    }

    private static boolean hasRequiredPermissions(
            @Nullable List<String> availablePermissions,
            @Nonnull List<String> requiredPermissions
    ) {
        if (requiredPermissions.isEmpty()) {
            return true;
        }

        if (availablePermissions == null || availablePermissions.isEmpty()) {
            return false;
        }

        var normalizedPermissions = availablePermissions
                .stream()
                .filter(Objects::nonNull)
                .map(String::trim)
                .filter(permission -> !permission.isBlank())
                .collect(Collectors.toSet());

        if (normalizedPermissions.contains("*")) {
            return true;
        }

        return normalizedPermissions.containsAll(requiredPermissions);
    }

    @Nullable
    private static Integer parseInteger(@Nullable String value) {
        if (value == null || value.isBlank()) {
            return null;
        }

        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    @Nullable
    private static Integer toInteger(@Nullable Object value) {
        return switch (value) {
            case null -> null;
            case Integer i -> i;
            case Number n -> n.intValue();
            default -> {
                try {
                    yield Integer.parseInt(value.toString());
                } catch (NumberFormatException ignored) {
                    yield null;
                }
            }
        };
    }

    @Nullable
    private static Boolean toBoolean(@Nullable Object value) {
        return switch (value) {
            case null -> null;
            case Boolean b -> b;
            case Number n -> n.intValue() != 0;
            default -> {
                var normalized = value.toString().trim().toLowerCase();
                if (normalized.isEmpty()) {
                    yield null;
                }

                if (normalized.equals("true") || normalized.equals("t") || normalized.equals("1") ||
                    normalized.equals("yes") || normalized.equals("y")) {
                    yield true;
                }

                if (normalized.equals("false") || normalized.equals("f") || normalized.equals("0") ||
                    normalized.equals("no") || normalized.equals("n")) {
                    yield false;
                }

                yield null;
            }
        };
    }

    @Nullable
    private static String toStringValue(@Nullable Object value) {
        if (value == null) {
            return null;
        }

        var normalized = value.toString().trim();
        return normalized.isEmpty() ? null : normalized;
    }

    @Nonnull
    private static List<String> toStringList(@Nullable Object value) {
        if (value == null) {
            return List.of();
        }

        if (value instanceof Array sqlArray) {
            try {
                return toStringList(sqlArray.getArray());
            } catch (SQLException ignored) {
                return List.of();
            }
        }

        if (value instanceof String[] stringArray) {
            return normalizePermissions(java.util.Arrays.asList(stringArray));
        }

        if (value instanceof Object[] objectArray) {
            return normalizePermissions(
                    java.util.Arrays.stream(objectArray)
                            .filter(Objects::nonNull)
                            .map(Object::toString)
                            .toList()
            );
        }

        if (value instanceof Collection<?> collection) {
            return normalizePermissions(
                    collection
                            .stream()
                            .filter(Objects::nonNull)
                            .map(Object::toString)
                            .toList()
            );
        }

        if (value instanceof String rawString) {
            return parsePostgresTextArray(rawString);
        }

        return normalizePermissions(List.of(value.toString().trim()));
    }

    @Nonnull
    private static List<String> parsePostgresTextArray(@Nullable String rawValue) {
        if (rawValue == null) {
            return List.of();
        }

        var trimmed = rawValue.trim();
        if (trimmed.isBlank()) {
            return List.of();
        }

        if (!trimmed.startsWith("{") || !trimmed.endsWith("}")) {
            return normalizePermissions(List.of(trimmed));
        }

        var inner = trimmed.substring(1, trimmed.length() - 1);
        if (inner.isBlank()) {
            return List.of();
        }

        return normalizePermissions(
                java.util.Arrays.stream(inner.split(","))
                        .map(String::trim)
                        .map(token -> token.replaceAll("^\"|\"$", ""))
                        .toList()
        );
    }

    private record PotentialAccessRow(
            @Nullable Integer departmentId,
            @Nullable Integer teamId,
            @Nullable String userId,
            @Nullable Boolean userIsEnabled,
            @Nullable Integer userViaDepartmentId,
            @Nullable Integer userViaTeamId,
            @Nullable Boolean userIsDirectMember,
            @Nonnull List<String> userDirectPermissions,
            @Nonnull List<String> permissions
    ) {
        private boolean isUserRow() {
            return userId != null && !userId.isBlank();
        }
    }
}
