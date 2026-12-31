package de.aivot.prosuna.backend.process.models;

import com.fasterxml.jackson.annotation.JsonIgnore;
import de.aivot.prosuna.backend.core.services.ExternalRequestGuard;
import de.aivot.prosuna.backend.core.services.JsonMapperFactory;
import de.aivot.prosuna.backend.elements.dtos.ElementDerivationResponse;
import de.aivot.prosuna.backend.elements.enums.AssignmentPurpose;
import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.DerivedRuntimeElementData;
import de.aivot.prosuna.backend.elements.models.ElementDerivationOptions;
import de.aivot.prosuna.backend.elements.models.elements.LayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.AssignmentContextInputElementValue;
import de.aivot.prosuna.backend.elements.models.elements.layout.ConfigLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.GroupLayoutElement;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.plugin.enums.PluginComponentType;
import de.aivot.prosuna.backend.plugin.models.PluginComponent;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.process.enums.ProcessNodeExecutionType;
import de.aivot.prosuna.backend.process.enums.ProcessNodeType;
import de.aivot.prosuna.backend.process.enums.ProcessTaskStatus;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionException;
import de.aivot.prosuna.backend.process.models.executionResult.*;
import de.aivot.prosuna.backend.process.models.processContext.*;
import de.aivot.prosuna.backend.user.entities.UserEntity;
import de.aivot.prosuna.backend.utils.StringUtils;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.springframework.core.io.Resource;

import java.io.IOException;
import java.util.*;

/**
 * Contract for process node definitions that provide configuration, UI and execution behavior for process tasks.
 */
public interface ProcessNodeDefinition<NodeConfig> extends PluginComponent {
    /**
     * Reserved runtime data key used to persist saved staff task view inputs. Because staff and customer tasks may write to the same runtime data, they need to use different keys
     * to persist their data to avoid conflicts.
     */
    String STAFF_TASK_VIEW_DATA_RUNTIME_KEY = "staffTaskViewData";
    /**
     * Reserved runtime data key used to persist saved customer task view inputs. Because staff and customer tasks may write to the same runtime data, they need to use different
     * keys to persist their data to avoid conflicts.
     */
    String CUSTOMER_TASK_VIEW_DATA_RUNTIME_KEY = "customerTaskViewData";

    @Nonnull
    @Override
    default PluginComponentType getComponentType() {
        return PluginComponentType.ProcessNodeDefinition;
    }

    /**
     * Get the type of the process node. This type specifies the behavior of the node in the process execution and if and how other nodes can be connected to it.
     *
     * @return The type of the process node.
     */
    @Nonnull
    ProcessNodeType getType();

    /**
     * Whether {@link #init} runs without a database transaction and without the lock on the process instance. Use this
     * for elements that wait for external services; the default runs init in the transaction that stores its result.
     *
     * <p>While such an element runs, its task has the status {@link ProcessTaskStatus#Executing} and staff can lock or
     * terminate the instance. The element therefore must
     * <ul>
     *     <li>run without staff until its result, which completes the task with a
     *     {@link ProcessNodeExecutionResultTaskCompleted}, assigns it with a
     *     {@link ProcessNodeExecutionResultTaskAssigned} or waits for a payment with a
     *     {@link ProcessNodeExecutionResultPaymentRequested}. Steps that staff trigger afterwards run in a transaction,
     *     unless the event returns a {@link ProcessNodeExecutionResultExternalCall},</li>
     *     <li>limit the duration of its external calls, including the time a client spends on repetitions,</li>
     *     <li>leave the process data of its result empty. The platform continues from the stored data of the previous
     *     task and applies the output mappings, because the data passed to the element may be outdated by then. Only the
     *     first task has no earlier data, so a trigger can return the first process data,</li>
     *     <li>leave the communication request of its result empty, except for the message of a payment request. Its
     *     failed delivery must fail the task, and a repeated attempt to store the result does not send it again,</li>
     *     <li>store a reference that must survive an interrupted call, e.g. the key of a payment, with
     *     {@link ProcessNodeExecutionInitContext#recordRuntimeData} before the call,</li>
     *     <li>change the instance only through its result and attachments. Everything it stores itself is committed at
     *     once and remains if the execution fails. Only attachments and attachment sets with the ID of its task are
     *     deleted if its result is not used,</li>
     *     <li>start every external call with {@link ProcessNodeExecutionInitContext#startExternalCall}, or with
     *     {@link ProcessNodeExecutionInitContext#runExternalCall} if its client blocks until the answer arrives.
     *     Requests that only prepare it, e.g. to convert an attachment, go through {@link ExternalRequestGuard#send}
     *     instead.</li>
     * </ul>
     * Scripts in its configuration can only read data. An interrupted execution is never repeated automatically,
     * because its external effects are unknown.
     */
    default boolean runsOutsideTransaction() {
        return false;
    }

    /**
     * Get the fixed execution types of the process node. The returned array must not be empty or contain duplicate values. Implementations must return a new array so callers cannot
     * mutate the definition's execution types.
     *
     * @return The execution types of the process node.
     */
    @Nonnull
    ProcessNodeExecutionType[] getExecutionTypes();

    /**
     * Get the outgoing ports for the authored configuration. Return a deterministic, ordered list with unique,
     * stable keys; keys must not depend on labels, row positions or runtime values. Fields determining ports
     * must use literal-only inputs. Other deferred inputs and incomplete authoring values can be null.
     * The platform adds configured hard-deadline ports outside this method.
     *
     * @param configuration The configuration derived in authoring mode, including defaults.
     * @return The ports of the process node.
     */
    @Nonnull
    List<ProcessNodePort> getPorts(@Nonnull NodeConfig configuration) throws ResponseException;

    /**
     * Offer phase deadlines for the authored configuration, including incomplete values.
     * Keys must be stable and unique; fields determining this list must use literal-only inputs.
     * Return regular ports and deadline ports without a deadlineKey; the platform adds that metadata.
     */
    @Nonnull
    default List<ProcessNodeDeadlineDefinition> getDeadlines(@Nonnull NodeConfig configuration) {
        return List.of();
    }

    /**
     * Get the Personenkreis responsible for this node's staff task. Staff see its members first when reassigning
     * the task; it groups the options but never restricts them. Return empty if the node creates no staff task.
     *
     * @param configuration The resolved configuration when assigning a task, or the configuration derived without
     *                      process data for literal groups in the reassignment dialog. Dynamic groups use the task snapshot.
     */
    @Nonnull
    default Optional<AssignmentContextInputElementValue> getTaskAssignmentContext(@Nonnull NodeConfig configuration) {
        return Optional.empty();
    }

    /**
     * Get the permissions a person needs of their own to receive this node's staff task, both when the node assigns it
     * and when staff reassign it. Reading the instance and editing its tasks is always required, even if not listed.
     */
    @Nonnull
    @JsonIgnore
    default List<String> getTaskAssigneePermissions() {
        return AssignmentPurpose.StaffTask.requiredPermissions();
    }

    /**
     * Get the outputs of the process node. The outputs are data produced by this node that can be mapped in the node configuration. This list must be equivalent to the data stored
     * in the process node element data. Every output must provide a non-blank, standalone TypeScript type expression that describes its runtime value. Use {@code unknown} when a
     * more precise type cannot be guaranteed.
     *
     * @return The output fields of the process node.
     */
    @Nonnull
    default List<ProcessNodeOutput> getOutputs() {
        return List.of();
    }

    /**
     * Whether the output mappings also apply when a result only updates the task, for example with a saved draft.
     * Override this with {@code false} if the outputs are only final when the task completes, so that the process data
     * keep their previous values until then.
     */
    default boolean mapsOutputsOfUpdates() {
        return true;
    }

    /**
     * Get the configuration layout for nodes of this provider type. This is rendered in the process node editor. <br/> Make sure to display all configuration fields defined for
     * this node in the layout returned by this method, otherwise they won't be saved when editing a node of this type. If no layout is returned, only the default fields of a node
     * can be configured.
     *
     * @param context The configuration context.
     * @return The configuration layout.
     * @throws ResponseException If an error occurs while generating the layout.
     */
    @Nonnull
    default ConfigLayoutElement getConfigurationLayout(@Nonnull ProcessNodeDefinitionConfigurationLayoutContext context) throws ResponseException {
        var layout = new ConfigLayoutElement();
        layout.setId(getKey() + "-config");
        return layout;
    }

    /**
     * Get configuration values that should be present when a new node is created. Values supplied by the caller take precedence over these defaults, so copied, imported and
     * explicitly authored configuration remains unchanged.
     *
     * @return A fresh map containing the initial configuration values.
     */
    @Nonnull
    default AuthoredElementValues getInitialConfiguration() {
        return new AuthoredElementValues();
    }

    /**
     * Checks the submitted node configuration, including when saving an incomplete draft. The previous
     * configuration comes from the stored node before an update and is absent for new, imported, or replaced nodes.
     */
    default void requireConfigurationForSave(@Nonnull ProcessNodeEntity node,
                                             @Nullable AuthoredElementValues previousConfiguration) throws ResponseException {
    }

    /**
     * Checks permissions for saving authored values. Existing values come from the same stored element and
     * provider version. Creation, import and provider replacement have no existing values.
     */
    default void requireConfigurationWritePermission(@Nonnull UserEntity user,
                                                     @Nonnull AuthoredElementValues configuration,
                                                     @Nullable AuthoredElementValues existingConfiguration) throws ResponseException {
    }

    /**
     * Loads a configuration layout from a JSON resource.
     *
     * <p>This helper is intended for process nodes that keep their editor layout in a static resource instead of
     * building it programmatically. The resource content must be a JSON representation of a {@link ConfigLayoutElement}.
     * I/O and JSON conversion failures are wrapped in a {@link ResponseException} with an internal-server-error
     * response.</p>
     *
     * @param configResource The resource containing the serialized configuration layout.
     * @return The deserialized configuration layout.
     * @throws ResponseException If the resource cannot be read or converted to a configuration layout.
     */
    default ConfigLayoutElement loadConfigLayoutFromResource(@Nonnull Resource configResource) throws ResponseException {
        try {
            return JsonMapperFactory
                    .getInstance()
                    .readValue(configResource.getInputStream(), ConfigLayoutElement.class);
        } catch (IOException e) {
            throw ResponseException.internalServerError(
                    e,
                    "Die Konfiguration des Prozesselements konnte nicht geladen werden."
            );
        }
    }

    /**
     * Provide the content of the node's testing tab during an active test claim.
     * Start the layout with a paragraph that explains how to test the node.
     * Use fenced Markdown code blocks in rich-text elements for values that should have a copy action.
     *
     * @param context The testing context.
     * @return The testing layout, or null if not provided.
     * @throws ResponseException If an error occurs while generating the layout.
     */
    @Nullable
    default GroupLayoutElement getTestingLayout(@Nonnull ProcessNodeDefinitionTestingLayoutContext<NodeConfig> context) throws ResponseException {
        return null;
    }

    /**
     * Cleans the configuration data for export. Make sure to remove all system specific data from the configuration in this method, as the exported configuration can be imported
     * in a different system. This includes for example references to users, departments or teams.
     *
     * @param configuration The configuration data to be cleaned.
     * @return The cleaned configuration data.
     */
    @Nonnull
    default AuthoredElementValues cleanConfigurationForExport(@Nonnull AuthoredElementValues configuration) {
        return configuration;
    }

    /**
     * Prefills the configuration data on import. Use this to set default data, whenever a new node is created by import. This can be used to set default values for configuration
     * fields, which makes sure that the node is configured correctly after import.
     *
     * @param configuration The configuration data to be prefilled.
     * @return The prefilled configuration data.
     */
    @Nonnull
    default AuthoredElementValues prefillConfigurationOnImport(@Nonnull AuthoredElementValues configuration) {
        return configuration;
    }

    /**
     * Validates a configuration during authoring and after runtime derivation. Providers must explicitly guard
     * authoring-only checks with the context phase and skip checks on deferred values until they are resolved.
     * The default performs no node-specific validation.
     * <p>
     * Authoring errors mark the node as saved with errors and prevent publication. Runtime errors prevent execution
     * of the invalid configuration after dynamic values have been resolved and type-checked.
     *
     * @param context The configuration and derivation state to validate.
     * @return A map of configuration field keys to error messages, or {@code null} if the configuration is valid.
     * @throws ResponseException If validation cannot be completed.
     */
    @Nullable
    default Map<String, List<String>> validateConfiguration(
            @Nonnull ProcessNodeConfigurationValidationContext<NodeConfig> context
    ) throws ResponseException {
        return null;
    }

    /**
     * Calculate the list of all process node metadata this process node produces or passes on.
     *
     * @param processNodeEntity The current node.
     * @param configuration     The configuration of the current node.
     * @param previousMetadata  The set of all process node metadata this node produces or passes on.
     * @return The list of all process node keys this node passes onto the next node.
     */
    @Nonnull
    default ProcessNodeDefinitionMetadata getMetadata(@Nonnull ProcessNodeEntity processNodeEntity,
                                                      @Nonnull NodeConfig configuration,
                                                      @Nonnull ProcessNodeDefinitionMetadata previousMetadata) {
        return previousMetadata;
    }

    /**
     * Initialize a task by this node provider during process instance execution. The initialization should return a result to determine how to proceed from here.
     * <ul>
     *     <li>If a staff task should be assigned, return a {@link ProcessNodeExecutionResultTaskAssigned} result.</li>
     *     <li>If this task is completed and should move on, return a {@link ProcessNodeExecutionResultTaskCompleted} result.</li>
     *     <li>If this is a completion node, use the {@link ProcessNodeExecutionResultInstanceCompleted} to complete the whole process.</li>
     * </ul>
     *
     * @param context The initialization context.
     * @return The result of the node execution.
     * @throws ProcessNodeExecutionException If an error occurs during execution.
     */
    ProcessNodeExecutionResult init(@Nonnull ProcessNodeExecutionInitContext<NodeConfig> context) throws ProcessNodeExecutionException;

    /**
     * Generates the Markdown summary stored with a successfully completed task for the internal process history.
     * The context contains the configuration used for execution and the completed task data after output mappings.
     * Implementations must only produce text and must not mutate the context or perform execution side effects.
     * The stored text is not regenerated when the history is read or this definition changes.
     *
     * @param context The completed execution, including any identities added at completion.
     * @return Markdown to persist verbatim, or {@code null} or blank text to omit the summary.
     * @throws ResponseException If the summary cannot be generated. Summary failures are logged without failing completion.
     */
    @Nullable
    default String generateExecutionSummary(@Nonnull ProcessNodeExecutionSummaryContext<NodeConfig> context) throws ResponseException {
        return null;
    }

    /**
     * Resume a task by this node provider during process instance execution.
     * @param context The context to resume the task for.
     * @return The result of the node execution, or null if not applicable.
     * @throws ProcessNodeExecutionException If an error occurs during execution.
     */
    @Nullable
    default ProcessNodeExecutionResult resume(@Nonnull ProcessNodeExecutionInitContext<NodeConfig> context) throws ProcessNodeExecutionException {
        return null;
    }

    /**
     * Build the complete staff task view for nodes of this provider type. The returned data already contains an
     * automatically saved snapshot when one exists.
     *
     * @param context The context to build the view for.
     * @return The complete staff task view.
     * @throws ResponseException If an error occurs while generating the view.
     */
    @Nonnull
    default ProcessNodeStaffView getStaffTaskView(@Nonnull ProcessNodeExecutionContextUIStaff<NodeConfig> context) throws ResponseException {
        var layout = new GroupLayoutElement();
        layout.setId(getKey() + "-staff-task-view");
        return ProcessNodeStaffView.of(context, layout, List.of(), new AuthoredElementValues());
    }

    /**
     * Returns whether a task takes the files out of use that its task views replace. New files in a list row can then
     * join the attachment group of the row. If the replaced files stay in use, exports by group would mix both versions.
     * The upload fields that staff can edit may also remove files of earlier tasks.
     */
    default boolean retiresReplacedFiles() {
        return false;
    }

    /**
     * Prepares the options with which the inputs of the staff task view are derived, for example to lock fields
     * depending on other inputs. This applies while staff edit the view and when they trigger an event.
     *
     * @param context The context for the view.
     * @param inputs  The current inputs of the view. Values for elements that the form does not know yet can be added.
     * @param options The options to change.
     */
    default void prepareStaffTaskViewDerivation(@Nonnull ProcessNodeExecutionContextUIStaff<NodeConfig> context,
                                                @Nonnull AuthoredElementValues inputs,
                                                @Nonnull ElementDerivationOptions options) throws ResponseException {
    }

    /** A previously displayed action can become unavailable while a staff task is open. */
    @Nonnull
    default ResponseException unavailableStaffTaskEvent(@Nonnull String event, @Nonnull AuthoredElementValues inputs) {
        return ResponseException.badRequest("Ungültige Aktion: " + event);
    }

    /**
     * Checks the inputs of a staff task event before their files are stored, and again with the stored files before the
     * event is handled, because other inputs can depend on the names of the files. The default rejects every invalid
     * input. Override this only if some events must accept invalid inputs.
     *
     * @param context The context for the update.
     * @param update  The submitted task view data. At first its uploads are not stored yet.
     * @param derived The derived runtime element data for the submitted task view data.
     * @param event   The event that triggered the update.
     * @throws ResponseException If the event must not be handled with these inputs.
     */
    default void validateStaffTaskViewEvent(@Nonnull ProcessNodeExecutionContextUIStaff<NodeConfig> context,
                                            @Nonnull AuthoredElementValues update,
                                            @Nonnull DerivedRuntimeElementData derived,
                                            @Nonnull String event) throws ResponseException {
        if (derived.hasAnyError()) {
            throw ResponseException.badRequest(derived);
        }
    }

    /**
     * Handle an event that was triggered from the staff task view. If this returns an empty Optional, the task is considered not updated.
     *
     * @param context The context for the update.
     * @param update  The current task view data.
     * @param event   The event that triggered the update.
     * @return An Optional containing the result of the node execution, or empty if the task was not updated.
     * @throws ResponseException             If an error occurs during execution.
     * @throws ProcessNodeExecutionException If an error occurs during execution.
     */
    @Nonnull
    default Optional<ProcessNodeExecutionResult> onEventFromStaffTaskView(@Nonnull ProcessNodeExecutionContextUIStaff<NodeConfig> context,
                                                                          @Nonnull AuthoredElementValues update,
                                                                          @Nonnull String event) throws ResponseException, ProcessNodeExecutionException {
        return Optional.empty();
    }

    /**
     * Handle automatically saved data from the staff task view. If this returns an empty Optional, the task is considered not updated.
     *
     * @param context The context for the update.
     * @param update  The automatically saved task view data.
     * @return An Optional containing the result of the node execution, or empty if the task was not updated.
     * @throws ResponseException             If an error occurs during execution.
     * @throws ProcessNodeExecutionException If an error occurs during execution.
     */
    @Nonnull
    default Optional<ProcessNodeExecutionResult> onAutoSaveFromStaffTaskView(@Nonnull ProcessNodeExecutionContextUIStaff<NodeConfig> context,
                                                                             @Nonnull AuthoredElementValues update) throws ResponseException, ProcessNodeExecutionException {
        var rtd = new HashMap<>(context.getThisTask().getRuntimeData());
        rtd.put(STAFF_TASK_VIEW_DATA_RUNTIME_KEY, update);

        return new ProcessNodeExecutionResultTaskUpdated()
                .setRuntimeData(rtd)
                .setNodeData(new LinkedHashMap<>(context.getThisTask().getNodeData()))
                .setProcessData(context.getThisTask().getProcessData())
                .asOptional();
    }

    /**
     * Build the complete customer task view for nodes of this provider type. Automatically saved values are merged
     * onto the initial data and saved {@code null} values override regenerated defaults.
     *
     * @param context The context to build the view for.
     * @return The complete customer task view.
     * @throws ResponseException If an error occurs while generating the view.
     */
    @Nonnull
    default ProcessNodeCustomerView getCustomerTaskView(@Nonnull ProcessNodeExecutionContextUICustomer<NodeConfig> context) throws ResponseException {
        var layout = new GroupLayoutElement();
        layout.setId(getKey() + "-customer-task-view");
        return ProcessNodeCustomerView.of(context, layout, List.of(), new AuthoredElementValues());
    }

    /**
     * Build the customer view shown after this task has been completed. Completed views are informational and must not
     * require another identity authentication or expose task events.
     *
     * @param context The context to build the completed task view for.
     * @return The complete customer task completion view.
     * @throws ResponseException If an error occurs while generating the view.
     */
    @Nonnull
    default ProcessNodeCustomerView getCompletedCustomerTaskView(@Nonnull ProcessNodeExecutionContextUICustomer<NodeConfig> context) throws ResponseException {
        var view = new ProcessNodeCustomerReceipt(
                "Aufgabe abgeschlossen",
                "Sie haben diese Aufgabe erfolgreich abgeschlossen."
        ).createView();
        view.layout().setId(getKey() + "-completed-customer-task-view");
        return view;
    }

    /**
     * Handle an event that was triggered from the customer task view. If this returns an empty Optional, the task is considered not updated.
     *
     * @param context The context for the update.
     * @param update  The current task view data.
     * @param derived The derived runtime element data for the current task view data.
     * @param event   The event that triggered the update.
     * @return An Optional containing the result of the node execution, or empty if the task was not updated.
     * @throws ResponseException             If an error occurs during execution.
     * @throws ProcessNodeExecutionException If an error occurs during execution.
     */
    @Nonnull
    default Optional<ProcessNodeExecutionResult> onEventFromCustomerTaskView(@Nonnull ProcessNodeExecutionContextUICustomer<NodeConfig> context,
                                                                             @Nonnull AuthoredElementValues update,
                                                                             @Nonnull DerivedRuntimeElementData derived,
                                                                             @Nonnull String event) throws ResponseException, ProcessNodeExecutionException {
        return Optional.empty();
    }

    /**
     * Prepares the options with which the inputs of the customer task view are derived, for example to lock fields
     * depending on other inputs. The options already contain the trusted data of the view. This applies while a
     * customer edits the view, when inputs are saved and when an event is triggered.
     *
     * @param context The context for the view.
     * @param inputs  The current inputs of the view. Values for elements that the form does not know yet can be added.
     * @param options The options to change.
     */
    default void prepareCustomerTaskViewDerivation(@Nonnull ProcessNodeExecutionContextUICustomer<NodeConfig> context,
                                                   @Nonnull AuthoredElementValues inputs,
                                                   @Nonnull ElementDerivationOptions options) throws ResponseException {
    }

    /**
     * Checks the inputs of a customer task view before their files are stored, and again with the stored files before
     * the update is handled, because other inputs can depend on the names of the files. The default rejects every
     * invalid input. Override this only if some events must accept invalid inputs.
     *
     * @param context The context for the update.
     * @param inputs  The inputs as {@link #prepareCustomerTaskViewDerivation} left them.
     * @param derived The derived runtime element data for the submitted task view data.
     * @param event   The event that triggered the update, or {@code null} if the inputs are only saved.
     * @throws ResponseException If the update must not be handled with these inputs.
     */
    default void validateCustomerTaskViewInputs(@Nonnull ProcessNodeExecutionContextUICustomer<NodeConfig> context,
                                                @Nonnull AuthoredElementValues inputs,
                                                @Nonnull DerivedRuntimeElementData derived,
                                                @Nullable String event) throws ResponseException {
        ElementDerivationResponse.requireValidCustomerForm(derived, "Bitte prüfen Sie Ihre Angaben und korrigieren Sie die angezeigten Fehler.");
    }

    /**
     * Handle automatically saved data from the customer task view. If this returns an empty Optional, the task is considered not updated.
     *
     * @param context The context for the update.
     * @param update  The automatically saved task view data.
     * @param derived The derived runtime element data for the current task view data.
     * @return An Optional containing the result of the node execution, or empty if the task was not updated.
     * @throws ResponseException             If an error occurs during execution.
     * @throws ProcessNodeExecutionException If an error occurs during execution.
     */
    @Nonnull
    default Optional<ProcessNodeExecutionResult> onAutoSaveFromCustomerTaskView(@Nonnull ProcessNodeExecutionContextUICustomer<NodeConfig> context,
                                                                                @Nonnull AuthoredElementValues update,
                                                                                @Nonnull DerivedRuntimeElementData derived) throws ResponseException, ProcessNodeExecutionException {
        var rtd = new HashMap<>(context.getThisTask().getRuntimeData());
        rtd.put(CUSTOMER_TASK_VIEW_DATA_RUNTIME_KEY, update);

        return new ProcessNodeExecutionResultTaskUpdated()
                .setRuntimeData(rtd)
                .setNodeData(new LinkedHashMap<>(context.getThisTask().getNodeData()))
                .setProcessData(context.getThisTask().getProcessData())
                .asOptional();
    }

    /**
     * Return the class of the configuration pojo. This will automatically be converted and injected into the corresponding methods.
     *
     * @return The class of the configuration pojo.
     */
    @Nonnull
    Class<NodeConfig> getNodeConfigurationClass();

    /**
     * Resolve the name of a process node instance for this node definition. By default, this returns the name of the node entity if it is set, otherwise it returns the name of the
     * node definition. You can override this to provide dynamic names for process node instances based on their configuration or other factors.
     *
     * @param nodeEntity The process node entity to resolve the name for.
     * @return The name of the node.
     */
    default String resolveNodeName(ProcessNodeEntity nodeEntity) {
        if (StringUtils.isNotNullOrEmpty(nodeEntity.getName())) {
            return nodeEntity.getName();
        }
        return getName();
    }

    @Nullable
    static AuthoredElementValues getAutoSavedTaskViewData(@Nonnull Map<String, Object> runtimeData,
                                                                  @Nonnull String runtimeDataKey) {
        var rawSavedData = runtimeData.get(runtimeDataKey);
        if (rawSavedData == null) {
            return null;
        }

        return JsonMapperFactory
                .getNullPreservingInstance()
                .convertValue(rawSavedData, AuthoredElementValues.class);
    }
}
