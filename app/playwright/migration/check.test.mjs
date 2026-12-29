import assert from 'node:assert/strict';
import {existsSync, readFileSync} from 'node:fs';
import {resolve} from 'node:path';
import {test} from 'node:test';
import {listTests, suites} from '../checks/discovery.mjs';
import {junitGuide, vitestGuide} from '../reporting/unit-guides.mjs';

const repo = resolve(import.meta.dirname, '../../..');
const coverage = JSON.parse(readFileSync(new URL('./coverage.json', import.meta.url), 'utf8'));

test('all 649 original variants retain their mapped checks', () => {
    const sources = new Set();
    const mapped = new Set();
    const counts = {};
    const administration = new Set();
    for (const {area, file, title, targets} of coverage) {
        const name = area + '/' + file + '#' + title;
        assert.ok(file && title?.trim() && Array.isArray(targets) && targets.length, 'Incomplete entry ' + name);
        assert.ok(!sources.has(name), 'Duplicate entry ' + name);
        sources.add(name);
        if (area === 'k1-findings') {
            const id = title.split(' ')[0];
            assert.match(id, /^K[12]-\d\d-\d\d$/);
            assert.ok(!administration.has(id), 'Duplicate administration variant ' + id);
            administration.add(id);
        }
        counts[area] = (counts[area] ?? 0) + 1;
        const keys = targets.map(target => target.level + '/' + target.file + '#' + target.title);
        assert.equal(new Set(keys).size, targets.length, 'Duplicate target in ' + name);
        for (const key of keys) mapped.add(key);
    }
    assert.deepEqual(counts, {'automatic-tasks': 75, 'data-review': 78, 'dynamic-assignment': 95,
        'process-export': 36, 'process-interventions': 86, 'user-deletion': 40, 'k1-findings': 239});
    // A merge can drop one reference from a split scenario while leaving every source entry present.
    // Further splits may add checks. One export audit check already serves two variants.
    assert.ok(mapped.size >= 771, `Only ${mapped.size} distinct checks remain. Review the mapping diff for lost targets.`);
});

// Inspect the mapped declarations even when the corresponding product imports cannot load yet.
function vitestTitles(source) {
    const titles = new Set();
    for (const [, title] of source.matchAll(/^\s*(?:it|test)\(\s*'([^'\n]+)'/gm)) titles.add(title);
    // The mapped it.each tables interpolate the first column, a string or an enum member.
    const tables = /^\s*(?:it|test)\.each\(\[([\s\S]*?)\]\s*(?:as const)?\s*\)\(\s*'([^'\n]+)'/gm;
    for (const [, table, pattern] of source.matchAll(tables)) {
        const rows = table.trim().startsWith('[') ? table.split('[').slice(1) : table.split(',');
        for (const row of rows) {
            const value = /^\s*(?:'([^']+)'|\w+\.(\w+))/.exec(row);
            if (value) titles.add(pattern.replace('%s', value[1] ?? value[2]));
        }
    }
    return titles;
}

function junitTarget(source, file, title) {
    const match = /^(?:(\w+)\.)?(\w+)(?:\[([1-9]\d*)\])?$/.exec(title);
    if (!match) return false;
    const [, owner, method, index] = match;
    const className = file.replace(/^backend\/src\/test\/java\//, '').replace(/\.java$/, '').replaceAll('/', '.');
    if (owner && owner !== className.split('.').at(-1)) return false;
    // The QA checks separately verify the order of the parameter sources against the Java code.
    if (!junitGuide(className, method, index && Number(index))) return false;
    const methods = /^\s*@(ParameterizedTest|Test)\b[^\n]*\n(?:[ \t]*@\w+[^\n]*\n)*\s*(?:public )?void (\w+)\s*\(/gm;
    return [...source.matchAll(methods)].some(([, kind, name]) =>
        name === method && kind === (index ? 'ParameterizedTest' : 'Test'));
}

test('all mapped tests are discoverable or declared and mapped unit checks have QA instructions', () => {
    const names = new Set(suites.flatMap(listTests).map(({file, title}) => file + '#' + title));
    const missing = [];
    for (const entry of coverage) {
        for (const {level, file, title} of entry.targets) {
            if (level === 'Playwright' && names.has(file + '#' + title)) continue;
            if ((level === 'Vitest' || level === 'JUnit') && file && existsSync(resolve(repo, file))) {
                const source = readFileSync(resolve(repo, file), 'utf8');
                if (level === 'JUnit' && junitTarget(source, file, title)) continue;
                if (level === 'Vitest' && vitestGuide(file, title) && vitestTitles(source).has(title)) continue;
            }
            missing.push(entry.area + '/' + entry.file + '#' + entry.title + ' → ' + level + ' ' + file + '#' + title);
        }
    }
    assert.equal(missing.length, 0, 'Missing test targets or QA instructions\n' + missing.join('\n'));
});
