import {expect, type Page} from '@playwright/test';
import {openStaff, test, type AssignmentFixture} from '../../fixtures/administration';
import {end, freeTask, literal, manualStart, selection} from '../../fixtures/assignment';
import {
    seedDataModels, seedDataObjects, seedDepartments, seedTeams, seedUsers,
} from '../../fixtures/bulk-data';
import {createDataModel, createDataObject, type DataModel} from '../../fixtures/data-objects';
import {isolatedQuery as sql} from '../../fixtures/isolation';
import {checkStep} from '../../reporting/scenario';

const pageSize = 250;
const lists = {
    departments: '/api/departments-shadowed/',
    teams: '/api/teams/',
    users: '/api/users/',
    models: '/api/data-objects/',
};
const itemsOf = (model: DataModel) => `/api/data-objects/${model.key}/items/`;

/** Records, per list, the page numbers the select lists request, in the order of the requests. */
function trackPages(page: Page) {
    const pages = new Map<string, number[]>();
    page.on('request', request => {
        const url = new URL(request.url());
        if (request.method() !== 'GET' || url.searchParams.get('size') !== String(pageSize)) return;
        pages.set(url.pathname, [...(pages.get(url.pathname) ?? []), Number(url.searchParams.get('page'))]);
    });
    const complete = new Set<string>();
    page.on('response', async response => {
        const url = new URL(response.url());
        if (!response.ok() || response.request().method() !== 'GET' || url.searchParams.get('size') !== String(pageSize)) return;
        const result = await response.json().catch(() => undefined);
        if (result?.page && result.page.number + 1 >= result.page.totalPages) complete.add(url.pathname);
    });
    return {pages, complete};
}

/** A staff task that shows the three select lists: organisation units, teams and staff; data models; data objects. */
async function taskWithSelectLists(fixture: AssignmentFixture, model: DataModel) {
    const process = await fixture.create([
        manualStart(),
        freeTask(2, 'auswahl', literal([selection('user', fixture.user.id)]), {children: [
            {type: 38, id: 'zustaendige', label: 'Zuständige', weight: 12},
            {type: 40, id: 'datenmodell', label: 'Datenmodell', weight: 12},
            {type: 41, id: 'datenobjekt', label: 'Datenobjekt', weight: 12, dataModelKey: model.key, dataLabelAttributeKey: 'bezeichnung'},
        ]}),
        end(3),
    ]);
    const run = await process.start();
    const task = await run.waitForTask('auswahl', 'AwaitingStaff');
    return `/tasks/${run.instanceId}/${task.id}/edit`;
}

/**
 * Opens the task in a freshly loaded page, so that no list comes from the cache of an earlier visit, and opens each
 * select list once, because the lists load their entries when they are opened.
 */
async function openLists(page: Page, path: string, model: DataModel) {
    const {pages, complete} = trackPages(page);
    await openStaff(page, path);
    await expect(page.getByRole('button', {name: 'Erledigung bestätigen', exact: true})).toBeVisible({timeout: 60_000});
    const groups = [
        ['Zuständige', [lists.departments, lists.teams, lists.users]],
        ['Datenmodell', [lists.models]],
        ['Datenobjekt', [itemsOf(model)]],
    ] as const;
    for (const [label, paths] of groups) {
        const field = page.getByRole('combobox', {name: new RegExp(`^${label}`)});
        await expect(field).toBeVisible({timeout: 30_000});
        await checkStep(page, `Open “${label}” once`, field, () => field.click());
        // Wait for the final response for each source, including empty lists without a selectable option.
        await expect.poll(() => paths.filter(source => !complete.has(source)), {timeout: 60_000}).toEqual([]);
        await field.press('Escape');
        await expect(field).toHaveAttribute('aria-expanded', 'false');
    }
    return pages;
}

const pagesFor = (total: number) => Array.from({length: Math.max(1, Math.ceil(total / pageSize))}, (_, index) => index);

async function total(fixture: AssignmentFixture, path: string, query = '') {
    return (await fixture.api.get<{page: {totalElements: number}}>(`${path}?page=0&size=1${query}`)).page.totalElements;
}

test('each single-page selection list is requested once and offers its options', {tag: ['@requires-auth', '@writes', '@isolated']}, async ({fixture}) => {
    const model = await createDataModel(fixture);
    await createDataObject(fixture, model, 'Einziges Objekt');
    await fixture.team('Team');
    const path = await taskWithSelectLists(fixture, model);

    const pages = await openLists(fixture.staff, path, model);
    for (const list of [...Object.values(lists), itemsOf(model)]) {
        expect(pages.get(list), `${list} is requested once`).toEqual([0]);
    }

    // The lists still offer their entries.
    const page = fixture.staff;
    const field = page.getByRole('combobox', {name: /^Datenobjekt/});
    await checkStep(page, 'Reopen “Datenobjekt”', field, () => field.click());
    await expect(page.getByRole('option', {name: /Einziges Objekt/})).toBeVisible({timeout: 30_000});
    await checkStep(page, 'Verify that “Einziges Objekt” is available', page.getByRole('option', {name: /Einziges Objekt/}));
});

test('empty team and data object lists each request only page one', {tag: ['@requires-auth', '@writes', '@isolated', '@database']}, async ({fixture}) => {
    expect(Number(sql('SELECT count(*) FROM teams')), 'The test starts without teams').toBe(0);
    const model = await createDataModel(fixture);
    const path = await taskWithSelectLists(fixture, model);

    const pages = await openLists(fixture.staff, path, model);
    expect(pages.get(lists.teams), 'The empty team list is requested once').toEqual([0]);
    expect(pages.get(itemsOf(model)), 'The empty data object list is requested once').toEqual([0]);
});

test('all selection lists stop after three pages and offer entries from the last page', {tag: ['@requires-auth', '@writes', '@isolated', '@database']}, async ({fixture}) => {
    const model = await createDataModel(fixture);
    seedDataObjects(fixture, model, 501);
    seedDataModels(fixture, model, 520);
    seedDepartments(fixture, 520);
    seedTeams(fixture, 501);
    seedUsers(fixture, 520);
    const path = await taskWithSelectLists(fixture, model);
    const expected = {
        [lists.departments]: pagesFor(await total(fixture, lists.departments)),
        [lists.teams]: pagesFor(await total(fixture, lists.teams)),
        [lists.users]: pagesFor(await total(fixture, lists.users, '&deletedInIdp=false&disabledInIdp=false')),
        [lists.models]: pagesFor(await total(fixture, lists.models)),
        [itemsOf(model)]: pagesFor(await total(fixture, itemsOf(model))),
    };
    for (const [list, numbers] of Object.entries(expected)) expect(numbers, `${list} spans three pages`).toEqual([0, 1, 2]);

    const pages = await openLists(fixture.staff, path, model);
    for (const [list, numbers] of Object.entries(expected)) {
        expect(pages.get(list), `${list} is requested page by page up to the last page`).toEqual(numbers);
    }

    // Entries of the last page are offered in each list.
    const page = fixture.staff;
    const objects = page.getByRole('combobox', {name: /^Datenobjekt/});
    await checkStep(page, 'Search for “Objekt 0501”', objects, async () => {
        await objects.click();
        await objects.fill('Objekt 0501');
    });
    await expect(page.getByRole('option', {name: /Objekt 0501/})).toBeVisible({timeout: 30_000});
    await checkStep(page, 'Check that the last data object is available', page.getByRole('option', {name: /Objekt 0501/}));
    await page.keyboard.press('Escape');

    const models = page.getByRole('combobox', {name: /^Datenmodell/});
    await checkStep(page, 'Search for “Massen-Modell 0520”', models, async () => {
        await models.click();
        await models.fill('Massen-Modell 0520');
    });
    await expect(page.getByRole('option', {name: new RegExp(`${fixture.prefix} Massen-Modell 0520`)})).toBeVisible({timeout: 30_000});
    await checkStep(page, 'Check that the last data model is available',
        page.getByRole('option', {name: new RegExp(`${fixture.prefix} Massen-Modell 0520`)}));
    await page.keyboard.press('Escape');

    const responsible = page.getByRole('combobox', {name: /^Zuständige/});
    await checkStep(page, 'Search for “Massen-Team 0501”', responsible, async () => {
        await responsible.click();
        await responsible.fill('Massen-Team 0501');
    });
    await expect(page.getByRole('option', {name: new RegExp(`${fixture.prefix} Massen-Team 0501`)})).toBeVisible({timeout: 30_000});
    await checkStep(page, 'Check that the last team is available', page.getByRole('option', {name: new RegExp(`${fixture.prefix} Massen-Team 0501`)}));
});

for (const [count, numbers] of [[250, [0]], [251, [0, 1]], [500, [0, 1]]] as const) {
    test(`the selector stops at the last page of ${count} data objects`, {tag: ['@requires-auth', '@writes', '@isolated', '@database']}, async ({fixture}) => {
        const model = await createDataModel(fixture);
        seedDataObjects(fixture, model, count);
        expect(await total(fixture, itemsOf(model))).toBe(count);
        const path = await taskWithSelectLists(fixture, model);

        const pages = await openLists(fixture.staff, path, model);
        expect(pages.get(itemsOf(model))).toEqual([...numbers]);
    });
}
