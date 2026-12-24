import {expect} from '@playwright/test';
import type {AssignmentRun, StaffApi, Task} from './assignment';

/** Complete the real staff view event in an authorized browser session and track the specific task execution. */
export async function completeRuntimeTask(run: AssignmentRun, key: string, api: StaffApi = run.api) {
    const task = await run.waitForTask(key, ['AwaitingStaff', 'InProgress']);
    const response = await api.multipart('PUT', `/api/processes/${run.instanceId}/tasks/${task.id}/`, {
        inputs: '{}',
        event: 'complete',
    });
    expect(response.ok(), `Complete staff task returned HTTP ${response.status()}`).toBe(true);
    let completed: Task | undefined;
    await expect
        .poll(
            async () => {
                completed = await run.api.get<Task>(`/api/process-instance-tasks/${task.id}/`);
                return completed.status;
            },
            {timeout: 60_000},
        )
        .toBe('Completed');
    return completed!;
}
