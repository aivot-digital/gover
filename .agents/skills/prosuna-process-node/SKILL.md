---
name: prosuna-process-node
description: Create or change a Prosuna process node definition (Prozesselement), a `ProcessNodeDefinition<Config>` in `backend/.../plugins/<plugin>/v1/nodes/`. Covers metadata, configuration class and layout, ports, outputs, deadlines, execution results, staff and customer task views, history summaries, descriptions, and the required tests, with one recipe per kind of node. Use when adding a node or a new major version of a node, or when changing a node's configuration, ports or runtime behavior.
---

# Prosuna Process Node

A process node definition is a Spring `@Component` that implements `ProcessNodeDefinition<Config>`. `ProcessNodeDefinitionService` collects every bean automatically. A new node needs no frontend code, migration or registry entry: the editor, task views and history render whatever the backend definition returns. To trace how the frontend uses a definition, start at `app/src/modules/process/dialogs/select-node-provider-dialog.tsx` (choosing a node) and `app/src/modules/process/pages/details/components/process-node-editor/` (configuring it).

The default icon is `Assignment`. Built-in nodes can optionally register a custom icon by component key in [`known-provider-icons.ts`](../../../app/src/modules/process/data/known-provider-icons.ts).

Prefer adding the node to an existing plugin through the platform's extension points. If a shared component such as `ProcessNodeService` needs to change, explain why and get the user's approval before editing it.

## 1. Work out the requirement

Before choosing a recipe, answer these questions from the request and the code. Each answer decides part of the node.

| Question | Decides |
|---|---|
| What starts the step: an outside request, the previous node, or something that happens while the task waits? | whether it is a trigger, and which methods run (`init`, task view events, `resume`) |
| Who takes part: nobody, staff, Beteiligte or an outside system? | execution types and recipe |
| Which inputs does it need, and which of them are known while authoring? | configuration fields; literal-only or dynamic input modes |
| Which outcomes must later nodes tell apart? | ports; technical failures are exceptions, not ports |
| Does it wait, and should the wait be limited? | deadlines |
| What does it produce for later nodes? | outputs, process data writes and the metadata that announces them |
| What does it change outside Prosuna, and what if it fails halfway? | exceptions and safe restarts |

A failed task can be restarted. The restart runs `init` again in a new task, so a side effect that already happened, such as an external write or a payment, must not happen twice. `PaymentRequestActionNodeV1` checks for an earlier paid attempt for this reason.

Take everything the request leaves open from the closest reference node. Ask about missing business decisions that change what the node does, which data it reads or writes, or where the process continues. A short request is enough to start; list the assumptions you made in the final report. Build the node in the repository unless the request asks only for a design.

## 2. Pick a recipe

Decide what the node does at runtime, then read **only** the matching recipe and its reference node.

| Kind | Use when the node … | Recipe | Reference node |
|---|---|---|---|
| Immediate action | computes, transforms or calls a system and finishes in `init` | [recipes/immediate-action.md](recipes/immediate-action.md) | `CounterActionNodeV1` |
| Flow control | only selects the outgoing port | [recipes/flow-control.md](recipes/flow-control.md) | `SwitchFlowControlNodeV1` |
| Staff task | waits for a staff member to act in a task view | [recipes/staff-task.md](recipes/staff-task.md) | `ManualActionNodeV1` |
| Message | sends a message automatically or after a staff review | [recipes/message.md](recipes/message.md) | `CommunicationMessageActionNodeV1` |
| Customer task | waits for a customer to submit or pay | [recipes/customer-task.md](recipes/customer-task.md) | `FormRequestActionNodeV1` |
| Trigger | starts a process instance from an outside request | [recipes/trigger.md](recipes/trigger.md) | `WebhookTriggerNodeV1` |
| Termination | ends the process instance | [recipes/termination.md](recipes/termination.md) | `DefaultTerminationNodeV1` |

Kinds combine. For example, `PaymentRequestActionNodeV1` is a message, a staff task and a customer task in one node. Start from the recipe for the stage that comes last and add the earlier stages from their recipes. Shared behavior goes into helpers (`SemiAutomaticMessageConfig`, `MessageDispatchDeadline`, `FlowConditionSupport`, `AssignmentContextAssigneeResolverService`), not into a base class.

## 3. Lifecycle model

The platform owns the task state. A node never sets a task status: the platform calls one of the node's methods, the node returns an execution result, and `ProcessNodeExecutionResultHandler` applies it.

```
init ─┬─ TaskCompleted(viaPort) ──────────────────────────────► Completed, next node
      ├─ TaskAssigned.of(userId) ─────► staff task ── onEventFromStaffTaskView ──► TaskUpdated │ TaskCompleted
      ├─ TaskAssignedCustomer.of(id) ─► AwaitingCustomer ── onEventFromCustomerTaskView ──► TaskCompleted
      ├─ PaymentRequested ────────────► AwaitingPayment ── resume ──► Noop (keep waiting) │ TaskCompleted │ throw
      ├─ InstanceCompleted ───────────► instance ends (termination only)
      └─ Noop ────────────────────────► unchanged
```

| Method | Called by | When |
|---|---|---|
| `init` | `ProcessWorker` | the task starts |
| `resume` | `ProcessWorker` | a resume work request was queued, for example by a payment callback |
| `onEventFromStaffTaskView` | `StaffProcessInstanceTaskViewController` | staff trigger an event that the current staff view offers |
| `onEventFromCustomerTaskView` | `CustomerProcessInstanceTaskViewController` | a customer triggers an event that the current customer view offers |
| `onAutoSaveFrom…TaskView` | task view controllers | the view auto-saves. The defaults store the inputs in `runtimeData`; override only with a concrete reason |
| `generateExecutionSummary` | result handler | after `TaskCompleted`, to store the history text |

### Automatic execution in the history

When `getExecutionTypes()` declares only `Automatic`, `ProcessWorker` tracks `init` centrally. After about two seconds, the history can show the running attempt with its start time. This temporary entry is tied to the task ID. It creates no business transition. The stored task takes precedence as soon as the transaction commits. Mixed execution types, `resume` and task view events are outside this mechanism.

- Use the default display unless a predefined `ProcessTaskExecutionStep` describes a meaningful phase. See the [immediate action recipe](recipes/immediate-action.md) for `context.reportStep(...)`.
- Keep genuine waits for a later event in their own lifecycle. Never introduce an assignment, `Noop`, extra port or task status just to display progress.
- Throw a typed execution exception on technical failure. A saved intermediate snapshot belongs to that attempt. Returning a completed result with empty process data can clear all fields and advance the process.

### Execution results

- Every result can carry `setProcessData`, `setNodeData`, `setRuntimeData`, `setNewDeadlineKey` and `setCommunicationRequest`.
- **Always set `processData` explicitly.** If it is `null`, the handler falls back to the *previous* task's process data, or to the initial payload for the first task. This silently drops changes made by this task.
- **Always set `nodeData` explicitly, too.** Every result except `Noop` replaces the stored node data, and `null` becomes an empty map. A result that keeps the task open, such as `TaskUpdated`, passes the current node data on, as the default `onAutoSaveFromStaffTaskView` does with `new LinkedHashMap<>(context.getThisTask().getNodeData())`.
- **Always name the port.** `new ProcessNodeExecutionResultTaskCompleted()` without `setViaPort(...)` completes via the port `default`.
- On completion the handler applies the author's output mappings: for each declared output that has a mapping, it copies the `nodeData` value to the mapped process data path. Output keys and `nodeData` keys must therefore match.
- The controllers only call `onEvent…` for events the current view offers. Still handle unknown events with `default -> throw unavailableStaffTaskEvent(event, update)` (staff) or a typed exception (customer).

## 4. Files and skeleton

- Package: `plugins/<plugin>/v1/nodes/<actions|flow|terminators|triggers/<name>>/`. The plugin key comes from `CorePlugin.PLUGIN_KEY`, `FormPlugin.PLUGIN_KEY` or `AiPlugin.PLUGIN_KEY`.
- Two files per node: `<Name><Kind>NodeV1.java` and the configuration class `<Name><Kind>NodeV1Config.java` in the same package. Older nodes nest their configuration class; leave them nested unless you are changing that node anyway.
- A breaking change becomes a new class `…NodeV2` with the **same** component key and version `2.0.0`. Existing process versions keep using V1.

```java
/**
 * <What the node does and why, for developers. Not a copy of getDescription().>
 */
@Component
public class ExampleActionNodeV1 implements ProcessNodeDefinition<ExampleActionNodeV1Config> {
    public static final String NODE_KEY = "example";

    private static final String PORT_OUTPUT = "output";

    private static final String OUTPUT_RESULT = "result";

    private final SomeService someService;

    public ExampleActionNodeV1(SomeService someService) {
        this.someService = someService;
    }

    @Nonnull
    @Override
    public String getComponentKey() {
        return NODE_KEY;
    }

    @Nonnull
    @Override
    public String getComponentVersion() {
        return "1.0.0";
    }

    @Nonnull
    @Override
    public String getParentPluginKey() {
        return CorePlugin.PLUGIN_KEY;
    }

    @Nonnull
    @Override
    public ProcessNodeType getType() {
        return ProcessNodeType.Action;
    }

    @Nonnull
    @Override
    public ProcessNodeExecutionType[] getExecutionTypes() {
        return new ProcessNodeExecutionType[]{ProcessNodeExecutionType.Automatic};
    }

    @Nonnull
    @Override
    public String getName() {
        return "…";
    }

    @Nonnull
    @Override
    public String getAbstract() {
        return "…";
    }

    @Nonnull
    @Override
    public String getDescription() {
        return """
                # Wofür verwenden Sie dieses Prozesselement?

                …
                """;
    }

    @Nonnull
    @Override
    public Class<ExampleActionNodeV1Config> getNodeConfigurationClass() {
        return ExampleActionNodeV1Config.class;
    }

    @Nonnull
    @Override
    @JsonIgnore
    public ConfigLayoutElement getConfigurationLayout(@Nonnull ProcessNodeDefinitionConfigurationLayoutContext context) throws ResponseException {
        try {
            return ElementPOJOMapper.createFromPOJO(ExampleActionNodeV1Config.class);
        } catch (ElementDataConversionException e) {
            throw ResponseException.internalServerError(e, "Die Einstellungen für „…“ konnten nicht geladen werden.");
        }
    }

    @Nonnull
    @Override
    public List<ProcessNodePort> getPorts(@Nonnull ExampleActionNodeV1Config configuration) {
        return List.of(new ProcessNodePort(PORT_OUTPUT, "…", "…"));
    }

    @Nonnull
    @Override
    public List<ProcessNodeOutput> getOutputs() {
        return List.of(new ProcessNodeOutput(OUTPUT_RESULT, "…", "…", "string"));
    }

    @Override
    public ProcessNodeExecutionResult init(@Nonnull ProcessNodeExecutionInitContext<ExampleActionNodeV1Config> context) throws ProcessNodeExecutionException {
        var configuration = context.getConfigurationOfExecutingNode();
        var execData = context.getCurrentProcessExecutionData();

        var nodeData = new LinkedHashMap<String, Object>();
        nodeData.put(OUTPUT_RESULT, "…");

        return new ProcessNodeExecutionResultTaskCompleted()
                .setViaPort(PORT_OUTPUT)
                .setProcessData(execData.getProcessData())
                .setNodeData(nodeData);
    }

    @Nullable
    @Override
    public String generateExecutionSummary(@Nonnull ProcessNodeExecutionSummaryContext<ExampleActionNodeV1Config> context) {
        var summary = new ExecutionSummaryMarkdown(context);
        return "…" + detail("Kurzbeschreibung", context.thisNode().getDescription());
    }
}
```

```java
/**
 * Configuration of {@link ExampleActionNodeV1}.
 */
@LayoutElementPOJOBinding(id = ExampleActionNodeV1.NODE_KEY, type = ElementType.ConfigLayout)
public class ExampleActionNodeV1Config {
    public static final String TARGET_FIELD_ID = "target";

    /** Process data path that receives the result. Without a value, the result stays in the element data only. */
    @InputElementPOJOBinding(id = TARGET_FIELD_ID, type = ElementType.ProcessDataKeyInput, properties = {
            @ElementPOJOBindingProperty(key = "label", strValue = "…"),
            @ElementPOJOBindingProperty(key = "hint", strValue = "…"),
    })
    @Nullable
    public String target;
}
```

Member order: constants (node key, ports, outputs, events, field IDs, deadline definitions), dependencies, constructor, metadata, configuration, ports, deadlines, outputs, metadata hints, validation, `init`/`resume`, views and events, summary, export, private helpers.

## 5. Conventions

### Metadata and texts
- `getExecutionTypes()` returns a **new** non-empty array without duplicates on every call.
- `getName()` is short German. `getAbstract()` is one plain-text sentence with no Markdown.
- `getDescription()` is Markdown with exactly these six `#` headings, in this order. `MarkdownContent` shifts headings relative to the page, so `#` is correct and `###` renders two levels too deep. Thirteen older nodes still use `###`.
  1. `# Wofür verwenden Sie dieses Prozesselement?`
  2. `# Was richten Sie ein?` (refer to fields by their label: **„Label“**)
  3. `# Was passiert bei der Ausführung?` (name the outgoing ports by label)
  4. `# Welches Ergebnis steht danach bereit?` (element data, process data, history summary)
  5. `# Wie sieht ein Beispiel aus?`
  6. `# Was ist zu beachten?` (limits, errors, known gaps)
- All user-facing text (name, description, labels, hints, port and output texts, errors, summaries) is German. Read `.agents/skills/prosuna-ui-copy/SKILL.md` and the relevant `GLOSSAR.md` entries before writing it.
- In German text, use the glossary terms for the code concepts: process instance → [Vorgang](../../../GLOSSAR.md#vorgang), process data → [Vorgangsdaten](../../../GLOSSAR.md#vorgangsdatenebene), node data → [Elementdaten](../../../GLOSSAR.md#elementdatenebene), runtime data → [Laufzeitdaten](../../../GLOSSAR.md#laufzeitdatenebene), staff task → [Mitarbeitendenaufgabe](../../../GLOSSAR.md#mitarbeitendenaufgabe), customer task → [Aufgabe für Beteiligte](../../../GLOSSAR.md#aufgabe-fuer-beteiligte) (customers are [Beteiligte](../../../GLOSSAR.md#beteiligte)), test instance → [Testvorgang](../../../GLOSSAR.md#testvorgang). The node itself is a [Prozesselement](../../../GLOSSAR.md#prozesselement).
- Do not add public no-arg `get…()`/`is…()` methods. Jackson serializes node definitions directly in the provider API, so every such getter becomes a response field.

### Configuration
- Build the layout only with `ElementPOJOMapper.createFromPOJO(Config.class)`. **Do not** use JSON layout resources or `loadConfigLayoutFromResource`; `HttpActionNodeV1` is the only legacy exception.
- Conditional visibility, dynamic options and shared presets go into Java post-processing of the mapped layout:
  `layout.findChild(FIELD_ID, Type.class).ifPresent(e -> e.setVisibility(ElementVisibilityFunctions.of(…)))` (see `PdfActionNodeV1`), `FlowConditionSupport.configureConditionFields(layout)`, `SemiAutomaticMessageConfig.initConfigurationLayout(group, …)`.
- Field IDs are `public static final String …_FIELD_ID` constants at the top of the configuration class. Stored configurations reference these IDs and 5.0.0 is in production, so **never rename or reuse a field ID, port key, output key or deadline key** of a released node. Add a field, or create a V2.
- Javadoc each field with its runtime meaning and how `null` is handled. Labels and hints belong in `@ElementPOJOBindingProperty`, not in Javadoc.
- Mark optional fields `@Nullable` and normalize defaults once at the top of `init`.
- Input modes: `allowedInputModes = {}` (the default) means literal-only.
  - **Literal-only**: everything that shapes the graph or the authoring metadata (port and deadline sources, process data destinations, UI definitions, assignment contexts, structural selects) and everything security-relevant (secrets, endpoints, recipients of credentials).
  - **Dynamic** (`InputMode.Literal, Variable, NoCode, LowCode`, plus `allowedVariableSources` and optionally `dynamicText = true`): values that are only needed at runtime, such as amounts, texts and subjects.
- Use `getInitialConfiguration()` only for values a new node must start with. Use `prefillConfigurationOnImport` only when imports need defaults.

### Ports, deadlines, outputs
- `getPorts(config)` returns a deterministic list with unique keys of at most 32 characters, labels of at most 64 and descriptions of at most 512 characters. A single port uses the key `output`.
- Ports may depend only on literal-only fields, and must use persistent authored IDs (`@ReplicatingContainerRowIdPOJOBinding`), never labels or list positions. Handle incomplete configuration while authoring: return what is already known and let validation report the rest.
- Deadline expiry ports are not part of `getPorts`. Declare deadlines through `getDeadlines(config)` as `ProcessNodeDeadlineDefinition(key, label, description, port)` constants and return their ports without a `deadlineKey`; the platform sets it. The platform adds an expiry port only once the author gives the deadline a duration and marks it strict.
- A result enters a deadline phase with `setNewDeadlineKey(key)`. `null` keeps the current deadline, and setting the active key again does not restart it. Autosave and polling results leave it unset.
- Every port must be connected before the process can be published. Connections to a port that no longer exists stay stored, show as unavailable and block publishing until the author fixes them.
- The full rules for ports and deadlines are in [development/GUIDELINES.md](../../../development/GUIDELINES.md#process-node-ports).
- `getOutputs()` lists every key written to `nodeData`, each with a non-blank TypeScript type expression (`"number"`, `"string | null"`, `"Record<string, unknown>"`; use `"unknown"` if nothing more precise is guaranteed).
- Build `nodeData` as a `LinkedHashMap` that explains this execution. Diagnostic keys that are not outputs are fine.

### Process data and authoring metadata
- Read and write process data through `ProcessDataValueUtils` (`resolveProcessDataValue`, `writeProcessDataValue`) on `context.getCurrentProcessExecutionData()`, then return `execData.getProcessData()`.
- Values the author should be able to place in process data go through output mappings, which the platform applies on completion. Write process data directly only when that is the node's job, and only where the configuration explicitly names a destination.
- Announce every write in `getMetadata(...)`, starting from `ProcessNodeDefinitionMetadata.reuse(previousMetadata)`: `addForwardedProcessDataKey` for paths, `withLayout(uiDefinition, node)` for UI definitions with data keys, `addForwardedAttachmentSet` for attachments, `addForwardedIdentity` for identities. Return `previousMetadata` unchanged when nothing is written.

### Validation and errors
- `validateConfiguration(context)` returns `Map<fieldId, List<message>>` or `null`. Guard authoring-only checks with `context.isAuthoring()` and skip values awaiting runtime data with `context.isDeferred(FIELD_ID)`. Do not duplicate checks that the `required` property already covers.
- Runtime failures throw the narrowest `ProcessNodeExecutionException…` subtype: `InvalidConfiguration`, `InvalidDataType`, `MissingValue`, `InvalidAssignment`, `MissingPermissions`, `IO`, `Timeout`, `BrokenImplementation`, `Unknown`. Messages are German, say what to check, and quote values with `StringUtils.quote(...)`. Never swallow invalid data.
- View and authoring methods throw `ResponseException` factories, not execution exceptions.

### History summary
- Implement `generateExecutionSummary` for every node. Start with one German sentence about what happened, using `ExecutionSummaryMarkdown` (`data`, `value`, `actor()`, `eventAt(key)`, `completedAt()`, `text`, `section`, `detail`, `timestamp`, `safeUrl`), and end with `detail("Kurzbeschreibung", context.thisNode().getDescription())`.
- The handler generates the summary after it has stored the task's data and applied the output mappings, so the context already holds the final node and process data.
- Summaries only produce text: no side effects, no lookups that can fail the completion. Return `null` to omit the summary.

### Export
- Override `cleanConfigurationForExport` to remove everything that is specific to one installation: assignment contexts, department, team and identity references, secrets, asset keys and provider IDs. Remove by field-ID constant.

## 6. Tests

Run `mvn --batch-mode -Dtest=<Class> test` from `backend/`.

1. Add `<Node>Test` in the matching test package. Construct the node directly with Mockito mocks and cover: every port selected by `init` and the events, `nodeData` keys against `getOutputs()`, process data writes, each typed error, `getPorts` for complete and incomplete configuration, `validateConfiguration` in both phases, and `cleanConfigurationForExport`. Copy the setup from the reference node's test.
2. Register the node in the shared contract tests in `backend/src/test/java/de/aivot/prosuna/backend/process/models/`:
   - `ProcessNodeDefinitionExecutionTypeTest`: add an expectation.
   - `ProcessNodeDefinitionSummariesTest`: add the expected summary sentence.
   - `ProcessNodeInputModePolicyTest`: list the dynamic fields and the literal-only fields.
3. If the change also touches shared platform classes, run their tests too:
   - `ProcessNodeExecutionResultHandler` → `ProcessNodeExecutionResultHandlerTest`
   - Automatic execution tracking → `ProcessWorkerTest`, `ProcessTaskExecutionTrackerTest`, `ProcessInstanceHistoryServiceTest`, `ProcessInstanceRestartHistoryTest` and the frontend test `process-instance-details-page-history.spec.tsx`
   - `ProcessNodeService` → `ProcessNodeServiceTest`
   - `ProcessNodePortResolver` → `ProcessNodePortResolverTest`
   - `ProcessTaskDeadlineResultHandler` → `ProcessTaskDeadlineResultHandlerTest`
   - `ProcessExportService` → `ProcessExportServiceTest`
   - `StaffProcessInstanceTaskViewController` and `CustomerProcessInstanceTaskViewController` → `StaffProcessInstanceTaskViewControllerTest` and `CustomerProcessInstanceTaskViewControllerTest`

## 7. Manual check

Unit tests do not cover the editor, the task views or the history. Do not start the application yourself (see `AGENTS.md`); give the developer these steps and report the check as not yet done:

1. Start the services, the backend and the staff frontend as described in section 2 of [development/README.md](../../../development/README.md). Customer tasks also need the customer frontend.
2. In the process editor, add the node, fill in its configuration, save, and connect every port.
3. Start a test session (Testsitzung) with „Prozessmodellierung testen“ in the process menu. A test session can run the saved draft, so save before starting it.
4. Start a test instance (Testvorgang) through the process's trigger. While the test session is active, every node editor has a „Testen“ tab with the node's testing layout, if it has one, and the button „Testvorgänge anzeigen“.
5. Take the node through each of its paths: act in the staff or customer task view, or send the outside request. Emails arrive in Mailpit at `http://localhost:9025`.
6. Compare the result with the request. In the test instance's „Verlauf“ tab, check the path taken, the summary, and the data behind „Elementdaten anzeigen“ and „Datenänderungen anzeigen“. For long automatic actions, reopen the history during execution. Check that the stored outcome replaces the live row on success and failure, and that retries remain distinguishable. Verify that a short run skips the live row and that a failed attempt shows no apparent data deletion.
7. End the test session with „Testsitzung beenden“. This deletes its test instances.

## 8. Checklist

- [ ] Requirement worked out; open business decisions asked, assumptions listed in the final report.
- [ ] Recipe chosen; only the overrides that kind needs (no empty overrides that repeat a default).
- [ ] Configuration in its own `…Config.java`; layout from annotations; field-ID constants; field Javadoc with `null` handling.
- [ ] Description with the six `#` headings; abstract is plain text; copy checked against `prosuna-ui-copy` and `GLOSSAR.md`.
- [ ] Port keys stable, unique, ≤ 32 characters, derived only from literal-only fields; deadlines via `getDeadlines`.
- [ ] Every output key is written to `nodeData`; every process data write is announced in `getMetadata`.
- [ ] Every result sets `processData` and `nodeData` explicitly; every `TaskCompleted` names its port.
- [ ] Errors are typed and German; nothing invalid is silently skipped.
- [ ] Summary implemented and ends with the "Kurzbeschreibung" detail.
- [ ] Installation-specific references removed on export.
- [ ] Node test plus the three contract tests updated and passing; platform tests run for changed shared classes.
- [ ] Manual check steps handed to the developer, or the check reported as not done.
