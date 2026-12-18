package de.aivot.prosuna.backend.plugins.core.v1.nodes.actions;

import de.aivot.prosuna.backend.elements.models.elements.form.input.MultiCheckboxInputElementOption;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.permissions.services.PermissionService;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceTaskEntity;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.process.enums.ProcessNodeType;
import de.aivot.prosuna.backend.process.enums.ProcessTaskStatus;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionContextUIStaff;
import de.aivot.prosuna.backend.process.repositories.ProcessEdgeRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceTaskRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessNodeRepository;
import de.aivot.prosuna.backend.process.services.ProcessNodeDefinitionService;
import de.aivot.prosuna.backend.utils.StringUtils;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

import static de.aivot.prosuna.backend.process.permissions.ProcessInstancePermissionProvider.PROCESS_INSTANCE_READ;
import static de.aivot.prosuna.backend.process.permissions.ProcessPermissionProvider.PROCESS_DEFINITION_READ;

/** Provides review content from the history of the path that led to a Freigabe task. */
@Component
class ApprovalReviewHistory {
    private final ProcessNodeRepository nodes;
    private final ProcessEdgeRepository edges;
    private final ProcessInstanceTaskRepository tasks;
    private final PermissionService permissions;
    private final ProcessNodeDefinitionService nodeDefinitions;

    ApprovalReviewHistory(@Nonnull ProcessNodeRepository nodes, @Nonnull ProcessEdgeRepository edges,
                          @Nonnull ProcessInstanceTaskRepository tasks, @Nonnull PermissionService permissions,
                          @Lazy @Nonnull ProcessNodeDefinitionService nodeDefinitions) {
        this.nodes = nodes;
        this.edges = edges;
        this.tasks = tasks;
        this.permissions = permissions;
        // The registry itself depends on the approval node during initialization.
        this.nodeDefinitions = nodeDefinitions;
    }

    @Nonnull
    List<MultiCheckboxInputElementOption> options(@Nonnull ProcessNodeEntity approval) {
        var incoming = edges.findAllByProcessIdAndProcessVersion(approval.getProcessId(), approval.getProcessVersion())
                .stream().collect(Collectors.groupingBy(edge -> edge.getToNodeId(),
                        Collectors.mapping(edge -> edge.getFromNodeId(), Collectors.toList())));
        var upstream = new HashSet<Integer>();
        var pending = new ArrayDeque<>(incoming.getOrDefault(approval.getId(), List.of()));
        while (!pending.isEmpty()) {
            var id = pending.removeFirst();
            if (!Objects.equals(id, approval.getId()) && upstream.add(id)) {
                pending.addAll(incoming.getOrDefault(id, List.of()));
            }
        }
        if (upstream.isEmpty()) {
            return List.of();
        }
        return nodes.findAllByProcessIdAndProcessVersion(approval.getProcessId(), approval.getProcessVersion())
                .stream().filter(node -> upstream.contains(node.getId()) && StringUtils.isNotNullOrEmpty(node.getDataKey()))
                .sorted(Comparator.comparing(ApprovalReviewHistory::label).thenComparing(ProcessNodeEntity::getDataKey))
                .map(node -> new MultiCheckboxInputElementOption().setValue(node.getDataKey())
                        .setLabel(label(node) + " (" + node.getDataKey() + ")"))
                .toList();
    }

    @Nonnull
    List<ReviewItem> load(@Nonnull ProcessNodeExecutionContextUIStaff<?> context,
                          @Nullable List<String> selectedKeys) throws ResponseException {
        var instance = context.getThisProcessInstance();
        var userId = context.getCallingUser().getId();
        permissions.requireProcessInstancePermission(userId, instance.getId(), PROCESS_INSTANCE_READ);
        // The history page also needs access to the process definition to display its path.
        var canOpenHistory = permissions.hasProcessPermission(userId, instance.getProcessId(), PROCESS_DEFINITION_READ);

        var currentTask = context.getThisTask();
        var nodesById = nodes.findAllByProcessId(instance.getProcessId()).stream()
                .collect(Collectors.toMap(ProcessNodeEntity::getId, node -> node));
        var tasksById = tasks.findAllByProcessInstanceId(instance.getId()).stream()
                .collect(Collectors.toMap(ProcessInstanceTaskEntity::getId, task -> task));
        // Follow recorded predecessors so retries and unvisited branches cannot supply the evidence for this decision.
        var seen = new HashSet<Long>();
        seen.add(currentTask.getId());
        var remainingKeys = new LinkedHashSet<>(selectedKeys == null ? List.of() : selectedKeys);
        var selectLatestSummary = remainingKeys.isEmpty();
        var items = new ArrayList<ReviewItem>();
        var predecessorId = currentTask.getPreviousProcessInstanceTaskId();
        while (predecessorId != null && seen.add(predecessorId)) {
            var predecessor = tasksById.get(predecessorId);
            if (predecessor == null) {
                break;
            }
            predecessorId = predecessor.getPreviousProcessInstanceTaskId();
            var node = nodesById.get(predecessor.getProcessNodeId());
            if (node == null || StringUtils.isNullOrEmpty(node.getDataKey()) || node.getDataKey().equals(context.getThisNode().getDataKey())
                    || predecessor.getStatus() == ProcessTaskStatus.Restarted) {
                continue;
            }
            if (!selectLatestSummary && !remainingKeys.remove(node.getDataKey())) {
                continue;
            }
            var markdown = predecessor.getExecutionSummaryMarkdown();
            var hasSummary = markdown != null && !markdown.isBlank();
            if (selectLatestSummary && (!hasSummary || isFlowControl(node))) {
                continue;
            }
            var historyHref = canOpenHistory
                    ? "/staff/process-instances/%s/history?taskId=%s".formatted(instance.getId(), predecessor.getId())
                    : null;
            items.add(new ReviewItem(label(node), hasSummary ? markdown : null, historyHref, true));
            if (remainingKeys.isEmpty()) {
                break;
            }
        }

        // The first execution found is the latest for its key. Display the results in process order.
        Collections.reverse(items);
        if (remainingKeys.isEmpty()) {
            return items;
        }

        var namesByKey = new LinkedHashMap<String, String>();
        nodesById.values().stream()
                .filter(node -> Objects.equals(node.getProcessVersion(), currentTask.getProcessVersion()))
                .filter(node -> StringUtils.isNotNullOrEmpty(node.getDataKey()))
                .forEach(node -> namesByKey.put(node.getDataKey(), label(node)));
        for (var key : remainingKeys) {
            items.add(new ReviewItem(namesByKey.getOrDefault(key, key), null, null, false));
        }
        return items;
    }

    private boolean isFlowControl(@Nonnull ProcessNodeEntity node) {
        return nodeDefinitions.getProcessNodeDefinition(node)
                .map(definition -> definition.getType() == ProcessNodeType.FlowControl)
                .orElse(false);
    }

    @Nonnull
    private static String label(@Nonnull ProcessNodeEntity node) {
        return StringUtils.isNullOrEmpty(node.getName()) ? node.getDataKey() : node.getName();
    }

    record ReviewItem(@Nonnull String label, @Nullable String markdown, @Nullable String historyHref, boolean executed) {
    }
}
