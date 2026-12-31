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

1. **Configuration:** the recipient, the customer UI definition (`UiDefinitionInput`, literal-only), and the message group from the message recipe. For the recipient, use `RecipientIdentityConfig` as in `FormRequestActionNodeV1`: a mode field, the field for an existing identity and the group `NewRecipient` for a new identity reached by email. Call its helpers in `getInitialConfiguration`, `getConfigurationLayout`, `validateConfiguration`, `getMetadata` and `cleanConfigurationForExport`.
2. **Hand-off to the customer:** after automatic dispatch, or after the staff `send` event, return
   ```java
   RecipientIdentityConfig.resolve(mode, existingIdentityId, newRecipient, processInstance)
           .assignTask(message) // assigns an existing identity, or invites a new recipient by email
           .setNewDeadlineKey(CUSTOMER_DEADLINE.key());
   ```
   The message carries a call to action to the task: `prosunaConfig.createUrl("/process/", processInstance.getAccessKey(), "tasks", task.getAccessKey())`. The platform sets the status `AwaitingCustomer`.
3. In **`getCustomerTaskView`**, clone the UI definition, prefill it from process data, and offer the submit event only when submission is possible. Use `ProcessNodeCustomerView.of(context, layout, events, initialData, existingIdentityId, newIdentitySlot)` as in `FormRequestActionNodeV1`.
   - Pass the existing recipient's identity ID and `null` for the new slot. For provider-backed identities, the platform requires the matching account before showing the form or accepting a submission.
   - For a new recipient, pass the configured `IdentityConfigElementSlot` and `null` for the existing ID. If the process instance already has an identity for the slot, pass its ID as the existing recipient. `Recipient.existingIdentityId()` and `Recipient.newIdentitySlot()` return the right values for both cases.
   - The platform saves a new identity with the first event that the node accepts, also if the task stays open, and assigns the task to it. A draft does not save it. In the event, the identity is available through `context.getNewIdentity()`.
4. **`onEventFromCustomerTaskView(context, update, derived, event)`:**
   - Reject unknown events with a typed exception.
   - Use `derived.getEffectiveValues()`, which the platform has already derived from the submitted inputs.
   - Build the payload and updated process data with `ElementDataTransformService`.
   - Write `nodeData` and return `TaskCompleted` via the submit port.
5. **Payment variant:**
   - Follow `PaymentRequestActionNodeV1` for the payment view. Customers pay outside Prosuna, so a new recipient first confirms their identity with an event, and only then sees the link to the payment provider. Use the shorter view overload only when access via the task link is sufficient for the data shown.
   - The node runs outside the transaction, see „Process Nodes That Wait for External Services“ in [GUIDELINES.md](../../../../development/GUIDELINES.md). `init` returns `PaymentRequested`, and the platform sets `AwaitingPayment`. A staff event returns `ProcessNodeExecutionResultExternalCall`, whose call returns `PaymentRequested`.
   - Create the payment with `PaymentTaskAttemptService.requestPayment(...)`. It stores the payment key on the task before it calls the provider. If an earlier attempt was paid meanwhile, it creates no payment and returns that attempt as `earlier`: complete the task with it.
   - `resume` reads the transaction:
     - `INITIAL`: return `Noop`.
     - Paid: return `TaskCompleted` via `paid` with the payment details in `nodeData`.
     - Cancelled or failed: throw `ProcessNodeExecutionExceptionIO`.
   - Check for an earlier paid attempt first (`findPaidEarlierAttempt`) so a restart never charges twice. Otherwise warn staff about earlier payments that can still be paid (`logOpenEarlierPayments`).
6. **Summary:** who submitted or paid, and when (`summary.identity(…)`, `summary.eventAt(…)`).

## Pitfalls

- Customer-facing copy uses `Sie` and must make sense without staff context. Check it with the `prosuna-ui-copy` skill.
- The completed view is informational only. Never expose events or task data the customer did not submit.
- Do not trust raw `update` values for process data; use the derived values.

## Tests

Hand-off result for existing and new recipients, the call-to-action link, the view with and without the submit event, submission to `nodeData` and process data, unknown events, the deadline keys, metadata layout and identity, and for payments every `resume` branch plus the earlier-payment shortcut.

Verify that both viewing and submitting the form require the matching account for a provider-backed recipient. For a new recipient, verify that the configured slot is offered, that later rounds and restarts reuse the stored identity, and that nothing happens outside Prosuna before the invitation address is known to be valid.
