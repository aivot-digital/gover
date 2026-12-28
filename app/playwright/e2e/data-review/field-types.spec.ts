import {press} from '../../reporting/scenario';
import {expect, type Locator, type Page} from '@playwright/test';
import {DateTime} from 'luxon';
import {ElementType} from '../../../src/data/element-type/element-type';
import {field} from '../../models/fields';
import {test} from '../../fixtures/data-review';
import {accept, fillText, rate, rating, textInput, verifyAcceptance} from '../../pages/review';

test.describe.configure({timeout: 180_000});

const label = 'Zu prüfender Wert';
const dataKey = 'testValue';

type FieldCase = {
    title: string;
    type: ElementType;
    properties?: Record<string, unknown>;
    enter: (page: Page, corrected: boolean) => Promise<void>;
    before: unknown;
    after: unknown;
    assertValue?: (actual: unknown, expected: unknown, zone: string) => void;
    invalidInput?: string;
    enterInvalid?: (page: Page) => Promise<void>;
};

function fieldGroup(scope: Page | Locator, name: string) {
    return scope.getByRole('group', {name: new RegExp(`^${name}(?: – optional)?$`)});
}

// The MUI date/time controls expose editable segments in display order. Use the same
// segmented keyboard input a person uses and blur to commit the complete value.
async function enterSegments(group: Locator, values: string[]) {
    const segments = group.locator('[contenteditable="true"]');
    await expect(segments).toHaveCount(values.length);
    for (let index = 0; index < values.length; index++) {
        const segment = segments.nth(index);
        await segment.click();
        await segment.pressSequentially(values[index]);
    }
    for (let index = 0; index < values.length; index++) {
        await expect(segments.nth(index)).toHaveText(values[index]);
    }
    await segments.last().press('Tab');
}

async function enterRange(page: Page, start: string[], end: string[]) {
    const range = fieldGroup(page, label);
    await enterSegments(fieldGroup(range, 'Von'), start);
    await enterSegments(fieldGroup(range, 'Bis'), end);
}

async function editTable(page: Page, corrected: boolean) {
    const grid = page.getByRole('grid', {name: new RegExp(`^${label}`)});
    if (!corrected) await page.getByRole('button', {name: 'Tabellenzeile hinzufügen'}).click();
    const cell = grid.locator('[role="gridcell"][data-field="item"]');
    // DataGrid marks a cell as editable only after the backend derivation is complete.
    await expect(cell).toHaveClass(/MuiDataGrid-cell--editable/);
    await cell.dblclick();
    const editor = cell.getByRole('textbox');
    await editor.fill(corrected ? 'Berichtigt' : 'Ursprünglich');
    await editor.press('Enter');
    await expect(cell).toHaveText(corrected ? 'Berichtigt' : 'Ursprünglich');
}

async function editChips(page: Page, corrected: boolean) {
    const input = page.getByRole('combobox', {name: new RegExp(`^${label}`)});
    await expect(input).toBeEditable();
    if (corrected) {
        // Backspace in the empty input removes the last chip via MUI's normal keyboard interaction.
        await input.click();
        await input.press('Backspace');
    }
    await input.fill(corrected ? 'Neu' : 'Alt');
    await input.press('Enter');
    await input.blur();
    await expect(page.getByText(corrected ? 'Neu' : 'Alt', {exact: true})).toBeVisible();
}

async function editPoint(page: Page, corrected: boolean) {
    await press(page, 'Koordinaten');
    await fillText(page, 'Breitengrad', corrected ? '52,51' : '52,52');
    await fillText(page, 'Längengrad', '13,405');
    await page.getByRole('button', {name: 'Koordinaten auf Karte anzeigen'}).click();
}

async function enterPhone(page: Page, value: string) {
    const input = textInput(page, label);
    await expect(input).toBeEditable();
    await input.click();
    await input.press('ControlOrMeta+a');
    await input.press('Backspace');
    await expect(input).toHaveValue('');
    await input.pressSequentially(value);
    await expect(input).toHaveValue(value);
    await input.blur();
}

const options = [{value: 'one', label: 'Erste Option'}, {value: 'two', label: 'Zweite Option'}];
const dateStart = ['15', '03', '2026'];
const dateEnd = ['17', '03', '2026'];
const dateChanged = ['16', '03', '2026'];
const debouncedPickers = new Set([
    ElementType.Date, ElementType.Time, ElementType.DateTime,
    ElementType.DateRange, ElementType.TimeRange, ElementType.DateTimeRange,
]);

const cases: FieldCase[] = [
    {
        title: 'checkbox', type: ElementType.Checkbox,
        properties: {variant: 'standard'},
        enter: async (page, corrected) => {
            const checkbox = page.getByRole('checkbox', {name: new RegExp(`^${label}`)});
            await checkbox.setChecked(!corrected);
        },
        before: true, after: false,
    },
    {
        title: 'date', type: ElementType.Date, properties: {mode: 'day'},
        enter: (page, corrected) => enterSegments(fieldGroup(page, label), corrected ? dateChanged : dateStart),
        before: '2026-03-15', after: '2026-03-16',
    },
    {
        title: 'multiple choice', type: ElementType.MultiCheckbox,
        properties: {options, optionsSource: 'manual', presentation: 'checkboxes'},
        enter: async (page, corrected) => {
            await page.getByRole('checkbox', {name: 'Erste Option', exact: true}).setChecked(!corrected);
            if (corrected) await page.getByRole('checkbox', {name: 'Zweite Option', exact: true}).check();
        },
        before: ['one'], after: ['two'],
    },
    {
        title: 'number', type: ElementType.Number,
        properties: {decimalPlaces: 2},
        enter: (page, corrected) => fillText(page, label, corrected ? '12,5' : '0'),
        before: 0, after: 12.5,
    },
    {
        title: 'duration', type: ElementType.Duration,
        properties: {precision: 'minute', largestUnit: 'hour'},
        enter: async (page, corrected) => {
            await fillText(page, 'Stunden', '1');
            await fillText(page, 'Minuten', corrected ? '45' : '15');
        },
        before: 4500, after: 6300,
    },
    {
        title: 'drop-down selection', type: ElementType.Select,
        properties: {options, optionsSource: 'manual', presentation: 'radio'},
        enter: async (page, corrected) => {
            await page.getByRole('radio', {name: corrected ? 'Zweite Option' : 'Erste Option', exact: true}).check();
        },
        before: 'one', after: 'two',
    },
    {
        title: 'table', type: ElementType.Table,
        properties: {fields: [{key: 'item', label: 'Bezeichnung', datatype: 'string', optional: false}]},
        enter: editTable,
        before: [{item: 'Ursprünglich'}], after: [{item: 'Berichtigt'}],
    },
    {
        title: 'text', type: ElementType.Text, properties: {required: true},
        enter: (page, corrected) => fillText(page, label, corrected ? 'Berichtigte Angabe' : 'Ursprüngliche Angabe'),
        before: 'Ursprüngliche Angabe', after: 'Berichtigte Angabe', invalidInput: '',
    },
    {
        title: 'phone number', type: ElementType.PhoneNumber, properties: {defaultCountry: 'DE'},
        enter: (page, corrected) => enterPhone(page, corrected ? '30123457' : '30123456'),
        before: '+4930123456', after: '+4930123457', enterInvalid: page => enterPhone(page, '1'),
    },
    {
        title: 'email address', type: ElementType.Email,
        enter: (page, corrected) => fillText(page, label, corrected ? 'neu@example.com' : 'alt@example.com'),
        before: 'alt@example.com', after: 'neu@example.com',
    },
    {
        title: 'formatted text', type: ElementType.RichTextInput,
        enter: async (page, corrected) => {
            const input = textInput(page, label);
            await expect(input).toBeEditable();
            await input.fill(corrected ? 'Neuer Text' : 'Alter Text');
            await input.blur();
        },
        before: 'Alter Text', after: 'Neuer Text',
        assertValue: (actual, expected) => expect(String(actual).trim()).toBe(expected),
    },
    {
        title: 'time', type: ElementType.Time, properties: {mode: 'minute'},
        enter: (page, corrected) => enterSegments(fieldGroup(page, label), corrected ? ['10', '30'] : ['09', '15']),
        before: '09:15:00', after: '10:30:00',
        assertValue: (actual, expected) => expect(String(actual).slice(0, 5)).toBe(String(expected).slice(0, 5)),
    },
    {
        title: 'keywords', type: ElementType.ChipInput,
        enter: editChips,
        before: ['Alt'], after: ['Neu'],
    },
    {
        title: 'date and time', type: ElementType.DateTime, properties: {mode: 'minute'},
        enter: (page, corrected) => enterSegments(fieldGroup(page, label), [...dateStart, corrected ? '10' : '09', '15']),
        before: '2026-03-15T09:15', after: '2026-03-15T10:15',
        assertValue: (actual, expected, zone) => expect(Date.parse(String(actual))).toBe(DateTime.fromISO(String(expected), {zone}).toMillis()),
    },
    {
        title: 'date range', type: ElementType.DateRange, properties: {mode: 'day'},
        enter: (page, corrected) => enterRange(page, corrected ? dateChanged : dateStart, dateEnd),
        before: {start: '2026-03-15', end: '2026-03-17'}, after: {start: '2026-03-16', end: '2026-03-17'},
    },
    {
        title: 'time range', type: ElementType.TimeRange, properties: {mode: 'minute'},
        enter: (page, corrected) => enterRange(page, corrected ? ['10', '30'] : ['09', '15'], ['12', '00']),
        before: {start: '09:15', end: '12:00'}, after: {start: '10:30', end: '12:00'},
        assertValue: (actual, expected) => {
            const range = actual as {start: string; end: string};
            expect({start: range.start.slice(0, 5), end: range.end.slice(0, 5)}).toEqual(expected);
        },
    },
    {
        title: 'date and time range', type: ElementType.DateTimeRange, properties: {mode: 'minute'},
        enter: (page, corrected) => enterRange(page, [...dateStart, corrected ? '10' : '09', '15'], [...dateEnd, '12', '00']),
        before: {start: '2026-03-15T09:15', end: '2026-03-17T12:00'},
        after: {start: '2026-03-15T10:15', end: '2026-03-17T12:00'},
        assertValue: (actual, expected, zone) => {
            const range = actual as {start: string; end: string};
            const target = expected as {start: string; end: string};
            expect(Date.parse(range.start)).toBe(DateTime.fromISO(target.start, {zone}).toMillis());
            expect(Date.parse(range.end)).toBe(DateTime.fromISO(target.end, {zone}).toMillis());
        },
    },
    {
        title: 'map point', type: ElementType.MapPoint,
        properties: {zoom: 11, centerLatitude: 52.52, centerLongitude: 13.405},
        enter: editPoint,
        before: {latitude: 52.52, longitude: 13.405}, after: {latitude: 52.51, longitude: 13.405},
        assertValue: (actual, expected) => expect(actual).toMatchObject(expected as Record<string, unknown>),
    },
];

for (const scenario of cases) {
    test(`staff can review and correct the existing ${scenario.title} value`, {tag: ['@requires-auth', '@writes']}, async ({review}) => {
        const run = await review.start({
            fields: [field(scenario.type, dataKey, label, scenario.properties)],
            intake: page => scenario.enter(page, false),
            staffCorrections: 'accept',
        });
        const zone = await run.staff.evaluate(() => window.AppConfig.applicationTimeZone);
        const assertValue = scenario.assertValue ?? ((actual, expected) => expect(actual).toEqual(expected));
        assertValue((await run.task()).processData[dataKey], scenario.before, zone);

        await expect(rating(run.staff, label, 'Nicht bewertet')).toBeVisible();
        await rate(run.staff, label, 'Selbst korrigieren');
        if (scenario.invalidInput != null || scenario.enterInvalid != null) {
            await fillText(run.staff, `Kommentar: ${label}`, 'Angabe anhand des Nachweises berichtigt.');
            if (scenario.enterInvalid) await scenario.enterInvalid(run.staff);
            else await fillText(run.staff, label, scenario.invalidInput!);
            const acceptButton = run.staff.getByRole('button', {name: 'Akzeptieren', exact: true});
            if (await acceptButton.isEnabled()) {
                const rejected = run.staff.waitForResponse(response => response.request().method() === 'PUT'
                    && new URL(response.url()).searchParams.get('event') === 'accept');
                await acceptButton.click();
                expect((await rejected).status()).toBe(400);
                await expect(run.staff.getByText('Aktion wird verarbeitet: Akzeptieren', {exact: true})).toBeHidden();
            }
            await expect(textInput(run.staff, label)).toHaveAttribute('aria-invalid', 'true');
            expect(['AwaitingStaff', 'InProgress']).toContain((await run.task()).status);
            await textInput(run.staff, label).click();
        }
        await scenario.enter(run.staff, true);
        await fillText(run.staff, `Kommentar: ${label}`, 'Angabe anhand des Nachweises berichtigt.');

        // The date/time pickers have a deliberate debounce. Wait for the real
        // task draft before testing the decision; another case tests immediate submission.
        if (debouncedPickers.has(scenario.type)) {
            await expect(async () => {
                const draft = (await run.task()).runtimeData.staffTaskViewData as Record<string, {value: unknown}> | undefined;
                assertValue(draft?.[dataKey]?.value, scenario.after, zone);
            }).toPass({timeout: 20_000});
        }

        await accept(run);
        const completed = await run.task();
        assertValue(completed.processData[dataKey], scenario.after, zone);
        expect(completed.nodeData.history).toEqual(expect.arrayContaining([
            expect.objectContaining({elementId: dataKey, action: 'corrected'}),
        ]));
    });
}

test('staff can correct an invalid email address after a rejected decision', {tag: ['@requires-auth', '@writes']}, async ({review}) => {
    const run = await review.start({
        fields: [field(ElementType.Email, dataKey, label)],
        intake: page => fillText(page, label, 'alt@example.com'),
    });
    const staff = run.staff;
    await rate(staff, label, 'Selbst korrigieren');
    await fillText(staff, `Kommentar: ${label}`, 'E-Mail-Adresse berichtigt.');
    await fillText(staff, label, 'keine-mailadresse');

    const sendDecision = async () => {
        const submission = staff.waitForResponse(response => response.request().method() === 'PUT'
            && new URL(response.url()).searchParams.get('event') === 'accept');
        await press(staff, 'Akzeptieren');
        const response = await submission;
        const request = response.request();
        const contentType = (await request.allHeaders())['content-type'];
        const body = await new Response(Uint8Array.from(request.postDataBuffer()!), {
            headers: {'content-type': contentType},
        }).formData();
        const inputs = JSON.parse(String(body.get('inputs')));
        const evidence = {value: inputs[dataKey]?.value, status: response.status()};
        await expect(staff.getByText('Aktion wird verarbeitet: Akzeptieren', {exact: true})).toBeHidden();
        return evidence;
    };

    expect(await sendDecision()).toEqual({value: 'keine-mailadresse', status: 400});
    await expect(textInput(staff, label)).toHaveAttribute('aria-invalid', 'true');
    expect(['AwaitingStaff', 'InProgress']).toContain((await run.task()).status);

    // Start the correction only once the invalid decision has finished and the field is reachable again.
    await textInput(staff, label).click();
    await fillText(staff, label, 'neu@example.com');
    await expect(textInput(staff, label)).toHaveValue('neu@example.com');
    expect(await sendDecision()).toEqual({value: 'neu@example.com', status: 200});
    await run.waitForStatus('Completed');
    expect((await run.task()).processData[dataKey]).toBe('neu@example.com');
});

test('accepting immediately after a date change saves the visible date', {tag: ['@requires-auth', '@writes']}, async ({review}) => {
    const run = await review.start({
        fields: [field(ElementType.Date, dataKey, label, {mode: 'day'})],
        intake: page => enterSegments(fieldGroup(page, label), dateStart),
    });
    await rate(run.staff, label, 'Selbst korrigieren');
    await fillText(run.staff, `Kommentar: ${label}`, 'Datum anhand des Nachweises korrigiert.');
    // A person can paste the comment first and submit as soon as the edited
    // date is displayed. The task must include that last visible edit.
    await test.step('Change 15 March 2026 to 16 March and immediately select “Akzeptieren”', async () => {
        const day = fieldGroup(run.staff, label).locator('[contenteditable="true"]').first();
        await day.click();
        await day.pressSequentially('16');
        await expect(day).toHaveText('16');
        // A screenshot here can let the pending date update finish and conceal the regression.
        await run.staff.getByRole('button', {name: 'Akzeptieren', exact: true}).click();
        await verifyAcceptance(run);
    });
    expect((await run.task()).processData[dataKey]).toBe('2026-03-16');
});
