# Recipe: Flow control

The node only decides which outgoing port the process continues on. It does not change process data.

- **Reference:** `plugins/core/v1/nodes/flow/SwitchFlowControlNodeV1.java` (ports derived from the configuration) and its test.
- **Related:** `IfFlowControlNodeV1` (two fixed ports), `DataTypeValidationControlNodeV1` (valid/invalid plus a testing layout), `FlowConditionSupport` (shared No-Code/Low-Code condition fields and evaluation).
- **Type:** `ProcessNodeType.FlowControl`. **Execution types:** `{Automatic}`.

## Overrides on top of the skeleton

| Method | Needed when |
|---|---|
| `validateConfiguration` | port labels must be unique or cases must be complete |
| `getTestingLayout` | authors need help trying the node out |

## Steps

1. **Configuration:**
   - Fixed outcomes need no structural fields.
   - Author-defined outcomes use a `@ReplicatingContainerLayoutElementElementPOJOBinding` list whose row class has a `@ReplicatingContainerRowIdPOJOBinding public String id;`.
   - Everything that defines ports is literal-only.
   - Reuse `FlowConditionSupport.configureConditionFields(layout)` for condition fields instead of building them again.
2. **Ports:**
   - Fixed outcomes use constant keys (`true`/`false`, `valid`/`invalid`).
   - Author-defined outcomes derive the key from the row ID (`SwitchFlowControlNodeV1#getPortKey`, at most 32 characters), never from the label or the row index.
   - Put a fallback port last; the order of the list is the order in the editor.
   - While the author is still editing, skip rows that have no ID yet instead of failing.
3. **`init`:** evaluate in authored order, stop at the first match, and return `TaskCompleted` via the selected port. Pass on process data with `.setProcessData(context.getCurrentProcessExecutionData().getProcessData())`; older flow nodes omit it, which falls back to the previous task's data.
4. **Outputs:** record the decision, such as the matched case ID and label or whether the fallback was used, so later nodes and the history can explain the path.
5. **Validation:** report duplicate port labels per field (see `SwitchFlowControlNodeV1#validateConfiguration`). Leave missing labels to the `required` check.
6. **Summary:** name the chosen port by label and why it was chosen.

## Pitfalls

- A missing or unevaluable condition is an error (`ProcessNodeExecutionExceptionMissingValue`, `…InvalidConfiguration` or `…InvalidDataType`). It must not silently select the fallback port.
- Edges store the port key (`ProcessEdgeEntity.viaPort`). Never recompute keys for existing rows. Connections to a removed port stay stored as unavailable and block publishing until the author reconnects them.

## Tests

Follow `SwitchFlowControlNodeV1Test`, or `IfFlowControlNodeV1Test` for fixed ports. Cover every port reachable from `init`, the first-match order, the fallback, port keys stable under reordering and relabeling, incomplete configuration in `getPorts`, and validation of duplicate labels.
