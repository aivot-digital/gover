import {expect, type Page} from '@playwright/test';
import {type ProcessInstanceDetails} from '../../src/modules/process/entities/process-instance-details';
import {type ProcessInstanceHistoryEvent} from '../../src/modules/process/entities/process-instance-event-entity';
import templateData from '../models/intervention-process.json';
import {test as exportTest, type ExportFixture, type ExportOptions, type ExportRun, type Instance, type Model} from './process';
import {assertOwnedClaim} from './process-resources';

export {expect};
export {literal, pdfPayload, uploadFile, StaffApi, formValues} from './process';
export type {Node, Edge, Model, Instance, Task, Attachment, FilePayload, StaffUser, Paginated} from './process';

const template = templateData as unknown as Model;

export type InterventionEvent = ProcessInstanceHistoryEvent & {eventType?: string | null};

export type InterventionRun = ExportRun & {
    details(): Promise<ProcessInstanceDetails>;
    events(): Promise<InterventionEvent[]>;
    openInstance(page?: Page): Promise<Page>;
};

export interface InterventionFixture {
    create(options?: ExportOptions): Promise<InterventionRun>;
    start(options?: ExportOptions): Promise<InterventionRun>;
    login: ExportFixture['login'];
    deferCleanup: ExportFixture['deferCleanup'];
}

export async function openCaseDetails(page: Page, instanceId: number) {
    await page.goto(`/staff/process-instances/${instanceId}`, {waitUntil: 'domcontentloaded'});
    await expect(page.getByText('Vorgangsstatus', {exact: true})).toBeVisible({timeout: 30_000});
    return page;
}

export const test = exportTest.extend<{interventionFixture: InterventionFixture}>({
    interventionFixture: async ({exportFixture}, use) => {
        const fixture: InterventionFixture = {
            login: exportFixture.login,
            deferCleanup: exportFixture.deferCleanup,
            async create(options = {}) {
                const run = await exportFixture.create({template, resourceLabel: 'intervention', ...options});
                return Object.assign(run, {
                    details: () => run.api.get<ProcessInstanceDetails>(`/api/process-instances/${run.instanceId}/details/`),
                    events: () => run.api.all<InterventionEvent>(`/api/process-instance-events/?processInstanceId=${run.instanceId}`),
                    openInstance: (page: Page = run.staff) => openCaseDetails(page, run.instanceId),
                });
            },
            async start(options) {
                const run = await fixture.create(options);
                await run.start();
                return run;
            },
        };
        await use(fixture);
    },
});

export async function verifyTestInstances(run: InterventionRun, expected: number[]) {
    expect(await assertOwnedClaim(run.api, run, run.claimId)).toBe(true);
    const sessions = await run.api.all<{id: number}>(`/api/process-test-claims/?processId=${run.processId}`);
    expect(sessions.map(session => session.id)).toEqual([run.claimId]);
    const instances = await run.api.all<Instance>(`/api/process-instances/?processId=${run.processId}`);
    expect(instances.every(instance => instance.createdForTestClaimId === run.claimId)).toBe(true);
    expect(instances.map(instance => instance.id).sort()).toEqual([...expected].sort());
}
