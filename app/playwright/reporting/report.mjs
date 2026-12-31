import {randomUUID} from 'node:crypto';
import {mkdir, readFile, readdir, rename, writeFile} from 'node:fs/promises';
import {join, resolve} from 'node:path';

const escape = value => String(value).replace(/[&<>"']/g, c => ({
    '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;',
})[c]);
const statuses = ['failed', 'interrupted', 'incomplete', 'skipped', 'passed'];
const duration = ms => `${(ms / 1000).toFixed(1)} s`;
const list = (items, numbered = false) => items.map((item, index) => `${numbered ? index + 1 + '.' : '-'} ${item}`).join('\n');

function ticket(row, run) {
    return `# ${row.title}

## Description
${row.area} · ${row.level} · ${row.status}${row.phase ? ' during ' + row.phase : ''}
${row.failure ? 'Stopped at “' + row.failure + '”' : ''}

## Preconditions
${list(row.prerequisites) || 'No special conditions recorded.'}

## Steps to reproduce
${list(row.steps, true) || 'No manual steps recorded. Ask the test owner for the setup.'}

## Expected behaviour
${row.expected}

## Actual behaviour
${row.actual}

## Impact
${row.impact || 'Not assessed. Confirm the affected users and frequency before filing.'}

## Test environment
- Run ${run.id} · ${run.started}
- ${run.suite}${row.project ? ' · ' + row.project : ''} · ${duration(row.duration)}
- Test revision ${run.revision || 'unknown'} · Product version ${run.version || 'not recorded'}

## Evidence
${list(row.images.map(image => image.label + ' — ' + image.file)) || 'No reviewed screenshot available.'}
`;
}

const style = `
*{box-sizing:border-box}body{margin:0 auto;padding:32px 18px;max-width:1080px;font:16px/1.5 system-ui;color:#172c40;background:#f4f7fa}
a{color:#004f8f}h1{line-height:1.15;font-size:30px;margin:12px 0}h2{font-size:17px;margin:0}h3{font-size:15px;margin-bottom:4px}
p,ol,ul{margin:4px 0 16px}article,details,nav{background:white;border:1px solid #cdd9e4;border-radius:10px;margin:12px 0;padding:16px}
summary{cursor:pointer}summary span,small{color:#496175}small{display:block;margin-top:8px}strong{padding:3px 8px;border-radius:6px;background:#edf2f7;display:inline-block}
.failed,.interrupted{color:#8f1b1b;background:#ffeded}.passed{color:#115636;background:#def6eb}.skipped,.incomplete{color:#784302;background:#fff0cd}
nav,.images,.actions{display:flex;flex-wrap:wrap;gap:12px;align-items:center}nav{position:sticky;top:0;z-index:1}
input,select,button,textarea{font:inherit;border:1px solid #8da3b7;border-radius:6px;padding:7px;background:white;color:inherit}button{cursor:pointer;background:#144675;color:white}
textarea{width:100%;margin-top:8px;font-size:14px}img{display:block;max-height:160px;max-width:100%;object-fit:contain}
.images a{max-width:300px;overflow-wrap:anywhere;font-size:14px}details[open] summary{border-bottom:1px solid #d5e0ec;padding-bottom:12px}summary b{margin-left:8px}
@media(max-width:600px){nav{position:static}input,select{max-width:100%}}`;

const script = `
// Chromium treats neighbouring file URLs as different origins. Download the embedded copy instead.
for (const link of document.querySelectorAll('a[download]')) {
    const image = link.querySelector('img');
    link.href = image ? image.src : 'data:text/markdown;charset=utf-8,' + encodeURIComponent(link.closest('details').querySelector('textarea').value);
}
const filters = document.querySelectorAll('select');
const query = document.querySelector('input');
function filter() {
    let count = 0;
    for (const card of document.querySelectorAll('details')) {
        card.hidden = Array.from(filters).some(select => select.value && card.dataset[select.id] !== select.value)
            || !card.textContent.toLowerCase().includes(query.value.toLowerCase());
        if (!card.hidden) count++;
    }
    document.querySelector('output').textContent = count + ' shown';
}
document.addEventListener('input', filter);
document.addEventListener('click', async event => {
    const button = event.target.closest('button');
    if (!button) return;
    const field = button.closest('details').querySelector('textarea');
    field.hidden = false;
    field.select();
    try {
        await navigator.clipboard.writeText(field.value);
        button.textContent = 'Copied';
    } catch {
        button.textContent = 'Press Ctrl+C or ⌘C';
    }
});
filter();`;

function page(title, content, js = '') {
    return `<!doctype html><html lang="en"><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">
<meta http-equiv="Content-Security-Policy" content="default-src 'none'; img-src data:; style-src 'unsafe-inline'; script-src 'unsafe-inline'; base-uri 'none'">
<title>${escape(title)} · Prosuna QA</title><style>${style}</style><body>${content}<script>${js}</script></body></html>`;
}

function card(row, file, text) {
    const items = values => values.map(value => '<li>' + escape(value) + '</li>').join('');
    return `<details data-status="${escape(row.status)}" data-area="${escape(row.area)}" data-level="${escape(row.level)}">
<summary><strong class="${escape(row.status)}">${escape(row.status)}</strong><b>${escape(row.title)}</b>
<small>${escape([row.area, row.level, row.project, row.phase, duration(row.duration), ...row.tags].filter(Boolean).join(' · '))}</small></summary>
<h3>Preconditions</h3><ul>${items(row.prerequisites)}</ul>
<h3>Steps to reproduce</h3><ol>${items(row.steps)}</ol>
<h3>Expected behaviour</h3><p>${escape(row.expected)}</p>
<h3>Actual behaviour</h3>${row.failure ? '<p>Stopped at “' + escape(row.failure) + '”</p>' : ''}<p>${escape(row.actual)}</p>
<div class="images">${row.images.map(image => `<a download="${image.file}" href="screenshots/${image.file}"><img loading="lazy" src="${image.src}" alt="">Download · ${escape(image.label)}</a>`).join('')}</div>
<p>${row.images.length ? 'Check the pictures before attaching them to a ticket.' : 'No reviewed screenshot available.'}</p>
<div class="actions"><button>Copy Markdown</button><a download="${file}" href="issues/${file}">Download Markdown</a></div>
<textarea hidden readonly rows="14" aria-label="Ticket text">${escape(text)}</textarea></details>`;
}

function overview(run) {
    return `<p>${escape(run.started)} · ${escape(run.suite)} · ${duration(run.duration)} · ${escape(run.revision || 'unknown revision')}</p>
<p>${statuses.map(key => `<strong class="${key}">${Number(run.counts[key])} ${key}</strong>`).join(' ')}</p>`;
}

async function history(root) {
    const entries = await readdir(join(root, 'runs'));
    const articles = [];
    for (const id of entries.sort().reverse()) {
        if (!/^[\dTZ-]+-[a-f0-9]{10}$/.test(id)) continue;
        try {
            const summary = JSON.parse(await readFile(join(root, 'runs', id, 'summary.json'), 'utf8'));
            articles.push(`<article><h2><a href="runs/${id}/index.html">${id}</a></h2>${overview(summary)}</article>`);
        } catch { /* An incomplete write must not hide older reports. */ }
    }
    const temp = join(root, randomUUID() + '.tmp');
    await writeFile(temp, page('Run history', '<h1>Prosuna · Test runs</h1><p>Latest first. Select a run to inspect individual checks and download evidence.</p>' + articles.join('')));
    await rename(temp, join(root, 'index.html'));
}

export async function writeRun({suite, started, duration, rows, revision, version}, root = resolve('playwright-report/qa')) {
    const id = new Date(started).toISOString().replace(/[:.]/g, '-') + '-' + randomUUID().replaceAll('-', '').slice(0, 10);
    const dir = join(root, 'runs', id);
    await mkdir(join(dir, 'screenshots'), {recursive: true});
    await mkdir(join(dir, 'issues'));
    const counts = Object.fromEntries(statuses.map(key => [key, rows.filter(row => row.status === key).length]));
    const run = {id, started, suite, duration, counts, revision, version};
    const cards = [];
    for (const [index, item] of rows.entries()) {
        const name = 'scenario-' + String(index + 1).padStart(3, '0');
        const images = [];
        for (const image of item.images) {
            const file = `${name}-${images.length + 1}.png`;
            await writeFile(join(dir, 'screenshots', file), image.body);
            images.push({label: image.label, file, src: 'data:image/png;base64,' + image.body.toString('base64')});
        }
        const row = {...item, images};
        const text = ticket(row, run);
        await writeFile(join(dir, 'issues', name + '.md'), text);
        cards.push(card(row, name + '.md', text));
    }
    const filters = ['status', 'area', 'level'].map(key =>
        `<select id="${key}" aria-label="Filter by ${key}"><option value="">All ${key === 'status' ? 'statuses' : key + 's'}</option>${
            [...new Set(rows.map(row => row[key]))].sort().map(value => `<option>${escape(value)}</option>`).join('')
        }</select>`).join('');
    const content = `<a href="../../index.html">All test runs</a><h1>Prosuna · ${escape(suite)}</h1>${overview(run)}
<p>Review the observed behaviour before filing a bug. A setup or cleanup failure needs a separate investigation.</p>
<nav>${filters}<input type="search" aria-label="Search" placeholder="Search checks or tags"><output></output></nav>${cards.join('')}`;
    await writeFile(join(dir, 'index.html'), page(id, content, script));
    await writeFile(join(dir, 'summary.json'), JSON.stringify(run));
    await history(root);
    return join(dir, 'index.html');
}
