# Modules

Each module is a package in the Prosuna backend.
A module encapsulates all controllers, models, services, repositories etc. that are related to a specific purpose of the module.
Each module should contain a `package-info.java` file which contains the module name and description.

```bash
./example
├── configs
│         ├── ExampleSystemConfig.java
│         └── ExampleUserConfig.java
├── controllers
│         └── ExampleController.java
├── dtos
│         ├── ExampleEntityRequestDTO.java
│         └── ExampleEntityResponseDTO.java
├── entites
│         └── ExampleEntity.java
├── enums
│         └── ExampleEnum.java
├── exceptions
│         └── ExampleException.java
├── javascript
│         └── ExampleJavascriptPlugin.java
├── models
│         └── ExampleModel.java
├── properties
│         └── ExampleProperties.java
├── repositories
│         └── ExampleRepository.java
├── services
│         ├── ExampleService.java
│         └── ExampleStartupService.java
└── package-info.java
```

## Configs

Configs contain the config definitions for this module.
Configs can be system-wide or user specific.
Configs should be used to define the configuration of the module.

## Controllers

Controllers should only work with DTO objects which are an abstraction of the entities they are controlling.
There should always be a request and response DTO for each entity.
Controllers should not contain any business logic and should only be used to handle requests and responses.
Upon receiving a request, the controller should validate the request and pass it to the service as the entity the service manages.

## DTOs

There are two types of DTOs: Request and Response DTOs.
Request DTOs should always be used in the controllers to receive data from the client.
Response DTOs should always be used in the controllers to send data to the client.
DTOs which represent Entities should contain static methods to transform them into the entity or be constructed from the entity.
DTOs should not contain any business logic.
Request DTO **must** include validation annotations from jakarta.
Make sure to include methods to create a response DTO from an entity `fromEntity()` and to create an entity from a request DTO `toEntity()`.

## Entities

Entities are the representation of database tables.
They should be used in the repositories to interact with the database.
Entities should not contain any business logic.

## Enums

Enums contain specific enumerations that are used in the module.

## Exceptions

Exceptions contain module specific exceptions that can be thrown by the module.
If an exception is thrown by the module, it should be caught and handled by the module.
All exceptions should result in a reponse to the client with one of the core exceptions.

## Javascript

Javascript contains all javascript plugins that are used in the module.

## Models

Models are related to business logic and serve as representations of the data that is being used in the module.
Models should never be returned to the user directly.

## Properties

Properties contain module specific properties that are used in the module.
These properties are fetched from the `application.yml` file.
Properties should only be used in the module they are defined in.

## Repositories

Repositories are used to interact with the database.
Repositories should only be used to interact with the database and should not contain any business logic.
Repositories should only be used in the services.
Repositories should only be used in the module they are defined in.

## Services

Services contain the business logic of the module.
Services can and should be used to interact with the module from other modules.
Services always operator with entities or models but never with DTOs.
Prefer permission checks in services before protected operations, so all entry paths enforce the same authorization rules.
Prefer audit logging in services as part of the auditable operation; see Audit Logs below.
Permission checks or audit logging in controllers are exceptions when necessary or appropriate for the operation. Keep service entry paths protected and avoid duplicate audit events.
Apply this policy to the requested change without relocating unrelated existing checks or logging. See [AGENTS.md](../AGENTS.md) for permission scopes and verification rules.

## package-info.java

The package-info.java file should contain the module name and description.

# Audit Logs

Preserve existing auditable actions, including staff-side mutations, and add the relevant `ScopedAuditService` events when extending them.
Record the actual outcome: do not log an operation as successful before it succeeds. Failure or denied-access events, where applicable, are distinct from success events.
Prefer services for these events, with justified controller exceptions. Cover changed audit behavior with focused tests.

# Process Nodes That Wait for External Services

By default, `ProcessNodeDefinition.init` runs in the database transaction that locks the process instance and stores the result. A node that waits for an external service would hold the lock and a database connection for that time. Such a node returns `true` from `runsOutsideTransaction()`. The platform then creates the task with the status `Executing`, runs `init` without a transaction on separate consumers and stores the result in a second short transaction.

The node must run without staff until its result, which completes the task with `ProcessNodeExecutionResultTaskCompleted`, assigns it with `ProcessNodeExecutionResultTaskAssigned` or lets it wait for a payment with `ProcessNodeExecutionResultPaymentRequested`, and it must limit the duration of its external calls. If the assignee depends on the instance, for example because the responsible person is preferred, pass a selection to `ProcessNodeExecutionResultTaskAssigned.of(...)`: it runs when the result is stored and sees reassignments made meanwhile. Steps that staff trigger on an assigned task run in a transaction again, unless they return `ProcessNodeExecutionResultExternalCall` as described below. The result must not contain a communication request unless it requests a payment, because storing the result can be repeated and would send the message again. It must not contain process data either, unless the task is the first of its instance: the platform continues from the stored data of the previous task and applies the output mappings, so changes made during the call are kept. Start every external call, including a repeated one, with `context.startExternalCall(...)`. It stores what is about to be sent, so the request stays available if the call fails. It then checks under the instance lock that the task has not ended, and starts the call while holding the lock. The call must therefore only hand a prepared request to its transport, for example with `HttpClient.sendAsync`, and the node waits for the answer afterwards. For a client that blocks until the answer arrives, use `context.runExternalCall(...)` instead. It does the same, but runs the client on its own thread, reports the given step and passes on the client's exceptions unchanged. The limit covers the whole call, from its preparation to its answer. For calls through `HttpService`, `HttpServiceProperties.callLimit()` derives it from the configured timeouts. Only waiting for the instance lock before a request does not count. When the limit expires or the backend shuts down, the client is interrupted and cannot send further requests. The request that it is waiting for may still be completed, so the error message must ask staff to check this before they run the task again. Add `setHistoryDetails(ProcessHistoryExecutionNotices.DETAILS)` to such an exception, otherwise the message disappears from the history after a restart. If the external service has answered and the node cannot process the answer, add the advice to its own message with `ProcessHistoryExecutionNotices.withAdvice(...)`. The platform adds it itself if it cannot store a successful result after such a call. Put requests that belong together, such as a transfer and its status query, into one call. Requests that only prepare the call get the same check without storing anything. This covers scripts in the configuration, which can send case data with an HTTP GET request or a code list query, the conversion of attachments and reading files from a storage provider. A new function for scripts and a new service for such nodes must send their requests this way, too. Read a stored file into memory with `StorageService.readDocument(...)`: the time limit of a storage client can end with the start of the answer, so a file that stalls would block the node forever.

The check and the handoff of a request belong together: `ExternalRequestGuard.dispatch(...)` locks the instance, checks that the task has not ended, hands the request to its transport and only then releases the lock. Staff who end the task meanwhile need the same lock, so the request is either already on its way or is never sent. Prepare everything that takes time before, for example load a password or fetch a token, let `dispatch` only hand the request over, and await the response afterwards. Do not call `dispatch` within a transaction.

- `HttpService`, `MailService`, the storage providers and the virus scanner already do this, so their callers need nothing else.
- Other clients of the JDK are wrapped in `GuardedHttpClient`, which `HttpClientUtils.sendWithDeadline(...)` requires, and clients based on OkHttp get a `GuardedOkHttpInterceptor` as their last interceptor.
- Each redirect, repetition and token request is a request of its own and needs its own `dispatch`. Both helpers follow this rule: `GuardedHttpClient` follows redirects itself, and neither lets its transport repeat a request. If you use another transport, disable its own redirects and repetitions.
- `ExternalRequestGuard.followUp(...)` sends a request without a check. Use it only for a request that finishes or undoes one that was already sent, for example to read the details of an uploaded file or to delete the file of a discarded upload.
- A blocking protocol cannot hand a whole request over. There, connecting and logging in are preparation, and only the write of the command that triggers the action belongs in `dispatch`, for SMTP the write of `DATA`. The rest of the exchange follows without the lock. Writing a local file works the same way: write another file first and only move it to its place in `dispatch`.
- A client that sends requests on its own threads takes `ExternalRequestGuard.gate()` along when it is created and calls `dispatch` on it. `context.runExternalCall(...)` runs the client as `ExternalRequestGuard.task(...)`, and other calls that need a time limit do the same: the requests are checked as well, and after the task was cancelled all further ones are refused.

After a refusal, `ExternalRequestGuard` throws a `RefusedException`, which clients must not turn into a failed connection.

`context.reportStep(...)` optionally shows staff the current step while the task is executing. Steps are values of `ProcessTaskExecutionStep` with a fixed label in the app, so progress never contains prompts, file names or results. Anything else the node stores itself is committed at once and remains if the execution fails. Only attachments follow the result. Store them with the ID of the task and let `ProcessInstanceAttachmentService.create(attachmentSet, attachment)` create the set together with the attachment, so no empty set exists during the upload. The attachments and the set stay hidden from other elements, scripts and lists and cannot be read by their key or ID until the platform accepts the result. It publishes them and records the creation of the attachments in the history in the same transaction. When the task fails, is interrupted or its result is discarded, the platform deletes them in that transaction. Checking a file for viruses and storing it ends after 30 minutes, so the node needs no limit of its own for this. An attachment that arrives after the task has ended is rejected and its file is deleted. Because other changes would remain, scripts in the configuration of such a node can only read data: functions that change attachment sets or data objects and HTTP POST requests are rejected. This also applies whenever a task view or a resumed task derives the configuration again (`ProcessNodeService.deriveRuntimeConfiguration`). „Low-Code ausführen“ (`LowCodeActionNodeV1`) stays in the transaction for this reason: its script replaces all process data and may change attachment sets and data objects. A new function for scripts that changes data must call `ScriptChangeGuard.requireChangesAllowed()` first, and the service that saves its change in Prosuna must do so with `ScriptChangeGuard.save(...)`: the scripts of a submitted form stay allowed to change data, and this keeps them from doing so once the task has ended. Put only the write itself into it, not the preparation: it holds the instance lock, so a request in it would wait for its own check forever.

Staff can lock or terminate the instance during the call. A result that arrives for a locked instance is stored and the process continues after unlocking. A result that arrives after the task has ended is discarded and noted in the history. The platform never repeats an interrupted call, because its external effects are unknown: a task whose backend has not reported for five minutes fails with the history entry „Ergebnis unbekannt“ and staff decide whether to run it again. An instance with an executing task cannot be deleted, except by ending its test session.

Two results may contain more. The first task of an instance can return process data, because there is no earlier data that it could overwrite; the form trigger passes on the form data this way. A payment request (`ProcessNodeExecutionResultPaymentRequested`) can contain a communication request. The platform sends its message while it stores the result and keeps the receipt with the result, so a repeated attempt to store it does not send the message again. If the result can never be stored, the task fails and the history states that the message was sent. Before a node creates something at another system that staff may have to look for, such as a payment, it stores the reference with `context.recordRuntimeData(...)`. If whether the call is still needed depends on a state that others change under the instance lock, such as the confirmation of an earlier payment, pass a supplier: it decides under the lock, in the transaction that stores the reference. Messages about a request that may already have reached the other system carry the marker `ProcessHistoryExecutionNotices.DETAILS_KEY`, so they stay visible after a restart.

A staff event that has to wait for an external service returns `ProcessNodeExecutionResultExternalCall`. The event validates the inputs and prepares the call, and its result contains the runtime and node data to keep, including the inputs. After the commit, the platform runs the call in the same request with the status `Executing`, but without a transaction or the lock, and stores its result in a second transaction. The rules above apply to the call as well. If it fails, the task returns to its previous status with the stored inputs and the staff member sees the error. A payment that the call has recorded stays on the task as well, because repeating the event must not create another one. `PaymentTaskAttemptService.requestPayment(...)` therefore uses a payment that the task has already requested, and it refuses to create another one while the outcome of the first is unknown. The view must show the result of `findExistingPayment(...)`, and its event removes `PAYMENT_TRANSACTION_KEY` and `PAYMENT_REQUEST_ID` from the runtime data only after staff have confirmed that they checked the payment at the provider.

`PROSUNA_PROCESS_EXECUTION_CONCURRENCY` (default 4) limits how many of these nodes one backend runs at the same time. Each of them can need two database connections for a moment, for example when the platform has stored that a node failed and then deletes the files of this node. If you raise the value, keep `PROSUNA_DB_MAX_POOL_SIZE` well above twice as many. On shutdown, running nodes get `PROSUNA_PROCESS_EXECUTION_SHUTDOWN_TIMEOUT` (default `PT25S`) to finish and to store their outcome. Nodes that still run are then interrupted, and the shutdown continues without waiting for them again. There is no guarantee that they can store their failure before the database connections close. If they cannot, their task ends like one of a crashed backend, with „Ergebnis unbekannt“ about five minutes after its last report. Spring limits this phase of the shutdown to five seconds more than the timeout, so it does not cut the timeout short and `spring.lifecycle.timeout-per-shutdown-phase` does not have to be raised as well. These seconds are an upper bound, not time reserved for interrupted nodes. The container platform must allow more time than both, as the example Compose files do with `stop_grace_period: 45s` for the default. Raise that limit together with the timeout.

# Process Node Ports

Implement `ProcessNodeDefinition.getPorts(@Nonnull NodeConfig configuration)` to return the outgoing connections available for a node's authored configuration. The former parameterless method is no longer supported; rebuild external plugins against the new interface and deploy matching backend and frontend versions together.

Use deterministic order and stable, unique keys of at most 32 characters. For configurable choices, store an explicit stable key in the configuration instead of deriving it from a label or row index. Fields determining the port set must use literal-only inputs; runtime variables, templates and expressions may decide which port is selected during execution, but must not change the available ports. Handle incomplete authoring configuration and null fields gracefully and report required configuration through the existing validation contract.

Implement `getDeadlines(configuration)` to offer an ordered list of `ProcessNodeDeadlineDefinition` values (empty by default). Each definition has a stable key (at most 32 characters), label, description and a provider-defined expiry `ProcessNodePort`. Deadline keys and all regular/expiry port keys must be unique. Fields determining the deadline list must also be literal-only and tolerate incomplete authoring values. Return ports without `deadlineKey`; the platform sets this read-only field on configured hard-deadline ports.

A node stores `deadlines: { [key]: { days, strict } }`. Durations are optional whole days from 1 to 3652; an absent duration means no deadline and `strict` defaults to false. The platform adds one expiry port per offered deadline with a duration and `strict: true`. Hidden settings remain stored but produce no ports. Every available port must be connected before publication. Switching to soft, clearing the duration or hiding a phase preserves existing connections as invalid edges until corrected. When an active hard deadline expires, the platform ends the task with the status `DeadlineExceeded`, stores the expiry details under the reserved element data key `_deadlineExceeded` and continues the process through the expiry port; later staff and customer changes to the task are rejected.

An execution result selects a phase through `setNewDeadlineKey(key)`. The handler validates that the phase is offered before communication or assignment side effects, calculates its date from phase entry using local business time and persists `deadline`, `deadlineKey` and whether the phase is hard (`deadlineStrict`) on the task. Only hard deadlines are expired by the deadline worker. Selecting an unconfigured phase clears these fields. A null result key preserves the current deadline, and selecting the already active key does not restart it. Autosave and polling results must leave the selection unset. Changes and removals produce a history-relevant event, and assignment emails see the updated date. Task completion retains the last deadline. An expiry port can only complete a task whose active deadline key matches that port.

Form and payment requests offer a message-dispatch deadline for manual preparation and a customer deadline starting with dispatch. Manual message/email nodes, manual tasks, approvals, data changes and manual instance assignments offer their corresponding staff phase. The form trigger offers a payment phase when a payment provider is configured and activates it only when payment is requested.

This replaces the former single node deadline and absolute execution-result override without compatibility conversion. Recreate development databases after pulling the consolidated development migrations; rebuild external plugins and update process exports to the new schema.

Provider metadata no longer contains `ports`. Node list, detail, create, update and import responses contain computed `ports`, `portResolutionProblems` and `deadlineDefinitions`. These fields are read-only and are not persisted or exported. Use `POST /api/process-nodes/resolve-ports/` with `{node, forImport, useInitialConfiguration}` to inspect a prospective node without saving it; process read permission is required. Set `useInitialConfiguration` for new nodes and `forImport` for imported nodes. Replacements resolve their actual replacement configuration. The response contains `{ports, problems, deadlineDefinitions}`.

The editor previews available deadlines from unsaved configuration and updates graph ports after saving. Edges referencing a removed port remain stored, are shown as unavailable connections, and prevent publication until corrected. A failed port resolution is an authoring problem, not a valid empty set. All backend connection checks and execution transitions use the shared authoring port resolution.

# Customer Task Invitations and Hand-offs

Use `ProcessNodeExecutionResultTaskAssignedCustomer.invite(identityId, message, taskLinkLabel)` to invite an existing process identity through the synchronous communication path. To transfer an active customer task to a different existing identity, return `handOffTo(identityId, message, taskLinkLabel, receipt)` with the node and process data to keep.

The runtime commits the hand-off data, new access key and pending invitation together. After commit, the worker makes up to three delivery attempts with the committed link while the assignment is current. A missing recipient or sending department, an unrecoverable execution error, or reaching the attempt limit fails the instance and records the reason in the history. The task stays open with its submitted data and assignment. Continuing the failed instance releases the same invitation for another round of delivery attempts. If the provider accepts the message before reporting a failure, a retry can send the same link again.

The assigned identity governs access to the active task and its attachments. Hand-off supports tasks with no attachment records of their own, because upload fields manage attachments by task. A node can display attachments of earlier tasks as trusted read-only references. The runtime clears the previous recipient's draft and returns the node's receipt to that recipient with the submission response. Keep the sequence of recipients and any domain results in the node. Set a deadline phase explicitly only when the hand-off should change it.

Use `ProcessNodeCustomerReceipt` for customer task completion confirmations. It renders a heading and text in the task page, following the payment confirmation pattern.
