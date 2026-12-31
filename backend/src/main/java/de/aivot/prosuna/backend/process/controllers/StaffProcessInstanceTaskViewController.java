package de.aivot.prosuna.backend.process.controllers;

import de.aivot.prosuna.backend.javascript.exceptions.ScriptChangeRejectedException;
import de.aivot.prosuna.backend.process.services.ProcessTaskExecutionService;
import de.aivot.prosuna.backend.core.services.JsonMapperFactory;
import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.ComputedElementState;
import de.aivot.prosuna.backend.elements.models.ComputedElementStates;
import de.aivot.prosuna.backend.elements.models.DerivedRuntimeElementData;
import de.aivot.prosuna.backend.elements.models.ElementDerivationOptions;
import de.aivot.prosuna.backend.elements.models.ElementDerivationRequest;
import de.aivot.prosuna.backend.elements.models.elements.BaseElement;
import de.aivot.prosuna.backend.elements.models.elements.LayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.form.content.LinkButtonContentElement;
import de.aivot.prosuna.backend.elements.services.AuthoredInputValueService;
import de.aivot.prosuna.backend.elements.services.ElementDerivationService;
import de.aivot.prosuna.backend.elements.utils.ElementReferenceUtils;
import de.aivot.prosuna.backend.elements.utils.ElementStreamUtils;
import de.aivot.prosuna.backend.identity.controllers.IdentityController;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.lib.models.LockVersioned;
import de.aivot.prosuna.backend.openApi.OpenApiConstants;
import de.aivot.prosuna.backend.openApi.OpenApiConfiguration;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceEntity;
import de.aivot.prosuna.backend.process.enums.ProcessInstanceStatus;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceTaskEntity;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionException;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionTaskInvalidated;
import de.aivot.prosuna.backend.process.exceptions.ManualAssignmentRecipientUnavailableException;
import de.aivot.prosuna.backend.process.models.ProcessExecutionData;
import de.aivot.prosuna.backend.process.models.ProcessNodeDefinition;
import de.aivot.prosuna.backend.process.models.ProcessNodeStaffView;
import de.aivot.prosuna.backend.process.models.TaskViewEvent;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResult;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultExternalCall;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskCompleted;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionContextUIStaff;
import de.aivot.prosuna.backend.process.services.*;
import de.aivot.prosuna.backend.process.workers.ProcessNodeExecutionResultHandler;
import de.aivot.prosuna.backend.process.workers.ProcessWorker;
import de.aivot.prosuna.backend.user.entities.UserEntity;
import de.aivot.prosuna.backend.user.services.UserService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.core.JacksonException;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static de.aivot.prosuna.backend.process.permissions.ProcessInstancePermissionProvider.PROCESS_INSTANCE_EDIT_TASK;

@RestController
@RequestMapping("/api/processes/{procId}/tasks/{taskId}/")
@SecurityRequirement(name = OpenApiConfiguration.Security)
@Tag(
        name = OpenApiConstants.Tags.ProcessesDefinitionsName,
        description = "Operations for managing process instance tasks."
)
public class StaffProcessInstanceTaskViewController {
    private final ProcessTaskExecutionService execution;
    private final ProcessInstanceService processInstanceService;
    private final ProcessInstanceTaskService processInstanceTaskService;
    private final ProcessNodeDefinitionService processNodeProviderService;
    private final ProcessNodeService processDefinitionNodeService;
    private final ProcessNodeExecutionResultHandler processNodeExecutionResultHandler;
    private final UserService userService;
    private final ProcessNodeExecutionLoggerFactory processNodeExecutionLoggerFactory;
    private final ElementDerivationService elementDerivationService;
    private final FileUploadMultipartInputService fileUploadMultipartInputService;
    private final ProcessDataService processDataService;
    private final ProcessWorker processWorker;

    public StaffProcessInstanceTaskViewController(ProcessInstanceService processInstanceService,
                                                  ProcessInstanceTaskService processInstanceTaskService,
                                                  ProcessNodeDefinitionService processNodeProviderService,
                                                  ProcessNodeService processDefinitionNodeService,
                                                  ProcessNodeExecutionResultHandler processNodeExecutionResultHandler,
                                                  UserService userService,
                                                  ProcessNodeExecutionLoggerFactory processNodeExecutionLoggerFactory,
                                                  ElementDerivationService elementDerivationService,
                                                  FileUploadMultipartInputService fileUploadMultipartInputService, ProcessDataService processDataService,
                                                  ProcessTaskExecutionService execution,
                                                  ProcessWorker processWorker) {
        this.execution = execution;
        this.processInstanceService = processInstanceService;
        this.processInstanceTaskService = processInstanceTaskService;
        this.processNodeProviderService = processNodeProviderService;
        this.processDefinitionNodeService = processDefinitionNodeService;
        this.processNodeExecutionResultHandler = processNodeExecutionResultHandler;
        this.userService = userService;
        this.processNodeExecutionLoggerFactory = processNodeExecutionLoggerFactory;
        this.elementDerivationService = elementDerivationService;
        this.fileUploadMultipartInputService = fileUploadMultipartInputService;
        this.processDataService = processDataService;
        this.processWorker = processWorker;
    }

    @GetMapping("")
    @Operation(
            summary = "Retrieve Process Instance Task View Layout",
            description = "Retrieves the view layout for a specific task within a process instance. " +
                    "Requires `" + PROCESS_INSTANCE_EDIT_TASK + "` for the task's instance. " +
                    "The task must belong to the requested instance and be open for staff editing."
    )
    public <NodeConfig> TaskViewResponse retrieve(
            @Nonnull @AuthenticationPrincipal Jwt jwt,
            @Nonnull @PathVariable Long procId,
            @Nonnull @PathVariable Long taskId
    ) throws ResponseException {
        var user = userService
                .fromJWT(jwt)
                .orElseThrow(ResponseException::unauthorized);

        TaskViewData<NodeConfig>  taskViewData = fetchTaskViewData(
                jwt,
                procId,
                taskId
        );

        var logger = processNodeExecutionLoggerFactory
                .createForStaffTask(taskViewData.instance().getId(), taskViewData.task(), user.getId());

        var context = new ProcessNodeExecutionContextUIStaff<NodeConfig>(
                logger,
                taskViewData.node(),
                taskViewData.instance(),
                taskViewData.task(),
                null,
                user,
                taskViewData.nodeConfig(),
                taskViewData.processExecutionData()
        );

        var staffView = taskViewData
                .provider
                .getStaffTaskView(context);
        var layout = staffView.layout();

        if (layout instanceof BaseElement rootElement) {
            ElementReferenceUtils.recalculateReferencedIds(rootElement);
        }

        return new TaskViewResponse(
                layout,
                staffView.data(),
                staffView.events(),
                findRemovableAttachmentKeys(staffView, taskViewData, context)
        );
    }

    @PutMapping("")
    @Operation(
            summary = "Save task inputs or execute a task event",
            description = "Saves draft inputs or executes a staff task event. Requires `" + PROCESS_INSTANCE_EDIT_TASK +
                    "` for the task's instance. The task must belong to the requested instance and be open for staff editing. " +
                    "An event can call an external service, e.g. to create a payment, and then waits for its answer, which can take " +
                    "several minutes. If the task ends meanwhile, e.g. because the instance was terminated, the result is not used " +
                    "and the response is 409."
    )
    public <NodeConfig> TaskViewResponse update(
            @Nonnull @AuthenticationPrincipal Jwt jwt,
            @Nonnull @PathVariable Long procId,
            @Nonnull @PathVariable Long taskId,
            @RequestParam(value = "inputs", required = true) String rawInputs,
            @RequestParam(value = "files", required = false) MultipartFile[] files,
            @RequestParam(value = "fileUris", required = false) List<String> fileUris,
            @Nullable @RequestParam(value = "event", required = false) String rawEvent,
            @Nullable @RequestHeader(name = IdentityController.IDENTITY_COOKIE_NAME, required = false) String identitySessionId
    ) throws ResponseException {
        var user = userService.fromJWT(jwt).orElseThrow(ResponseException::unauthorized);
        var afterRollback = new AtomicReference<Runnable>();
        var afterCommit = new AtomicReference<ProcessTaskExecutionService.Operation<Void>>();
        TaskViewResponse response;
        try {
            response = execution.execute(procId, taskId,
                    () -> processInstanceTaskService.authorizeStaffMutation(user.getId(), procId, taskId),
                    () -> updateLocked(jwt, procId, taskId, rawInputs, files, fileUris, rawEvent, identitySessionId, afterRollback, afterCommit));
        } catch (ResponseException exception) {
            // Record the failure after rollback so its history and any task status change can commit.
            var recordFailure = afterRollback.get();
            if (recordFailure != null) recordFailure.run();
            throw exception;
        }
        // Waits for the external service without a database connection or the lock on the instance.
        var externalCall = afterCommit.get();
        if (externalCall != null) externalCall.run();
        return response;
    }

    @Nonnull
    private <NodeConfig> TaskViewResponse updateLocked(@Nonnull Jwt jwt, @Nonnull Long procId, @Nonnull Long taskId, @Nonnull String rawInputs,
                                                       @Nullable MultipartFile[] files, @Nullable List<String> fileUris, @Nullable String rawEvent,
                                                       @Nullable String identitySessionId,
                                                       @Nonnull AtomicReference<Runnable> afterRollback,
                                                       @Nonnull AtomicReference<ProcessTaskExecutionService.Operation<Void>> afterCommit) throws ResponseException {
        var user = userService
                .fromJWT(jwt)
                .orElseThrow(ResponseException::unauthorized);

        TaskViewData<NodeConfig> taskViewData = fetchTaskViewData(
                jwt,
                procId,
                taskId
        );

        // The history names the staff member; the identity session ID of the browser is a secret and is not logged.
        var logger = processNodeExecutionLoggerFactory
                .createForStaffTask(taskViewData.instance().getId(), taskViewData.task(), user.getId());

        var context = new ProcessNodeExecutionContextUIStaff<NodeConfig>(
                logger,
                taskViewData.node(),
                taskViewData.instance(),
                taskViewData.task(),
                null,
                user,
                taskViewData.nodeConfig(),
                taskViewData.processExecutionData()
        );

        ProcessInstanceTaskEntity previousTask;
        if (taskViewData.task.getPreviousProcessNodeId() != null) {
            previousTask = processInstanceTaskService
                    .retrieveLatestForInstanceIdAndNodeId(
                            taskViewData.instance.getId(),
                            taskViewData.task.getPreviousProcessNodeId()
                    )
                    .orElse(null);
        } else {
            previousTask = null;
        }

        var staffView = taskViewData
                .provider
                .getStaffTaskView(context);
        var layout = staffView.layout();
        if (!(layout instanceof BaseElement rootLayout)) {
            throw ResponseException.internalServerError("Die Aufgabenansicht muss ein Basis-Element sein.");
        }

        var inputs = parseInputs(rawInputs);
        var sentInputs = inputs.clone();
        var cleanEvent = resolveValidStaffEvent(rootLayout, staffView.events(), rawEvent);
        if (rawEvent != null && cleanEvent == null) {
            throw taskViewData.provider.unavailableStaffTaskEvent(rawEvent, inputs);
        }
        // A page that was opened before an update still sends the random row IDs of the earlier version.
        var unmatchedLists = staffView.prefilledValues() == null ? List.<AuthoredInputValueService.UnmatchedList>of()
                : AuthoredInputValueService.adoptPrefilledRowIds(rootLayout, inputs, staffView.prefilledValues());
        if (!unmatchedLists.isEmpty()) {
            if (cleanEvent == null) {
                // The draft would lose the changes to these lists while the page still shows them as saved.
                throw ResponseException.conflictWithDetails(
                        "Die Datensätze einer Liste konnten nicht zugeordnet werden. Ihre letzten Eingaben wurden deshalb nicht zwischengespeichert. "
                                + "Laden Sie die Seite neu und nehmen Sie die Änderungen erneut vor.",
                        LockVersioned.CONFLICT_DETAILS);
            }
            // The page finds the errors in rows by the IDs that it sent.
            var submittedElementData = deriveStaffInputs(taskViewData, context, staffView, parseInputs(rawInputs), new ElementDerivationOptions());
            unmatchedLists.forEach(list -> putUnmatchedListError(submittedElementData.getElementStates(), list));
            throw ResponseException.badRequest(submittedElementData);
        }
        // Derive before storing the uploaded files, so only upload fields whose value the derivation takes store theirs.
        // Auto-saves keep incomplete drafts, so only events are validated.
        var derivationOptions = new ElementDerivationOptions();
        var derivedElementData = deriveStaffInputs(taskViewData, context, staffView, inputs, derivationOptions);

        if (cleanEvent != null) {
            try {
                taskViewData.provider.validateStaffTaskViewEvent(context, inputs, derivedElementData, cleanEvent);
            } catch (ResponseException e) {
                throw e.withReplacedInputs(sentInputs, inputs);
            }
        }

        fileUploadMultipartInputService.validateFiles(files);
        inputs = fileUploadMultipartInputService.normalizeInputs(
                rootLayout,
                inputs,
                derivedElementData.getElementStates(),
                files,
                fileUris,
                taskViewData.instance().getId(),
                taskViewData.task().getId(),
                user.getId(),
                taskViewData.provider.retiresReplacedFiles() ? derivationOptions.getTrustedAuthoredValues() : null
        ).inputs();

        if (cleanEvent != null) {
            // The stored files can have other names, and other fields can depend on them.
            derivedElementData = deriveStaffInputs(taskViewData, context, staffView, inputs, new ElementDerivationOptions());
            FileUploadMultipartInputService.requireStoredFiles(derivedElementData);
            taskViewData.provider.validateStaffTaskViewEvent(context, inputs, derivedElementData, cleanEvent);
        }

        Optional<ProcessNodeExecutionResult> res;
        try {
            if (cleanEvent == null) {
                res = taskViewData
                        .provider
                        .onAutoSaveFromStaffTaskView(context, inputs);
            } else {
                res = taskViewData
                        .provider
                        .onEventFromStaffTaskView(context, inputs, cleanEvent);
            }
        } catch (ProcessNodeExecutionExceptionTaskInvalidated e) {
            afterRollback.set(() -> execution.failInvalidatedTask(taskViewData.task(), logger, e));
            throw ResponseException.conflict(e.getMessage());
        } catch (ResponseException e) {
            throw e;
        } catch (Exception e) {
            afterRollback.set(() -> logger.logException(e));
            throw ResponseException.internalServerError(e);
        }

        if (cleanEvent != null && res.orElse(null) instanceof ProcessNodeExecutionResultTaskCompleted completed && !taskViewData.provider.retiresReplacedFiles()) {
            fileUploadMultipartInputService.settleUploads(rootLayout, inputs, derivedElementData, completed,
                    taskViewData.instance().getId(), taskViewData.task().getId());
        }

        if(res.isPresent()) {
            var previousStatus = taskViewData.task().getStatus();
            try {
                processNodeExecutionResultHandler
                        .handleResult(
                                logger,
                                user,
                                taskViewData.provider,
                                context.getConfigurationOfExecutingNode(),
                                taskViewData.node,
                                taskViewData.instance,
                                taskViewData.task,
                                previousTask,
                                res.get()
                        );
            } catch (ProcessNodeExecutionException e) {
                afterRollback.set(() -> logger.logException(e));
                if (e.getCause() instanceof ManualAssignmentRecipientUnavailableException unavailable) {
                    throw unavailable;
                }
                throw ResponseException.internalServerError(e);
            }
            if (res.get() instanceof ProcessNodeExecutionResultExternalCall externalCall) {
                afterCommit.set(processWorker.prepareStaffCall(taskViewData.provider(), context, previousStatus, externalCall.getCall()));
            }
        }

        var updatedView = taskViewData
                .provider
                .getStaffTaskView(context);

        // The task view replaces its layout with this one, so dependencies must resolve as for the initially loaded layout.
        if (updatedView.layout() instanceof BaseElement updatedRootElement) {
            ElementReferenceUtils.recalculateReferencedIds(updatedRootElement);
        }

        return new TaskViewResponse(
                updatedView.layout(),
                updatedView.data(),
                updatedView.events(),
                findRemovableAttachmentKeys(updatedView, taskViewData, context)
        );
    }

    @Nonnull
    private <NodeConfig> List<UUID> findRemovableAttachmentKeys(@Nonnull ProcessNodeStaffView view,
                                                                @Nonnull TaskViewData<NodeConfig> taskViewData,
                                                                @Nonnull ProcessNodeExecutionContextUIStaff<NodeConfig> context) throws ResponseException {
        if (!(view.layout() instanceof BaseElement rootLayout)) {
            return List.of();
        }

        var layout = ElementStreamUtils.hasDynamicStructure(rootLayout)
                ? ElementStreamUtils.collectRuntimeInputs(rootLayout, deriveStaffInputs(
                        taskViewData, context, view, view.data(), new ElementDerivationOptions()).getElementStates())
                : rootLayout;
        var attachmentKeys = new LinkedHashSet<>(fileUploadMultipartInputService.findRemovableAttachmentKeys(
                layout, taskViewData.instance().getId(), taskViewData.task().getId()));
        if (taskViewData.provider().retiresReplacedFiles()) {
            // The task keeps the files that its fields replace, so these may also remove files of earlier tasks.
            attachmentKeys.addAll(fileUploadMultipartInputService.findReferencedAttachmentKeys(
                    layout, view.data(), upload -> !Boolean.TRUE.equals(upload.getDisabled())));
        }
        return List.copyOf(attachmentKeys);
    }

    @Nonnull
    private <NodeConfig> DerivedRuntimeElementData deriveStaffInputs(@Nonnull TaskViewData<NodeConfig> taskViewData,
                                                                     @Nonnull ProcessNodeExecutionContextUIStaff<NodeConfig> context,
                                                                     @Nonnull ProcessNodeStaffView view,
                                                                     @Nonnull AuthoredElementValues inputs,
                                                                     @Nonnull ElementDerivationOptions options) throws ResponseException {
        options.setPrefilledValues(view.prefilledValues());
        taskViewData.provider().prepareStaffTaskViewDerivation(context, inputs, options);
        return elementDerivationService.derive(
                new ElementDerivationRequest((BaseElement) view.layout(), inputs, options, taskViewData.processExecutionData())
        );
    }

    @Nonnull
    private static AuthoredElementValues parseInputs(@Nonnull String rawInputs) throws ResponseException {
        try {
            return JsonMapperFactory
                    .getInstance()
                    .readValue(rawInputs, AuthoredElementValues.class);
        } catch (JacksonException e) {
            throw ResponseException.badRequest("Ungültige Eingabedaten.", e);
        }
    }

    private static void putUnmatchedListError(@Nonnull ComputedElementStates rootStates,
                                              @Nonnull AuthoredInputValueService.UnmatchedList list) {
        var states = rootStates;
        var listId = list.listId();
        for (var row : list.surroundingRows()) {
            var surroundingList = states.get(row.listId());
            // A list that is not visible has no rows, so its page shows no errors in them.
            if (surroundingList == null || surroundingList.getSubStates() == null || surroundingList.getSubStates().size() <= row.index()) {
                listId = row.listId();
                break;
            }
            states = surroundingList.getSubStates().get(row.index()).getStates();
        }
        states.computeIfAbsent(listId, ignored -> new ComputedElementState())
                .setError("Die Datensätze konnten nicht zugeordnet werden. Laden Sie die Seite neu und nehmen Sie Ihre Änderungen an dieser Liste erneut vor.");
    }

    @Nullable
    private String resolveValidStaffEvent(@Nonnull BaseElement layout,
                                          @Nonnull List<TaskViewEvent> events,
                                          @Nullable String rawEvent) {
        if (rawEvent == null) {
            return null;
        }

        var validEvents = new LinkedHashSet<String>();
        events.stream()
                .map(TaskViewEvent::event)
                .forEach(validEvents::add);
        addInlineStaffEvents(layout, validEvents);

        return validEvents.contains(rawEvent) ? rawEvent : null;
    }

    private void addInlineStaffEvents(@Nonnull BaseElement layout, @Nonnull Set<String> validEvents) {
        ElementStreamUtils.applyAction(layout, element -> {
            if (!(element instanceof LinkButtonContentElement linkButton)) {
                return;
            }

            var staffTaskEvent = linkButton.getStaffTaskEvent();
            if (!hasValue(linkButton.getHref()) && hasValue(staffTaskEvent)) {
                validEvents.add(staffTaskEvent.trim());
            }
        });
    }

    private boolean hasValue(@Nullable String value) {
        return value != null && !value.isBlank();
    }

    @PostMapping("derive/")
    @Operation(
            summary = "Derive and validate staff task inputs",
            description = "Derives and validates inputs for a staff task view. Requires `" + PROCESS_INSTANCE_EDIT_TASK +
                    "` for the task's instance. The task must belong to the requested instance and be open for staff editing."
    )
    public <NodeConfig> DerivedRuntimeElementData derive(
            @Nonnull @AuthenticationPrincipal Jwt jwt,
            @Nonnull @PathVariable Long procId,
            @Nonnull @PathVariable Long taskId,
            @Nonnull @RequestBody AuthoredElementValues authoredElementValues,
            @Nullable @RequestParam(value = "skipErrorsFor", required = false) List<String> skipErrorsFor
    ) throws ResponseException {
        TaskViewData<NodeConfig> taskViewData = fetchTaskViewData(
                jwt,
                procId,
                taskId
        );

        var logger = processNodeExecutionLoggerFactory
                .createForStaffTask(taskViewData.instance().getId(), taskViewData.task(), taskViewData.user.getId());

        var context = new ProcessNodeExecutionContextUIStaff<NodeConfig>(
                logger,
                taskViewData.node(),
                taskViewData.instance(),
                taskViewData.task(),
                null,
                taskViewData.user,
                taskViewData.nodeConfig(),
                taskViewData.processExecutionData()
        );

        var staffTaskView = taskViewData
                .provider
                .getStaffTaskView(context);

        var derivationOptions = new ElementDerivationOptions()
                .setSkipErrorsForElementIds(skipErrorsFor);
        var sentInputs = authoredElementValues.clone();
        return deriveStaffInputs(taskViewData, context, staffTaskView, authoredElementValues, derivationOptions)
                .setReplacedInputs(sentInputs, authoredElementValues);
    }

    private <NodeConfig> TaskViewData<NodeConfig> fetchTaskViewData(
            @Nonnull Jwt jwt,
            @Nonnull Long procId,
            @Nonnull Long taskId
    ) throws ResponseException {
        var user = userService
                .fromJWT(jwt)
                .orElseThrow(ResponseException::unauthorized);

        var task = processInstanceTaskService
                .retrieveForStaffView(user.getId(), procId, taskId);

        var instance = processInstanceService
                .retrieve(task.getProcessInstanceId())
                .orElseThrow(ResponseException::notFound);

        if (instance.getStatus() == ProcessInstanceStatus.Locked || instance.getStatus() == ProcessInstanceStatus.Aborted) {
            throw ResponseException.conflict("Der Vorgang ist gesperrt oder wurde manuell beendet.");
        }

        var node = processDefinitionNodeService
                .retrieve(task.getProcessNodeId())
                .orElseThrow(ResponseException::notFound);

        var provider = (ProcessNodeDefinition<NodeConfig>) processNodeProviderService
                .getProcessNodeDefinition(node.getProcessNodeDefinitionKey(), node.getProcessNodeDefinitionVersion())
                .orElseThrow(ResponseException::notFound);

        var processExecutionData = processDataService.foldProcessInstanceData(
                instance,
                task.getPreviousProcessNodeId(),
                task
        );
        var cfgRes = processDefinitionNodeService.deriveRuntimeConfiguration(
                node,
                provider,
                null,
                false, // Task views consume runtime values and must enforce the same validation as the worker.
                processExecutionData, task
        );
        if (cfgRes.derivedRuntimeElementData().hasAnyError()) {
            // Other errors can contain process data or internals.
            var reason = cfgRes.derivedRuntimeElementData().hasError(ScriptChangeRejectedException.MESSAGE)
                    ? " " + ScriptChangeRejectedException.MESSAGE : "";
            throw ResponseException.internalServerError("Die dynamische Konfiguration des Prozesselements konnte nicht aufgelöst werden." + reason);
        }

        return new TaskViewData<>(
                user,
                instance,
                task,
                node,
                provider,
                processExecutionData,
                cfgRes.configuration()
        );
    }

    private record TaskViewData<NodeConfig>(
            @Nonnull
            UserEntity user,
            @Nonnull
            ProcessInstanceEntity instance,
            @Nonnull
            ProcessInstanceTaskEntity task,
            @Nonnull
            ProcessNodeEntity node,
            @Nonnull
            ProcessNodeDefinition<NodeConfig> provider,
            @Nonnull
            ProcessExecutionData processExecutionData,
            @Nonnull
            NodeConfig nodeConfig
    ) {

    }

    public record TaskViewResponse(
            @Nonnull
            LayoutElement<?> layout,
            @Nonnull
            AuthoredElementValues data,
            @Nonnull
            List<TaskViewEvent> events,
            // The task's own stored uploads, which its upload fields may remove. Other attachments stay protected.
            @Nonnull
            List<UUID> removableAttachmentKeys
    ) {

    }
}
