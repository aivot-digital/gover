import {describe, expect, it, vi} from 'vitest';
import {literalAuthoredValue} from '../../../models/element-data';
import {ProcessInstanceTaskApiService} from './process-instance-task-api-service';

describe('ProcessInstanceTaskApiService', () => {
    it.each([undefined, '42', 'active', 'latest'])('requests task page context with target %s', async target => {
        const service = new ProcessInstanceTaskApiService();
        const get = vi.spyOn(service, 'get').mockResolvedValue({} as never);
        await service.getHistory(17, 3, 20, target);
        expect(get).toHaveBeenCalledWith('/api/process-instances/17/history/', {query: {page: 3, size: 20, taskId: target}});
    });

    it('should append only the given files and keep the authored values unchanged', async () => {
        const service = new ProcessInstanceTaskApiService();
        let submittedFormData: FormData | undefined;
        vi.spyOn(service, 'putFormData').mockImplementation(async (_path, formData) => {
            submittedFormData = formData;
            return {} as never;
        });
        vi.stubGlobal('fetch', vi.fn().mockImplementation(async () => new Response(new Blob(['content']))));
        // A default copied the file into a field that stores it under another name.
        const copy = {
            name: 'Kopie.pdf',
            originalFileName: ' scan.pdf',
            size: 7,
            uri: 'blob:proof',
        };
        const proof = {
            name: 'proof.pdf',
            originalFileName: ' ',
            size: 7,
            uri: 'blob:other',
        };
        const payload = {
            attachments: literalAuthoredValue([{
                id: 'row-1',
                values: {
                    file: literalAuthoredValue([copy, proof]),
                    hiddenFile: literalAuthoredValue([{
                        name: 'hidden.pdf',
                        size: 3,
                        uri: 'blob:hidden',
                    }]),
                },
            }]),
        };

        await service.putStaffTaskView(10, 20, payload, [copy, proof]);

        expect(submittedFormData?.getAll('fileUris')).toEqual(['blob:proof', 'blob:other']);
        expect(submittedFormData?.getAll('files').map((file) => (file as File).name)).toEqual([' scan.pdf', 'proof.pdf']);
        expect(submittedFormData?.get('inputs')).toBe(JSON.stringify(payload));
    });
});
