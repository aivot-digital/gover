# Recipe: Customer task

The node invites a customer and waits until they submit data or pay. Customer tasks always start with a message, so build on [message.md](message.md) and add the customer stage described here.

- **Reference:** `plugins/core/v1/nodes/actions/FormRequestActionNodeV1.java` (form submission) and its test.
- **Related:** `PaymentRequestActionNodeV1` (`PaymentRequested`, `resume`, earlier paid attempts), `FormTriggerNodeV1` (customer views in a trigger).
- **Type:** `ProcessNodeType.Action`. **Execution types:** `{Automatic, SemiAutomatic}`.

## Additional overrides

| Method | Purpose |
|---|---|
| `getCustomerTaskView` | the form or page the customer sees while the task is open |
| `onEventFromCustomerTaskView` | complete the task when the customer submits |
| `getCompletedCustomerTaskView` | only if the default success notice is not enough; no events, no new authentication |
| `getDeadlines` | add the customer deadline, for example `FORM_SUBMISSION_DEADLINE`, next to the dispatch deadline |
| `getMetadata` | `withLayout(uiDefinition, node)`; `addForwardedIdentity(…)` when the node creates an identity |
| `resume` | only when an outside event, such as a payment callback, decides the outcome |
| `cleanConfigurationForExport` | also remove recipient identity, email and new-identity fields |

## Steps

1. **Configuration:** the recipient (an existing identity, or a new identity reached by email), the customer UI definition (`UiDefinitionInput`, literal-only), and the message group from the message recipe. Copy the field setup from `FormRequestActionNodeV1#getConfigurationLayout`.
2. **Hand-off to the customer:** after automatic dispatch, or after the staff `send` event, return
   ```java
   ProcessNodeExecutionResultTaskAssignedCustomer.of(identityId) // or .withoutIdentity() for a new recipient
           .setCommunicationRequest(communicationRequest)
           .setNewDeadlineKey(CUSTOMER_DEADLINE.key());
   ```
   The message carries a call to action to the task: `prosunaConfig.createUrl("/process/", processInstance.getAccessKey(), "tasks", task.getAccessKey())`. Use `ProcessNodeExecutionResultCommunicationRequest.toEmail(email, message)` for recipients without an identity. The platform sets the status `AwaitingCustomer`.
3. **`getCustomerTaskView`:** clone the UI definition, prefill it from process data, and return `ProcessNodeCustomerView.of(context, layout, events, initialData)`. Offer the submit event only when submission is possible.
4. **`onEventFromCustomerTaskView(context, update, derived, event)`:**
   - Reject unknown events with a typed exception.
   - Use `derived.getEffectiveValues()`, which the platform has already derived from the submitted inputs.
   - Build the payload and updated process data with `ElementDataTransformService`.
   - Write `nodeData` and return `TaskCompleted` via the submit port.
5. **Payment variant:**
   - `init` or the staff event returns `PaymentRequested`, and the platform sets `AwaitingPayment`.
   - `resume` reads the transaction:
     - `INITIAL`: return `Noop`.
     - Paid: return `TaskCompleted` via `paid` with the payment details in `nodeData`.
     - Cancelled or failed: throw `ProcessNodeExecutionExceptionIO` with the transaction key.
   - Check for an earlier paid attempt first (`PaymentTaskAttemptService`) so a restart never charges twice.
6. **Summary:** who submitted or paid, and when (`summary.identity(…)`, `summary.eventAt(…)`).

## Pitfalls

- Customer-facing copy uses `Sie` and must make sense without staff context. Check it with the `prosuna-ui-copy` skill.
- The completed view is informational only. Never expose events or task data the customer did not submit.
- Do not trust raw `update` values for process data; use the derived values.

## Tests

Hand-off result for existing and new recipients, the call-to-action link, the view with and without the submit event, submission to `nodeData` and process data, unknown events, the deadline keys, metadata layout and identity, and for payments every `resume` branch plus the earlier-payment shortcut.
