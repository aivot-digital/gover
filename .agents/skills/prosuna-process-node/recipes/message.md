# Recipe: Message

The node sends a message. Authors choose between automatic sending and a staff review before sending (teilautomatisiert). Sending happens through a `ProcessNodeExecutionResultCommunicationRequest` that the platform delivers.

- **Reference:** `plugins/core/v1/nodes/actions/CommunicationMessageActionNodeV1.java` and its test.
- **Related:** `EMailActionNodeV1` (email with attachments). For messages that then wait for a customer, continue with [customer-task.md](customer-task.md).
- **Type:** `ProcessNodeType.Action`. **Execution types:** `{Automatic, SemiAutomatic}`.
- **Package:** `plugins/core/v1/nodes/actions/`, because `MessageDispatchDeadline` is package-private there.

## Shared building blocks (reuse, do not copy)

- `SemiAutomaticMessageConfig.LayoutConfig messageConfig`: the configuration group with dispatch mode, automatic and manual content, staff assignment and signature departments.
- `SemiAutomaticMessageConfig.initConfigurationLayout(group, processId, processVersion)`, `isAutomatic`, `isManual`, `manualAssignmentContext`, `resolveSignatureDepartment`.
- `MessageDispatchDeadline.DEFINITION`: the dispatch deadline for the staff stage.

## Overrides on top of the skeleton

| Method | Implementation |
|---|---|
| `getConfigurationLayout` | after mapping: `layout.findChild(SemiAutomaticMessageConfig.GROUP_ID, GroupLayoutElement.class).ifPresent(group -> SemiAutomaticMessageConfig.initConfigurationLayout(group, context.thisNode().getProcessId(), context.thisNode().getProcessVersion()))` |
| `getDeadlines` | `isManual(messageConfig) ? List.of(MessageDispatchDeadline.DEFINITION) : List.of()` |
| `getTaskAssignmentContext` | `SemiAutomaticMessageConfig.manualAssignmentContext(configuration.messageConfig)` |
| `getStaffTaskView` / `onEventFromStaffTaskView` / `unavailableStaffTaskEvent` | the review stage |
| `cleanConfigurationForExport` | remove `ManualContent.ASSIGNMENT_FIELD_ID`, `LayoutConfig.SIGNATURE_DEPARTMENT_FIELD_ID_1` and `_2`, and node-specific recipient references |

## Steps

1. **Configuration:** add `public SemiAutomaticMessageConfig.LayoutConfig messageConfig;` (the group class carries its own binding) plus the node-specific fields, such as the recipient identity and attachment data keys. The dispatch mode, assignment and recipients are literal-only; subject and content may be dynamic.
2. **`init`:**
   - If `isAutomatic(messageConfig)`, run `initAutomatic`: read and validate the automatic content, build the message, and return `TaskCompleted` via `output` with `.setCommunicationRequest(…)`.
   - Else if `isManual(messageConfig)`, run `initManual`: resolve the assignee from `manualContent.assignmentContext` (see the staff-task recipe), then return `TaskAssigned.of(userId).setNewDeadlineKey(MessageDispatchDeadline.DEFINITION.key())` with runtime and process data.
   - Otherwise, throw `ProcessNodeExecutionExceptionInvalidConfiguration` asking the author to choose a dispatch mode.
3. **Message:**
   ```java
   new CommunicationMessage.Builder()
           .subject(subject)
           .body(MarkdownRenderer.renderPlainText(content))
           .markdownBody(content)
           .signatureDepartment(SemiAutomaticMessageConfig.resolveSignatureDepartment(configuration.messageConfig, vDepartmentShadowedService))
           .build();
   ```
   Wrap it in `new ProcessNodeExecutionResultCommunicationRequest(identityId, message, OUTPUT_SEND_RESULT)`. The platform sends it and stores the send result in `nodeData` under `OUTPUT_SEND_RESULT`, so declare that key in `getOutputs()`.
4. **Review stage:**
   - The staff view prefills subject and content from the manual content and offers one event, `send` („Nachricht versenden“).
   - The event handler checks that the node is in manual mode, validates the edited text, logs the request with `context.getLogger().logf(…)`, and returns the same `TaskCompleted` plus communication request as the automatic path.
5. **Summary:** what was sent, when, and to whom (`summary.delivery()`, `summary.eventAt(…)`).

## Pitfalls

- Build the automatic and manual paths so that both end in the same result-building method. Otherwise the outputs drift apart.
- The node does not send anything itself. Sending outside the communication request bypasses delivery tracking and the history.
- A node with a communication request stays in the transaction, so do not override `runsOutsideTransaction()`. The exceptions are listed under „Result rules“ in [SKILL.md](../SKILL.md). `EMailActionNodeV1` runs outside the transaction because it passes its e-mail to the mail server itself.

## Tests

Both dispatch modes, the missing dispatch mode, assignment failure, the deadline only in manual mode, the communication request contents (recipient, subject, body, signature), the review event and unknown events, and export cleanup.
