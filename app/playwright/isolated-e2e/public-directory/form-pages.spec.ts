import {expect, type Page} from '@playwright/test';
import {test, type AssignmentFixture} from '../../fixtures/administration';
import {end, literal, model, node} from '../../fixtures/assignment';
import {seedPublishedForms} from '../../fixtures/bulk-data';
import {isolatedQuery as sql} from '../../fixtures/isolation';
import {checkStep} from '../../reporting/scenario';

const pageSize = 999;

/** Publishes a process whose form is listed in the public form directory. */
async function publishedForm(fixture: AssignmentFixture, title: string) {
    const process = await fixture.create(model([
        node(1, 'eingang', 'de.aivot.form.form', {
            formSlug: literal('start'),
            formLayout: literal({
                type: 0, id: 'formular', publicTitle: title, showOnFormIndexPage: true,
                children: [
                    {type: 1, id: 'angaben', title: 'Angaben', children: [
                        {type: 15, id: 'anliegen', label: 'Anliegen', destinationKey: 'anliegen', weight: 12, required: true},
                    ]},
                    {type: 19, id: 'zusammenfassung'},
                    {type: 18, id: 'uebermittlung'},
                ],
            }),
            identities: literal([]),
        }, 'Formular übermitteln'),
        end(2),
    ], [{fromNodeId: 1, toNodeId: 2, viaPort: 'input'}]));
    await fixture.api.put(`/api/process-versions/${process.processId}/1/publish/`, {});
    return process;
}

/** Number of forms the public directory interface lists, as an anonymous visitor would get it. */
async function publicTotal(page: Page) {
    const response = await page.request.get('/api/public/forms/?page=0&size=1');
    expect(response.ok()).toBe(true);
    return (await response.json() as {page: {totalElements: number}}).page.totalElements;
}

/** Opens the directory without a login and returns the requests it sent for its list. */
async function openDirectory(fixture: AssignmentFixture, count: number) {
    const page = await fixture.newPage();
    const requests: {page: string | null; size: string | null; sort: string | null}[] = [];
    page.on('request', request => {
        const url = new URL(request.url());
        if (url.pathname === '/api/public/forms/' && request.method() === 'GET') {
            requests.push({page: url.searchParams.get('page'), size: url.searchParams.get('size'), sort: url.searchParams.get('sort')});
        }
    });
    await page.goto('/', {waitUntil: 'domcontentloaded'});
    await expect(page.getByRole('heading', {name: 'Formulare', exact: true})).toBeVisible({timeout: 90_000});
    await expect(entries(page)).toHaveCount(count, {timeout: 90_000});
    await checkStep(page, 'Open “Formulare” without signing in and check the number of forms',
        page.getByRole('heading', {name: 'Formulare', exact: true}));
    return {page, requests};
}

/** Selects a column of the copied form whose form element has the highest number. */
const newestForm = (fixture: AssignmentFixture, column: 'process.slug' | 'process.internal_title') => {
    expect(fixture.prefix).toMatch(/^e2e-[a-f0-9]{12}$/);
    return `SELECT ${column} FROM process_nodes AS node JOIN processes AS process ON process.id = node.process_id
     WHERE process.slug LIKE '${fixture.prefix}-massen-formular-%' AND node.process_node_definition_key = 'de.aivot.form.form'
     ORDER BY node.id DESC LIMIT 1`;
};

const entries = (page: Page) => page.locator('a[href^="/form/"]');
const requested = (requests: {page: string | null}[]) => [...new Set(requests.map(request => Number(request.page)))].sort((a, b) => a - b);

test('the directory lists 1005 published forms once each in title order', {tag: ['@requires-auth', '@writes', '@isolated', '@database']}, async ({fixture}) => {
    const source = await publishedForm(fixture, `${fixture.prefix} Ausgangsformular`);
    const visitor = await fixture.newPage();
    const before = await publicTotal(visitor);
    seedPublishedForms(fixture, source, 1005 - before);
    expect(await publicTotal(visitor)).toBe(1005);

    const {page, requests} = await openDirectory(fixture, 1005);
    expect(requested(requests), 'Both pages were requested').toEqual([0, 1]);
    for (const request of requests) {
        expect(request.size).toBe(String(pageSize));
        // The fixed order keeps the two pages free of overlaps and gaps.
        expect(request.sort).toBe('id,ASC');
    }

    const links = await entries(page).evaluateAll(elements => elements.map(element => element.getAttribute('href')));
    expect(new Set(links).size, 'No form is listed twice').toBe(1005);
    // The interface returns the forms ordered by the number of their form element; the highest one comes last.
    const lastSlug = sql(newestForm(fixture, 'process.slug'));
    expect(links, 'The last form of the second page is listed').toContain(`/form/${lastSlug}/start`);

    // The directory still shows the forms sorted by title.
    const titles = await page.getByText(new RegExp(`^${fixture.prefix} Massen-Formular \\d{4}$`)).allTextContents();
    expect(titles).toEqual([...titles].sort((left, right) => left.localeCompare(right, 'de')));
    expect(titles).toHaveLength(1005 - before);

    const last = page.getByText(titles.at(-1)!, {exact: true});
    await last.scrollIntoViewIfNeeded();
    await expect(last).toBeVisible();
    await checkStep(page, 'Check the final title at the end of the directory', last);
});

test('a visitor can search across pages and open a published form', {tag: ['@requires-auth', '@writes', '@isolated', '@database']}, async ({fixture}) => {
    const source = await publishedForm(fixture, `${fixture.prefix} Ausgangsformular`);
    const visitor = await fixture.newPage();
    seedPublishedForms(fixture, source, 1005 - await publicTotal(visitor));
    expect(await publicTotal(visitor)).toBe(1005);
    // The interface orders the forms by the number of their form element. The highest one is the 1,005th entry
    // and therefore lies on the second page.
    const newest = sql(newestForm(fixture, 'process.internal_title'));

    const {page} = await openDirectory(fixture, 1005);
    const search = page.getByLabel('Formular suchen');
    await checkStep(page, 'Search for the last form on the second page', search, () => search.fill(newest));
    await expect(entries(page)).toHaveCount(1);
    await expect(page.getByText(newest, {exact: true})).toBeVisible();
    await checkStep(page, 'Verify that the search returns one matching title', page.getByText(newest, {exact: true}));

    // The original form is a real form: its entry opens it.
    await checkStep(page, 'Search for the original form', search, () => search.fill(`${fixture.prefix} Ausgangsformular`));
    await expect(entries(page)).toHaveCount(1);
    // The entry opens the form in a new tab; the test follows its address in the same page.
    await expect(entries(page)).toHaveAttribute('href', `/form/${source.slug}/start`);
    await checkStep(page, 'Follow the original form link', entries(page), async () => {
        await page.goto(`/form/${source.slug}/start`, {waitUntil: 'domcontentloaded'});
    });
    await expect(page.getByText(`${fixture.prefix} Ausgangsformular`).first()).toBeVisible({timeout: 60_000});
    await checkStep(page, 'Check the title of the opened form', page.getByText(`${fixture.prefix} Ausgangsformular`).first());
});

for (const [count, pages] of [[999, [0]], [1000, [0, 1]], [1999, [0, 1, 2]]] as const) {
    test(`the directory fetches exactly ${count} distinct forms`, {tag: ['@requires-auth', '@writes', '@isolated', '@database']}, async ({fixture}) => {
        const source = await publishedForm(fixture, `${fixture.prefix} Ausgangsformular`);
        const visitor = await fixture.newPage();
        seedPublishedForms(fixture, source, count - await publicTotal(visitor));
        expect(await publicTotal(visitor)).toBe(count);

        const {page, requests} = await openDirectory(fixture, count);
        expect(requested(requests)).toEqual([...pages]);
        const links = await entries(page).evaluateAll(elements => elements.map(element => element.getAttribute('href')));
        expect(new Set(links).size).toBe(count);
    });
}
