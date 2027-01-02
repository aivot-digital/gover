# Recipe: Trigger

The node starts a process instance from an outside request, such as a webhook call, a submitted form or an incoming FIT-Connect submission. A public controller receives the request; the node turns the stored payload into the first task's data.

- **Reference:** `plugins/core/v1/nodes/triggers/webhook/` with `WebhookTriggerNodeV1`, `WebhookTriggerConfigV1` and `WebhookTriggerControllerV1`, and their tests.
- **Related:** `FitConnectTriggerNodeV1` (polling and callbacks, secrets in the configuration), `plugins/form/v1/nodes/FormTriggerNodeV1` (customer views, payment and `resume`).
- **Type:** `ProcessNodeType.Trigger`. **Execution types:** `{Automatic}`, or `{SemiAutomatic}` when a customer completes the start (form trigger).

## Files

`plugins/<plugin>/v1/nodes/triggers/<name>/`: the node, its configuration class and `<Name>TriggerControllerV1`, plus any services the controller needs.

## Overrides on top of the skeleton

| Method | Purpose |
|---|---|
| `getTestingLayout` | instructions and copyable values (URL, example request) for an active test claim |
| `validateConfiguration` | authentication, method or content type combinations |
| `cleanConfigurationForExport` | secrets, keys, client IDs and destination IDs |
| `getMetadata` | announce process data the trigger writes |

## Steps

1. **Controller** (`/api/public/<name>/{processSlug}/{slug}/`, trailing slash, OpenAPI annotations like the neighboring controllers):
   1. Resolve the published node, or the test claim.
   2. Check method, content type and authentication against the configuration. Answer with `ResponseException` factories in German.
   3. Create a `ProcessInstanceEntity` with status `Paused` and an empty initial payload so `ProcessStarter` waits.
   4. Store the attachments, then persist the final `initialPayload`, including stored file references, together with status `Created` using `processInstanceService.save(...)`. On failure, set the status to `Failed` with `processInstanceService.update(...)`. It skips `initialPayload`, so a rejected payload cannot block the failure status from being saved.
2. **`init`:** read `context.getThisProcessInstance().getInitialPayload()`. Return `TaskCompleted` via the trigger port with the payload (or a cleaned subset) as `nodeData`, and with process data as configured. Always set it, using `Map.of()` when nothing is copied; otherwise the handler stores the whole initial payload as process data. This also applies if `init` waits for an external service and runs outside the transaction, as in `FormTriggerNodeV1`, because the first task of an instance may return process data there, see „Process Nodes That Wait for External Services“ in [GUIDELINES.md](../../../../development/GUIDELINES.md).
3. **`getTestingLayout`:** start with a paragraph explaining how to test. Put values to copy in fenced Markdown code blocks inside rich-text elements.
4. **Description:** explain where the start request comes from, which addresses or credentials authors need, and what data is available afterwards.
5. **Summary:** when and from where the instance was started. Pass URLs through `safeUrl(…)` so credentials and query strings never reach the history.

## Pitfalls

- The controller is a public trust boundary. Validate method, content type, authentication and payload shape before creating anything, and reuse the shared upload handling (`FileUploadMultipartInputService`) for files. Have the security impact reviewed.
- Secrets are literal-only, are never written to `nodeData` or the summary, and are removed on export.
- Older triggers use the port key `input`. New triggers use `output`; never rename the existing keys.

## Tests

Follow `WebhookTriggerNodeV1Test` and `WebhookTriggerControllerV1Test`. For a trigger with a separate import step, see `FitConnectTriggerControllerV1Test` and `FitConnectTriggerSubmissionImportServiceV1Test`. Test invalid methods, content types and credentials, test-claim handling, and persistence of the final payload with status `Created` for requests with and without files. Verify status `Failed` when the payload cannot be saved. Node tests cover `init` with and without copying to process data, an invalid payload shape, the testing layout content, and export cleanup.
