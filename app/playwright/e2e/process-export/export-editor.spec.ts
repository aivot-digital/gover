import {expect} from '@playwright/test';
import {Permission} from '../../../src/data/permissions/permission';
import {checkStep} from '../../reporting/scenario';
import {test, type Node} from '../../fixtures/process';
import {selectedNode} from '../../fixtures/export-assertions';

test('selects a PDF by default for a new automatic export', {tag: ['@requires-auth', '@writes']}, async ({exportFixture}) => {
    const run = await exportFixture.create();
    await run.api.ensurePermissions(Permission.PROCESS_DEFINITION_UPDATE);
    const defaultNode = await run.api.post<Node>('/api/process-nodes/', {
        id: 0, processId: run.processId, processVersion: 1, dataKey: 'exportDefaultTest', name: 'Neues Exportelement',
        processNodeDefinitionKey: 'de.aivot.core.export_process_instance', processNodeDefinitionVersion: 1,
        configuration: {}, outputMappings: {}, deadlines: {}, description: null, requirements: null, notes: null, savedWithErrors: false,
    });
    expect(defaultNode.configuration.scope).toEqual({type: 'Literal', value: 'Pdf'});
    await run.staff.goto(`/staff/processes/${run.processId}/versions/1/nodes/${defaultNode.id}`);
    const pdf = run.staff.getByRole('radio', {name: 'Verlaufsprotokoll (PDF)'});
    await expect(pdf).toBeChecked();
    await checkStep(run.staff, 'Check that “Verlaufsprotokoll (PDF)” is selected by default',
        run.staff.getByText('Verlaufsprotokoll (PDF)', {exact: true}));
});

test('offers only earlier tasks as the starting point of a PDF', {tag: ['@requires-auth', '@writes']}, async ({exportFixture}) => {
    const run = await exportFixture.create();
    await run.staff.goto(`/staff/processes/${run.processId}/versions/1/nodes/${selectedNode(run, 'pdfVoll').id}`);
    const pdf = run.staff.getByRole('radio', {name: 'Verlaufsprotokoll (PDF)'});
    const history = run.staff.getByRole('radio', {name: 'Verlaufspaket (ZIP)'});
    const instance = run.staff.getByRole('radio', {name: 'Vorgangspaket (ZIP)'});
    const first = run.staff.getByRole('combobox', {name: /^Beginn des Verlaufs(?: – optional)?$/});
    await expect(pdf).toBeChecked();
    await expect(first).toBeVisible();
    await checkStep(run.staff, 'Open “Beginn des Verlaufs” and inspect the available tasks', first, () => first.click());
    await expect(run.staff.getByRole('option', {name: /Angaben prüfen und ergänzen/})).toBeVisible();
    await expect(run.staff.getByRole('option', {name: /Verlaufsprotokoll vollständig erstellen/})).toHaveCount(0);
    await expect(run.staff.getByRole('option', {name: /Testvorgang abschließen/})).toHaveCount(0);
    await run.staff.getByRole('option', {name: /Angaben prüfen und ergänzen/}).click();
    await history.check();
    await expect(first).toBeHidden();
    await instance.check();
    await expect(first).toBeHidden();
    await pdf.check();
    await expect(first).toBeVisible();
    await expect(first).toHaveText('Angaben prüfen und ergänzen (pruefung)');
});

test('remembers the PDF starting task and filename after saving', {tag: ['@requires-auth', '@writes']}, async ({exportFixture}) => {
    const run = await exportFixture.create();
    await run.api.ensurePermissions(Permission.PROCESS_DEFINITION_UPDATE);
    await run.staff.goto(`/staff/processes/${run.processId}/versions/1/nodes/${selectedNode(run, 'pdfVoll').id}`);
    const first = run.staff.getByRole('combobox', {name: /^Beginn des Verlaufs(?: – optional)?$/});
    await checkStep(run.staff, 'Set “Beginn des Verlaufs” to “Angaben prüfen und ergänzen”', first, () => first.click());
    await run.staff.getByRole('option', {name: /Angaben prüfen und ergänzen/}).click();
    const filename = run.staff.getByRole('textbox', {name: /^Dateiname(?: – optional)?$/});
    await filename.fill('E2E – individueller Export.pdf');
    const save = run.staff.getByRole('button', {name: 'Konfiguration speichern'});
    await checkStep(run.staff, 'Enter a PDF filename and select “Konfiguration speichern”', save, () => save.click());
    const node = selectedNode(run, 'pdfVoll');
    await expect.poll(async () => (await run.api.get<Node>(`/api/process-nodes/${node.id}/`)).configuration.fileName)
        .toEqual({type: 'Literal', value: 'E2E – individueller Export.pdf'});
    const saved = await run.api.get<Node>(`/api/process-nodes/${node.id}/`);
    expect(saved.configuration.scope).toEqual({type: 'Literal', value: 'Pdf'});
    expect(saved.configuration.firstDataKey).toEqual({type: 'Literal', value: 'pruefung'});
    await run.staff.reload();
    await expect(filename).toHaveValue('E2E – individueller Export.pdf');
    await expect(first).toHaveText('Angaben prüfen und ergänzen (pruefung)');
    await checkStep(run.staff, 'Reload and check the saved filename and starting task', first);
});
