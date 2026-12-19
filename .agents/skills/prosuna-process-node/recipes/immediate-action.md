# Recipe: Immediate action

The node finishes its work within one call to `init`. This can take time, for example when generating a document, calling an external system or writing to storage.

- **Reference:** `plugins/core/v1/nodes/actions/CounterActionNodeV1.java` and its test.
- **Related:** `DataMappingActionNodeV1` (process data rules), `PdfActionNodeV1` (conditional fields via post-processing), `WriteExternalStorageActionNodeV1` (external I/O). `HttpActionNodeV1` is a JSON-layout legacy case: do not copy its layout approach.
- **Type:** `ProcessNodeType.Action`. **Execution types:** `{Automatic}`.

## Overrides on top of the skeleton

| Method | Needed when |
|---|---|
| `getMetadata` | the node writes process data, attachments or identities |
| `validateConfiguration` | a rule spans several fields or goes beyond `required` |
| `cleanConfigurationForExport` | the configuration holds secrets, asset keys or other installation-specific references |

Nothing else. No views, no deadlines, no assignment context.

## Steps

1. **Configuration:** one field per input. Fields with a runtime value get dynamic input modes. A process data destination is a literal-only `ElementType.ProcessDataKeyInput`.
2. **Ports:** usually a single `output` port whose label states the result, for example „Zähler aktualisiert“. Add a second port only when later nodes must branch on a business outcome that the node determines, not on technical errors.
3. **`init`:**
   1. Read the configuration once and normalize defaults (`DEFAULT_…` constants).
   2. Read previous values through small private helpers.
   3. Convert values with the shared utilities (`NumberUtils`, `StringUtils`, `ProcessDataValueUtils`). Throw `ProcessNodeExecutionExceptionInvalidDataType` or `…MissingValue` when conversion fails.
   4. For external calls, map failures to `ProcessNodeExecutionExceptionIO` or `…Timeout` with a German message. The history can also store exception causes. Keep credentials, raw responses and sensitive input out of both the message and the cause.
   5. Build `nodeData` from the output constants.
   6. Write process data only to the configured destination.
   7. Return `new ProcessNodeExecutionResultTaskCompleted().setViaPort(PORT_OUTPUT).setProcessData(execData.getProcessData()).setNodeData(nodeData)`.
4. **Previous runs of the same node** (counters, loops): look up the last *completed* task, as in `CounterActionNodeV1#getLastCounterValueFromPreviousInstantiation`. The current task is already saved as running.
5. **Summary:** one sentence with the outcome and the most relevant values.

## Optional progress during long calls

The worker supplies the running entry automatically. If useful, call `context.reportStep(ProcessTaskExecutionStep.AwaitingResponse)` immediately before waiting for a synchronous response. Use `PreparingAttachments` only when processing attachments and `ProcessingResponse` after the response arrives. See `plugins/ai/v1/nodes/AiChatService.java`. Skip phases that do not apply. Use only predefined steps, without payloads, free text or estimated percentages.

The hint can disappear and is independent of the result. Keep the usual completion and error paths. Never write intermediate data to a task or add a waiting state solely for the history.

## Pitfalls

- External calls run inside the worker. Respect timeouts, and never log or store secrets in `nodeData` or the summary.
- Do not create a staff task "just in case". If a person must confirm, use the staff-task recipe.

## Tests

`init` with and without the optional destination, every conversion error, `nodeData` against `getOutputs()`, metadata hints against the actual writes, and export cleanup.

For nodes reporting steps, pass a recording consumer such as `steps::add` to `ProcessNodeExecutionInitContext`. Check the order of reported steps, including skipped phases and a timeout before the response arrives. Mock the external call. Leave timing and cleanup checks to `ProcessTaskExecutionTrackerTest`.
