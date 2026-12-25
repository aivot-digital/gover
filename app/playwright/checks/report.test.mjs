import {test} from 'node:test';
import assert from 'node:assert/strict';
import {mkdtemp, readFile, rm} from 'node:fs/promises';
import {join, dirname} from 'node:path';
import {tmpdir} from 'node:os';
import {JSDOM} from 'jsdom';
import {writeRun} from '../reporting/report.mjs';

test('offline history retains distinct runs, escapes text and supports filters, Markdown and pictures', async t => {
    const root = await mkdtemp(join(tmpdir(), 'qa-report-'));
    t.after(() => rm(root, {recursive: true, force: true}));
    const row = {
        level: 'Playwright', area: 'Forms', title: 'Find “Formulare” <script>throw 1</script>',
        prerequisites: ['Use test data'], steps: ['Open “Formulare”', 'Enter Workshop'], expected: 'A form is listed.',
        actual: 'No form found.', failure: 'Enter Workshop', duration: 23, tags: ['@smoke'],
        images: [{label: 'Formulare', body: Buffer.from('synthetic image')}],
    };
    const run = {suite: 'integration', started: new Date().toISOString(), duration: 100,
        rows: ['failed', 'passed', 'interrupted', 'skipped', 'incomplete'].map(status => ({...row, status}))};
    const first = await writeRun(run, root);
    const second = await writeRun(run, root);
    assert.notEqual(first, second);
    const history = new JSDOM(await readFile(join(root, 'index.html'), 'utf8'));
    assert.equal(history.window.document.querySelectorAll('article a').length, 2);
    const {window} = new JSDOM(await readFile(first, 'utf8'), {runScripts: 'dangerously'});
    t.after(() => {window.close(); history.window.close();});
    const {document} = window;
    assert.equal(document.querySelectorAll('script').length, 1);
    assert.equal(document.querySelector('output').textContent, '5 shown');
    const filter = document.querySelector('#status');
    filter.value = 'failed';
    filter.dispatchEvent(new window.Event('input', {bubbles: true}));
    assert.equal(document.querySelector('output').textContent, '1 shown');
    assert.equal(document.querySelectorAll('details:not([hidden])').length, 1);
    const text = await readFile(join(dirname(first), 'issues/scenario-001.md'), 'utf8');
    assert.equal(document.querySelector('textarea').value, text);
    assert.match(text, /2\. Enter Workshop/);
    assert.match(text, /## Actual behaviour\nNo form found/);
    const image = document.querySelector('a[download] img');
    const png = await readFile(join(dirname(first), 'screenshots/scenario-001-1.png'));
    assert.equal(image.src, 'data:image/png;base64,' + png.toString('base64'));
    assert.equal(image.parentElement.href, image.src);
    assert.equal(image.parentElement.download, 'scenario-001-1.png');
    const link = document.querySelector('.actions a');
    assert.equal(link.download, 'scenario-001.md');
    assert.equal(decodeURIComponent(link.href.split(',')[1]), text);
});
