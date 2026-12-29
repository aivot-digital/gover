import {expect} from '@playwright/test';
import {test} from '../../fixtures/administration';
import {end, freeTask, literal, manualStart, selection, READ} from '../../fixtures/assignment';
import {pdfPayload, uploadFile, type Attachment} from '../../fixtures/process';
import {checkStep, press} from '../../reporting/scenario';

test('attachment lists ignore the retired MIME type filter and still filter by case and file name', {tag: ['@requires-auth', '@writes']}, async ({fixture}) => {
    await test.step('Attach a PDF to one of two cases and repeat the lookup with different content types', async () => {
        const process = await fixture.create([
            manualStart(),
            freeTask(2, 'work', literal([selection('user', fixture.user.id)]), {children: [{
                type: 22, id: 'anlage', label: 'Anlage (PDF)', weight: 12, extensions: ['pdf'], isMultifile: false, minFiles: 0, maxFiles: 1, submittedFileName: 'Nachweis',
            }]}),
            freeTask(3, 'weiter', literal([selection('user', fixture.user.id)])),
            end(4),
        ]);
        const run = await process.start();
        const other = await process.start();
        const page = await run.openStaff('work', fixture.staff);
        await checkStep(page, 'Add a PDF under “Anlage (PDF)”', page.getByText('Anlage (PDF)', {exact: true}),
            () => uploadFile(page, 'Anlage (PDF)', pdfPayload('Nachweis.pdf', 'ANLAGE')));
        await press(page, 'Erledigung bestätigen');
        await run.waitForTask('work', 'Completed');

        const list = (query: string) => fixture.api.response('GET', `/api/process-instance-attachments/?${query}`);
        const keys = async (query: string) => {
            const response = await list(query);
            expect(response.status(), `GET attachments with ${query}`).toBe(200);
            return (await response.json() as {content: Attachment[]}).content.map(attachment => attachment.key).sort();
        };

        const own = await keys(`processInstanceId=${run.instanceId}`);
        expect(own).toHaveLength(1);
        // The removed filter used to end in HTTP 500. It is ignored now and does not restrict the list.
        expect(await keys(`processInstanceId=${run.instanceId}&mimeType=application/pdf`)).toEqual(own);
        expect(await keys(`processInstanceId=${run.instanceId}&mimeType=image/png`)).toEqual(own);
        // The filters that exist keep working.
        expect(await keys(`processInstanceId=${other.instanceId}&mimeType=application/pdf`)).toEqual([]);
        expect(await keys(`processInstanceId=${run.instanceId}&fileName=gibt-es-nicht.pdf`)).toEqual([]);
    });
});

test('case grants ignore the retired task filter and still respect the case and department', {tag: ['@requires-auth', '@writes']}, async ({fixture}) => {
    await test.step('Grant a department access to two cases and look up each grant with both task identifiers', async () => {
        const partner = await fixture.department('Partner');
        const process = await fixture.create([
            manualStart(), freeTask(2, 'work', literal([selection('user', fixture.user.id)])), end(3),
        ]);
        await process.addPreset('orgUnit', partner.id, [READ]);
        const run = await process.start();
        const task = await run.waitForTask('work', 'AwaitingStaff');
        const other = await process.start();
        const otherTask = await other.waitForTask('work', 'AwaitingStaff');

        const ids = async (query: string) => {
            const response = await fixture.api.response('GET', `/api/process-instance-access-controls/?${query}`);
            expect(response.status(), `GET access controls with ${query}`).toBe(200);
            return (await response.json() as {content: {id: number; targetProcessInstanceId: number}[]}).content
                .filter(entry => [run.instanceId, other.instanceId].includes(entry.targetProcessInstanceId)).map(entry => entry.id).sort();
        };

        const own = await ids(`targetProcessInstanceId=${run.instanceId}`);
        expect(own.length, 'The instance has an access entry from the preset').toBeGreaterThan(0);
        expect(await ids(`targetProcessInstanceId=${run.instanceId}&targetProcessInstanceTaskId=${task.id}`)).toEqual(own);
        expect(await ids(`targetProcessInstanceId=${run.instanceId}&targetProcessInstanceTaskId=${otherTask.id}`)).toEqual(own);
        // The filters that exist keep working.
        const others = await ids(`targetProcessInstanceId=${other.instanceId}&targetProcessInstanceTaskId=${task.id}`);
        expect(others.length).toBeGreaterThan(0);
        expect(others.some(id => own.includes(id))).toBe(false);
        expect(await ids(`targetProcessInstanceId=${run.instanceId}&sourceDepartmentId=${partner.id}`)).toEqual(own);
    });
});
