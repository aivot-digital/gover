import {press} from '../../reporting/scenario';
import type {Locator, Page} from '@playwright/test';
import {expect} from '@playwright/test';
import {fileField, repeatField, textField} from '../../models/fields';
import {test} from '../../fixtures/data-review';
import {fillText} from '../../pages/review';

test.describe.configure({timeout: 180_000});

const childName = 'Vorname';
const childrenLabel = 'Kinder';

function children(overrides: Record<string, unknown> = {}) {
    return repeatField('children', childrenLabel, [textField('firstName', childName, {required: true})], {
        headlineTemplate: 'Kind #',
        addLabel: 'Kind hinzufügen',
        removeLabel: 'Kind entfernen',
        sortable: true,
        maximumSets: 3,
        ...overrides,
    });
}

function row(scope: Page | Locator, label: string) {
    return scope.getByRole('group', {name: label, exact: true});
}

function nameField(scope: Page | Locator, label = childName) {
    return scope.getByRole('textbox', {name: new RegExp(`^${label}(?:\\s|$)`)});
}

function rating(scope: Page | Locator, field: string, participant = false) {
    return scope.getByRole('button', {name: new RegExp(`^${participant ? 'Ihre Rückmeldung' : 'Bewertung'}: ${field}:`)});
}

async function selectRating(page: Page, scope: Page | Locator, field: string, choice: string | RegExp, participant = false) {
    await rating(scope, field, participant).click();
    await page.getByRole('menuitem', {name: choice, exact: typeof choice === 'string'}).click();
}

async function note(scope: Page | Locator, field: string, value: string) {
    await fillText(scope, `Kommentar: ${field}`, value);
}

async function addChild(page: Page, index: number, value: string) {
    await press(page, 'Kind hinzufügen');
    await fillText(row(page, `Kind ${index}`), childName, value);
}

async function twoChildren(page: Page) {
    await addChild(page, 1, 'Kim');
    await addChild(page, 2, 'Robin');
}

async function removeRow(page: Page, scope: Locator, buttonName = 'Kind entfernen') {
    await scope.getByRole('button', {name: buttonName, exact: true}).click();
    await page.getByRole('dialog').getByRole('button', {name: 'Löschen', exact: true}).click();
}

async function moveUp(page: Page, index: number) {
    await row(page, `Kind ${index}`).getByRole('button', {name: `Kind ${index} verschieben`}).click();
    await page.getByRole('menuitem', {name: 'Nach oben verschieben'}).click();
}

async function confirmRemaining(page: Page) {
    await page.getByRole('button', {name: 'Übrige Felder als korrekt markieren'}).click();
}

async function requestCorrection(page: Page) {
    await press(page, 'Korrektur anfordern');
}

async function submitCorrection(page: Page) {
    await press(page, 'Korrektur übermitteln');
}

async function accept(page: Page) {
    await press(page, 'Akzeptieren');
}

test('rates each row independently and reopens only a corrected row', {tag: ['@requires-auth', '@writes', '@mailpit']}, async ({review}) => {
    const run = await review.start({fields: [children()], intake: twoChildren, editableFields: 'marked'});
    const staff = run.staff;
    await expect(nameField(row(staff, 'Kind 1'))).toBeDisabled();
    await expect(nameField(row(staff, 'Kind 2'))).toBeDisabled();
    await selectRating(staff, staff, childrenLabel, 'Korrekt');
    await selectRating(staff, row(staff, 'Kind 1'), childName, 'Korrekt');
    await accept(staff);
    await expect(row(staff, 'Kind 2').getByText('Wählen Sie eine Bewertung für dieses Feld.')).toBeVisible();
    await selectRating(staff, row(staff, 'Kind 2'), childName, /^Korrektur durch/);
    await note(row(staff, 'Kind 2'), childName, 'Bitte die Schreibweise prüfen');
    await requestCorrection(staff);
    await run.waitForStatus('AwaitingCustomer');
    const participant = await run.openParticipant();
    await expect(nameField(row(participant, 'Kind 1'))).toBeDisabled();
    await expect(rating(row(participant, 'Kind 1'), childName, true)).toHaveCount(0);
    await selectRating(participant, row(participant, 'Kind 2'), childName, 'Angabe ändern', true);
    await fillText(row(participant, 'Kind 2'), childName, 'Robyn');
    await submitCorrection(participant);
    await run.waitForStatus('AwaitingStaff');
    await run.openStaff();
    await expect(rating(row(staff, 'Kind 1'), childName)).toHaveAccessibleName(/Korrekt$/);
    await expect(rating(row(staff, 'Kind 2'), childName)).toHaveAccessibleName(/Neu zu prüfen$/);
    await expect(nameField(row(staff, 'Kind 2'))).toHaveValue('Robyn');
    await selectRating(staff, row(staff, 'Kind 2'), childName, 'Korrekt');
    await accept(staff);
    await run.waitForStatus('Completed');
    expect((await run.task()).processData.children).toEqual([{firstName: 'Kim'}, {firstName: 'Robyn'}]);
});

test('gates row addition, removal and reordering behind the structural rating', {tag: ['@requires-auth', '@writes']}, async ({review}) => {
    const run = await review.start({fields: [children()], intake: twoChildren});
    const staff = run.staff;
    await expect(staff.getByRole('button', {name: 'Kind hinzufügen'})).toHaveCount(0);
    await expect(staff.getByRole('button', {name: 'Kind entfernen'})).toHaveCount(0);
    await expect(staff.getByRole('button', {name: /Kind \d verschieben/})).toHaveCount(0);
    await selectRating(staff, staff, childrenLabel, 'Selbst korrigieren');
    await note(staff, childrenLabel, 'Reihenfolge berichtigen');
    await moveUp(staff, 2);
    await expect(nameField(row(staff, 'Kind 1'))).toHaveValue('Robin');
    await removeRow(staff, row(staff, 'Kind 2'));
    await expect(row(staff, 'Kind 2')).toHaveCount(0);
    await addChild(staff, 2, 'Sam');
    await expect(nameField(row(staff, 'Kind 2'))).toHaveValue('Sam');

    // Retracting the structural correction must restore both original rows in their original order.
    await selectRating(staff, staff, childrenLabel, 'Korrekt');
    await expect(nameField(row(staff, 'Kind 1'))).toHaveValue('Kim');
    await expect(nameField(row(staff, 'Kind 2'))).toHaveValue('Robin');
    await expect(staff.getByRole('button', {name: 'Kind hinzufügen'})).toHaveCount(0);
    await expect(staff.getByRole('button', {name: 'Kind entfernen'})).toHaveCount(0);
    await confirmRemaining(staff);
    await expect(rating(row(staff, 'Kind 2'), childName)).toHaveAccessibleName(/Korrekt$/);
    await accept(staff);
    await run.waitForStatus('Completed');
    expect((await run.task()).processData.children).toEqual([{firstName: 'Kim'}, {firstName: 'Robin'}]);
});

test('preserves row identity, ratings and exchange when a participant reorders or removes rows', {tag: ['@requires-auth', '@writes', '@mailpit']}, async ({review}) => {
    const run = await review.start({fields: [children()], intake: twoChildren, editableFields: 'all'});
    const staff = run.staff;
    await selectRating(staff, staff, childrenLabel, /^Korrektur durch/);
    await note(staff, childrenLabel, 'Bitte die Datensätze korrigieren');
    await selectRating(staff, row(staff, 'Kind 1'), childName, 'Korrekt');
    await selectRating(staff, row(staff, 'Kind 2'), childName, /^Korrektur durch/);
    await note(row(staff, 'Kind 2'), childName, 'Stimmt die Schreibweise?');
    await requestCorrection(staff);
    await run.waitForStatus('AwaitingCustomer');
    const participant = await run.openParticipant();
    const previousFields = (await run.task()).nodeData.fields as Array<{elementId: string; label: string}>;
    const originalRobin = previousFields.find(field => field.label.endsWith('Kind 2 › Vorname'));
    expect(originalRobin).toBeDefined();
    await selectRating(participant, participant, childrenLabel, 'Angabe ändern', true);
    await moveUp(participant, 2);
    await expect(nameField(row(participant, 'Kind 1'))).toHaveValue('Robin');
    await removeRow(participant, row(participant, 'Kind 2'));
    await selectRating(participant, row(participant, 'Kind 1'), childName, 'Angabe beibehalten', true);
    await note(row(participant, 'Kind 1'), childName, 'Die Schreibweise stimmt.');
    await addChild(participant, 2, 'Sam');
    await submitCorrection(participant);
    await run.waitForStatus('AwaitingStaff');
    await run.openStaff();
    await expect(nameField(row(staff, 'Kind 1'))).toHaveValue('Robin');
    await expect(nameField(row(staff, 'Kind 2'))).toHaveValue('Sam');
    await row(staff, 'Kind 1').getByRole('button', {name: 'Bisheriger Austausch: Bewertung: Vorname'}).click();
    const history = staff.getByRole('dialog', {name: 'Bisheriger Austausch'});
    await expect(history.getByText('Stimmt die Schreibweise?', {exact: false})).toBeVisible();
    await expect(history.getByText('Die Schreibweise stimmt.', {exact: false})).toBeVisible();
    await history.getByRole('button', {name: 'Schließen'}).click();
    const currentFields = (await run.task()).nodeData.fields as Array<{elementId: string; label: string; rating: string}>;
    expect(currentFields.find(field => field.label.endsWith('Kind 1 › Vorname'))?.elementId).toBe(originalRobin?.elementId);
    expect(currentFields.find(field => field.label.endsWith('Kind 2 › Vorname'))?.rating).toBe('not_rated');
    await confirmRemaining(staff);
    await expect(rating(row(staff, 'Kind 2'), childName)).toHaveAccessibleName(/Korrekt$/);
    await accept(staff);
    await run.waitForStatus('Completed');
    expect((await run.task()).processData.children).toEqual([{firstName: 'Robin'}, {firstName: 'Sam'}]);
});

test('validates empty optional groups, newly added entries, and min/max limits', {tag: ['@requires-auth', '@writes']}, async ({review}) => {
    const run = await review.start({
        fields: [children({required: false, minimumRequiredSets: 2, maximumSets: 2})],
        intake: async () => {},
    });
    const staff = run.staff;
    await expect(staff.getByText(/Keine Datensätze vorhanden/)).toBeVisible();
    await selectRating(staff, staff, childrenLabel, 'Selbst korrigieren');
    await note(staff, childrenLabel, 'Fehlende Datensätze ergänzen');
    await addChild(staff, 1, 'Kim');
    await selectRating(staff, row(staff, 'Kind 1'), childName, 'Korrekt');
    await accept(staff);
    await expect(staff.getByRole('group', {name: /Kinder/})).toHaveAccessibleDescription(/mindestens 2 Datensätze/i);
    await addChild(staff, 2, 'Robin');
    await expect(staff.getByRole('button', {name: 'Kind hinzufügen'})).toBeDisabled();
    await expect(rating(row(staff, 'Kind 2'), childName)).toHaveAccessibleName(/Nicht bewertet$/);
    await selectRating(staff, row(staff, 'Kind 2'), childName, 'Korrekt');
    await accept(staff);
    await run.waitForStatus('Completed');
    expect((await run.task()).processData.children).toEqual([{firstName: 'Kim'}, {firstName: 'Robin'}]);
});

function nestedChildren() {
    const documents = repeatField('documents', 'Dokumente', [
        textField('title', 'Dateititel', {required: true}),
        fileField('proof', 'Dokumentdatei', {required: false, submittedFileName: 'Dokumentdatei-#'}),
    ], {headlineTemplate: 'Dokument #', addLabel: 'Dokument hinzufügen', removeLabel: 'Dokument entfernen', sortable: true});
    const evidence = repeatField('evidence', 'Nachweise', [
        textField('description', 'Bezeichnung', {required: true}), documents,
    ], {headlineTemplate: 'Nachweis #', addLabel: 'Nachweis hinzufügen', removeLabel: 'Nachweis entfernen', sortable: true});
    return repeatField('children', childrenLabel, [textField('firstName', childName, {required: true}), evidence], {
        headlineTemplate: 'Kind #', addLabel: 'Kind hinzufügen', removeLabel: 'Kind entfernen', sortable: true,
    });
}

async function nestedIntake(page: Page) {
    await twoChildren(page);
    for (const index of [1, 2]) {
        const child = row(page, `Kind ${index}`);
        await press(child, 'Nachweis hinzufügen');
        const evidence = row(child, 'Nachweis 1');
        await fillText(evidence, 'Bezeichnung', `Nachweis ${index}`);
        for (const documentIndex of [1, 2]) {
            await press(evidence, 'Dokument hinzufügen');
            await fillText(row(evidence, `Dokument ${documentIndex}`), 'Dateititel', `Datei ${index}.${documentIndex}`);
        }
    }
}

function documentAt(page: Page, childIndex: number, documentIndex: number) {
    return row(row(row(page, `Kind ${childIndex}`), 'Nachweis 1'), `Dokument ${documentIndex}`);
}

test('exposes separately rated fields and structures at every depth of three nested groups', {tag: ['@requires-auth', '@writes']}, async ({review}) => {
    const run = await review.start({fields: [nestedChildren()], intake: nestedIntake});
    const staff = run.staff;
    await expect(rating(staff, childrenLabel)).toHaveCount(1);
    for (const childIndex of [1, 2]) {
        const child = row(staff, `Kind ${childIndex}`);
        const evidence = row(child, 'Nachweis 1');
        await expect(rating(child, 'Nachweise')).toHaveCount(1);
        await expect(rating(evidence, 'Bezeichnung')).toHaveCount(1);
        await expect(rating(evidence, 'Dokumente')).toHaveCount(1);
        for (const documentIndex of [1, 2]) {
            const document = documentAt(staff, childIndex, documentIndex);
            await expect(rating(document, 'Dateititel')).toHaveCount(1);
            await expect(rating(document, 'Dokumentdatei')).toHaveCount(1);
            await expect(nameField(document, 'Dateititel')).toBeDisabled();
        }
    }
});

test('corrects one deeply nested field without unlocking sibling entries', {tag: ['@requires-auth', '@writes', '@mailpit']}, async ({review}) => {
    const run = await review.start({fields: [nestedChildren()], intake: nestedIntake, editableFields: 'marked'});
    const staff = run.staff;
    const target = documentAt(staff, 2, 1);
    await selectRating(staff, target, 'Dateititel', /^Korrektur durch/);
    await note(target, 'Dateititel', 'Nur diesen Titel korrigieren');
    await confirmRemaining(staff);
    await requestCorrection(staff);
    await run.waitForStatus('AwaitingCustomer');
    const participant = await run.openParticipant();
    const targetParticipant = documentAt(participant, 2, 1);
    await selectRating(participant, targetParticipant, 'Dateititel', 'Angabe ändern', true);
    await fillText(targetParticipant, 'Dateititel', 'Neuer Titel');
    await expect(nameField(documentAt(participant, 2, 2), 'Dateititel')).toBeDisabled();
    await expect(nameField(documentAt(participant, 1, 1), 'Dateititel')).toBeDisabled();
    await submitCorrection(participant);
    await run.waitForStatus('AwaitingStaff');
    await run.openStaff();
    await expect(rating(documentAt(staff, 2, 1), 'Dateititel')).toHaveAccessibleName(/Neu zu prüfen$/);
    await expect(rating(documentAt(staff, 2, 2), 'Dateititel')).toHaveAccessibleName(/Korrekt$/);
    await expect(nameField(documentAt(staff, 2, 1), 'Dateititel')).toHaveValue('Neuer Titel');
    await selectRating(staff, documentAt(staff, 2, 1), 'Dateititel', 'Korrekt');
    await accept(staff);
    await run.waitForStatus('Completed');
});

test('staff can reopen an agreed row field and seek fresh consent', {tag: ['@requires-auth', '@writes', '@mailpit']}, async ({review}) => {
    const run = await review.start({fields: [children()], intake: twoChildren, editableFields: 'marked', staffCorrections: 'agree'});
    const staff = run.staff;
    const agreedRow = row(staff, 'Kind 1');
    const sibling = row(staff, 'Kind 2');
    for (const [value, reason] of [['Kimberly', 'Vollständiger Vorname'], ['Kimberley', 'Schreibweise laut Nachweis']]) {
        await expect(nameField(agreedRow)).toBeDisabled();
        await selectRating(staff, agreedRow, childName, 'Selbst korrigieren');
        await fillText(agreedRow, childName, value);
        await note(agreedRow, childName, reason);
        await expect(nameField(sibling)).toBeDisabled();
        await expect(nameField(sibling)).toHaveValue('Robin');
        await confirmRemaining(staff);
        await accept(staff);
        await expect(rating(agreedRow, childName)).toHaveAccessibleDescription(/Ihre Korrektur braucht die Zustimmung der Beteiligten/);
        await requestCorrection(staff);
        await run.waitForStatus('AwaitingCustomer');
        const participant = await run.openParticipant();
        const proposedRow = row(participant, 'Kind 1');
        await expect(nameField(proposedRow)).toHaveValue(value);
        await selectRating(participant, proposedRow, childName, 'Korrektur zustimmen', true);
        await submitCorrection(participant);
        await run.waitForStatus('AwaitingStaff');
        await run.openStaff();
        await expect(rating(agreedRow, childName)).toHaveAccessibleName(/Geeint$/);
        await expect(nameField(agreedRow)).toHaveValue(value);
        await expect(nameField(agreedRow)).toBeDisabled();
    }
    await accept(staff);
    await run.waitForStatus('Completed');
    const task = await run.task();
    expect(task.processData.children).toEqual([{firstName: 'Kimberley'}, {firstName: 'Robin'}]);
    const history = task.nodeData.history as Array<{label: string; action: string}>;
    expect(history.filter(entry => entry.label.endsWith('Kind 1 › Vorname')).map(entry => entry.action))
        .toEqual(['corrected', 'agreed', 'corrected', 'agreed']);
});

test('staff can remove an entry containing an agreed field by reopening its group', {tag: ['@requires-auth', '@writes', '@mailpit']}, async ({review}) => {
    const run = await review.start({fields: [nestedChildren()], intake: nestedIntake, editableFields: 'marked', staffCorrections: 'agree'});
    const staff = run.staff;
    await selectRating(staff, documentAt(staff, 2, 1), 'Dateititel', 'Selbst korrigieren');
    await fillText(documentAt(staff, 2, 1), 'Dateititel', 'Geeinter Titel');
    await note(documentAt(staff, 2, 1), 'Dateititel', 'Richtiger Titel');
    await confirmRemaining(staff);
    await requestCorrection(staff);
    await run.waitForStatus('AwaitingCustomer');
    const participant = await run.openParticipant();
    await selectRating(participant, documentAt(participant, 2, 1), 'Dateititel', 'Korrektur zustimmen', true);
    await submitCorrection(participant);
    await run.waitForStatus('AwaitingStaff');
    await run.openStaff();
    const agreedDocument = documentAt(staff, 2, 1);
    const child = row(staff, 'Kind 2');
    const evidence = row(child, 'Nachweis 1');
    for (const group of [
        {scope: staff, label: childrenLabel, entry: child, remove: 'Kind entfernen'},
        {scope: child, label: 'Nachweise', entry: evidence, remove: 'Nachweis entfernen'},
        {scope: evidence, label: 'Dokumente', entry: agreedDocument, remove: 'Dokument entfernen'},
    ]) {
        await expect(rating(agreedDocument, 'Dateititel')).toHaveAccessibleName(/Geeint$/);
        await expect(nameField(agreedDocument, 'Dateititel')).toHaveValue('Geeinter Titel');
        await expect(group.entry.getByRole('button', {name: group.remove, exact: true})).toHaveCount(0);
        await selectRating(staff, group.scope, group.label, 'Selbst korrigieren');
        await expect(group.entry.getByRole('button', {name: group.remove, exact: true})).toBeEnabled();
        await expect(nameField(agreedDocument, 'Dateititel')).toBeDisabled();
        await removeRow(staff, group.entry, group.remove);
        if (group.label === 'Dokumente') {
            // The second document now occupies the first position.
            await expect(nameField(agreedDocument, 'Dateititel')).toHaveValue('Datei 2.2');
            await expect(documentAt(staff, 2, 2)).toHaveCount(0);
            await note(evidence, group.label, 'Doppelten Nachweis entfernen');
        } else {
            await expect(group.entry).toHaveCount(0);
            await selectRating(staff, group.scope, group.label, 'Korrekt');
            await expect(nameField(agreedDocument, 'Dateititel')).toHaveValue('Geeinter Titel');
        }
    }
    await requestCorrection(staff);
    await run.waitForStatus('AwaitingCustomer');
    await run.openParticipant();
    const proposedEvidence = row(row(participant, 'Kind 2'), 'Nachweis 1');
    await expect(nameField(documentAt(participant, 2, 1), 'Dateititel')).toHaveValue('Datei 2.2');
    await expect(documentAt(participant, 2, 2)).toHaveCount(0);
    await selectRating(participant, proposedEvidence, 'Dokumente', 'Korrektur zustimmen', true);
    await submitCorrection(participant);
    await run.waitForStatus('AwaitingStaff');
    await run.openStaff();
    await expect(rating(evidence, 'Dokumente')).toHaveAccessibleName(/Geeint$/);
    await accept(staff);
    await run.waitForStatus('Completed');
    const task = await run.task();
    expect(task.processData.children).toMatchObject([
        {firstName: 'Kim', evidence: [{documents: [{title: 'Datei 1.1'}, {title: 'Datei 1.2'}]}]},
        {firstName: 'Robin', evidence: [{documents: [{title: 'Datei 2.2'}]}]},
    ]);
    expect(task.nodeData.history).toEqual(expect.arrayContaining([
        expect.objectContaining({label: 'Kinder › Kind 2 › Nachweise › Nachweis 1 › Dokumente › Dokument 1 › Dateititel', action: 'agreed'}),
        expect.objectContaining({label: 'Kinder › Kind 2 › Nachweise › Nachweis 1 › Dokumente', action: 'agreed'}),
    ]));
});
