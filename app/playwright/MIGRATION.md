# Verifying the test migration after a milestone merge

Use this guide on `feature/playwright-tests` when the developer asks for a check after merging
`milestone/5.0.0`. The developer handles merges, commits and pushes. Work locally and leave the
changes for review. Read [AGENTS.md](AGENTS.md) and the [QA guide](README.md) first.

The original scenarios ran on several feature branches. Their product changes arrive at different
times. Use the records below to identify newly runnable checks, regressions and outstanding work.
A fresh checkout contains the tests, their mapping and the information needed to continue.

## Current progress

The current mapping covers 400 original variants and 513 distinct checks, including existing regression
tests. Two export variants share one audit check. Other variants cover several independent outcomes.
Each of the 18 assignment states has a dialog check, a manual deletion check and a synchronization check.
The five pre-existing live E2E tests and ten desktop/mobile browser integration checks are outside these totals.

| Area | Originals | Live E2E | Isolated E2E | Vitest | JUnit | Last review | Status and next action |
| --- | ---: | ---: | ---: | ---: | ---: | --- | --- |
| `dynamic-assignment` | 95 | 93 | 52 | 1 | — | B | Partially verified. Run editor, permissions and persistence flows. |
| `data-review` | 78 | 72 | 6 | — | — | B | Blocked. Check node import and the attachment filter. |
| `automatic-tasks` | 67 | 1 | 66 | — | — | B | Blocked for the worker checks. Verify the short action separately. |
| `process-interventions` | 86 | 28 | 59 | 3 | 6 | B | Partially verified. Check real decisions, evidence and deadlines. |
| `process-export` | 36 | 36 | 10 | 3 | 1 | B | Partially verified. Check generated files, redaction and recovery. |
| `user-deletion` | 38 | 4 | 18 | 18 | 36 | B | Partially verified. Recheck the 17 differences below and run handover and identity flows. |
| **Total** | **400** | **234** | **211** | **25** | **43** | | |

### Verification history

Keep the latest review reference for each area in the table. Append a dated entry for each review.
Record the milestone commit included in the branch, test revision and any local changes, actual product
build, areas and selectors run, counts per level, unresolved checks and the next step. Keep entries
short and safe to share. Leave earlier evidence intact when a later run covers only part of an area.

**A · 2026-12-24** — Milestone `0d1d6a333`, test branch `802803000` with local test changes.
The unit checks used the local product source. No deployed product build was exercised.
Playwright discovered 238 live and 211 isolated tests. Both E2E suites await execution.
All ten browser integration checks passed. The focused run included surrounding tests in the same files.

| Level | Passed | Failed | Skipped | Mapped results within this run |
| --- | ---: | ---: | ---: | --- |
| Vitest | 63 | 3 | 0 | 22 passed, 3 failed |
| JUnit | 86 | 14 | 0 | 29 passed, 14 failed |

All 17 differences concern account deletion. Reproduce on the matching build before classifying a defect.

- The dialog and `manualDeletionRespectsUnfinishedAssignments` both allow deletion for tasks in
  `AwaitingCustomer` and `AwaitingPayment` and block it for `Restarted`. The checks expect the reverse.
  These are three failures at each level.
- `synchronizationPreservesNamesUntilHandover` marks the account deleted too soon for six task states
  (`Running`, `Paused`, `AwaitingPayment`, `AwaitingCustomer`, `InProgress`, `AwaitingStaff`) and five case
  states (`Created`, `Running`, `Paused`, `Failed`, `Locked`). Check immediate loss of access and retention
  of identifying details until handover independently.

**B · 2026-12-28** — Merged milestone `b18b3f383` into `bffa2bb81` at `b2d773adb` and reviewed the
test adjustments in this update. Both type checks, 16 QA checks, two mapping checks and ten browser
integration tests passed. The focused commands in section 3 reproduced the exact counts and 17 failures
from review A. The local report contained all 166 results. The synchronization service still calls
`purge` without checking assignments. Revisit the test setup when that service starts consulting
assignment state. The updated suggestions test exercised manual ID entry after a failed lookup.

Discovery found 239 live and 211 isolated E2E tests. Neither suite ran against an installation.
The development backend was unavailable and no disposable installation was provisioned.
Oversized evidence now has its own outcome. Use a positive attachment limit below 110 MiB to exercise it.
Recheck the anonymous intervention and export requests, ZIP directory entries and cleanup against a
matching build. `SyncLauncher` compiled. `FaultLauncher` still requires the worker APIs listed below.

## Run a review

### 1. Identify what changed

From the repository root, inspect `git status --short --branch`, `git log --first-parent --merges`
and `git show -s --format='%h %p %s' <merge>`. Identify the milestone parent actually merged.
Compare it with the last reviewed milestone for each area using
`git diff --name-status <previous-milestone> <merged-milestone>`. Also review the resulting branch
diff and any local changes to tests, fixtures and product code. Preserve unrelated edits.
If the parentage is unclear, record the uncertainty. A remote branch tip can advance after a merge.

Check both frontends, API contracts, permissions, workers and shared fixtures. Include previously passing
areas affected by a shared change. Revisit open blockers independently and continue with the runnable
checks if one area is blocked. Confirm the deployed build separately before drawing conclusions about it.

### 2. Check the suites and the mapping

Run the following commands from `app/`. Use the [installation instructions](README.md#install) on a fresh checkout.

```sh
npm run typecheck
npm run test:playwright:typecheck
npm run test:qa:check
node --test playwright/migration/check.test.mjs
E2E_LOCAL_ONLY=0 npm run test:e2e -- --list
npm run test:e2e:isolated -- --list
npm run test:integration
```

The permanent QA checks cover discovery, titles, tags, isolation and reporting. Run the separate
mapping check explicitly after every merge. It compares all entries in [coverage.json](migration/coverage.json)
with discovered Playwright titles, Vitest and JUnit declarations and the corresponding unit report guides.
It flags a drop below 513 distinct checks. Also review changes to the mapping in Git.
Source inspection can run even when product dependencies prevent compilation.
Only an executed test provides a product result.

Use `area`, `file` and the full original `title` together to identify a variant. Old codes can repeat.
Each `targets` entry names a level, repository path and test title or Java method. A bracketed number
is a one-based Surefire invocation. Review the actual assertions and parameter values when a check moves.
Preserve every original condition, including cancellations, failure modes, permissions and cleanup.
Update existing targets for intentional renames, moves or splits. Keep unrelated new tests out of this
file. Investigate missing targets before changing the mapping. Never drop a target to make the check pass.

### 3. Run the component and service checks

Use Vitest for independent UI states and JUnit for service decisions. Keep end-to-end outcomes in
Playwright when they depend on real interaction between the UI, services, workers or participants.
These commands select all mapped unit files. For a smaller review, select the relevant files and classes
and use only the requested levels on import. Run each command separately so a failure leaves the other
checks and the report import available. Use a fresh ID for every run.

```sh
run=qa-$(date -u +%Y%m%d%H%M%S)
npm test -- src/modules/nocode/hooks/use-assignment-suggestions.spec.tsx \
  src/modules/process/dialogs/process-instance-export-dialog.spec.tsx \
  src/modules/process/pages/details/process-instance-details-page-index.spec.tsx \
  src/modules/users/pages/user/details/user-deletion-status.integration.spec.tsx \
  --reporter=default --reporter=json --outputFile.json=test-results/qa/$run/vitest.json
(cd ../backend && mvn --batch-mode \
  -Dtest=ProcessInstanceLifecycleServiceTest,ProcessInstanceExportServiceTest,UserDeletionStatusTest \
  -Dsurefire.reportNameSuffix=$run test)
npm run test:qa:report -- "$run" vitest junit
```

Compare the selected files, classes and invocations with the results. A build failure can leave a partial
report. The import returns a nonzero exit code for failed or incomplete runs and still writes the report.

### 4. Run newly available flows and affected regressions

Use the area names in the table as directory filters. Check the selection with `--list` first.
The example selects the live and isolated export checks. Narrow the selection to a file or title when
only part of the area is available. Keep a record of what remains.

```sh
area=process-export
E2E_LOCAL_ONLY=0 npm run test:e2e -- "$area/" --list
npm run test:e2e:isolated -- "$area/" --list
```

Inspect the requirements in the selected specs. Add `--grep @database` or another requirement tag
to either discovery command to see which tests need it.

- **Live.** Confirm the running installation, dedicated account, synthetic data and explicit write
  approval for the exact origin. Check the [required tags](README.md#test-requirements) for the selected
  tests. Run `E2E_LOCAL_ONLY=0 npm run test:e2e -- "$area/" --repeat-each=2` when ready.
- **Isolated.** Use the [isolated setup](README.md#isolated-e2e-runs) for database changes, interrupted
  requests, restarts or controlled services. On an already verified disposable installation, run
  `npm run test:e2e:isolated -- "$area/" --repeat-each=2`. Only with explicit provisioning approval
  and the required development dependencies, use
  `bash playwright/infrastructure/isolated-run.sh "$area" --repeat-each=2` instead. The runner reuses
  the local identity provider. Verify disposable accounts, mail sink, storage and database permissions.

Never start services, change the developer's environment, grant permissions or enable writes to unblock
a run without explicit authorization. Never point isolated checks at a shared installation.
Missing prerequisites can cause skips even when the command succeeds. Count repetitions separately
from distinct targets. Inspect setup, assertions and cleanup in both repetitions. Verify ownership by ID
and unique marker before cleaning any remaining test data. Report unexpected changes to unrelated records.

### 5. Classify results and update this file

| Status | Evidence and action |
| --- | --- |
| Pending | No execution or assessment yet. Name the next check. |
| Blocked | Identify the missing product capability, build, service, account or approval. Record skips and incomplete runs here. |
| Partially verified | Record the passing subset and list the remaining files or specific tests with their reasons. |
| Test issue | Fix clear technical problems in selectors, fixtures or API calls when the intended behaviour is unchanged. Rerun the affected checks and review the diff. |
| Product finding | Reproduce on the matching product build and prepare a separate ticket with expected and observed behaviour. Leave product fixes to a separate change. |
| Verified | All mapped outcomes for this area passed, including both E2E repetitions and cleanup. |

If a requirement is ambiguous, keep the assertion and flag the decision for review. Never weaken a check,
add retries or hide a failure with a skip. For mixed results, identify each open check by level, file and
title or method with its parameter. Record new regressions and resolved blockers in the history.

Review [the local QA history](README.md#reading-results-and-preparing-a-ticket) at
`app/playwright-report/qa/index.html`. Prepare English Markdown and reviewed screenshots for reproducible
findings. Keep German control labels intact. Leave raw logs, images, credentials, internal links and personal
data out of Git. Return a local summary of new passes, corrections, outstanding findings, blockers, report
locations and next steps. Leave ticket submission and publication to the developer.

## Area-specific prerequisites and earlier observations

Numbers below resolve the optional `findings` values in the mapping within each area. They identify
observations from earlier builds. Confirm them on the current build before reporting a regression.

### Dynamic assignment

Check the four editor modes and saved preferences, candidate permissions, reassignment, persistence
and existing configurations. Check suggestions with `use-assignment-suggestions.spec.tsx`.
Verify Mailpit and the local identity administrator for tagged flows.

1. In `assignment-eligibility.spec.ts` and `assignment-permissions.spec.ts`, verify the UI and direct
   request exclude a person who can edit tasks but lacks permission to reassign the case.
   A rejected request must preserve the existing assignee.

### Data review

The milestone lacks `de.aivot.core.data_review`. Check the import in [the review fixture](fixtures/data-review.ts)
with `assignmentContext_selection`, the review and correction deadlines and their outgoing ports.
Confirm that the attachment endpoint distinguishes `replaced=true` from `replaced=false` for one case.
Verify the dedicated mailbox, denied account and participant identities where tagged.

1. Agreed values stay protected in later rounds unless staff explicitly reopen them for fresh consent.
2. Every field in nested repeating groups can be assessed separately.
3. At a strict correction deadline the participant link stops accepting changes and the case follows
   the expiry path. The earlier retest was blocked during import.
4. Enabled downloads in read-only single-file fields are accessible as enabled controls.
5. Existing attachments in locked nested groups remain downloadable to authorized participants.
6. Accepting immediately after a date edit saves the visible value.

### Automatic tasks

Run `short-action.spec.ts` independently. All three tasks should complete without an extra wait.
The browser check observes their final states. Once the worker changes arrive, also verify in a worker
test that the short action completes directly without entering the execution queue.
Only the text completion and structured AI transformation flows expect `Executing`. A pending
payment follows its own status transitions. The isolated runner compiles [FaultLauncher](infrastructure/FaultLauncher.java)
for this whole area. The baseline lacks the execution queue, pending execution and recovery APIs.
Verify `EXECUTION_QUEUE`, `ProcessWorker.PendingExecution`, `runExecution`, `failInterruptedExecution`
and `checkExecutions` against the merged worker. Use controlled local providers and trusted test TLS.

1. An open history view reflects a late response without reopening the task.
2. An unavailable output snapshot must not appear as deleted data.
3. Warnings after a restart stay attached to the original attempt.
4. A new request includes only attachments from that attempt.
5. A committed AI response stays consistent with the final task status after connection loss.

### Process interventions

Keep cancelled and confirmed lock, unlock and termination actions in the browser. Check blank,
overlong and 4,087-character notes in `process-instance-details-page-index.spec.tsx` and
`ProcessInstanceLifecycleServiceTest`. Verify evidence, permissions and deadline handling. Use the
isolated payment simulator and dedicated attachment storage for payment and retention scenarios.

1. Closing a test session during a task transition must finish cleanup without a version conflict.
   Check the test case, attachments and evidence even if the assertions passed.

### Process export

Check ZIP and PDF contents alongside `process-instance-export-dialog.spec.tsx` and
`ProcessInstanceExportServiceTest`. Use Python 3 and `pdftotext` or Ghostscript. For size limits,
match `PROSUNA_E2E_EXPORT_LIMIT_BYTES` to `PROSUNA_EXPORT_MAX_UNCOMPRESSED_SIZE` (128,000–8,000,000 bytes).
For recovery, verify the disposable backend actually uses the proxy on `PROSUNA_E2E_GOTENBERG_PROXY_PORT`
with `PROSUNA_E2E_GOTENBERG_TARGET_URL` pointing to the local renderer.

1. A later HTTP response preserves the earlier snapshot and shows the change between them.
2. Exported notes keep their text and replace task access keys with `[entfernt]`.
3. Payment evidence keeps the business reference while excluding internal keys and payment links.
   Earlier retests recorded fixes for items 2 and 3. Retain both regression checks.

### User deletion

Check all 18 assignment states in `user-deletion-status.integration.spec.tsx` and
`UserDeletionStatusTest`. Test handover in the live suite. Use [SyncLauncher](infrastructure/SyncLauncher.java)
and disposable identities for provider-side removal, synchronization and loss of access.
Revisit the exact differences in the verification history.

1. Rejected deletion must explain which unfinished work blocks the action, including an assignment
   added after the confirmation dialog opened.

## Retire the migration material

After every mapped outcome has been exercised on an appropriate build, reconcile the mapping and
review remaining failures. Resolve test issues and record any confirmed product defects separately
with reproduction steps and a follow-up check. Do not mark a failing area as verified.
Once the developer accepts the review, remove this guide, `migration/coverage.json` and
`migration/check.test.mjs` together. Rerun the permanent QA checks, type checks, both discovery commands
and browser integration. Reimport a known unit run and compare the manual instructions and outcomes.
