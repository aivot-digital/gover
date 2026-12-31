# Recipe: Staff task

The node assigns a task to a staff member and waits until that person completes it in the staff task view.

- **Reference:** `plugins/core/v1/nodes/actions/ManualActionNodeV1.java` and its test.
- **Related:** `ApprovalActionNodeV1` (several outcome ports chosen by events), `DataChangeActionNodeV1` (editing process data in the view), `InstanceAssignmentActionNodeV1` (custom auto-save and `InstanceAssigned` result).
- **Type:** `ProcessNodeType.Action`. **Execution types:** `{Manual}`.

## Overrides on top of the skeleton

| Method | Purpose |
|---|---|
| `getConfigurationLayout` | post-process the assignment and UI-definition fields (step 1) |
| `getDeadlines` | `List.of(PROCESSING_DEADLINE)` so authors can set a processing deadline |
| `getTaskAssignmentContext` | `Optional.ofNullable(AssignmentContextInputElement._formatValue(configuration.assignmentContext))`, the responsible group of people (Personenkreis) for reassignment |
| `getTaskAssigneePermissions` | only if the assignee needs more than reading the instance and editing its tasks, as in `InstanceAssignmentActionNodeV1`; pass the same list to `resolveAssignee`, otherwise the task can go to someone who cannot work on it |
| `getStaffTaskView` | layout, events and initial values of the task view |
| `onEventFromStaffTaskView` | complete (or update) the task for an offered event |
| `unavailableStaffTaskEvent` | German message for an event that is no longer offered |
| `cleanConfigurationForExport` | remove `ASSIGNMENT_CONTEXT_FIELD_ID` |
| `getMetadata` | `withLayout(uiDefinition, node)` when the view writes process data |

## Steps

1. **Configuration:**
   - The assignment context is a required, literal-only `ElementType.AssignmentContext` field of type `Object`.
   - An optional `ElementType.UiDefinitionInput` (`GroupLayoutElement`) lets authors add fields to the view; it is literal-only.
   - Texts shown to staff, such as the task description, may be dynamic.
   - In `getConfigurationLayout`, post-process both fields as `ManualActionNodeV1` does:
     - The assignment field gets headline, text, placeholder, `setAllowedTypes(List.of("orgUnit", "team", "user"))` and a `DomainAndUserSelectProcessAccessConstraint` for the process, its version and `PROCESS_INSTANCE_EDIT_TASK`. This limits the selection to people who can edit the task.
     - The UI definition field gets `setElementType(ElementType.GroupLayout)` and `setDisplayContext(ElementDisplayContext.StaffFacing)`.
2. **Deadline constant:** each deadline names its own expiry port. The platform offers that port once the author gives the deadline a duration and marks it strict.
   ```java
   private static final ProcessNodeDeadlineDefinition PROCESSING_DEADLINE = new ProcessNodeDeadlineDefinition(
           "processing", "Bearbeitung", "<when the deadline starts and what it covers>",
           new ProcessNodePort("processing_overdue", "Fristüberschreitung: Bearbeitung", "<what happens on expiry>"));
   ```
3. **`init`:**
   1. Resolve the configuration into a private record. Throw `ProcessNodeExecutionExceptionInvalidConfiguration` for missing required values.
   2. Resolve the assignee with `AssignmentContextAssigneeResolverService.resolveAssignee(...)`: copy the call from `ManualActionNodeV1#init` with `List.of(ProcessPermissionProvider.PROCESS_INSTANCE_EDIT_TASK)`. Throw `ProcessNodeExecutionExceptionInvalidAssignment` when nobody qualifies.
   3. Return `ProcessNodeExecutionResultTaskAssigned.of(userId).setNewDeadlineKey(PROCESSING_DEADLINE.key()).setProcessData(…).setRuntimeData(Map.of())`.
4. **`getStaffTaskView`:**
   - Build a `GroupLayoutElement` with stable, constant element IDs.
   - Clone the authored UI definition (`cloneDataDefinition`) instead of reusing the configuration object.
   - Prefill values from process data with `AuthoredInputValueService#toPrefilledValues` and return `ProcessNodeStaffView.ofPrefilled(...)`, as in `ManualActionNodeV1#getStaffTaskView`. List rows then have the same IDs each time and keep the data that the form does not show.
   - Without process data, return `ProcessNodeStaffView.of(context, layout, List.of(new TaskViewEvent("<button label>", EVENT_KEY)), initialData)`. Saved inputs are merged in by the platform.
5. **`onEventFromStaffTaskView`:**
   - Re-read the configuration. Throw `ResponseException.internalServerError` if it cannot be read.
   - Derive the inputs with `ElementDerivationService`, then build the payload and updated process data with `ElementDataTransformService` (`buildPayload`, `buildUpdatedProcessData`). Pass the prefilled values to the derivation (`ElementDerivationOptions#setPrefilledValues`) and to `buildUpdatedProcessData`.
   - Write `nodeData`, including who acted (`context.getCallingUser().getId()`) and when.
   - Return `TaskCompleted` via the port that belongs to the event. Use `switch (event) { case … ; default -> throw unavailableStaffTaskEvent(event, update); }`.
   - If the event has to wait for an external service, return `ProcessNodeExecutionResultExternalCall` with the inputs to keep in its runtime data instead, as in `PaymentRequestActionNodeV1`; the platform runs the call after the commit, see „Process Nodes That Wait for External Services“ in [GUIDELINES.md](../../../../development/GUIDELINES.md).
6. **Summary:** use `summary.eventAt("<timestamp key>")` and `summary.actor()`, for example „… wurde am … durch „…“ bestätigt.“, then sections for remarks or decisions.

## Pitfalls

- Do not add permission checks to the node. The staff task view endpoints require `PROCESS_INSTANCE_EDIT_TASK` for the instance, and the resolver only assigns people who hold it.
- Return `TaskUpdated` only for intermediate saves that keep the task open. Pass the current node and process data on and leave the deadline key unset. The default auto-save already handles drafts.
- Several outcomes mean several ports and events, for example approved/rejected in `ApprovalActionNodeV1`, not one port plus a flag.

## Tests

Assignment success and failure, deadline key on the result, view layout and events, each event's port and `nodeData`, unknown events, the `getTaskAssignmentContext` value, export cleanup, and the summary with actor and time.
