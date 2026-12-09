# Recipe: Termination

The node ends the process instance. It has no outgoing ports.

- **Reference:** `plugins/core/v1/nodes/terminators/DefaultTerminationNodeV1.java` and its test.
- **Type:** `ProcessNodeType.Termination`. **Execution types:** `{Automatic}`.

## Overrides on top of the skeleton

| Method | Purpose |
|---|---|
| `getPorts` | `List.of()` |
| `validateConfiguration` | the same checks `init` relies on, so invalid values are caught while authoring |

## Steps

1. **Configuration:** only settings that apply to the end of the instance, for example a different retention period.
2. **`init`:** return `new ProcessNodeExecutionResultInstanceCompleted()`, optionally with `.setRetentionDate(…)`. Values that validation should have rejected throw `ProcessNodeExecutionExceptionBrokenImplementation`.
3. **Validation:** mirror every runtime check in `validateConfiguration` and return the messages per field ID.
4. **Summary:** that the instance was completed, and any retention date that differs from the default.

## Pitfalls

- A second termination node is rarely needed. Check first whether a configuration field on `DefaultTerminationNodeV1` covers the need.

## Tests

Completion without configuration, each validation error in both `validateConfiguration` and `init`, and the retention date calculation.
