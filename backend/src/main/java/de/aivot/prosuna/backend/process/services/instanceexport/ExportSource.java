package de.aivot.prosuna.backend.process.services.instanceexport;

import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.plugin.services.PluginUtils;
import de.aivot.prosuna.backend.plugins.core.CorePlugin;
import de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.ExportProcessInstanceActionNodeV1;
import de.aivot.prosuna.backend.process.entities.*;
import de.aivot.prosuna.backend.process.enums.ProcessTaskStatus;
import de.aivot.prosuna.backend.process.enums.ProcessNodeExecutionLogLevel;
import de.aivot.prosuna.backend.process.repositories.*;
import de.aivot.prosuna.backend.process.services.ProcessInstanceEventLogService;
import de.aivot.prosuna.backend.process.services.ProcessNodeDefinitionService;
import de.aivot.prosuna.backend.process.utils.ProcessHistoryExecutionNotices;
import de.aivot.prosuna.backend.process.utils.ProcessHistoryInterventions;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.springframework.context.annotation.Lazy;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

import static de.aivot.prosuna.backend.process.services.instanceexport.ExportSnapshot.*;

@Component
class ExportSource {
    private final ProcessRepository processes;
    private final ProcessInstanceTaskRepository tasks;
    private final ProcessNodeRepository nodes;
    private final ProcessNodeDefinitionService definitions;
    private final ProcessInstanceEventLogService eventLog;
    private final ProcessInstanceAttachmentRepository attachments;
    private final ProcessInstanceAttachmentSetRepository sets;
    private final JsonMapper json;

    ExportSource(ProcessRepository processes, ProcessInstanceTaskRepository tasks, ProcessNodeRepository nodes,
                 @Lazy ProcessNodeDefinitionService definitions, @Lazy ProcessInstanceEventLogService eventLog,
                 ProcessInstanceAttachmentRepository attachments, ProcessInstanceAttachmentSetRepository sets,
                 JsonMapper json) {
        this.processes = processes;
        this.tasks = tasks;
        this.nodes = nodes;
        this.definitions = definitions;
        this.eventLog = eventLog;
        this.attachments = attachments;
        this.sets = sets;
        this.json = json;
    }

    record Source(@Nonnull List<ProcessInstanceTaskEntity> all, @Nonnull List<ProcessInstanceTaskEntity> visible,
                  @Nonnull Map<Integer, ProcessNodeEntity> nodes, @Nonnull List<ProcessInstanceAttachmentEntity> attachments,
                  @Nonnull Set<UUID> previousPackages, @Nonnull ExportData filter) {}

    // Keep storage references separate from the public snapshot and drop all JPA entities before rendering.
    record Prepared(@Nonnull ExportSnapshot snapshot, @Nonnull List<StoredFile> files) {}

    record StoredFile(int providerId, @Nonnull String storagePath, @Nonnull String archivePath, @Nonnull String fileName) {}

    @Nonnull
    Source load(@Nonnull ProcessInstanceEntity instance, @Nullable Long currentTask, boolean includeAttachments) {
        var instanceId = instance.getId();
        var all = tasks.findAllByProcessInstanceId(instanceId);
        var visible = all.stream().filter(t -> t.getStatus() != ProcessTaskStatus.Restarted && !t.getId().equals(currentTask))
                .sorted(Comparator.comparing(ProcessInstanceTaskEntity::getStarted).thenComparing(ProcessInstanceTaskEntity::getId))
                .toList();
        var byId = nodes.findAllById(all.stream().map(ProcessInstanceTaskEntity::getProcessNodeId).distinct().toList())
                .stream().collect(Collectors.toMap(ProcessNodeEntity::getId, Function.identity()));
        var filter = new ExportData(json, instance.getAccessKey(), all, byId);
        if (!includeAttachments) return new Source(all, visible, byId, List.of(), Set.of(), filter);

        var exportKey = PluginUtils.combineComponentKey(CorePlugin.PLUGIN_KEY, ExportProcessInstanceActionNodeV1.NODE_KEY);
        var exportTasks = all.stream().filter(t -> {
            var node = byId.get(t.getProcessNodeId());
            return node != null && exportKey.equals(node.getProcessNodeDefinitionKey());
        }).map(ProcessInstanceTaskEntity::getId).collect(Collectors.toSet());
        var files = attachments.findAllByProcessInstanceIdAndRemovedAtIsNull(instanceId).stream()
                .filter(a -> currentTask == null || !currentTask.equals(a.getProcessInstanceTaskId()))
                .sorted(Comparator.comparing(ProcessInstanceAttachmentEntity::getFileName).thenComparing(ProcessInstanceAttachmentEntity::getKey))
                .toList();
        var previous = files.stream().filter(a -> exportTasks.contains(a.getProcessInstanceTaskId())
                        && a.getFileName().toLowerCase(Locale.ROOT).endsWith(".zip"))
                .map(ProcessInstanceAttachmentEntity::getKey).collect(Collectors.toSet());
        return new Source(all, visible, byId, files, previous, filter);
    }

    @Nonnull
    String taskName(@Nonnull Source source, @Nonnull ProcessInstanceTaskEntity task) {
        var node = source.nodes().get(task.getProcessNodeId());
        if (node == null) return "Aufgabe " + task.getId();
        var name = definitions.getProcessNodeDefinition(node).map(node::resolveName)
                .orElseGet(() -> node.getName() == null || node.getName().isBlank() ? node.getDataKey() : node.getName());
        return source.filter().text(name);
    }

    @Nonnull
    Prepared prepare(@Nonnull ProcessInstanceEntity instance, @Nonnull Source source, @Nonnull ExportRequest request,
                     @Nullable Long currentTask, @Nonnull Instant now) throws ResponseException {
        var visible = source.visible();
        var first = request.firstTaskId() == null ? 0 : index(visible, request.firstTaskId());
        var end = request.lastTaskId() == null ? visible.size() : index(visible, request.lastTaskId()) + 1;
        if (first >= end && !visible.isEmpty()) throw ResponseException.badRequest("Die letzte Aufgabe liegt vor der ersten Aufgabe.");
        var excerpt = request.firstTaskId() != null || request.lastTaskId() != null;
        var filter = source.filter();
        var events = events(instance.getId(), currentTask, filter, request.scope() == ExportScope.Pdf);
        var taskEvents = events.stream().filter(e -> e.taskId() != null)
                .collect(Collectors.groupingBy(Event::taskId));
        var all = source.all().stream().collect(Collectors.toMap(ProcessInstanceTaskEntity::getId, Function.identity()));
        var history = new ArrayList<Step>();
        var data = new HashMap<Long, Data>();
        for (int i = first; i < end; i++) {
            var task = visible.get(i);
            var node = source.nodes().get(task.getProcessNodeId());
            var relevant = new ArrayList<Event>();
            var seen = new HashSet<Long>();
            // As in the history view, only manual interventions and execution notices survive a replaced attempt.
            for (var attempt = task; attempt != null && attempt.getProcessNodeId().equals(task.getProcessNodeId())
                    && seen.add(attempt.getId()); attempt = all.get(attempt.getRestartForTaskId())) {
                for (var event : taskEvents.getOrDefault(attempt.getId(), List.of())) {
                    if (event.manual() || event.executionNotice() || attempt == task && event.historyRelevant()) relevant.add(event);
                }
            }
            if (task.getStatus() == ProcessTaskStatus.Failed) {
                taskEvents.getOrDefault(task.getId(), List.of()).stream()
                        .filter(e -> e.level() == ProcessNodeExecutionLogLevel.Error)
                        .reduce((a, b) -> b).filter(e -> !relevant.contains(e)).ifPresent(relevant::add);
            }
            relevant.sort(Comparator.comparing(Event::timestamp).thenComparing(Event::id));
            history.add(new Step(i + 1, task.getId(), task.getPreviousProcessInstanceTaskId(), task.getRestartForTaskId(),
                    task.getPreviousProcessNodePortKey(), task.getProcessVersion(), task.getProcessNodeId(),
                    node == null ? "" : node.getDataKey(), taskName(source, task), task.getStatus(), filter.text(task.getStatusOverride()),
                    task.getStarted(), task.getFinished(), task.getDeadline(), task.getAssignedUserId(),
                    task.getAssignedCustomerIdentityId(), filter.summary(task.getExecutionSummaryMarkdown()), relevant));
            if (request.scope() != ExportScope.Pdf) {
                data.put(task.getId(), new Data(filter.projectProcessData(task.getProcessData()), filter.projectNodeData(task.getNodeData())));
            }
        }
        var process = processes.findById(instance.getProcessId()).orElseThrow(ResponseException::notFound);
        var info = new Instance(instance.getId(), filter.text(instance.getCaseNumber()), filter.text(process.getInternalTitle()), instance.getProcessId(),
                instance.getInitialProcessVersion(), instance.getStatus(), filter.text(instance.getStatusOverride()),
                instance.getAssignedFileNumbers() == null ? List.of() : instance.getAssignedFileNumbers().stream().map(filter::text).toList(),
                instance.getAssignedUserId(),
                instance.getStarted(), instance.getFinished(), instance.getDeadline(), instance.getCreatedForTestClaimId() != null,
                now, request.scope(), excerpt, request.attachmentKeys() != null);
        var files = new ArrayList<StoredFile>();
        var snapshot = new ExportSnapshot(info, history, excerpt ? List.of() : events, data,
                request.scope() == ExportScope.Pdf ? List.of() : directory(instance.getId(), source, request, files));
        return new Prepared(snapshot, List.copyOf(files));
    }

    private int index(List<ProcessInstanceTaskEntity> visible, long id) throws ResponseException {
        for (int i = 0; i < visible.size(); i++) if (visible.get(i).getId() == id) return i;
        throw ResponseException.badRequest("Eine ausgewählte Aufgabe ist im Vorgangsverlauf nicht verfügbar. Prüfen Sie die Auswahl.");
    }

    @Nonnull
    private List<Event> events(long instanceId, @Nullable Long currentTask, @Nonnull ExportData filter, boolean pdfOnly) throws ResponseException {
        var result = new ArrayList<Event>();
        var page = PageRequest.of(0, 100, Sort.by("timestamp"));
        while (true) {
            var batch = eventLog.getEventLog(instanceId, null, true, null, false, null, null, null, null, page).events();
            for (var e : batch) {
                if (currentTask != null && currentTask.equals(e.processInstanceTaskId())) continue;
                var notice = ProcessHistoryExecutionNotices.isNotice(e.details());
                var manual = e.triggeringUserId() != null && e.audit() && Boolean.TRUE.equals(e.details().get(ProcessHistoryInterventions.DETAILS_KEY));
                if (pdfOnly && !manual && !e.historyRelevant() && e.level() != ProcessNodeExecutionLogLevel.Error) continue;
                result.add(new Event(e.id(), e.processInstanceTaskId(), e.restartForTaskId(), e.timestamp(), e.level(),
                        e.technical(), e.audit(), e.historyRelevant(), manual,
                        notice, filter.text(e.title()),
                        !e.technical() || manual || notice || e.historyRelevant() ? filter.text(e.message()) : null,
                        e.triggeringUserId(), e.triggeringUserName(), e.representedUserId(), e.representedUserName(),
                        e.concernedUserId(), e.concernedIdentityId()));
            }
            if (!batch.hasNext()) return result;
            page = page.next();
        }
    }

    @Nonnull
    private List<Attachment> directory(long instanceId, @Nonnull Source source, @Nonnull ExportRequest request,
                                       @Nonnull List<StoredFile> files) throws ResponseException {
        var byId = sets.findAllByProcessInstanceId(instanceId).stream()
                .collect(Collectors.toMap(ProcessInstanceAttachmentSetEntity::getId, Function.identity()));
        var selected = request.attachmentKeys();
        var filter = source.filter();
        var directory = new ArrayList<Attachment>();
        for (var file : source.attachments()) {
            var set = byId.get(file.getAttachmentSetId());
            var exclusion = source.previousPackages().contains(file.getKey()) ? AttachmentExclusion.PREVIOUS_EXPORT
                    : request.scope() == ExportScope.History ? AttachmentExclusion.HISTORY_ONLY
                    : selected != null && !selected.contains(file.getKey()) ? AttachmentExclusion.NOT_SELECTED : null;
            var original = filter.text(file.getOriginalFileName());
            var path = exclusion == null ? "attachments/files/" + file.getKey() + "/" + ExportScope.safeName(original) : null;
            var fileName = filter.text(file.getFileName());
            if (path != null) {
                files.add(new StoredFile(file.getStorageProviderId(), file.getStoragePathFromRoot(), path, fileName));
            }
            directory.add(new Attachment(file.getKey(), fileName, original, file.getProcessInstanceTaskId(),
                    file.getAttachmentSetId(), set == null ? null : filter.text(set.getName()), set == null ? null : set.getDataKey(),
                    filter.text(file.getGroup()), file.getPosition(), path, exclusion));
        }
        if (selected != null && files.size() != selected.size()) {
            throw ResponseException.badRequest("Eine ausgewählte Anlage ist nicht verfügbar. Prüfen Sie die Auswahl.");
        }
        return directory;
    }
}
