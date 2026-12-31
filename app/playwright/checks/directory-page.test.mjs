import assert from 'node:assert/strict';
import {test} from 'node:test';
import {randomUUID} from 'node:crypto';
import {directoryPage} from '../infrastructure/directory-page.mjs';

const existing = [{id: 'operator'}];
const accounts = Array.from({length: 2000}, (_, index) => ({
    id: randomUUID(), lastName: 'Example', email: 'e2e-123456abcdef-kc' + String(index + 1).padStart(4, '0') + '@example.test',
}));

test('directory pages keep the operator, including at the boundary of a full page', () => {
    for (const total of [999, 1000, 1005, 2001]) {
        const sample = accounts.slice(0, total - 1);
        const ids = [];
        for (let first = 0; first <= total; first += 1000) {
            const query = new URLSearchParams({first: String(first), max: '1000'});
            const {page, counts} = directoryPage(sample, existing, query);
            assert.deepEqual(counts, {first, max: 1000, returned: Math.min(1000, total - first), total});
            ids.push(...page.map(account => account.id));
        }
        assert.deepEqual(ids, [...sample, ...existing].map(account => account.id));
    }
});

test('omitting one synthetic account leaves the other identifiers unchanged', () => {
    const query = new URLSearchParams({first: '1000', max: '1000'});
    const sample = accounts.slice(0, 1005).filter((_, index) => index !== 1002);
    const {page} = directoryPage(sample, existing, query);
    assert.deepEqual(page.map(account => account.id), [1000, 1001, 1003, 1004].map(index => accounts[index].id).concat('operator'));
    assert.equal(page[0].username, 'e2e-123456abcdef-kc1001');
});

test('the directory refuses unexpected synthetic records and invalid page sizes', () => {
    assert.throws(() => directoryPage([{...accounts[0], email: 'other@example.test'}], [], new URLSearchParams()));
    for (const query of ['first=-1', 'first=invalid', 'max=0', 'max=1.5']) {
        assert.throws(() => directoryPage([], existing, new URLSearchParams(query)));
    }
});
