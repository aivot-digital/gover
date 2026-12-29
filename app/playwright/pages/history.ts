import {expect, type Locator, type Page} from '@playwright/test';
import {checkStep, press} from '../reporting/scenario';

export async function openHistoryDialog(page: Page, instanceId: number, taskId: number, taskLabel: string,
                                        type: 'changes' | 'elements'): Promise<Locator> {
    // Repeated tasks can have the same visible name. Scope controls to this run's task.
    const entry = page.locator(`#history-${instanceId}-task-${taskId}`);
    const summary = entry.getByRole('button', {name: taskLabel});
    await expect(summary).toBeVisible();
    if (await summary.getAttribute('aria-expanded') !== 'true') {
        await checkStep(page, `Expand “${taskLabel}” in “Verlauf des Vorgangs”`, summary, () => summary.click());
    }
    await press(entry, type === 'changes' ? 'Datenänderungen anzeigen' : 'Elementdaten anzeigen');
    const name = type === 'changes' ? 'Änderungen an den Vorgangsdaten' : 'Elementdaten';
    // The title also contains a labelled close icon.
    const dialog = page.getByRole('dialog', {name});
    await expect(dialog).toBeVisible();
    if (await dialog.getByRole('button', {name: 'Vollständig anzeigen', exact: true}).isVisible()) {
        await press(dialog, 'Vollständig anzeigen');
    }
    return dialog;
}

export async function closeHistoryDialog(dialog: Locator) {
    const close = dialog.getByRole('button', {name: 'Schließen', exact: true}).filter({hasText: 'Schließen'});
    await checkStep(dialog.page(), 'Close the comparison or data view with “Schließen”', close, () => close.click());
    await expect(dialog).toBeHidden();
}
