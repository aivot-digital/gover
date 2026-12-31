import assert from 'node:assert/strict';
import {mkdir, mkdtemp, readFile, rm, writeFile} from 'node:fs/promises';
import {tmpdir} from 'node:os';
import {join} from 'node:path';
import {test} from 'node:test';
import {collectRun} from '../reporting/import-run.mjs';
import {writeRun} from '../reporting/report.mjs';

const deletionClass = 'de.aivot.prosuna.backend.user.services.UserDeletionStatusTest';
const exportClass = 'de.aivot.prosuna.backend.process.services.instanceexport.ProcessInstanceExportServiceTest';

async function reports(t) {
    const directory = await mkdtemp(join(tmpdir(), 'prosuna-qa-import-'));
    t.after(() => rm(directory, {recursive: true, force: true}));
    const app = join(directory, 'app');
    const vitest = join(app, 'test-results', 'qa', 'trial');
    const junit = join(directory, 'backend', 'target', 'surefire-reports');
    for (const dir of [vitest, junit]) await mkdir(dir, {recursive: true});
    return {
        load: (...levels) => collectRun('trial', levels, app),
        async render(run) {
            return readFile(await writeRun(run, join(directory, 'qa')), 'utf8');
        },
        writeVitest: data => writeFile(join(vitest, 'vitest.json'), JSON.stringify(data)),
        writeJUnit: (xml, className = exportClass, id = 'trial') => writeFile(join(junit, `TEST-${className}-${id}.xml`), xml),
    };
}

test('combines only the selected run and keeps logs and rendered parameters out of the report', async t => {
    const {load, writeVitest, writeJUnit, render} = await reports(t);
    await writeVitest({testResults: [{
        name: '/private-input/src/modules/process/dialogs/process-instance-export-dialog.spec.tsx',
        assertionResults: [
            {title: 'starts just one download when the button is double-clicked', status: 'passed', duration: 12},
            {title: 'skipped for private-input', status: 'skipped', failureMessages: ['private-input']},
        ],
    }]});
    await writeJUnit(`<testsuite tests="3">
        <properties><property name="password" value="private-input"/></properties>
        <testcase name="redactsPartiallyEscapedTaskKeysWithoutChangingTheRestOfTheRemark" classname="${exportClass}" time="0.012">
            <failure message="private-input">private-input</failure>
        </testcase>
        <testcase name="skippedCase"><skipped/></testcase>
        <testcase name="failedCase"><error>private-input</error></testcase>
        <system-out>private-input</system-out>
    </testsuite>`);
    await writeJUnit('<testsuite><testcase name="stale"/></testsuite>', exportClass, 'previous-trial');
    const run = await load();
    assert.deepEqual(run.rows.map(item => item.status), ['passed', 'skipped', 'failed', 'skipped', 'failed']);
    assert.equal(run.duration, 24);
    assert.equal(run.rows[0].area, 'process-export');
    assert.match(run.rows[0].expected, /Only one request/);
    assert.equal(run.rows[2].area, 'process-export');
    assert.match(run.rows[2].title, /removes access keys/);
    assert.doesNotMatch(JSON.stringify(run), /private-input|stale/);
    const html = await render(run);
    assert.match(html, /removes access keys/);
    assert.doesNotMatch(html, /private-input|stale/);
    assert.equal((await load('junit')).rows.length, 3);
});

test('matches JUnit parameters by class and invocation even in partial or reordered reports', async t => {
    const {load, writeJUnit} = await reports(t);
    const manual = 'manualDeletionRespectsUnfinishedAssignments(Assignment)';
    await writeJUnit(`<testsuite>
        <testcase name="${manual}[12]"/>
        <testcase name="${deletionClass}.${manual}[2]"/>
        <testcase name="${manual}[999]"/>
        <testcase name="${manual}[1]" classname="example.UserDeletionStatusTest"/>
        <testcase name="someOtherMethod(private-input)[3]"/>
    </testsuite>`, deletionClass);
    await writeJUnit(`<testsuite><testcase name="${manual}[1]"/></testsuite>`, 'example.UserDeletionStatusTest');
    const {rows} = await load();
    assert.equal(rows.length, 6);
    assert.match(rows[0].title, /Manual deletion .*case in state Created/);
    assert.match(rows[1].title, /Manual deletion .*task in state Paused/);
    for (const item of rows.slice(2)) assert.equal(item.area, 'UserDeletionStatusTest');
    assert.doesNotMatch(JSON.stringify(rows), /private-input/);
});

test('describes the paired deletion state and uses only reviewed failure descriptions', async t => {
    const {load, writeJUnit, writeVitest} = await reports(t);
    await writeJUnit(`<testsuite tests="1"><testcase name="synchronizationPreservesNamesUntilHandover(Assignment)[3]">
        <failure message="private-input">private-input</failure></testcase></testsuite>`, deletionClass);
    const assertion = {
        title: 'shows the deletion decision for a task in state AwaitingPayment',
        status: 'failed', failureMessages: ['Received:\n  Mitarbeiter:in löschen\nprivate-input'],
    };
    const file = 'user-deletion-status.integration.spec.tsx';
    await writeVitest({testResults: [
        {
            name: 'src/modules/users/pages/user/details/' + file,
            assertionResults: [assertion, {...assertion, title: assertion.title + ' private-input'}],
        },
        {name: 'src/modules/other/' + file, assertionResults: [assertion]},
    ]});
    const {rows} = await load();
    assert.match(rows[0].actual, /offered confirmation/);
    assert.match(rows[0].expected, /Löschen nicht möglich/);
    assert.match(rows[1].title, /^Check 2 in /);
    assert.match(rows[2].title, /^Check 1 in /);
    assert.match(rows[3].title, /External deletion .*task in state AwaitingPayment/);
    assert.match(rows[3].expected, /remain available/);
    assert.match(rows[3].actual, /check after synchronization failed/);
    assert.ok(rows[3].steps.length > 1 && rows[3].prerequisites.length > 1);
    assert.doesNotMatch(JSON.stringify(rows), /private-input|\[3\]/);
});

test('does not silently pass a missing level, a partial run or a setup failure', async t => {
    const {load, writeVitest, writeJUnit} = await reports(t);
    await assert.rejects(load(), /No matching/);
    assert.deepEqual((await load('vitest', 'junit')).rows.map(row => row.status), ['incomplete', 'incomplete']);
    await writeVitest({testResults: [{name: 'dialog.spec.tsx', status: 'failed', assertionResults: []}]});
    assert.deepEqual((await load()).rows.map(row => row.status), ['incomplete']);
    await writeJUnit('<testsuite tests="2"><testcase name="one"/></testsuite>');
    assert.deepEqual((await load('junit')).rows.map(row => row.status), ['passed', 'incomplete']);
});

test('rejects unsafe IDs, invalid levels, malformed reports and XML entity declarations', async t => {
    for (const id of ['', '../trial', '/tmp', '*', 'suite.xml', 'a'.repeat(65)]) {
        await assert.rejects(collectRun(id), /Usage/);
    }
    await assert.rejects(collectRun('trial', ['constructor']), /Usage/);
    const {load, writeJUnit} = await reports(t);
    for (const xml of [
        '<testsuite><testcase name="private-input">',
        '<!DOCTYPE testsuite [<!ENTITY x "private-input">]><testsuite><testcase name="&x;"/></testsuite>',
    ]) {
        await writeJUnit(xml);
        const run = await load('junit');
        assert.equal(run.rows[0].status, 'incomplete');
        assert.doesNotMatch(JSON.stringify(run), /private-input/);
    }
});
