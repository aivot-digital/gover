import {expect} from '@playwright/test';
import {type InterventionRun} from './intervention';

export const draft = 'Fachlicher Entwurf – vor der Sperre';
export const taskViewPath = (run: InterventionRun, taskId: number) => `/api/processes/${run.instanceId}/tasks/${taskId}/`;

export async function saveDraft(run: InterventionRun, text = draft) {
    await run.openStaff('pruefung');
    const task = await run.waitForTask('pruefung', ['AwaitingStaff', 'InProgress']);
    await run.staff.getByRole('textbox', {name: /^Beschreibung ergänzen/}).fill(text);
    await expect.poll(async () => JSON.stringify(await run.api.get(taskViewPath(run, task.id))), {timeout: 30_000}).toContain(text);
    return task;
}

export function taskSnapshot(tasks: Awaited<ReturnType<InterventionRun['tasks']>>) {
    return tasks.map(task => ({id: task.id, status: task.status, processData: task.processData, runtimeData: task.runtimeData,
        nodeData: task.nodeData, assignedUserId: task.assignedUserId, finished: task.finished}));
}
