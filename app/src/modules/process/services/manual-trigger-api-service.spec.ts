import {afterEach, describe, expect, it, vi} from 'vitest';
import {ElementType} from '../../../data/element-type/element-type';
import {createDerivedRuntimeElementData, literalAuthoredValue} from '../../../models/element-data';
import {generateElementWithDefaultValues} from '../../../utils/generate-element-with-default-values';
import {ManualTriggerApiService} from './manual-trigger-api-service';

describe('ManualTriggerApiService', () => {
    afterEach(() => { vi.unstubAllGlobals(); });

    it('sends the search term, zero-based page, size and abort signal together', async () => {
        const api = new ManualTriggerApiService();
        const signal = new AbortController().signal;
        const page = {content: [], page: {number: 1, size: 12, totalElements: 0, totalPages: 0}};
        const get = vi.spyOn(api, 'get').mockResolvedValue(page);
        expect(await api.list('Post & Büro', 1, 12, signal)).toBe(page);
        expect(get).toHaveBeenCalledWith('/api/manual-triggers/', {query: {search: 'Post & Büro', page: 1, size: 12}, abort: signal});
    });

    it.each(['missing', 'unreadable'])('does not send a start request for a %s local file', async failure => {
        const api = new ManualTriggerApiService();
        const layout = generateElementWithDefaultValues(ElementType.GroupLayout);
        layout.children = [{...generateElementWithDefaultValues(ElementType.FileUpload), id: 'proof'}];
        const inputs = {proof: literalAuthoredValue([{name: 'Nachweis.pdf', uri: 'blob:proof', size: 5}])};
        vi.spyOn(api, 'derive').mockResolvedValue(createDerivedRuntimeElementData());
        const submit = vi.spyOn(api, 'postFormData').mockResolvedValue({instanceId: 12});
        vi.stubGlobal('fetch', failure === 'missing'
            ? vi.fn().mockResolvedValue(new Response('error', {status: 404}))
            : vi.fn().mockRejectedValue(new TypeError('Failed to fetch')));
        await expect(api.start({nodeId: 3, testClaimId: null}, layout, inputs)).rejects.toThrow(/Nachweis.pdf/);
        expect(submit).not.toHaveBeenCalled();
    });

    it.each([[null, '/api/manual-triggers/3/'], [7, '/api/manual-triggers/3/tests/7/']] as const)(
        'uses the same scope for layout, derivation and file uploads with claim %s', async (testClaimId, path) => {
            const api = new ManualTriggerApiService();
            const target = {nodeId: 3, testClaimId};
            const signal = new AbortController().signal;
            const layout = generateElementWithDefaultValues(ElementType.GroupLayout);
            layout.children = ['proof', 'hidden'].map(id => ({...generateElementWithDefaultValues(ElementType.FileUpload), id}));
            const inputs = {
                proof: literalAuthoredValue([{name: 'Nachweis.pdf', originalFileName: 'scan.pdf', uri: 'blob:proof', size: 5}]),
                hidden: literalAuthoredValue([{name: 'hidden.pdf', uri: 'blob:hidden', size: 5}]),
            };
            const fetch = vi.fn().mockResolvedValue(new Response(new Blob(['proof'])));
            vi.stubGlobal('fetch', fetch);
            const get = vi.spyOn(api, 'get').mockResolvedValue({layout});
            const post = vi.spyOn(api, 'post').mockResolvedValue(createDerivedRuntimeElementData({elementStates: {hidden: {visible: false}}}));
            const submit = vi.spyOn(api, 'postFormData').mockResolvedValue({instanceId: 12});
            await api.view(target, signal);
            expect(get).toHaveBeenCalledWith(path, {abort: signal});
            await api.start(target, layout, inputs);
            expect(post).toHaveBeenCalledWith(path + 'derive/', inputs, expect.objectContaining({query: {skipErrorsFor: ['ALL']}}));
            expect(fetch).toHaveBeenCalledExactlyOnceWith('blob:proof');
            expect(submit).toHaveBeenCalledWith(path + 'start/', expect.any(FormData));
            const data = submit.mock.calls[0]![1];
            expect(data.get('inputs')).toBe(JSON.stringify(inputs));
            expect(data.getAll('fileUris')).toEqual(['blob:proof']);
            expect(data.getAll('files').map(file => (file as File).name)).toEqual(['scan.pdf']);
        },
    );
});
