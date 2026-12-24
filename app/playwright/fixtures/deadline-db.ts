import {expect} from '@playwright/test';
import {isolatedQuery as execute} from './isolation';

interface TestInstance {
    processId: number;
    instanceId: number;
    claimId: number;
    slug: string;
}

type ActiveTaskStatus = 'AwaitingStaff' | 'AwaitingCustomer' | 'AwaitingPayment';

const taskStatusValues: Record<ActiveTaskStatus, number> = {
    AwaitingStaff: 9,
    AwaitingCustomer: 7,
    AwaitingPayment: 6,
};

function requireId(id: number) {
    if (!Number.isSafeInteger(id) || id <= 0) throw new Error('Invalid test resource ID.');
}

function ownedInstance(run: TestInstance, locked: boolean): string {
    [run.processId, run.instanceId, run.claimId].forEach(requireId);
    if (!/^e2e-intervention-[a-f0-9]{16}$/.test(run.slug)) throw new Error('Invalid test process slug.');
    return `instance.id = ${run.instanceId} AND instance.process_id = ${run.processId}
      AND instance.created_for_test_claim_id = ${run.claimId} AND instance.status = ${locked ? 6 : 1}
      AND EXISTS (SELECT 1 FROM processes AS process WHERE process.id = instance.process_id AND process.slug = '${run.slug}')`;
}

function shortDeadline(offsetSeconds: number): string {
    if (!Number.isSafeInteger(offsetSeconds) || Math.abs(offsetSeconds) > 3600) {
        throw new Error('Deadline acceleration must use a short test-only offset.');
    }
    return `CURRENT_TIMESTAMP + interval '${offsetSeconds} seconds'`;
}

/** Adjust only an active task belonging to this test session; the actual worker observes the persisted deadline. */
export function accelerateTaskDeadline(run: TestInstance, taskId: number, status: ActiveTaskStatus,
                                       offsetSeconds: number, options: {locked?: boolean; strict: boolean}): void {
    requireId(taskId);
    const query = `UPDATE process_instance_tasks AS task
      SET deadline = ${shortDeadline(offsetSeconds)}
      FROM process_instances AS instance
      WHERE task.id = ${taskId} AND task.process_instance_id = instance.id
      AND ${ownedInstance(run, options.locked ?? true)}
      AND task.status = ${taskStatusValues[status]} AND task.deadline IS NOT NULL
      AND task.deadline_strict = ${options.strict}
      RETURNING task.id;`;
    expect(execute(query), 'Exactly the current test task must be accelerated').toBe(String(taskId));
}

export function accelerateInstanceDeadline(run: TestInstance, offsetSeconds: number): void {
    const query = `UPDATE process_instances AS instance SET deadline = ${shortDeadline(offsetSeconds)}
      WHERE ${ownedInstance(run, true)} AND instance.deadline IS NOT NULL RETURNING instance.id;`;
    expect(execute(query), 'Exactly the current test instance must be accelerated').toBe(String(run.instanceId));
}

/** Model a legacy persisted deadline without a configured duration. No process definition is modified. */
export function addLegacyTaskDeadline(run: TestInstance, taskId: number): void {
    requireId(taskId);
    const query = `UPDATE process_instance_tasks AS task SET deadline = ${shortDeadline(3600)}, deadline_key = 'processing'
      FROM process_instances AS instance
      WHERE task.id = ${taskId} AND task.process_instance_id = instance.id
      AND ${ownedInstance(run, true)}
      AND task.status = 9 AND task.deadline IS NULL
      RETURNING task.id;`;
    expect(execute(query), 'Exactly the current test task must receive a legacy deadline').toBe(String(taskId));
}
