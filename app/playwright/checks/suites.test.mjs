import assert from 'node:assert/strict';
import {test} from 'node:test';
import {validateTags} from '../fixtures/isolation-policy.ts';
import {listTests, suites} from './discovery.mjs';

for (const suite of suites) {
    test(`${suite} discovers shared tests with unique titles and compatible tags`, () => {
        const tests = listTests(suite);
        assert.ok(tests.length, `No tests found in ${suite}`);
        const names = new Set();
        for (const {file, title, tags} of tests) {
            const name = `${file}#${title}`;
            assert.doesNotMatch(file, /\/\.local\//, name);
            assert.ok(title.trim(), `Empty test title in ${file}`);
            assert.doesNotMatch(title, /\b(?:AT|VEI|VE|VH|KL|DZA|DR|K[12])-[A-Z]?\d\d[a-z]?\b/, name);
            assert.ok(!names.has(name), `Duplicate test title in ${name}`);
            names.add(name);
            assert.doesNotThrow(() => validateTags(tags, suite === 'isolated-e2e'), name);
        }
    });
}
