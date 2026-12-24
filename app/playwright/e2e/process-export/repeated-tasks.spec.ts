import {expect} from '@playwright/test';
import {test, literal} from '../../fixtures/process';
import {assertPackage, pdfText} from '../../fixtures/artifacts';
import {findNode, newNode, graph, prefix, loop, completed, automaticFile} from '../../fixtures/export-scenarios';

test('distinguishes repeated tasks in automatic and manual PDF excerpts', {tag: ['@requires-auth', '@writes']}, async ({exportFixture}) => {
    const run = await exportFixture.start({uploads: false, model: model => {
        findNode(model, 'pdfAusschnitt').configuration.firstDataKey = literal('zaehler');
        loop(model, 2, 'pdfAusschnitt');
    }});
    await run.completeFirst();
    await completed(run);
    const all = assertPackage((await run.download('History')).bytes, 'History', run.caseNumber);
    const repeated = all.history.filter(step => step.dataKey === 'zaehler');
    expect(repeated).toHaveLength(2);
    const [first, second] = repeated;
    expect(first.taskId).not.toBe(second.taskId);
    expect(all.taskData(first).processData.exportIteration).toBe(1);
    expect(all.taskData(second).processData.exportIteration).toBe(2);

    const generated = await automaticFile(run, 'pdfAusschnitt');
    const autoText = pdfText(generated.bytes);
    expect(autoText).toContain(`${second.number}. Schleifeniteration`);
    expect(autoText).not.toContain(`${first.number}. Schleifeniteration`);
    expect(generated.task.nodeData.taskCount).toBe(2);
    for (const step of repeated) {
        const manual = pdfText((await run.download('Pdf', {firstTaskId: step.taskId, lastTaskId: step.taskId})).bytes);
        expect(manual).toContain(`${step.number}. Schleifeniteration`);
        expect(manual).toContain(`Ausschnitt aus dem Vorgangsverlauf (Aufgabe ${step.number})`);
        const other = repeated.find(candidate => candidate !== step)!;
        expect(manual).not.toContain(`${other.number}. Schleifeniteration`);
    }
});

test('explains why an automatic excerpt cannot start on a skipped path', {tag: ['@requires-auth', '@writes']}, async ({exportFixture}) => {
    const run = await exportFixture.start({uploads: false, model: model => {
        newNode(model, 'zweigwahl', 'Testzweig auswählen', 'if', {conditionType: 'low-code', condition: 'true'});
        newNode(model, 'erreicht', 'Erreichter Zweig', 'js', {js_code: '({...$, branch: "erreicht"})'});
        newNode(model, 'uebersprungen', 'Nicht durchlaufener Zweig', 'js', {js_code: '({...$, branch: "uebersprungen"})'});
        findNode(model, 'pdfAusschnitt').configuration.firstDataKey = literal('uebersprungen');
        graph(model, [...prefix, ['pruefung', 'zweigwahl', 'output'], ['zweigwahl', 'erreicht', 'true'], ['zweigwahl', 'uebersprungen', 'false'],
            ['erreicht', 'pdfAusschnitt', 'output'], ['uebersprungen', 'pdfAusschnitt', 'output'], ['pdfAusschnitt', 'abschluss', 'output']]);
    }});
    await run.completeFirst();
    const failed = await run.waitForTask('pdfAusschnitt', 'Failed');
    await expect.poll(async () => (await run.instance()).status, {timeout: 30_000}).toBe('Failed');
    expect((await run.attachments()).some(file => file.processInstanceTaskId === failed.id)).toBe(false);
    const downloaded = assertPackage((await run.download('History')).bytes, 'History', run.caseNumber);
    expect(downloaded.history.some(step => step.dataKey === 'erreicht')).toBe(true);
    expect(downloaded.history.some(step => step.dataKey === 'uebersprungen' || step.dataKey === 'abschluss')).toBe(false);
    const exportStep = downloaded.history.find(step => step.taskId === failed.id)!;
    expect(exportStep.status).toBe('Failed');
    const events = await run.api.all<{level: string; message: string}>(
        `/api/process-instance-events/?processInstanceId=${run.instanceId}&processInstanceTaskId=${failed.id}`,
    );
    expect(events.some(event => event.level === 'Error' && event.message.includes('Das gewählte Startelement wurde in diesem Vorgang noch nicht ausgeführt'))).toBe(true);
    // Technical exception texts are suppressed in the portable export, but the error event and failed status remain.
    expect(exportStep.events.some(event => event.level === 'Error' && event.title === 'Prozessausführungsfehler')).toBe(true);
});

test('includes all events in chronological order across multiple pages', {tag: ['@requires-auth', '@writes']}, async ({exportFixture}) => {
    test.setTimeout(300_000);
    const run = await exportFixture.start({uploads: false, model: model => loop(model, 40, 'abschluss')});
    await run.completeFirst();
    await completed(run);
    const events = await run.api.all<{id: number}>(`/api/process-instance-events/?processInstanceId=${run.instanceId}&sort=id,ASC`);
    const ids = events.map(event => event.id);
    expect(ids.length).toBeGreaterThan(100);
    const data = assertPackage((await run.download('History')).bytes, 'History', run.caseNumber);
    expect(data.history.filter(step => step.dataKey === 'zaehler')).toHaveLength(40);
    const actual = data.events.map(event => event.id).sort((a, b) => a - b);
    expect(new Set(actual).size).toBe(actual.length);
    expect(actual).toEqual(ids);
    for (let i = 1; i < data.events.length; i++) {
        const current = data.events[i];
        const previous = data.events[i - 1];
        expect(Date.parse(current.timestamp)).toBeGreaterThanOrEqual(Date.parse(previous.timestamp));
    }
});
