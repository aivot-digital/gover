import type {InterventionRun} from './intervention';

/** Restrict every affected case to this run's dedicated process and session, including published cases. */
export function ownedInstance(run: InterventionRun) {
    const regular = run.options.regular;
    const ids = regular ? [run.processId, run.instanceId] : [run.processId, run.instanceId, run.claimId];
    if (!ids.every(id => Number.isSafeInteger(id) && id > 0) || !/^e2e-intervention-[a-f0-9]{16}$/.test(run.slug)) {
        throw new Error('Invalid test process, case or session.');
    }
    const claim = regular ? 'created_for_test_claim_id IS NULL' : `created_for_test_claim_id=${run.claimId}`;
    return `id=${run.instanceId} AND process_id=${run.processId} AND ${claim}
        AND EXISTS (SELECT 1 FROM processes WHERE id=${run.processId} AND slug='${run.slug}')`;
}
