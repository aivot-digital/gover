import {administrationDialog, administrationService} from './administration-guides.mjs';

// Surefire identifies each assignment by its one-based index in UserDeletionStatusTest.assignments().
const assignments = [
    ['task', 'Running', true],
    ['task', 'Paused', true],
    ['task', 'AwaitingPayment', true],
    ['task', 'AwaitingCustomer', true],
    ['task', 'Completed', false],
    ['task', 'Aborted', false],
    ['task', 'Failed', false],
    ['task', 'Restarted', false],
    ['task', 'InProgress', true],
    ['task', 'AwaitingStaff', true],
    ['task', 'DeadlineExceeded', false],
    ['case', 'Created', true],
    ['case', 'Running', true],
    ['case', 'Paused', true],
    ['case', 'Completed', false],
    ['case', 'Aborted', false],
    ['case', 'Failed', true],
    ['case', 'Locked', true],
];

function deletionGuide([kind, status, blocks], method) {
    const work = 'a ' + kind + ' in state ' + status;
    const prerequisites = [
        'Use a disposable test account with exactly one assignment, ' + work + '.',
        'Use a second staff account with permission to manage test accounts.',
    ];
    if (!method) {
        return {
            area: 'user-deletion',
            title: 'Deletion dialog for an account with ' + work,
            prerequisites,
            steps: ['Open the assigned account in staff administration.', 'Select “Löschen” and check the dialog. Cancel without confirming.'],
            expected: blocks
                ? '“Löschen nicht möglich” links to the assigned ' + kind + ' and shows its status.'
                : 'The dialog “Mitarbeiter:in löschen” offers confirmation.',
            failure: message => {
                if (/Received:\s+Mitarbeiter:in löschen\s/.test(message) && blocks) {
                    return 'The dialog offered confirmation instead of blocking deletion. The test stopped before confirmation.';
                }
                if (/Received:\s+Löschen nicht möglich\s/.test(message) && !blocks) {
                    return 'The dialog blocked deletion of an account with finished work.';
                }
                return 'The deletion dialog check failed. Ask the test team to inspect the local result.';
            },
        };
    }
    if (method === 'manualDeletionRespectsUnfinishedAssignments') {
        return {
            area: 'user-deletion',
            title: 'Manual deletion of an account with ' + work,
            prerequisites: [...prerequisites, 'Technical assistance is needed to exercise the deletion service directly.'],
            steps: ['Request deletion of the assigned test account.', 'Check the response, the account and its email address.'],
            expected: blocks
                ? 'Deletion is refused. The account stays enabled with the original email address.'
                : 'Deletion succeeds and the stored email address is masked.',
            failure: message => {
                if (blocks && message.includes('Expected de.aivot.prosuna.backend.lib.exceptions.ResponseException to be thrown, but nothing was thrown.')) {
                    return 'The service did not refuse deletion in this test.';
                }
                if (!blocks && message.includes('Finished work must not prevent account deletion. ==> Unexpected exception thrown:')) {
                    return 'The service returned an error during deletion of an account with finished work.';
                }
                return 'The manual deletion check failed. Ask the test team to inspect the local result.';
            },
        };
    }
    if (method === 'synchronizationPreservesNamesUntilHandover') {
        return {
            area: 'user-deletion',
            title: 'External deletion of an account with ' + work,
            prerequisites: [...prerequisites, 'Use an isolated test identity provider with assistance from its administrator.'],
            steps: ['Remove only the disposable account from the test identity provider.',
                'Synchronize accounts and inspect the assigned account in Prosuna.'],
            expected: 'The account is disabled and loses its system role. ' + (blocks
                ? 'Its name and email address remain available for handover.'
                : 'Its name and email address are masked.'),
            failure: message => blocks && message.includes('The deletion flag must reflect unfinished work after synchronization. ==> expected: <false> but was: <true>')
                ? 'Prosuna marked the account as deleted even though it still had an open assignment.'
                : 'The account check after synchronization failed. Ask the test team to inspect the local result.',
        };
    }
}

// Matches ProcessInstanceIntervention enum order for the two JUnit @EnumSource checks.
const interventions = ['Vorgang sperren', 'Vorgang entsperren', 'Vorgang beenden'];

function interventionGuide(action, method) {
    const prerequisites = [
        (action === 'Vorgang entsperren' ? 'A locked' : 'A running') + ' test case and permission to use “' + action + '”.',
    ];
    if (!method) {
        return {
            area: 'process-interventions',
            title: 'Note length in the “' + action + '” dialog',
            prerequisites,
            steps: ['Open “' + action + '” and leave “Vermerk” empty, then enter spaces.',
                'Try a note of 4,087 characters and then one extra character.'],
            expected: 'Confirmation requires a non-blank note of at most 4,087 characters.',
        };
    }
    prerequisites.push('Technical assistance is needed to send the test request directly to the service.');
    if (method === 'invalidNotesLeaveTheInstanceEvidenceAndHistoryUnchanged') {
        return {
            area: 'process-interventions',
            title: 'Rejected notes for “' + action + '” leave the case unchanged',
            prerequisites,
            steps: ['Submit “' + action + '” with a test file and an empty note.',
                'Repeat with spaces only and with 4,088 characters.', 'Check the case, attachments and history.'],
            expected: 'All three requests are refused without changing the case, storing evidence or adding a history entry.',
        };
    }
    if (method === 'recordsTheFullNoteAtTheCharacterLimit') {
        return {
            area: 'process-interventions',
            title: 'A full-length note is recorded for “' + action + '”',
            prerequisites,
            steps: ['Submit “' + action + '” with a note of 4,087 characters including a line break and umlauts.',
                'Compare the recorded note with the original and check the audit log.'],
            expected: 'The history retains the complete note and the audit log records the action.',
        };
    }
}

const exportSteps = {
    'retries loading options and downloads a complete ZIP without a file selection': {
        steps: ['Simulate a failure when loading the export options.', 'Select “Erneut versuchen” and choose “Vorgangspaket”.',
            'Select “Herunterladen” without restricting the attachments.'],
        expected: 'The download is disabled until the options load. A complete case package is then requested as a ZIP file.',
    },
    'aborts the transfer on cancel and ignores late responses': {
        steps: ['Start a download with “Herunterladen”.', 'Select “Abbrechen” before the transfer finishes.',
            'Allow the delayed response to arrive.'],
        expected: 'The transfer is cancelled. The delayed response does not trigger a download.',
    },
    'starts just one download when the button is double-clicked': {
        steps: ['Double-click “Herunterladen” in the PDF export dialog.', 'Wait for the simulated transfer to finish.'],
        expected: 'Only one request is sent and one PDF download starts.',
    },
};

// A parameterized title can contain arbitrary input. Only publish exact, reviewed matches in the owning spec.
export function vitestGuide(file, title) {
    const path = '/' + file.replaceAll('\\', '/');
    if (path.endsWith('/src/modules/users/pages/user/details/user-deletion-status.integration.spec.tsx')) {
        const state = assignments.find(([kind, status]) => title === `shows the deletion decision for a ${kind} in state ${status}`);
        if (state) return deletionGuide(state);
    }
    if (path.endsWith('/src/modules/process/pages/details/process-instance-details-page-index.spec.tsx')) {
        const action = interventions.find(item => title === `requires a non-blank note of up to 4087 characters for "${item}"`);
        if (action) return interventionGuide(action);
    }
    if (path.endsWith('/src/modules/nocode/hooks/use-assignment-suggestions.spec.tsx')
        && title === 'keeps the assignment inputs available when suggestions cannot be loaded') {
        return {
            area: 'dynamic-assignment', title,
            prerequisites: ['Use a test process with two versions and technical assistance to simulate unavailable suggestions.'],
            steps: ['Open an assignment field and wait for suggestions.', 'Change process versions while suggestions are unavailable.',
                'Enter an ID manually and move focus out of the field.'],
            expected: 'The field clears stale suggestions and retains the manually entered ID.',
        };
    }
    if (path.endsWith('/src/modules/process/dialogs/process-instance-export-dialog.spec.tsx')
        && typeof title === 'string' && Object.hasOwn(exportSteps, title)) {
        return {
            area: 'process-export', title,
            prerequisites: ['Open “Vorgang exportieren” for a test case. Technical assistance may be needed to simulate delayed responses.'],
            ...exportSteps[title],
        };
    }
    return administrationDialog(path, title);
}

export function junitGuide(className, method, invocation) {
    if (className === 'de.aivot.prosuna.backend.user.services.UserDeletionStatusTest') {
        const state = assignments[invocation - 1];
        if (state) return deletionGuide(state, method);
    }
    if (className === 'de.aivot.prosuna.backend.process.services.ProcessInstanceLifecycleServiceTest') {
        const action = interventions[invocation - 1];
        if (action) return interventionGuide(action, method);
    }
    if (className === 'de.aivot.prosuna.backend.process.services.instanceexport.ProcessInstanceExportServiceTest'
        && method === 'redactsPartiallyEscapedTaskKeysWithoutChangingTheRestOfTheRemark' && invocation === undefined) {
        return {
            area: 'process-export',
            title: 'The export removes access keys while preserving the surrounding note',
            prerequisites: ['Use a synthetic task and a dummy access key with assistance from the test team.'],
            steps: ['Place two differently formatted copies of the dummy key in a note with other text.',
                'Generate the ZIP and PDF exports.', 'Compare the exported text with the original note.'],
            expected: 'The exported content replaces both key variants with “[entfernt]” and keeps the remaining text and formatting.',
        };
    }
    if (invocation === undefined) return administrationService(className, method);
}
