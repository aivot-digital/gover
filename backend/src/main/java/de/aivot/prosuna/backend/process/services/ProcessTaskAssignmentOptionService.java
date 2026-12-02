package de.aivot.prosuna.backend.process.services;

import de.aivot.prosuna.backend.elements.models.elements.form.input.AssignmentContextInputElementValue;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.process.dtos.ProcessAssignmentOptionDTO;
import de.aivot.prosuna.backend.process.dtos.ProcessTaskAssignmentOptionDTO;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.process.models.ProcessExecutionData;
import de.aivot.prosuna.backend.process.models.ProcessNodeDefinition;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceTaskRepository;
import jakarta.annotation.Nonnull;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import static de.aivot.prosuna.backend.process.permissions.ProcessInstancePermissionProvider.PROCESS_INSTANCE_EDIT_TASK;

/**
 * Lists the people a staff task can be reassigned to, with the members of the Personenkreis that the task's process
 * node currently configures first. The Personenkreis only groups the options and never restricts them.
 * <p>
 * Kept apart from {@link ProcessAssignmentService} because process nodes depend on the assignee resolver, which
 * depends on that service.
 */
@Service
public class ProcessTaskAssignmentOptionService {
    private static final Logger logger = LoggerFactory.getLogger(ProcessTaskAssignmentOptionService.class);
    // Same membership rule as the automatic assignment of staff tasks.
    private static final List<String> ASSIGNMENT_CONTEXT_PERMISSIONS = List.of(PROCESS_INSTANCE_EDIT_TASK);

    private final ProcessAssignmentService processAssignmentService;
    private final AssignmentContextAssigneeResolverService assigneeResolverService;
    private final ProcessInstanceTaskRepository taskRepository;
    private final ProcessInstanceRepository instanceRepository;
    private final ProcessNodeService processNodeService;
    private final ProcessNodeDefinitionService processNodeDefinitionService;
    private final ProcessDataService processDataService;

    public ProcessTaskAssignmentOptionService(
            ProcessAssignmentService processAssignmentService,
            AssignmentContextAssigneeResolverService assigneeResolverService,
            ProcessInstanceTaskRepository taskRepository,
            ProcessInstanceRepository instanceRepository,
            ProcessNodeService processNodeService,
            ProcessNodeDefinitionService processNodeDefinitionService,
            ProcessDataService processDataService
    ) {
        this.processAssignmentService = processAssignmentService;
        this.assigneeResolverService = assigneeResolverService;
        this.taskRepository = taskRepository;
        this.instanceRepository = instanceRepository;
        this.processNodeService = processNodeService;
        this.processNodeDefinitionService = processNodeDefinitionService;
        this.processDataService = processDataService;
    }

    // Deliberately not transactional: a failing derivation must not mark a shared transaction as rollback-only.
    @Nonnull
    public List<ProcessTaskAssignmentOptionDTO> taskOptions(@Nonnull String actorId, @Nonnull Long taskId) throws ResponseException {
        var options = processAssignmentService.taskOptions(actorId, taskId);
        var members = assignmentContextMembers(taskId, options
                .stream()
                .map(ProcessAssignmentOptionDTO::id)
                .collect(Collectors.toSet()));

        return options
                .stream()
                .map(option -> new ProcessTaskAssignmentOptionDTO(
                        option.id(), option.name(), option.email(), members.contains(option.id())))
                // The sort is stable, so both groups keep the alphabetical order of the options.
                .sorted(Comparator.comparing(option -> !option.inAssignmentContext()))
                .toList();
    }

    @Nonnull
    private Set<String> assignmentContextMembers(@Nonnull Long taskId, @Nonnull Set<String> eligibleUserIds) {
        try {
            var task = taskRepository.findById(taskId).orElseThrow(ResponseException::notFound);
            var instance = instanceRepository.findById(task.getProcessInstanceId()).orElseThrow(ResponseException::notFound);
            var node = processNodeService.retrieve(task.getProcessNodeId()).orElseThrow(ResponseException::notFound);
            var definition = processNodeDefinitionService.getProcessNodeDefinition(node).orElseThrow(ResponseException::notFound);
            // Read the Personenkreis like the staff task view does, so changes to the node apply immediately.
            var data = processDataService.foldProcessInstanceData(instance, task.getPreviousProcessNodeId(), task);

            return currentAssignmentContext(node, definition, data)
                    .map(context -> assigneeResolverService.filterToAssignmentContext(
                            node.getProcessId(), node.getProcessVersion(), context,
                            ASSIGNMENT_CONTEXT_PERMISSIONS, eligibleUserIds))
                    .orElse(Set.of());
        } catch (ResponseException | RuntimeException e) {
            // Grouping is a convenience: an unreadable configuration must not prevent the reassignment.
            logger.warn("Could not determine the Personenkreis of task {}; listing assignment options ungrouped.", taskId, e);
            return Set.of();
        }
    }

    @Nonnull
    private <NodeConfig> Optional<AssignmentContextInputElementValue> currentAssignmentContext(
            @Nonnull ProcessNodeEntity node,
            @Nonnull ProcessNodeDefinition<NodeConfig> definition,
            @Nonnull ProcessExecutionData data
    ) throws ResponseException {
        var derived = processNodeService.deriveRuntimeConfiguration(node, definition, null, false, data);
        if (derived.derivedRuntimeElementData().hasAnyError()) {
            logger.warn("The runtime configuration of process node {} has errors; listing assignment options ungrouped.", node.getId());
            return Optional.empty();
        }
        return definition.getTaskAssignmentContext(derived.configuration());
    }
}
