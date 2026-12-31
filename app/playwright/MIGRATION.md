# Verifying the test migration after a milestone merge

Use this guide on `feature/playwright-tests` when the developer asks for a check after merging
`milestone/5.0.0`. The developer handles merges, commits and pushes. Work locally and leave the
changes for review. Read [AGENTS.md](AGENTS.md) and the [QA guide](README.md) first.

The original scenarios ran on several feature branches. Their product changes arrive at different
times. Use the records below to identify newly runnable checks, regressions and outstanding work.
A fresh checkout contains the tests, their mapping and the information needed to continue.

## Current progress

The current mapping covers 651 original variants and 773 distinct checks, including existing regression
tests. Two export variants share one audit check. Other variants cover several independent outcomes.
Each of the 18 assignment states has a dialog check, a manual deletion check and a synchronization check.
All 11 task states also have an isolated handover or rejection scenario.
The five pre-existing live E2E tests and ten desktop/mobile browser integration checks are outside these totals.

| Area | Originals | Live E2E | Isolated E2E | Vitest | JUnit | Last review | Status and next action |
| --- | ---: | ---: | ---: | ---: | ---: | --- | --- |
| `dynamic-assignment` | 95 | 93 | 52 | 1 | — | D | Partially verified. Run editor, permissions and persistence flows. |
| `data-review` | 78 | 72 | 6 | — | — | D | Blocked. Check node import and the attachment filter. |
| `automatic-tasks` | 75 | 1 | 74 | — | — | D | Blocked for the worker checks. Verify the short action and history separately. |
| `process-interventions` | 86 | 28 | 59 | 3 | 6 | D | Partially verified. Check real decisions, evidence and deadlines. |
| `process-export` | 36 | 36 | 10 | 3 | 1 | D | Partially verified. Check generated files, history, redaction and recovery. |
| `user-deletion` | 40 | 4 | 29 | 18 | 36 | D | Partially verified. Recheck the 17 differences below and run handover and identity flows. |
| `k1-findings` | 241 | 29 | 196 | 12 | 4 | E | Partially verified. All mapped unit checks passed. Use the directory filters below for the browser flows. |
| **Total** | **651** | **263** | **426** | **37** | **47** | | |

The table groups checks by original area. For isolated runs, select `data-history/` separately.
It contains 14 checks from `automatic-tasks` and two from `process-export`, leaving 60 and eight
respectively in the original isolated directories.

The source area `k1-findings` includes K1 and K2 scenarios. It has no matching test directory.
Use these filters for the 241 variants. Select each directory separately in the indicated suites.

| Directory filter | Live E2E | Isolated E2E | Other checks |
| --- | ---: | ---: | --- |
| `organization/` | — | 6 | 5 Vitest for retrying the chart |
| `department-deletion/` | 12 | 9 | 1 Vitest for a failed deletion check |
| `data-objects/` | 13 | 3 | |
| `configuration/` | 4 | 1 | 2 JUnit for system settings |
| `public-directory/` | — | 5 | |
| `select-lists/` | — | 6 | |
| `account-overview/` | — | 5 | 6 Vitest for search and the empty task panel |
| `notifications/` | — | 11 | 2 JUnit for personal settings |
| `assignment-mails/` | — | 20 | |
| `user-sync/` | — | 3 | |
| `storage/` | — | 41 | |
| `file-search/` | — | 86 | |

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

**C · 2026-12-29** — Same milestone `b18b3f383`, test branch `5bf2dd6f7` with local test changes.
Compared all six source suites. Added eight history and two account deletion variants, plus nine
isolated handover checks for existing task states. Extended the two pending task checks, HTTP history
comparisons, account verification and deletion messages. Both type checks, 17 QA checks, two mapping
checks and ten browser integration tests passed. `SyncLauncher` compiled against the local backend classes.
Discovery found 239 live and 230 isolated checks, including 16 in `data-history/` and 29 in isolated
`user-deletion/`. No installation was provisioned or exercised. Unit results remain those of B.
Run both areas on a matching build and revisit the pending worker and account checks.

**D · 2026-12-29** — Merge `6a0032fcc` includes milestone `651000e47` and test revision `5bf2dd6f7`.
Local test changes combine 400 shared originals, ten additional history and deletion scenarios from C
and 239 administration, notification and storage variants. The new tests use the shared fixtures and
separate live and disposable installations. Review the current source, including local edits, before
attributing any failure to the milestone. No deployed product build was exercised.

Both type checks, the permanent QA checks, both mapping checks and all ten desktop/mobile browser
integration checks passed. Discovery found 268 live and 424 isolated tests. Both E2E suites await
execution. The focused run in section 3 used the local product source and included surrounding tests.

| Level | Passed | Failed | Skipped | Mapped results within this run |
| --- | ---: | ---: | ---: | --- |
| Vitest | 78 | 3 | 0 | 34 passed, 3 failed |
| JUnit | 99 | 14 | 0 | 33 passed, 14 failed |

The local unit report includes all 194 results. The 17 differences from A remain in the deletion
dialog and service. All 16 newly mapped unit checks passed. `SyncLauncher` compiled. `FaultLauncher`
still lacks `EXECUTION_QUEUE`, `PendingExecution` and `checkExecutions` on this source revision.
Run history independently of the AI launcher. Recheck assignment permissions, history snapshots and
the public directory on a matching build. See the observations below before running the new areas.

**E · 2026-12-29** — Test revision `a0a4868cd` with local changes, same milestone as D.
Reviewed the file picker changes in `a92857c12` and `f13f3ec4e`. The picker on this branch still uses
the earlier lookup. Updated seven image scenarios and added two file selections, bringing
`file-search/` to 86 scenarios. The Playwright type check, 22 QA checks, both mapping checks and
all ten desktop/mobile browser integration checks passed. Discovery found 268 live and 426 isolated
tests. Neither E2E suite ran against an installation. Verify the nine cases below on a matching
disposable build. Unit results and other areas retain the evidence from D.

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
It flags a drop below 773 distinct checks. Also review changes to the mapping in Git.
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
  src/modules/system/pages/organization-chart.spec.tsx \
  src/modules/departments/pages/details/departments-details-page-index.spec.tsx \
  src/shells/staff/components/shell-search-dialog.spec.tsx \
  src/modules/dashboard/components/dashboard-tasks-panel.spec.tsx \
  --reporter=default --reporter=json --outputFile.json=test-results/qa/$run/vitest.json
(cd ../backend && mvn --batch-mode \
  -Dtest=ProcessInstanceLifecycleServiceTest,ProcessInstanceExportServiceTest,UserDeletionStatusTest,UserConfigServiceTest,SystemConfigServiceTest \
  -Dsurefire.reportNameSuffix=$run test)
npm run test:qa:report -- "$run" vitest junit
```

Compare the selected files, classes and invocations with the results. A build failure can leave a partial
report. The import returns a nonzero exit code for failed or incomplete runs and still writes the report.

### 4. Run newly available flows and affected regressions

Use the directory filters in [Current progress](#current-progress). Include `data-history/` for changes to automatic
tasks or exports. Check the selection with `--list` first.
The example selects the live and isolated export checks. Narrow the selection to a file or title when
only part of the area is available. Keep a record of what remains.

```sh
area=process-export
E2E_LOCAL_ONLY=0 npm run test:e2e -- "$area/" --list
npm run test:e2e:isolated -- "$area/" --list
npm run test:e2e:isolated -- data-history/ --list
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

The milestone in D uses the node's required permissions for assignment options and reassignment.
Keep the extra reassignment permission specific to the manual case assignment task. Recheck the
regular task and automatic assignment separately. Verify that tasks awaiting a customer do not
appear as unassigned staff work.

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

### Case data history

Run [data-history](isolated-e2e/data-history/) with the ordinary backend, both built frontends and
the export tools below. The local HTTP service provides controlled responses without the AI launcher.
Use `--grep-invert @database` for 14 scenarios, then `--grep @database` with explicit approval for
the two overwritten snapshots. All 16 original variants passed on `24fad922b` in a separate review.
Confirm the following on the merged build.

- Compare the initial submission, saved task values, “Datenänderungen anzeigen” and the history
  package. Check flat and nested fields, individual rows, wildcard copies, an unmapped request,
  a staff edit, 800 records and a retry after HTTP 503. Check both HTTP exports for redaction.
- For overwritten snapshots, preserve the stored value on read and export. Compare “Elementdaten”
  or the initial submission separately. Two genuinely identical responses also show no change.
  Equal snapshots alone are insufficient evidence of lost data.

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
Use `assignment-status.spec.ts` and `pending-response.spec.ts` for all 11 task states. Check the
assignment after each attempt and deletion after handover. For `delete-account.spec.ts`, verify the
lock hint, rejection of both transfers and deletion, then unlock and hand over both assignments.
In `identity-synchronization.spec.ts`, verify that one stale list entry cannot restore access or
duplicate the audit event. The individual account lookup must still use the real test provider.

1. Rejected deletion must explain which unfinished work blocks the action, including an assignment
   added after the confirmation dialog opened.
2. A task in `Paused` previously rejected reassignment despite being listed as open. An earlier
   retest on `90a920ba5` confirmed successful handover with the status preserved. Set this task
   status only on the disposable database. Keep the case running. A locked case is a separate check.

### Administration, notifications and storage

Use the directory filters above and check [the isolated prerequisites](README.md#isolated-e2e-runs).
The `k1-findings` identifiers in the mapping identify the original examples. Use behaviour titles
and requirement tags for Playwright selection.

- Check organization chart permissions, department inheritance and deletion with and without access
  to managed processes. Run the bulk list and directory checks on a fresh disposable database.
  Leave “Öffentliches Formularverzeichnis deaktivieren” off. A disabled directory now returns HTTP 404.
- Verify object deletion, search, saved settings, preset audit events and filters through both the
  user interface and the API where specified. Keep historical rows and global settings isolated.
- Run `notifications/` and `account-overview/` with dedicated accounts. Run `assignment-mails/`
  with Mailpit and the SMTP relay. Use the directory relay for `user-sync/`. Check the operator
  account after the 999, 1000, 1005 and 2001 account scenarios and after omitting one entry.
- For `storage/` separate local folders, WebDAV and credentialed S3 checks. List `@s3-admin`
  separately before requesting access. For `file-search/` confirm the frontend and backend support
  paged search with sorting. The explorer in D still requests a single result set. Recheck changing
  permissions, late responses, path names, folder selection and image publication independently.

After the file picker changes arrive, preview both affected files from `app/`. Use the same filter
with the disposable runner in section 4 and `--repeat-each=2` after provisioning is approved.

```sh
npm run test:e2e:isolated -- file-search/ --grep 'file-selection\.spec\.ts|images-and-destinations\.spec\.ts' --list
```

- For `K1-30-44`, `K1-30-58`, `K1-30-59` and `K1-30-60`, deny or delay the read by key after
  confirmation. For `K1-30-68`, delay the initial read on selection. For `K1-30-66`, trigger renewal
  on the second read and check that cancelling prevents publication by path. For `K1-30-65`,
  a trailing space must prevent both lookups.
- For `K1-30-78` and `K1-30-79`, synchronize a file with a semicolon in its name from local storage.
  Selecting a current row must work without reading by path. Rename the file while the list is open.
  A stale row may trigger a path lookup. Verify the warning, refreshed list and successful second click.

Earlier observations require a fresh execution on the relevant product build.

1. `K1-28-08` was the only failure in an earlier run of 169 variants. A manual task reassignment
   succeeded despite mail delivery failing. The event log recorded the error but “Verlauf des Vorgangs”
   did not show it under the task. Keep both checks. The expanded set of 241 has no joint E2E result yet.
2. `K1-30-36` checks a different file identifier during confirmation. A separate review of `77a0bea05`
   reported publication of replacement content when the identifier and modification time stayed
   unchanged but the size changed. Manually repeat that additional condition with synthetic images before
   closing the finding. The same review flagged stale folder targets, a stalled publication, ambiguous
   paths and file names, stale privacy or permission indicators, restoring folders, switching themes
   and clicks during dismissal. Check these observations separately. They do not all have individual
   automated cases in the source inventory.

## Retire the migration material

After every mapped outcome has been exercised on an appropriate build, reconcile the mapping and
review remaining failures. Resolve test issues and record any confirmed product defects separately
with reproduction steps and a follow-up check. Do not mark a failing area as verified.
Once the developer accepts the review, remove this guide, `migration/coverage.json` and
`migration/check.test.mjs` together. Rerun the permanent QA checks, type checks, both discovery commands
and browser integration. Reimport a known unit run and compare the manual instructions and outcomes.
