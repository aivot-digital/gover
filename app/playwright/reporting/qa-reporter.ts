import {execFileSync} from 'node:child_process';
import {basename, dirname} from 'node:path';
import type {FullConfig, FullResult, Reporter, Suite, TestCase, TestResult, TestStep} from '@playwright/test/reporter';
import {writeRun} from './report.mjs';

const requirements: Record<string, string> = {
    '@requires-auth': 'Use a dedicated staff account with permission for this action.',
    '@requires-denied-staff': 'Use a second staff account without the required permission.',
    '@writes': 'Use synthetic data on an installation approved for changes.',
    '@mailpit': 'Use the dedicated Mailpit inbox to open the message for this case.',
    '@requires-oidc': 'Prepare the assigned participant and a different account with the same identity provider.',
    '@s3': 'Use a disposable local S3 service with synthetic files.',
    '@s3-admin': 'Have the operator approve temporary storage accounts and access policies.',
    '@identity-admin': 'Ask the test operator to prepare disposable accounts in the test identity provider.',
    '@isolated': 'Use a disposable local installation. A test operator must prepare the special conditions.',
    '@external-service': 'Have the operator provide the controlled test service for this scenario.',
    '@database': 'Have the operator prepare the required database state for this test case only.',
    '@restart': 'Have the operator control the disposable backend during the test.',
    '@fault-injection': 'Have the operator reproduce the interruption or altered request described in this check.',
};

const guidance: Record<string, string[]> = {
    'account-overview': ['Open the staff homepage and use “Mein Konto” for personal settings.'],
    'assignment-mails': ['Use separate test accounts for the sender and recipient. Compare the test inbox with the assignment and its history.'],
    'notifications': ['Use a dedicated staff account. Record its original notification settings before changing a channel.'],
    'user-sync': ['Ask the operator to synchronize the temporary directory. Check the accounts in the staff list.'],
    'organization': ['Open “Organigramm” with the test departments, teams and memberships specified below.'],
    'department-deletion': ['Open the test department as staff. Check which records depend on it before choosing “Löschen”.'],
    'public-directory': ['Use the public “Formulare” page of the disposable installation with synthetic published forms.'],
    'select-lists': ['Prepare enough test entries to span multiple pages. Check that the last entry can be selected.'],
    'configuration': ['Ask the operator to prepare the settings described below and compare the results with the unfiltered list.'],
    'data-objects': ['Use a new test data model and synthetic records. Follow the named changes in their original order.'],
    'storage': ['Prepare a disposable storage provider with synthetic files. Open “Speicheranbieter” or “Dateien und Medien” as staff.'],
    'file-search': ['Select the test provider in “Speicheranbieter”. Use the file picker in the staff task or “Testlabor” when specified.'],
    'data-review': ['Start a fresh test session with a form followed by a data review. Use the field type and review settings named above.'],
    'process-interventions': ['Start a separate case and leave the relevant task open. Open the case as staff.'],
    'process-export': ['Prepare a case with synthetic submissions and attachments. Open “Verlauf des Vorgangs” as staff.'],
    'data-history': [
        'Use a new test form with the local HTTP responses described in the steps below.',
        'Enter “Start” in “Ausgangswert” and “Wert im Objekt”, and “Objekt” in “Begleitwert”.',
        'Add two rows with “Zeile hinzufügen”. Enter “Start” in both and use “Erste” and “Zweite” as their labels.',
        'As staff, open “Verlauf des Vorgangs” to compare the saved values with the history export.',
    ],
    'automatic-tasks': ['Start the test process and follow its current task in “Verlauf des Vorgangs”.'],
    'dynamic-assignment': ['Prepare the named people and teams in a test department. Open the process and configure the assignment for this scenario.'],
    'user-deletion': ['Create a synthetic account and prepare the assignments named above. Open the account as a different staff member.'],
    'customer': ['Use the synthetic Workshop form in the browser integration environment.'],
    'administration': ['Open the team administration page and create a uniquely named test team.'],
    'forms': ['Open the public homepage and look for “Formulare” and “Formular suchen”.'],
    'authentication': ['Open the staff homepage and select “Mit Mitarbeitenden-Konto anmelden”.'],
    'staff': ['Reopen the staff homepage in an authenticated session and look for “Meine Aufgaben”.'],
};

function manualSteps(area: string, file: string, title: string) {
    const steps = [...(guidance[area] ?? [])];
    if (area === 'automatic-tasks' && file !== 'short-action' && !title.startsWith('payment')) {
        steps.unshift('Use an AI task with a local test provider. Hold its response until the task is running.');
    }
    if (area === 'process-export' && file === 'export-editor') return ['Open the process editor and configure the export step.'];
    if (area === 'data-history' && file === 'http-history') return [
        'Prepare a test form with two structured HTTP responses followed by a plain text response. Use dummy credentials only.',
        'Open “Verlauf des Vorgangs” as staff. Compare “Datenänderungen anzeigen” with the downloaded history package.',
    ];
    if (file === 'list-filters') return ['Prepare two cases of the same process. Ask the operator to compare the lists with and without the retired filter.'];
    if (file === 'preset-audit') return ['Create a test preset with one version. Open “Audit-Log” and inspect its entries with “Mehr Informationen”.'];
    if (file === 'organization-name') return ['Open the application settings and locate “Name der Organisation”. Record its original value.'];
    if (file === 'identity-synchronization') return ['Prepare a disposable account in the local identity provider. Synchronize it with Prosuna.'];
    if (area === 'data-review' && file === 'deadlines') steps.push('Set deadlines for the review and the correction. Check the deadline when responsibility changes or time runs out.');
    if (file.startsWith('payment')) steps.push('Use the payment simulator to send the payment state named in the test.');
    if (file === 'cancel-intervention') steps.push('Enter a “Vermerk”, upload a PDF and choose “Abbrechen”. Reopen the dialog and confirm with a new note.');
    if (file === 'faults') steps.push('Ask the operator to interrupt the worker or delivery at the specified point. Check the history and count the follow-up tasks.');
    return steps;
}

function allSteps(steps: TestStep[]): TestStep[] {
    return steps.flatMap(step => [step, ...allSteps(step.steps)]);
}

// Only expose closed, non-identifying outcomes. Raw assertion errors include DOM excerpts and form values.
function observation(message = '') {
    const found = /\bReceived: +["']?(Completed|Executing|AwaitingStaff|AwaitingCustomer|Failed|DeadlineExceeded|InProgress|Aborted|Running|true|false|visible|hidden|disabled|enabled)["']?\s*$/m.exec(message);
    if (found) return `The observed result was “${found[1]}”.`;
    if (/element\(s\) not found/i.test(message)) return 'The expected control or message did not appear.';
    if (/timeout|timed out/i.test(message)) return 'The expected change was not confirmed within the time allowed.';
    return 'The expected outcome could not be confirmed. Reproduce the check and add the visible result before filing.';
}

function describe(test: TestCase, result?: TestResult) {
    const area = basename(dirname(test.location.file));
    const file = basename(test.location.file, '.spec.ts');
    const title = test.title;
    const project = test.parent.project()?.name;
    const steps = manualSteps(area, file, title);
    const recorded = allSteps(result?.steps ?? []);
    const actions = recorded.filter(step => step.category === 'test.step');
    const prerequisites = test.tags.map(tag => requirements[tag]).filter(Boolean);
    if (project) prerequisites.push(`Use the ${project} browser layout.`);
    if (!prerequisites.length) prerequisites.push('Use the public site in a new browser session.');
    for (const step of actions) steps.push(step.title);
    const failure = actions.findLast(step => step.error)?.title;
    const hook = recorded.find(step => step.category === 'hook' && step.error);
    const phase = !hook ? undefined : /after|cleanup|teardown/i.test(hook.title) ? 'cleanup' : 'setup';
    const status = result?.status === 'timedOut' ? 'failed' : result?.status ?? 'incomplete';
    const reason = result?.annotations.find(annotation => annotation.type === 'skip')?.description;
    const actual = status === 'passed' ? 'The recorded checks passed.'
        : status === 'skipped' ? reason || 'The check was skipped. No product outcome was observed.'
        : status === 'interrupted' ? 'The run stopped before this check finished.'
        : status === 'incomplete' ? 'This check has no result.'
        : phase === 'setup' ? 'The test could not prepare the required conditions.'
        : phase === 'cleanup' ? 'The test could not finish removing its own data. Check for remaining test records.'
        : observation(result?.error?.message);
    const lastAction = status === 'failed' && !phase && !failure ? actions.at(-1)?.title : undefined;
    const images = (result?.attachments ?? []).flatMap(item =>
        item.name.startsWith('QA · ') && item.contentType === 'image/png' && item.body
            ? [{label: item.name.slice(5), body: item.body}] : []);
    return {
        title, area, project, level: 'Playwright', status, tags: test.tags, prerequisites, steps, phase, failure,
        expected: title, actual: lastAction ? `After “${lastAction}” the next check failed. ${actual}` : actual, images, duration: result?.duration ?? 0,
    };
}

export default class QaReporter implements Reporter {
    private tests: TestCase[] = [];
    private readonly rows: ReturnType<typeof describe>[] = [];
    private runnerError = false;

    constructor(private readonly options: {suite: string}) {}

    onBegin(_config: FullConfig, suite: Suite) {
        this.tests = suite.allTests();
    }

    onTestEnd(test: TestCase, result: TestResult) {
        const row = describe(test, result);
        if (result.retry || test.repeatEachIndex) {
            row.project = [row.project, `repetition ${test.repeatEachIndex + 1}, attempt ${result.retry + 1}`].filter(Boolean).join(' · ');
        }
        this.rows.push(row);
    }

    onError() {this.runnerError = true;}

    async onEnd(result: FullResult) {
        if (process.argv.includes('--list')) return;
        for (const test of this.tests) {
            if (!test.results.length) this.rows.push(describe(test));
        }
        if (this.runnerError || !this.rows.length) {
            this.rows.push({
                title: 'The test runner completes the selected checks', area: 'Test run', project: undefined, level: 'Playwright',
                status: 'incomplete', duration: 0, tags: [], phase: 'setup', failure: undefined, images: [], steps: [], prerequisites: [],
                expected: 'The selected checks can run.', actual: 'A runner error occurred or no checks were found. Review the technical report.',
            });
        }
        let revision;
        try {
            revision = execFileSync('git', ['rev-parse', '--short', 'HEAD'], {encoding: 'utf8', stdio: ['ignore', 'pipe', 'ignore']}).trim();
        } catch { /* An extracted source archive may lack Git metadata. */ }
        const version = process.env.QA_PRODUCT_VERSION;
        await writeRun({
            suite: this.options.suite, started: result.startTime.toISOString(), duration: result.duration, rows: this.rows, revision,
            version: version && /^[\d][\w.+-]{0,40}$/.test(version) ? version : undefined,
        });
        console.log('QA history · playwright-report/qa/index.html');
    }
}
