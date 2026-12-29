// Match only known parameters. The runner can include arbitrary fixture values in test titles.
const chartSources = ['departments', 'teams', 'staff', 'department memberships', 'team memberships'];
const searchFailures = ['an HTTP 500 response', 'a lost connection'];

export function administrationDialog(path, title) {
    if (path.endsWith('/src/modules/system/pages/organization-chart.spec.tsx')) {
        const source = chartSources.find(item => title === `recovers after two failed requests for ${item}`);
        if (!source) return;
        const failure = source.startsWith('team') ? 'a lost connection' : 'a server error (HTTP 500)';
        return {
            area: 'organization', title,
            prerequisites: [`Ask the operator to simulate ${failure} for the first two requests for ${source}.`],
            steps: ['Open “Organigramm” with a test department called “Beispielstadt”.',
                'Select “Erneut versuchen” after each of the two error messages.'],
            expected: 'Each failure shows “Die Daten des Organigramms konnten nicht geladen werden.” The third attempt shows “Beispielstadt” and clears the error.',
        };
    }
    if (path.endsWith('/src/modules/departments/pages/details/departments-details-page-index.spec.tsx')
        && title === 'keeps the department when the deletion check fails') {
        return {
            area: 'department-deletion', title,
            prerequisites: ['Use an editable test department. Ask the operator to interrupt the deletion check with a server error (HTTP 500).'],
            steps: ['Open “Beispielstadt” and select “Löschen”.', 'Check the notification and the department name.'],
            expected: 'The message explains that deletion could not be checked. No confirmation opens and the department remains unchanged.',
        };
    }
    if (path.endsWith('/src/modules/dashboard/components/dashboard-tasks-panel.spec.tsx')
        && title === 'shows no counts when no task is open') {
        return {
            area: 'account-overview', title,
            prerequisites: ['Use a staff account with no open tasks.'],
            steps: ['Open the staff homepage and look at “Meine Aufgaben”.'],
            expected: 'The panel shows “Alles erledigt” without open or overdue counts.',
        };
    }
    if (!path.endsWith('/src/shells/staff/components/shell-search-dialog.spec.tsx')) return;
    if (title === 'clears the first page when loading the next page fails') {
        return {
            area: 'account-overview', title,
            prerequisites: ['Prepare 13 teams matching “Fachteam”. Ask the operator to return a server error (HTTP 500) for page two.'],
            steps: ['Enter “Fachteam” in “Suche…”.', 'Confirm there are 12 links and select “Seite 2”.'],
            expected: 'The search replaces the old links with “Die Suche konnte nicht ausgeführt werden.” and asks you to retry.',
        };
    }
    for (const failure of searchFailures) {
        if (title === `clears previous search results after ${failure} and recovers on the next search`) {
            return {
                area: 'account-overview', title,
                prerequisites: [`Prepare the department “Verwaltung”. Ask the operator to simulate ${failure} for the second search only.`],
                steps: ['Enter “Verwalt” in “Suche…” and find “Verwaltung”.', 'Complete the word and wait for the error.', 'Search again for “Verwalt”.'],
                expected: 'The error replaces the old links. The next search shows “Verwaltung” and clears the error and progress indicator.',
            };
        }
        if (title === `allows searching after ${failure} while loading recent items and recovers on reopening`) {
            return {
                area: 'account-overview', title,
                prerequisites: [`Use a recently opened department “Verwaltung”. Ask the operator to simulate ${failure} when loading recent items once.`],
                steps: ['Open “Suche…” and check the warning about recent items.', 'Search for “Verwalt”.', 'Close the search and open it again.'],
                expected: 'The search works despite the warning. “Zuletzt verwendet” shows “Verwaltung” again without an error.',
            };
        }
    }
}

const settings = {
    'UserConfigServiceTest.partialKeySearchPreservesStoredAndDefaultValuesAcrossPages': {
        title: 'Filtering notification preferences keeps saved and default values on every page',
        steps: ['Select in-app notifications for task assignments and email for case assignments. Leave the submission preference at its default.',
            'Ask the operator to compare the full list with searches for “process”, “PROCESS”, “mail.notification” and “assign”.',
            'Display the “process” results one per page and compare both pages with the full search.'],
        expected: 'Each matching preference keeps its value. Both pages together contain exactly the two process preferences.',
    },
    'UserConfigServiceTest.unmatchedPartialKeyReturnsAnEmptyPage': {
        title: 'An unknown notification preference returns an empty list',
        steps: ['Ask the operator to filter the account settings by “gibt-es-nicht”.'],
        expected: 'The list is empty and the total is zero.',
    },
    'SystemConfigServiceTest.partialKeySearchPreservesAllMatchingValues': {
        title: 'Filtering system settings keeps every matching value',
        steps: ['Record “Name der Organisation” and the default storage providers for files and attachments.',
            'Ask the operator to search for “provider”, “PROVIDER”, “storage”, “STORAGE”, “default”, “.” and “default_storage_provider”. Compare each set of results with the original list.'],
        expected: 'Each search returns exactly the matching settings with their original values, regardless of capitalisation.',
    },
    'SystemConfigServiceTest.partialKeySearchRespectsPublicVisibility': {
        title: 'Filtering system settings separates the public name from internal storage settings',
        steps: ['Set “Name der Organisation” to “Beispielstadt” and use different providers for files and attachments.',
            'Ask the operator to search for “name” and “provider” in public settings and then in internal settings. Repeat with “gibt-es-nicht”.'],
        expected: 'Only the public list shows the name. Only the internal list shows the two storage settings for “provider”. The unknown term has no results.',
    },
};

export function administrationService(className, method) {
    const prefix = 'de.aivot.prosuna.backend.config.services.';
    if (!className.startsWith(prefix)) return;
    const guide = settings[className.slice(prefix.length) + '.' + method];
    if (guide) return {
        area: className.endsWith('.UserConfigServiceTest') ? 'notifications' : 'configuration',
        prerequisites: ['Use a test installation with an operator who can inspect the configuration service results.'],
        ...guide,
    };
}
