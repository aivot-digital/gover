# Prosuna Playwright tests

Follow the repository instructions and [the QA guide](README.md). Run commands from `app/`.

## Choosing a test

- Keep live end-to-end scenarios under `e2e/<area>/<behavior>.spec.ts`. Use kebab-case paths and English test titles.
- Put exploratory work in `e2e/.local/` when requested. Move a reproducible regression into its subject area for review.
- Test one observable outcome per scenario. Reproduce the original failure when adding a regression test.
- For E2E tests use the running installation. Never start, stop or reconfigure services without an explicit request.
  Keep real Prosuna requests intact in `e2e/`. Avoid API mocks, direct database changes and authentication shortcuts.
- Keep browser integration tests in `integration/`. Use the built frontend and intercept requests at the browser
  context so new tabs use the same synthetic responses. Fail on unexpected requests. Never import E2E fixtures,
  read local credentials or depend on a running installation in this suite.
- Use `isolated-e2e/<area>/` and [its configuration](../playwright.isolated-e2e.config.ts) for complete
  flows requiring a disposable installation. Always use `@isolated`, `@requires-auth`, `@writes` and
  the relevant `@database`, `@fault-injection`, `@restart`, `@external-service` or `@identity-admin` tags.
  Check `requireIsolated` in infrastructure helpers. Use `isolatedQuery` and `verifiedBackendControl` for
  direct database access and restarts. Never provision the installation as part of normal test discovery.
  Tag local S3 access `@external-service` and `@s3`. Add `@s3-admin` when creating temporary users or
  policies and require the separate operator approval. Use the storage fixtures to limit changes to
  the test's own resources. Keep relay controls inside the verified private run directory.
  Register new isolated areas in [the disposable runner](infrastructure/isolated-run.sh).
- Cover independent component states in colocated Vitest tests and independent service rules in JUnit.
  Preserve end-to-end outcomes that depend on the interaction of multiple components.
- Give each scenario a unique English behaviour title within its file. Use tags for requirements.
  When changing a Vitest or JUnit check with [manual steps](reporting/unit-guides.mjs), verify that
  the report still identifies the right variant. Keep raw test inputs and error messages out of tickets.

## Fixtures and interactions

- Import `expect` from `@playwright/test`. For live tests import `test` from [fixtures/test.ts](fixtures/test.ts) so the environment checks run.
- For an authenticated browser, import `staffTest as test` from [fixtures/staff.ts](fixtures/staff.ts)
  and tag the scenario `@requires-auth`. Use the real login flow in [pages/staff-login.ts](pages/staff-login.ts) for login tests.
- Tag tests that change application data `@writes`. Use [fixtures/team.ts](fixtures/team.ts) as the example
  for checking permissions, tracking a created resource and cleaning it up even when an assertion fails.
  Reserve `@smoke` for short checks that leave application data unchanged.
- For administration scenarios use [administration.ts](fixtures/administration.ts) and register resource
  cleanup with `fixture.deferCleanup`. Use [identity-sync.ts](fixtures/identity-sync.ts) for on-demand
  synchronization and [bulk-data.ts](fixtures/bulk-data.ts) for paginated data on the disposable database.
  Do not import another scenario's spec or depend on its setup.
- Reuse existing fixtures and page helpers. Prefer accessible roles, names and labels, retrying assertions and specific
  responses. Avoid fixed sleeps, generated CSS selectors, position-based clicks and dependencies on test order.
- Keep each test independent. Use relative URLs, synthetic inputs and generated identifiers. Never rely on
  a developer's saved session, a particular database ID, pre-existing records or another test's changes.
- Tag the additional account, test mailbox and participant identity requirements with
  `@requires-denied-staff`, `@mailpit` and `@requires-oidc` respectively.
- Write manual steps in English and quote the exact German controls. Use `checkStep` or `press`
  from [scenario.ts](reporting/scenario.ts) for each safe business action and visible outcome,
  including successful steps. Use `test.step` alone for timing-sensitive or nonvisual checks.
  Select only reviewed synthetic regions. Exclude credentials, identity pages, private links, free text
  from others and whole-page screenshots. Never put runtime secrets or user input in step titles.
  Keep observed results separate from expectations and report uncertain impact as unknown.

## Protecting data

- Use only approved development or QA targets. Do not change the user's local environment file or enable writes
  on a different target to make a test pass. Never use live external payments or real recipients.
- Only remove data created by the current test. Verify ownership by ID and unique test marker before cleanup.
  For process tests, use a dedicated process version. Never reuse or end another person's test session.
- Keep credentials, private URLs, session state, recorded inputs and artifacts out of source, logs and PRs.
  Keep credential entry in the shared login helper. Playwright includes `fill()` values in HTML step titles.
  Run sign-in scenarios from the CLI or in headed mode. UI mode enables live traces even with tracing disabled
  in the configuration. Treat codegen output as a draft. Replace hard-coded values and add meaningful assertions
  before sharing it.

## Verification

- Run `npm run test:playwright:typecheck` and `npm run test:qa:check`. Run browser integration tests on both projects with `npm run test:integration`.
  For a live test use `npm run test:e2e -- <file>.spec.ts --repeat-each=2`.
  For an explicitly approved disposable target use `npm run test:e2e:isolated -- <file>.spec.ts --repeat-each=2`.
  For local drafts use `E2E_LOCAL_ONLY=1 npm run test:e2e -- <file>.spec.ts`.
- Report passed, skipped and failed tests separately. State missing prerequisites. Never weaken a check,
  add a retry or enable a write target just to turn a failing run green.
