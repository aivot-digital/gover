import {lstat, readFile, readdir} from 'node:fs/promises';
import {basename, join, resolve} from 'node:path';
import {fileURLToPath} from 'node:url';
import {JSDOM} from 'jsdom';
import {junitGuide, vitestGuide} from './unit-guides.mjs';

const app = fileURLToPath(new URL('../../', import.meta.url));
const levels = {vitest: 'Vitest', junit: 'JUnit'};
const vitestStatus = {passed: 'passed', failed: 'failed', skipped: 'skipped', todo: 'skipped', pending: 'interrupted'};
const outcomes = {
    passed: 'The check passed.',
    failed: 'The check failed. Review the local test results for details.',
    skipped: 'The check was skipped.',
    interrupted: 'The check was interrupted.',
    incomplete: 'The requested report is missing, incomplete or unreadable.',
};

function row(level, {area, title, steps, prerequisites, expected, failure}, status, duration = 0, message = '') {
    let actual = outcomes[status];
    if (steps && status === 'passed') actual = 'The automated check confirmed the expected behaviour.';
    if (failure && status === 'failed') actual = failure(String(message).replace(/\x1b\[\d+m/g, ''));
    return {
        level, area, title, status, duration, images: [], tags: [],
        steps: steps ?? ['Ask the test team to repeat this check in its isolated test environment.'],
        prerequisites: prerequisites ?? ['This technical check requires assistance from the test team.'],
        expected: expected ?? title,
        actual,
    };
}

function incomplete(level) {
    return row(level, {area: 'Test run', title: 'All requested results are available'}, 'incomplete');
}

function milliseconds(value, factor = 1) {
    if (value == null) return 0;
    const duration = Number(value) * factor;
    if (!Number.isFinite(duration) || duration < 0) throw new Error('Invalid test duration.');
    return Math.round(duration);
}

function technicalCheck(source, index) {
    const area = /^[\p{L}\d_$.-]+$/u.test(source) ? source : 'Test';
    return {area, title: `Check ${index} in ${area}`};
}

function vitestRows(text) {
    const report = JSON.parse(text);
    const rows = [];
    let incompleteRun = false;
    for (const file of report.testResults) {
        const source = basename(file.name).replace(/\.(spec|test)\.[jt]sx?$/, '');
        let failed = false;
        for (const [index, assertion] of file.assertionResults.entries()) {
            const status = Object.hasOwn(vitestStatus, assertion.status) ? vitestStatus[assertion.status] : 'incomplete';
            failed ||= status === 'failed';
            const name = vitestGuide(file.name, assertion.title) ?? technicalCheck(source, index + 1);
            rows.push(row('Vitest', name, status, milliseconds(assertion.duration), assertion.failureMessages?.[0]));
        }
        // A module may fail during setup or teardown without an individual failed assertion.
        if (file.status === 'failed' && !failed) incompleteRun = true;
    }
    if (!rows.length || incompleteRun || (report.numTotalTests != null && report.numTotalTests !== rows.length)
        || (report.success === false && !rows.some(item => item.status === 'failed'))) {
        rows.push(incomplete('Vitest'));
    }
    return rows;
}

function junitLabel(entry, className, index) {
    const area = className.split('.').at(-1);
    // Surefire writes method(argument types)[invocation]. Never include arguments in a report.
    const name = entry.getAttribute('name') ?? '';
    const [, owner, method, invocation] = /^(?:([\w$.]+)\.)?([a-zA-Z_$][\w$]*)(?:\([^()]*\))?(?:\[([1-9]\d*)\])?$/.exec(name) ?? [];
    if (!method || (owner && owner !== className && owner !== area)
        || (entry.hasAttribute('classname') && entry.getAttribute('classname') !== className)) {
        return technicalCheck(area, index);
    }
    const guide = junitGuide(className, method, invocation ? Number(invocation) : undefined);
    if (guide) return guide;
    const text = method.replace(/([a-z])([A-Z])/g, '$1 $2').toLowerCase();
    return {area, title: text + (invocation ? ` [${invocation}]` : '')};
}

function junitRows(text, source) {
    if (/<!\s*(doctype|entity)\b/i.test(text)) throw new Error('Unexpected XML declaration.');
    const {window} = new JSDOM(text, {contentType: 'text/xml'});
    try {
        const suite = window.document.documentElement;
        if (suite.tagName !== 'testsuite') throw new Error('Unexpected report format.');
        const rows = [];
        for (const entry of suite.querySelectorAll(':scope > testcase')) {
            const name = junitLabel(entry, source, rows.length + 1);
            const status = entry.querySelector('failure, error, flakyFailure, flakyError') ? 'failed'
                : entry.querySelector('skipped') ? 'skipped' : 'passed';
            rows.push(row('JUnit', name, status, milliseconds(entry.getAttribute('time'), 1000),
                entry.querySelector('failure')?.getAttribute('message')));
        }
        if (!rows.length || (suite.hasAttribute('tests') && Number(suite.getAttribute('tests')) !== rows.length)) {
            rows.push(incomplete('JUnit'));
        }
        return rows;
    } finally {
        window.close();
    }
}

async function entries(directory) {
    try {
        return await readdir(directory, {withFileTypes: true});
    } catch (error) {
        if (error.code === 'ENOENT') return [];
        throw error;
    }
}

async function reportFiles(appDir, runId, level) {
    if (level === 'Vitest') {
        const directory = join(appDir, 'test-results', 'qa', runId);
        const info = await lstat(directory).catch(error => {
            if (error.code !== 'ENOENT') throw error;
        });
        if (!info) return [];
        if (!info.isDirectory()) throw new Error('Invalid input directory.');
        return (await entries(directory)).filter(entry => entry.isFile() && entry.name === 'vitest.json')
            .map(() => ({path: join(directory, 'vitest.json')}));
    }
    const directory = resolve(appDir, '../backend/target/surefire-reports');
    const suffix = `-${runId}.xml`;
    const files = [];
    for (const entry of await entries(directory)) {
        if (!entry.isFile() || !entry.name.startsWith('TEST-') || !entry.name.endsWith(suffix)) continue;
        // Exact run ID matching, even when another run ends in the same suffix.
        const className = entry.name.slice(5, -suffix.length);
        if (!/^[\p{L}\d_$.]+$/u.test(className)) continue;
        files.push({path: join(directory, entry.name), source: className});
    }
    return files.sort((a, b) => a.path.localeCompare(b.path));
}

export async function collectRun(runId, requested = [], appDir = app) {
    if (typeof runId !== 'string' || !/^[a-zA-Z0-9][a-zA-Z0-9_-]{0,63}$/.test(runId)
        || requested.some(key => !Object.hasOwn(levels, key))) {
        throw new Error('Usage: npm run test:qa:report -- <run-id> [vitest] [junit]');
    }
    const started = new Date().toISOString();
    const rows = [];
    for (const key of new Set(requested.length ? requested : Object.keys(levels))) {
        const level = levels[key];
        const files = await reportFiles(appDir, runId, level);
        if (!files.length && requested.length) rows.push(incomplete(level));
        for (const file of files) {
            try {
                const text = await readFile(file.path, 'utf8');
                rows.push(...(level === 'Vitest' ? vitestRows(text) : junitRows(text, file.source)));
            } catch {
                // Both parser diagnostics and raw reports can contain source data and credentials.
                rows.push(incomplete(level));
            }
        }
    }
    if (!rows.length) throw new Error('No matching test reports for this run ID.');
    return {suite: 'unit', started, duration: rows.reduce((total, item) => total + item.duration, 0), rows};
}

if (import.meta.main) {
    const [runId, ...requested] = process.argv.slice(2);
    try {
        const report = await collectRun(runId, requested);
        const {writeRun} = await import('./report.mjs');
        console.log(await writeRun(report));
        if (report.rows.some(item => ['incomplete', 'interrupted', 'failed'].includes(item.status))) process.exitCode = 1;
    } catch (error) {
        const message = error.message.startsWith('Usage:') || error.message.startsWith('No matching')
            ? error.message : 'The requested offline report could not be created.';
        console.error(message);
        process.exitCode = 1;
    }
}
