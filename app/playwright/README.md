# Playwright tests for Prosuna

Run commands from `app/`. Choose a suite based on what you want to check.

| Suite | Command | Target | Where it runs |
| --- | --- | --- | --- |
| Browser integration | `npm run test:integration` | Production customer build with synthetic API responses | Locally and in GitHub Actions |
| End-to-end (E2E) | `npm run test:e2e` | Running Prosuna installation with its API and Keycloak | Locally only |
| Unit and component | `npm test` | Vitest and jsdom | Locally and in GitHub Actions |

## Install

Use the Node.js version from the [development guide](../../development/README.md).
Install the dependencies and the Chromium version that matches the Playwright package.

```sh
npm ci
npx playwright install chromium
```

On Linux, use `npx playwright install --with-deps chromium` if system libraries are missing.
Run `npm run test:playwright:typecheck` to check both suites, their fixtures and configurations.

## Browser integration

```sh
npm run test:integration
npm run test:integration:report
```

The first command builds the customer frontend and runs each [public form scenario](integration/customer/public-form.spec.ts)
in desktop Chromium (1440 × 900) and mobile Chromium with touch emulation (390 × 844).
The scenarios cover directory search and submission in a new tab, validation and keyboard focus,
draft recovery after a reload, retry after HTTP 500 and the contents of a multipart upload.

The [fixture](integration/customer/public-form.ts) serves the built files and synthetic API responses inside
each browser context. New tabs and reloads stay in that context. Unexpected requests fail the test.
No running server, database, test account or E2E configuration is required.

After building once, use the [default configuration](../playwright.config.ts) for faster iteration.
Rebuild after changing application code.

```sh
npx playwright test --project mobile --ui
npx playwright test --project desktop --grep "restores a draft"
```

The [frontend workflow](../../.github/workflows/test-frontend.yml) runs the integration suite in parallel
with the other frontend checks. Both jobs must pass for `Run frontend checks` to succeed.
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

Start with `npm run test:e2e:smoke`. To inspect the anonymous directory test in
[Playwright UI mode](https://playwright.dev/docs/test-ui-mode), run
`npm run test:e2e:ui -- public-directory.spec.ts` and click the play button.

**UI mode enables live traces even when the configuration sets `trace: 'off'`.**
Traces can contain credentials and session tokens from network requests. Run tests that sign in
from the command line or use `npm run test:e2e:headed -- dashboard.spec.ts` to watch the browser.

| Command | Purpose |
| --- | --- |
| `npm run test:e2e:smoke` | Check public pages, staff sign-in and the dashboard when credentials are available |
| `npm run test:e2e` | Run the regular E2E suite with the configured permissions |
| `npm run test:e2e -- --list` | List tests without launching Chromium |
| `npm run test:e2e:headed -- public-directory.spec.ts` | Watch one test in a visible browser |
| `npm run test:e2e:debug -- dashboard.spec.ts` | Step through a test in the debugger |
| `npm run test:e2e:report` | Open the last E2E report |

### Reference scenarios

- The [public form directory](e2e/forms/public-directory.spec.ts) requires the `FORM` module and an enabled
  directory. An empty directory is sufficient.
- The [login tests](e2e/authentication/staff-login.spec.ts) check the redirect to Keycloak and a complete
  sign-in. Use a dedicated test account with a permanent password and no additional interactive steps.
  Keep the installation's security settings intact.
- The [dashboard](e2e/staff/dashboard.spec.ts) uses a session held in memory for one worker.
  Each test gets an isolated browser context.
- The [team test](e2e/administration/teams.spec.ts) requires the system permissions `team.create`,
  `team.read`, `team.update` and `team.delete`. It creates a uniquely named team, renames it,
  verifies the saved name after a reload and deletes it. A final API request must return HTTP 404.

For a single local run with writes enabled, use the following command in a Unix shell.

```sh
E2E_WRITE_ORIGIN=http://localhost:9595 npm run test:e2e -- teams.spec.ts
```

Check the skipped count as well as the results. Tests without the required configuration are skipped.
On failure, the team fixture verifies the ID and unique name before removing its own team.
Check for leftovers if the process was killed or connectivity failed. The audit log retains the changes.

### From a local experiment to a shared regression test

1. Put experiments in `playwright/e2e/.local/`, for example `team-name.spec.ts`.
   Git and the regular suite ignore this directory.
2. Start from a reference test and follow the [instructions for AI assistants](AGENTS.md).
   To record interactions, run `npm run test:e2e:codegen -- http://localhost:9595/`.
   The recorder opens the URL directly and bypasses fixture safeguards. Never record credentials.
3. Run only your drafts with `E2E_LOCAL_ONLY=1 npm run test:e2e`.
   Alternatively, set `E2E_LOCAL_ONLY=1` temporarily in `.env.e2e`.
4. Move a reproducible scenario into the appropriate directory under `e2e/`. Unset `E2E_LOCAL_ONLY`.
   Run `npm run test:playwright:typecheck` and `npm run test:e2e -- team-name.spec.ts --repeat-each=2`.
5. Describe required permissions, synthetic test data and the expected outcome in the pull request.
   For a regression, verify the failure on the affected version where possible.

An example prompt for an AI assistant follows.

> Read app/playwright/AGENTS.md and the team test. Write a local draft that checks whether saving a
> two-character team name is rejected. Reuse the team fixture. Check the visible validation message
> and verify that the previous name is still present after reloading the page.

### Troubleshooting and privacy

- For HTTP 502, check that the backend and both Vite frontends are reachable through the reverse proxy.
- If the login screen differs, check the Keycloak origin and the test account's login requirements.
- Keep `.env.e2e`, credentials, sessions, recordings and E2E artifacts local. Use the
  [shared sign-in helper](pages/staff-login.ts). Playwright includes `fill()` values in HTML step titles.
  Error messages, screenshots and traces may also contain sensitive information.
- [The E2E configuration](../playwright.e2e.config.ts) stores results separately from integration tests.
  GitHub Actions only runs the isolated suite and uploads its own report on failure.
