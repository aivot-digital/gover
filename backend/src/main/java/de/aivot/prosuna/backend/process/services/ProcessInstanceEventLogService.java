package de.aivot.prosuna.backend.process.services;

import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.process.enums.ProcessHistoryEventScope;
import de.aivot.prosuna.backend.process.enums.ProcessInstanceEventType;
import de.aivot.prosuna.backend.process.models.ProcessNodeExecutionLogger;
import de.aivot.prosuna.backend.process.dtos.ProcessInstanceEventLogDTO;
import de.aivot.prosuna.backend.process.utils.ProcessHistoryExecutionNotices;
import de.aivot.prosuna.backend.process.utils.ProcessHistoryInterventions;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceEventEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceTaskEntity;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.process.enums.ProcessNodeExecutionLogLevel;
import de.aivot.prosuna.backend.process.filters.ProcessInstanceEventFilter;
import de.aivot.prosuna.backend.process.projections.ProcessTaskRestartProjection;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceHistoryEventRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceTaskRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessNodeRepository;
import de.aivot.prosuna.backend.user.entities.UserEntity;
import de.aivot.prosuna.backend.user.repositories.UserRepository;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class ProcessInstanceEventLogService {
    private final ProcessInstanceHistoryEventRepository eventRepository;
    private final ProcessInstanceRepository instanceRepository;
    private final ProcessInstanceTaskRepository taskRepository;
    private final ProcessNodeRepository nodeRepository;
    private final ProcessNodeDefinitionService nodeDefinitionService;
    private final UserRepository userRepository;

    public ProcessInstanceEventLogService(ProcessInstanceHistoryEventRepository eventRepository,
                                          ProcessInstanceRepository instanceRepository,
                                          ProcessInstanceTaskRepository taskRepository,
                                          ProcessNodeRepository nodeRepository,
                                          ProcessNodeDefinitionService nodeDefinitionService,
                                          UserRepository userRepository) {
        this.eventRepository = eventRepository;
        this.instanceRepository = instanceRepository;
        this.taskRepository = taskRepository;
        this.nodeRepository = nodeRepository;
        this.nodeDefinitionService = nodeDefinitionService;
        this.userRepository = userRepository;
    }

    @Nonnull
    public ProcessInstanceEventLogDTO getEventLog(long processInstanceId,
                                                   @Nullable Long processInstanceTaskId,
                                                   boolean includeRestartHistory,
                                                   @Nullable String search,
                                                   boolean notableOnly,
                                                   @Nullable Boolean historyRelevant,
                                                   @Nullable String concernedUserId,
                                                   @Nullable String concernedIdentityId,
                                                   @Nullable String concernedIdentityTitle,
                                                   @Nonnull Pageable pageable) throws ResponseException {
        return loadEventLog(processInstanceId, processInstanceTaskId, includeRestartHistory, search, notableOnly,
                historyRelevant, concernedUserId, concernedIdentityId, concernedIdentityTitle, pageable, null);
    }

    @Nonnull
    public Page<ProcessInstanceEventLogDTO.Entry> getHistoryEvents(
            long processInstanceId, @Nonnull ProcessHistoryEventScope scope,
            @Nullable Long taskId, @Nonnull Pageable pageable) throws ResponseException {
        if (scope == ProcessHistoryEventScope.Task && taskId == null) {
            throw ResponseException.badRequest("Für Aufgabenereignisse muss eine Aufgabe angegeben werden.");
        }
        if (scope != ProcessHistoryEventScope.Task && taskId != null) {
            throw ResponseException.badRequest("Eine Aufgabe kann nur für Aufgabenereignisse angegeben werden.");
        }
        return loadEventLog(processInstanceId, taskId, true, null, false, null, null, null, null, pageable, scope).events();
    }

    @Nonnull
    private ProcessInstanceEventLogDTO loadEventLog(long processInstanceId,
                                                   @Nullable Long processInstanceTaskId,
                                                   boolean includeRestartHistory,
                                                   @Nullable String search,
                                                   boolean notableOnly,
                                                   @Nullable Boolean historyRelevant,
                                                   @Nullable String concernedUserId,
                                                   @Nullable String concernedIdentityId,
                                                   @Nullable String concernedIdentityTitle,
                                                   @Nonnull Pageable pageable, @Nullable ProcessHistoryEventScope historyScope) throws ResponseException {
        if (search != null && search.length() > 200) {
            throw ResponseException.badRequest("Der Suchbegriff darf höchstens 200 Zeichen lang sein.");
        }

        var instance = instanceRepository
                .findById(processInstanceId)
                .orElseThrow(ResponseException::notFound);
        var task = processInstanceTaskId == null ? null : taskRepository
                .findById(processInstanceTaskId)
                .orElseThrow(ResponseException::notFound);

        if (task != null && !task.getProcessInstanceId().equals(processInstanceId)) {
            throw ResponseException.badRequest("Die Aufgabe gehört nicht zum angegebenen Vorgang.");
        }

        var specification = createSpecification(processInstanceId, task == null ? null : resolveTaskIds(task, includeRestartHistory), search, notableOnly)
                .and(ProcessInstanceEventFilter.create()
                        .setHistoryRelevant(historyRelevant)
                        .setConcernedUserId(concernedUserId)
                        .setConcernedIdentityId(concernedIdentityId)
                        .setConcernedIdentityTitle(concernedIdentityTitle)
                        .build());
        if (historyScope != null) {
            // Earlier attempts of such a task are not shown anywhere else either.
            var hiddenTaskIds = historyScope != ProcessHistoryEventScope.ExecutionNotices ? Set.<Long>of()
                    : taskRepository.findRestartedWithoutReplacement(processInstanceId).stream()
                    .flatMap(hidden -> resolveTaskIds(hidden, true).stream()).collect(Collectors.toSet());
            specification = specification.and((root, query, builder) -> {
                var manual = builder.and(builder.isNotNull(root.get("triggeringUserId")), builder.isTrue(root.get("isAudit")),
                        hasMarker(root, builder, ProcessHistoryInterventions.DETAILS_KEY));
                return switch (historyScope) {
                    // Restart ancestors contribute only manual interventions and notices on an uncertain outcome,
                    // never their old results or errors.
                    case Task -> builder.or(manual, hasMarker(root, builder, ProcessHistoryExecutionNotices.DETAILS_KEY), builder.and(
                            builder.equal(root.get("processInstanceTaskId"), processInstanceTaskId),
                            builder.isTrue(root.get("isHistoryRelevant"))));
                    case ManualInterventions -> manual;
                    // The original task can be hidden by a restart, even if the retry never ran.
                    case PaymentWarnings -> builder.equal(root.get("eventType"), ProcessInstanceEventType.PaymentReviewRequired);
                    case InstanceErrors -> builder.and(builder.isNull(root.get("processInstanceTaskId")),
                            builder.equal(root.get("level"), ProcessNodeExecutionLogLevel.Error), builder.not(manual));
                    case ExecutionNotices -> builder.and(hasMarker(root, builder, ProcessHistoryExecutionNotices.DETAILS_KEY),
                            root.get("processInstanceTaskId").in(hiddenTaskIds));
                };
            });
        }
        var eventPage = eventRepository.findAll(specification, normalizePageable(pageable, 100));

        // Resolve only references used by the current page. This avoids exposing or loading complete user and process lists.
        var tasksById = findTasksById(eventPage.getContent().stream()
                .map(ProcessInstanceEventEntity::getProcessInstanceTaskId)
                .filter(java.util.Objects::nonNull)
                .collect(Collectors.toSet()));
        var nodesById = findNodesById(tasksById.values().stream()
                .map(ProcessInstanceTaskEntity::getProcessNodeId)
                .collect(Collectors.toSet()));
        var usersById = findUsersById(eventPage.getContent().stream()
                .flatMap(event -> java.util.stream.Stream.of(event.getTriggeringUserId(), event.getConcernedUserId(),
                        representedUserId(event)))
                .filter(java.util.Objects::nonNull)
                .collect(Collectors.toSet()));
        var entries = eventPage.map(event -> toLogEntry(event, tasksById, nodesById, usersById));

        return new ProcessInstanceEventLogDTO(
                new ProcessInstanceEventLogDTO.InstanceContext(
                        instance.getId(),
                        instance.getCaseNumber(),
                        instance.getStarted(),
                        instance.getFinished(),
                        durationToMilliseconds(instance.getRuntime())
                ),
                task == null ? null : new ProcessInstanceEventLogDTO.TaskContext(
                        task.getId(),
                        task.getRestartForTaskId(),
                        resolveNodeName(nodeRepository.findById(task.getProcessNodeId()).orElse(null), "Aufgabe"),
                        task.getStarted(),
                        task.getFinished(),
                        durationToMilliseconds(task.getRuntime())
                ),
                entries
        );
    }

    @Nonnull
    private static Predicate hasMarker(@Nonnull Root<ProcessInstanceEventEntity> root, @Nonnull CriteriaBuilder builder,
                                       @Nonnull String key) {
        return builder.equal(builder.coalesce(builder.function("jsonb_extract_path_text", String.class,
                root.get("details"), builder.literal(key)), "false"), "true");
    }

    @Nonnull
    private Set<Long> resolveTaskIds(@Nonnull ProcessInstanceTaskEntity task, boolean includeRestartHistory) {
        if (!includeRestartHistory || task.getRestartForTaskId() == null) {
            return Set.of(task.getId());
        }

        // Only scalar links within the authorized instance and the selected node can enter the chain.
        var links = taskRepository.findRestartLinks(task.getProcessInstanceId(), task.getProcessNodeId())
                .stream().collect(Collectors.toMap(ProcessTaskRestartProjection::id, Function.identity()));
        var taskIds = new HashSet<Long>();
        taskIds.add(task.getId());
        var previousId = task.getRestartForTaskId();
        while (previousId != null && links.containsKey(previousId) && taskIds.add(previousId)) {
            previousId = links.get(previousId).restartForTaskId();
        }
        return taskIds;
    }

    @Nonnull
    private Specification<ProcessInstanceEventEntity> createSpecification(long processInstanceId,
                                                                            @Nullable Set<Long> taskIds,
                                                                            @Nullable String search,
                                                                            boolean notableOnly) {
        Specification<ProcessInstanceEventEntity> specification = (root, query, builder) ->
                builder.equal(root.get("processInstanceId"), processInstanceId);

        if (taskIds != null) {
            specification = specification.and((root, query, builder) ->
                    root.get("processInstanceTaskId").in(taskIds));
        }
        if (notableOnly) {
            specification = specification.and((root, query, builder) ->
                    root.get("level").in(ProcessNodeExecutionLogLevel.Warn, ProcessNodeExecutionLogLevel.Error));
        }

        var normalizedSearch = search == null ? "" : search.trim().toLowerCase(Locale.GERMAN);
        if (normalizedSearch.isEmpty()) {
            return specification;
        }

        var matchingTaskIds = findMatchingTaskIds(processInstanceId, normalizedSearch);
        var matchingUserIds = userRepository.findIdsByFullNameContaining(normalizedSearch);
        var likeSearch = "%" + normalizedSearch + "%";

        return specification.and((root, query, builder) -> {
            var predicates = new java.util.ArrayList<jakarta.persistence.criteria.Predicate>();
            predicates.add(builder.like(builder.lower(root.get("title")), likeSearch));
            predicates.add(builder.like(builder.lower(root.get("message")), likeSearch));
            predicates.add(builder.like(builder.lower(root.get("concernedUserId")), likeSearch));
            predicates.add(builder.like(builder.lower(root.get("concernedIdentityId")), likeSearch));
            predicates.add(builder.like(builder.lower(root.get("concernedIdentityTitle")), likeSearch));

            if (!matchingTaskIds.isEmpty()) {
                predicates.add(root.get("processInstanceTaskId").in(matchingTaskIds));
            }
            if (!matchingUserIds.isEmpty()) {
                predicates.add(root.get("triggeringUserId").in(matchingUserIds));
                predicates.add(root.get("concernedUserId").in(matchingUserIds));
            }
            if ("system".contains(normalizedSearch)) {
                predicates.add(builder.isNull(root.get("triggeringUserId")));
            }

            return builder.or(predicates.toArray(jakarta.persistence.criteria.Predicate[]::new));
        });
    }

    @Nonnull
    private Set<Long> findMatchingTaskIds(long processInstanceId, @Nonnull String normalizedSearch) {
        var tasks = taskRepository.findAllByProcessInstanceId(processInstanceId);
        var nodesById = findNodesById(tasks.stream()
                .map(ProcessInstanceTaskEntity::getProcessNodeId)
                .collect(Collectors.toSet()));

        return tasks.stream()
                .filter(task -> resolveNodeName(nodesById.get(task.getProcessNodeId()), "Aufgabe")
                        .toLowerCase(Locale.GERMAN)
                        .contains(normalizedSearch))
                .map(ProcessInstanceTaskEntity::getId)
                .collect(Collectors.toSet());
    }

    @Nonnull
    private ProcessInstanceEventLogDTO.Entry toLogEntry(
            @Nonnull ProcessInstanceEventEntity event,
            @Nonnull Map<Long, ProcessInstanceTaskEntity> tasksById,
            @Nonnull Map<Integer, ProcessNodeEntity> nodesById,
            @Nonnull Map<String, UserEntity> usersById
    ) {
        var task = event.getProcessInstanceTaskId() == null ? null : tasksById.get(event.getProcessInstanceTaskId());
        var node = task == null ? null : nodesById.get(task.getProcessNodeId());
        var triggeringUser = event.getTriggeringUserId() == null ? null : usersById.get(event.getTriggeringUserId());
        var concernedUser = event.getConcernedUserId() == null ? null : usersById.get(event.getConcernedUserId());
        var representedUserId = representedUserId(event);
        var representedUser = representedUserId == null ? null : usersById.get(representedUserId);

        return new ProcessInstanceEventLogDTO.Entry(
                event.getId(),
                event.getProcessInstanceId(),
                event.getProcessInstanceTaskId(),
                task == null ? null : task.getRestartForTaskId(),
                event.getLevel(),
                event.getTechnical(),
                event.getAudit(),
                event.getHistoryRelevant(),
                event.getTitle(),
                event.getMessage(),
                event.getDetails(),
                event.getTimestamp(),
                event.getTriggeringUserId(),
                triggeringUser == null ? null : resolveUserName(triggeringUser),
                representedUserId,
                representedUser == null ? null : resolveUserName(representedUser),
                event.getConcernedUserId(),
                concernedUser == null ? null : resolveUserName(concernedUser),
                event.getConcernedIdentityId(),
                event.getConcernedIdentityTitle(),
                node == null ? null : resolveNodeName(node, "Prozesselement")
        );
    }

    /** Set by the logger when a deputy acted on a task of the person they represent. */
    @Nullable
    private static String representedUserId(@Nonnull ProcessInstanceEventEntity event) {
        var value = event.getDetails() == null ? null : event.getDetails().get(ProcessNodeExecutionLogger.REPRESENTED_USER_ID_DETAIL);
        return value instanceof String id ? id : null;
    }

    @Nonnull
    private String resolveUserName(@Nonnull UserEntity user) {
        var name = user.getFullName().isBlank() ? "Unbenannte Mitarbeiter:in" : user.getFullName();
        if (user.getDeletedInIdp()) {
            return name + " (gelöscht)";
        }
        if (!user.getEnabled()) {
            return name + " (inaktiv)";
        }
        return name;
    }

    @Nonnull
    private String resolveNodeName(@Nullable ProcessNodeEntity node, @Nonnull String fallback) {
        if (node == null) {
            return fallback;
        }

        return nodeDefinitionService
                .getProcessNodeDefinition(node)
                .map(node::resolveName)
                .filter(name -> !name.isBlank())
                .orElseGet(() -> node.getName() != null && !node.getName().isBlank() ? node.getName() : fallback);
    }

    @Nonnull
    private Map<Long, ProcessInstanceTaskEntity> findTasksById(@Nonnull Collection<Long> taskIds) {
        if (taskIds.isEmpty()) {
            return Collections.emptyMap();
        }
        return taskRepository.findAllById(taskIds)
                .stream()
                .collect(Collectors.toMap(ProcessInstanceTaskEntity::getId, Function.identity()));
    }

    @Nonnull
    private Map<Integer, ProcessNodeEntity> findNodesById(@Nonnull Collection<Integer> nodeIds) {
        if (nodeIds.isEmpty()) {
            return Collections.emptyMap();
        }
        return nodeRepository.findAllById(nodeIds)
                .stream()
                .collect(Collectors.toMap(ProcessNodeEntity::getId, Function.identity()));
    }

    @Nonnull
    private Map<String, UserEntity> findUsersById(@Nonnull Collection<String> userIds) {
        if (userIds.isEmpty()) {
            return Collections.emptyMap();
        }
        return userRepository.findAllById(userIds)
                .stream()
                .collect(Collectors.toMap(UserEntity::getId, Function.identity()));
    }

    @Nonnull
    private Pageable normalizePageable(@Nonnull Pageable pageable, int maximumPageSize) {
        var timestampOrder = pageable.getSort().getOrderFor("timestamp");
        var direction = timestampOrder == null ? Sort.Direction.DESC : timestampOrder.getDirection();
        return PageRequest.of(
                Math.max(pageable.getPageNumber(), 0),
                Math.min(Math.max(pageable.getPageSize(), 1), maximumPageSize),
                Sort.by(direction, "timestamp", "id")
        );
    }

    @Nullable
    private Long durationToMilliseconds(@Nullable Duration duration) {
        return duration == null ? null : duration.toMillis();
    }
}
