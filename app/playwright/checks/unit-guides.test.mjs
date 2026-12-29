import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import {test} from 'node:test';
import {junitGuide, vitestGuide} from '../reporting/unit-guides.mjs';

// Surefire stores invocation numbers. A reordered source must not silently relabel a result.
function javaSource(root, className) {
    const path = className.replaceAll('.', '/');
    return readFileSync(new URL(`../../../backend/src/${root}/java/${path}.java`, import.meta.url), 'utf8');
}

test('dialog, manual deletion and synchronization describe the same assignment as the Java parameter', () => {
    const className = 'de.aivot.prosuna.backend.user.services.UserDeletionStatusTest';
    const source = javaSource('test', className);
    const provider = /\bassignments\(\)\s*\{([^}]+)\}/.exec(source)?.[1];
    assert.ok(provider);
    const assignments = [...provider.matchAll(/new Assignment\(Process(Task|Instance)Status\.(\w+),\s*(true|false)\)/g)];
    assert.ok(assignments.length > 0);
    for (const [index, [, type, status, blocks]] of assignments.entries()) {
        const work = `a ${type === 'Task' ? 'task' : 'case'} in state ${status}`;
        const dialog = vitestGuide('src/modules/users/pages/user/details/user-deletion-status.integration.spec.tsx',
            'shows the deletion decision for ' + work);
        const manual = junitGuide(className, 'manualDeletionRespectsUnfinishedAssignments', index + 1);
        const sync = junitGuide(className, 'synchronizationPreservesNamesUntilHandover', index + 1);
        for (const guide of [dialog, manual, sync]) assert.ok(guide?.title.endsWith(work), work);
        assert.match(dialog.expected, blocks === 'true' ? /Löschen nicht möglich/ : /offers confirmation/);
        assert.match(manual.expected, blocks === 'true' ? /Deletion is refused/ : /Deletion succeeds/);
        assert.match(sync.expected, blocks === 'true' ? /remain available/ : /are masked/);
    }
    assert.equal(junitGuide(className, 'manualDeletionRespectsUnfinishedAssignments', assignments.length + 1), undefined);
});

test('the intervention described for a Surefire invocation follows the enum order', () => {
    const source = javaSource('main', 'de.aivot.prosuna.backend.process.enums.ProcessInstanceIntervention');
    const labels = {InstanceLocked: 'Vorgang sperren', InstanceUnlocked: 'Vorgang entsperren', InstanceTerminated: 'Vorgang beenden'};
    const actions = [...source.matchAll(/^\s*(\w+)\(ProcessInstanceEventType\./gm)];
    assert.equal(actions.length, Object.keys(labels).length);
    for (const [index, [, action]] of actions.entries()) {
        const label = labels[action];
        const dialog = vitestGuide('src/modules/process/pages/details/process-instance-details-page-index.spec.tsx',
            `requires a non-blank note of up to 4087 characters for "${label}"`);
        assert.ok(dialog?.title.includes(label), action);
        for (const method of ['invalidNotesLeaveTheInstanceEvidenceAndHistoryUnchanged', 'recordsTheFullNoteAtTheCharacterLimit']) {
            const guide = junitGuide('de.aivot.prosuna.backend.process.services.ProcessInstanceLifecycleServiceTest', method, index + 1);
            assert.ok(guide?.title.includes(label), action);
        }
    }
});

test('administration guides accept only known tests, sources and failure parameters', () => {
    const file = 'src/shells/staff/components/shell-search-dialog.spec.tsx';
    const title = 'clears previous search results after a lost connection and recovers on the next search';
    assert.ok(vitestGuide(file, title)?.steps.length);
    assert.equal(vitestGuide('other.spec.tsx', title), undefined);
    assert.equal(vitestGuide(file, title.replace('a lost connection', 'unreviewed data')), undefined);
    const owner = 'de.aivot.prosuna.backend.config.services.UserConfigServiceTest';
    const method = 'unmatchedPartialKeyReturnsAnEmptyPage';
    assert.ok(junitGuide(owner, method)?.steps.length);
    assert.equal(junitGuide(owner, method, 1), undefined);
    assert.equal(junitGuide('other.UserConfigServiceTest', method), undefined);
});
