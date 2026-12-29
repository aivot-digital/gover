# Playwright tests for Prosuna

Choose the smallest test that demonstrates the behaviour. The three Playwright suites use Chromium.

**Browser integration** — Playwright serves the built frontend and supplies predefined API responses.
Use these tests to check how the page reacts to a particular response. You can run them without starting Prosuna.

**Local end-to-end (E2E)** — A running Prosuna installation answers the browser’s requests.
Use these tests to check whether the frontend, backend and other services work together.

**Isolated E2E** — A disposable installation handles real requests. Use this suite when a complete flow
requires database changes, interrupted requests, a backend restart or controlled services.

**Local** means you start the test on your computer. Prosuna can run on your computer or on a shared QA server.

Run commands from `app/`.

| What do you want to check? | Command | What do you need? | Where does it run? |
| --- | --- | --- | --- |
| How does the page react to a specific server response? | `npm run test:integration` | Chromium. The command builds the customer frontend. | Locally and in GitHub Actions |
| Does a flow survive a controlled failure or restart? | `npm run test:e2e:isolated` | A verified disposable installation and explicit approvals | Locally |
| Do the browser and a running Prosuna installation work together? | `npm run test:e2e` | Chromium and a running development or QA installation | Locally |

To list the current tests without opening Chromium, run `npx playwright test --list` for browser integration
or add `-- --list` to either E2E command. In the commands below, replace `<file>.spec.ts` or `<test title>`
with a file name or test title from the list.

For component states use `npm test` with Vitest and jsdom. For service decisions use JUnit in `backend/`.
Both run in CI.

## Install

Use the Node.js version from the [development guide](../../development/README.md).
Install the dependencies and the Chromium version that matches the Playwright package.

```sh
npm ci
npx playwright install chromium
```

On Linux, use `npx playwright install --with-deps chromium` if system libraries are missing.
Run `npm run test:playwright:typecheck` to check all three suites, their fixtures and configurations.

## Reading results and preparing a ticket

Double-click **`app/playwright-report/qa/index.html`** in the project folder. This local file is generated
when a run finishes. Select a timestamp, filter by status, area or level, or search for a word or tag.
Expand a check to see preconditions, numbered steps, the expected behaviour and the recorded result.
English instructions retain the German labels you see in the product. A failed setup or cleanup can leave
the product outcome unknown. A skipped, interrupted or incomplete check gives no assurance of success.

1. Repeat the steps with synthetic data. Ask the operator for any indicated technical setup.
2. Select **Copy Markdown** or **Download Markdown**. Paste the text into the issue description,
   use the first line as the subject and confirm the actual result, version and impact.
   If clipboard access is blocked for local files, copy the selected text with Ctrl+C or ⌘C.
3. Review each picture and select it to download the PNG for the ticket. Attach only relevant, safe pictures.
   Nothing is sent to project management automatically.

Each `runs/<timestamp>-<id>/` contains an offline `index.html`, `issues/*.md` and the available
`screenshots/*.png`. You can copy just the run HTML file for offline viewing. It embeds the pictures and ticket text. Authentication, unreviewed content
and checks without a safe visible region have no screenshots. The separate Playwright HTML report
is for technical investigation. Keep both reports private and outside version control.
The history has no automatic expiry. To remove an old run locally, delete only its directory.
The next run rebuilds the history. Set `QA_PRODUCT_VERSION` to the tested release if known.
The Git revision identifies the test source and may differ from the deployed version.

The default Playwright commands produce the QA history. `--list` and a custom `--reporter` override
are for discovery or diagnostics. Run `npm run test:qa:check` to check reporting, isolation safeguards
and test discovery without accessing a running application. It checks both E2E suites for duplicate
titles within a file and incompatible tags, such as `@smoke` with `@writes` or `@restart` in the regular suite.

### Including Vitest and JUnit results

Use a fresh ID for every run. The following example collects the two account-deletion test files.
Run the import even when the tests fail. The importer returns a nonzero status for failures or incomplete results.

```sh
run=qa-$(date +%Y%m%d%H%M%S)
npm test -- user-deletion-status.integration.spec.tsx --reporter=default --reporter=json --outputFile.json=test-results/qa/$run/vitest.json
(cd ../backend && mvn --batch-mode -Dtest=UserDeletionStatusTest -Dsurefire.reportNameSuffix=$run test)
npm run test:qa:report -- "$run" vitest junit
```

Specify just `vitest` or `junit` for a single level. Only the matching JSON and suffixed Surefire XML
files are read. A missing requested level is marked incomplete. For checks without reviewed manual
steps, the report directs testers to the test team. Raw logs and assertion payloads stay in the original reports.

## Browser integration

```sh
npm run test:integration
npm run test:integration:report
```

`npm run test:integration` builds the customer frontend and runs the integration suite in desktop Chromium
and in Chromium with a mobile viewport and touch emulation.

The tests intercept requests for the entire browser context so new tabs and reloads use the same responses.
Unexpected requests fail the test.
No running server, database, test account or E2E configuration is required.

After building once, use the [default configuration](../playwright.config.ts) for faster iteration.
Rebuild after changing application code.

```sh
npx playwright test --project mobile --ui
npx playwright test --project desktop --grep "<test title>"
```

The [frontend workflow](../../.github/workflows/test-frontend.yml) runs the integration suite in parallel
with the Vitest shards, type and editor checks, and asset tests. All jobs must pass for
`Run frontend checks` to succeed.
CI uses one worker and retries a failure once for diagnosis.
A flaky result still fails the job. Download the `playwright-integration` artifact within seven days
of a failed test run. Extract it and open the HTML report with `npx playwright show-report <directory>`
to inspect the screenshots and traces.

## Local E2E tests

Use a development or QA installation approved for testing and synthetic data only. For a shared QA
installation you only need the repository, Node.js and Chromium locally. To run Prosuna locally,
follow the [development guide](../../development/README.md). Playwright leaves service startup to you.

Copy [`.env.e2e.example`](../.env.e2e.example) to `.env.e2e` if the file does not exist yet.
Shell variables take precedence. Restart the Playwright UI after changing the settings.

| Variable | Purpose |
| --- | --- |
| `E2E_BASE_URL` | Shared origin for both frontends and the API, without a path. Defaults to `http://localhost:9595`. Remote installations require HTTPS. |
| `E2E_STAFF_USERNAME`, `E2E_STAFF_PASSWORD` | Dedicated QA account in the Keycloak `staff` realm. Leave both blank to run only anonymous tests. Quote values containing spaces or `#`. |
| `E2E_KEYCLOAK_ORIGIN` | Set only when Keycloak uses a separate trusted HTTPS origin. Omit the path. |
| `E2E_WRITE_ORIGIN` | Leave blank to skip tests that modify application data. To enable them, enter the exact test origin including the scheme, host and port. |

Start with `npm run test:e2e:smoke`. To inspect an anonymous test in
[Playwright UI mode](https://playwright.dev/docs/test-ui-mode), run
`npm run test:e2e:ui -- "<file>.spec.ts"` and click the play button.

**UI mode enables live traces even when the configuration sets `trace: 'off'`.**
Traces can contain credentials and session tokens from network requests. Run tests that sign in
from the command line or use headed mode to watch the browser.

| Command | Purpose |
| --- | --- |
| `npm run test:e2e:smoke` | Run the short checks tagged `@smoke` |
| `npm run test:e2e` | Run the regular E2E suite with the configured permissions |
| `npm run test:e2e -- --list` | List tests without launching Chromium |
| `npm run test:e2e:headed -- "<file>.spec.ts"` | Watch the tests in one file in a visible browser |
| `npm run test:e2e:debug -- "<file>.spec.ts"` | Step through the tests in one file in the debugger |
| `npm run test:e2e:report` | Open the last E2E report |

### Test requirements

| Tag | What it means |
| --- | --- |
| `@smoke` | A quick check that leaves application data unchanged. |
| `@requires-auth` | The test needs a dedicated staff account. |
| `@writes` | The test changes application data. Set `E2E_WRITE_ORIGIN` to the exact test origin to enable it. |
| `@requires-denied-staff` | A second staff account lacks the tested permission. Configure `E2E_DENIED_STAFF_USERNAME` and `E2E_DENIED_STAFF_PASSWORD`. |
| `@mailpit` | `E2E_MAILPIT_URL` points to the dedicated test mailbox origin. Only use synthetic recipients. |
| `@requires-oidc` | Dedicated provider and participant accounts, configured below. |
| `@isolated` | Run only via the separate isolated E2E configuration. All isolated scenarios require staff credentials and write approval. |
| `@database` | Direct access to the matching disposable database, with `PROSUNA_E2E_DB_MUTATIONS=1`. |
| `@fault-injection` | Controlled interruptions, altered requests or simulated service failures. |
| `@restart` | Stop, crash or restart the disposable test backend. |
| `@external-service` | A controlled local dependency such as a payment or AI test provider. |
| `@identity-admin` | Explicit administration of synthetic accounts in a disposable local identity provider. |
| `@s3` | Access to the disposable local S3 service with `E2E_S3_ACCESS_KEY` and `E2E_S3_SECRET_KEY`. Requires `@external-service`. |
| `@s3-admin` | Also creates temporary storage users and access policies. Requires `@s3` and separate approval with `E2E_S3_ADMIN_ENABLED=1`. |

For `@requires-oidc` supply `E2E_OIDC_PROVIDER_KEY` and `E2E_OIDC_PROVIDER_NAME`.
Set `E2E_OIDC_PARTICIPANT_EMAIL`, `E2E_OIDC_PARTICIPANT_PASSWORD`, `E2E_OIDC_WRONG_EMAIL`
and `E2E_OIDC_WRONG_PASSWORD`. Each account can also specify a `_USERNAME` in place of its email
for sign-in. Use two distinct accounts and a participant address under `.test` or `example.com`,
`example.net` or `example.org`. Verify the trusted Keycloak origin before entering credentials.

For sign-in, use a test account with a permanent password and no additional interactive steps.
Keep the installation's security settings intact. Check the test file for required modules and permissions.

Writes require staff credentials. For a single run against the default local installation, use this command
in a Unix shell.

```sh
E2E_WRITE_ORIGIN=http://localhost:9595 npm run test:e2e -- "<file>.spec.ts"
```

Check the skipped count. Playwright skips tests that need staff credentials or write access when those
settings are missing. If the run stops unexpectedly, check for leftover data. Before removing anything,
verify the ID and unique test marker of each record created by the run. The audit log retains the changes.
For process tests, use a backend with the department deletion check. Cleanup leaves the department
in place if the check is unavailable or the department still manages processes.

### Isolated E2E runs

The [isolated configuration](../playwright.isolated-e2e.config.ts) selects `isolated-e2e/`.
Tags describe the infrastructure and allow filtering within that directory.
`npm run test:e2e -- --grep @database` cannot select isolated files.

```sh
npm run test:e2e:isolated -- --list
npm run test:e2e:isolated -- --grep @restart --list
npm run test:e2e:isolated -- storage/ --grep @s3-admin --list
npm run test:e2e:isolated -- storage/ --grep-invert @s3-admin --list
npm run test:e2e:isolated -- assignment-mails/ --grep @fault-injection --list
npm run test:e2e:isolated -- data-history/ --grep-invert @database --list
npm run test:e2e:isolated -- process-interventions/ --grep @database
npm run test:e2e:isolated:report
```

The test command expects the installation to be running. Use a disposable loopback installation with
`E2E_BASE_URL`, `E2E_WRITE_ORIGIN` and `E2E_ISOLATED_ORIGIN` all set explicitly to its exact origin.
Set `PROSUNA_E2E_ISOLATED_STORAGE_ENV` to its unique `dza_` identifier followed by 12 lowercase hex digits.
Browser and API checks must both see this environment and the same API origin before login.
Database tests additionally require the identical `PROSUNA_E2E_DB_NAME` and explicit database approval.
For identity administration configure `E2E_KEYCLOAK_ADMIN_ORIGIN`, `E2E_KEYCLOAK_ADMIN_REALM`,
`E2E_KEYCLOAK_ADMIN_CLIENT_ID` and `E2E_KEYCLOAK_ADMIN_CLIENT_SECRET` for a local test service account.

**Operator setup.** The optional [disposable runner](infrastructure/isolated-run.sh) provisions a temporary
backend, proxy, storage, database and RabbitMQ virtual host for one area. It reserves an empty dedicated
Redis database (15 by default, 13–15 for automatic task slots) and clears the reserved database during
cleanup. Use only a development stack with disposable infrastructure, isolated test identities and a test
mail sink. The runner reuses the local identity provider. It does not create a new Keycloak realm.

Build the current backend and frontends first. Have the development dependencies and local frontend
proxy ready. The runner uses Docker Compose, a JDK, an offline Maven classpath, OpenSSL, Node and Bash.
It compiles the required launcher before reserving Redis or creating the database and RabbitMQ virtual host.
Export the three approvals above for `http://localhost:9595` and the dedicated staff username (email)
and password in the shell. The runner reads these before Playwright loads `.env.e2e`.
Only when explicitly provisioning a disposable installation, run for example
`bash playwright/infrastructure/isolated-run.sh automatic-tasks --grep @restart`.
Approve database access separately for tests that need it. Never point these settings at shared data.

Use `bash playwright/infrastructure/isolated-run.sh data-history` for case history, output mappings
and HTTP export checks. This area uses the regular backend, both frontend builds and controlled
local HTTP responses. Optionally set `PROSUNA_E2E_GOTENBERG_PORT` to the port of a local renderer
on 127.0.0.1. Use `--grep-invert @database` to exclude the two overwritten snapshot scenarios.

Use `bash playwright/infrastructure/isolated-run.sh user-deletion` for staff account handovers
and synchronization. The stale directory check uses `@fault-injection` to replay one previously
captured test entry in a single synchronization. Keep the runner's private directory available
for the duration of the run. Only use disposable identities.

For `assignment-mails` the runner starts a loopback SMTP relay to the local mail sink. Only the
disposable backend uses it. The tests interrupt delivery for specific assignments and restore it
afterwards. Configure `E2E_MAILPIT_URL` for that sink. For `user-sync` the runner adds synthetic entries
to the paginated staff directory through a local relay. Use a small test realm with fewer than 999
existing accounts. Both areas use the synchronization launcher, database approval and disposable identities.
Keep one worker per installation. The relay state belongs to that run's private directory.

Run `storage` and `file-search` with the runner's private storage root. The tests use temporary local
folders, an in-process WebDAV service or the development S3 service on `http://localhost:9000`.
Only use dedicated test keys. The runner does not provision S3. For `@s3-admin` check that Docker Compose
targets the same disposable `s3-object-storage` service and that its `weed shell` is available.
The tests remove their own buckets, users and policies. After an interrupted run, verify ownership
before manual cleanup. Keep `E2E_S3_ADMIN_ENABLED` unset for runs without storage administration.
Use `--grep-invert @s3` to exclude both types of credentialed S3 checks.

The runner supplies the private backend control script, test TLS certificates, temporary storage and
the appropriate Java launcher for AI worker faults or user synchronization. Compile the AI launcher
against the same worker implementation as the backend under test. Export checks also need Python 3 and `pdftotext` or
Ghostscript. Size-limit tests need `PROSUNA_E2E_EXPORT_LIMIT_BYTES` matching the backend limit.
For PDF recovery, configure the disposable backend to use the loopback proxy on
`PROSUNA_E2E_GOTENBERG_PROXY_PORT` and set `PROSUNA_E2E_GOTENBERG_TARGET_URL` to the local renderer.
Keep provisioning logs in `test-results/provision/` private.

### From a local experiment to a shared regression test

1. Put experiments in `playwright/e2e/.local/` using a descriptive `*.spec.ts` file name.
   Git and the regular suite ignore this directory.
2. Start from a reference test and follow the [instructions for AI assistants](AGENTS.md).
   To record interactions, run `npm run test:e2e:codegen -- http://localhost:9595/`.
   The recorder opens the URL directly and bypasses fixture safeguards. Never record credentials.
3. Run only your drafts with `E2E_LOCAL_ONLY=1 npm run test:e2e`.
   Alternatively, set `E2E_LOCAL_ONLY=1` temporarily in `.env.e2e`.
4. Move a reproducible scenario into the appropriate directory under `e2e/`. Unset `E2E_LOCAL_ONLY`.
   Run `npm run test:playwright:typecheck` and `npm run test:e2e -- "<file>.spec.ts" --repeat-each=2`.
5. Describe required permissions, synthetic test data and the expected outcome in the pull request.
   For a regression, verify the failure on the affected version where possible.

An example prompt for an AI assistant follows.

> Read app/playwright/AGENTS.md and the closest existing test. Write a local draft in
> app/playwright/e2e/.local/ for [user action]. Reuse the existing fixtures and check that
> [expected result] is visible to the user. Describe the required permissions and test data.

### Troubleshooting and privacy

- For HTTP 502, check that the backend and both Vite frontends are reachable through the reverse proxy.
- If the login screen differs, check the Keycloak origin and the test account's login requirements.
- Keep `.env.e2e`, credentials, sessions, recordings and E2E artifacts local. Use the
  [shared sign-in helper](pages/staff-login.ts). Playwright includes `fill()` values in HTML step titles.
  Error messages, screenshots and traces may also contain sensitive information.
- [The E2E configuration](../playwright.e2e.config.ts) stores results separately from integration tests.
  The Playwright CI job runs browser integration and uploads its own report on failure. Both E2E suites run locally.
