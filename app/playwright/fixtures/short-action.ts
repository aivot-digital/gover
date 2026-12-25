import {expect} from '@playwright/test';
import type {Model} from './process';
import type {InterventionFixture} from './intervention';

function shortProcess(model: Model) {
    const form = model.nodes.find(node => node.dataKey === 'eingang')!;
    const assignment = model.nodes.find(node => node.dataKey === 'aktenzeichen')!;
    const end = model.nodes.find(node => node.dataKey === 'abschluss')!;
    model.nodes = [form, assignment, end];
    model.edges = model.edges.filter(edge => edge.fromNodeId === form.id || edge.fromNodeId === assignment.id);
    model.edges.find(edge => edge.fromNodeId === assignment.id)!.toNodeId = end.id;
}

export async function completeShortProcess(fixture: InterventionFixture) {
    const run = await fixture.start({uploads: false, waitForFirst: false, model: shortProcess});
    await run.waitForTask('abschluss', 'Completed');
    await expect.poll(async () => (await run.instance()).status).toBe('Completed');
    expect((await run.tasks()).map(task => task.status)).toEqual(['Completed', 'Completed', 'Completed']);
    expect((await run.instance()).assignedFileNumbers).toContain('AZ-EXPORT-TEST-001');
}
