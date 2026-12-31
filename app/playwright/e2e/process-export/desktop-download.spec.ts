import {readFile} from 'node:fs/promises';
import {expect} from '@playwright/test';
import {checkStep} from '../../reporting/scenario';
import {test, type ExportRun} from '../../fixtures/process';
import {assertPackage} from '../../fixtures/artifacts';
import {selectScope} from '../../fixtures/export-scenarios';

async function downloadSelection(run: ExportRun, viewport: {width: number; height: number}) {
    await run.staff.setViewportSize(viewport);
    const dialog = await run.openExport();
    await selectScope(run.staff, dialog, 'Instance');
    const choice = dialog.getByRole('checkbox', {name: 'Nur ausgewählte Anlagen beifügen'});
    await choice.check();
    const group = dialog.getByRole('group', {name: 'Anlagen'});
    const summary = (await run.attachments()).find(file => file.originalFileName === 'Kopie der Angaben.pdf');
    expect(summary, 'The form summary must be available').toBeDefined();
    const item = group.getByRole('checkbox', {name: summary!.fileName, exact: true});
    await expect(item).toBeVisible();
    await item.check();
    const download = dialog.getByRole('button', {name: 'Herunterladen'});
    await expect(download).toBeEnabled();
    const rect = await download.boundingBox();
    expect(rect).not.toBeNull();
    expect(rect!.x).toBeGreaterThanOrEqual(0);
    expect(rect!.y).toBeGreaterThanOrEqual(0);
    expect(rect!.x + rect!.width).toBeLessThanOrEqual(viewport.width);
    expect(rect!.y + rect!.height).toBeLessThanOrEqual(viewport.height);
    const pending = run.staff.waitForEvent('download');
    await checkStep(run.staff, 'Select one file and download the complete case package', dialog, () => download.click());
    const file = await pending;
    const data = assertPackage(await readFile(await file.path()), 'Instance', run.caseNumber);
    expect(data.attachments.filter(attachment => attachment.path != null).map(attachment => attachment.key))
        .toEqual([summary!.key]);
    await expect(dialog).toBeHidden();
}

test('allows attachment selection and download on a 1280 × 720 desktop', {tag: ['@requires-auth', '@writes']}, async ({exportFixture}) => {
    const run = await exportFixture.start();
    await downloadSelection(run, {width: 1280, height: 720});
});

test('allows attachment selection and download on a 1920 × 1080 desktop', {tag: ['@requires-auth', '@writes']}, async ({exportFixture}) => {
    const run = await exportFixture.start();
    await downloadSelection(run, {width: 1920, height: 1080});
});
