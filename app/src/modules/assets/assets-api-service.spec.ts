import {describe, expect, it, vi} from 'vitest';
import {AssetsApiService} from './assets-api-service';
import {type Asset} from './models/asset';

const UPDATED = '2030-05-01T12:00:00.000123Z';

const viewItem = {
    assetKey: 'key-1',
    storageProviderId: 42,
    pathFromRoot: '/images/existing.pdf',
    filename: 'existing.pdf',
    created: '2030-05-01T10:00:00Z',
    updated: UPDATED,
    assetIsPrivate: false,
};

const asset: Asset = {
    key: 'key-1',
    storageProviderId: 42,
    storagePathFromRoot: '/images/existing.pdf',
    filename: 'existing.pdf',
    created: '2030-05-01T10:00:00Z',
    updated: UPDATED,
    uploaderId: '',
    isPrivate: false,
};

describe('AssetsApiService', () => {
    it('keeps the timestamp of a loaded file', async () => {
        const service = new AssetsApiService();
        vi.spyOn(service, 'get').mockResolvedValue(viewItem as never);

        expect((await service.retrieveInStorageProvider('/images/existing.pdf', 42)).updated).toBe(UPDATED);
    });

    it('states the loaded timestamp when replacing the content', async () => {
        const service = new AssetsApiService();
        const putFormData = vi.spyOn(service, 'putFormData').mockResolvedValue(viewItem as never);

        await service.updateInStorageProvider('/images/existing.pdf', asset, 42, new File(['x'], 'existing.pdf'));

        expect(putFormData.mock.calls[0][2]).toEqual({query: {basedOnUpdated: UPDATED}});
    });

    it('does not state a timestamp for a privacy change alone', async () => {
        const service = new AssetsApiService();
        const putFormData = vi.spyOn(service, 'putFormData').mockResolvedValue(viewItem as never);

        await service.updateInStorageProvider('/images/existing.pdf', asset, 42);

        expect(putFormData.mock.calls[0][2]).toEqual({query: {basedOnUpdated: undefined}});
    });

    it('states the timestamp a privacy change is meant for when the caller gives one', async () => {
        const service = new AssetsApiService();
        const putFormData = vi.spyOn(service, 'putFormData').mockResolvedValue(viewItem as never);

        // The file picker publishes a file only in the state the confirmation was given for.
        await service.updateInStorageProvider('/images/existing.pdf', {...asset, isPrivate: false}, 42, undefined, {basedOnUpdated: UPDATED});

        expect(putFormData.mock.calls[0][2]).toEqual({query: {basedOnUpdated: UPDATED}});
    });

    it('states the loaded timestamp when saving metadata', async () => {
        const service = new AssetsApiService();
        const put = vi.spyOn(service, 'put').mockResolvedValue(viewItem as never);

        await service.updateMetadataInStorageProvider('/images/existing.pdf', {color: 'blue'}, 42, UPDATED);

        expect(put.mock.calls[0][1]).toEqual({color: 'blue'});
        expect(put.mock.calls[0][2]).toEqual({query: {basedOnUpdated: UPDATED}});
    });

    it('requests one page of search hits in the page size of the table', async () => {
        const service = new AssetsApiService();
        const get = vi.spyOn(service, 'get').mockResolvedValue({content: [], page: {size: 12, number: 2, totalElements: 0, totalPages: 0}} as never);

        await service.search(42, 'logo', {page: 2, size: 12}, {query: {contentType: ['image/'], isPublic: true}});

        expect(get.mock.calls[0]).toEqual(['/api/assets/42/search/', {
            query: {contentType: ['image/'], isPublic: true, search: 'logo', page: 2, size: 12},
        }]);
        // The server does not know "limit"; it would answer with its own default page size.
        expect(get.mock.calls[0][1]?.query).not.toHaveProperty('limit');
    });

    it('lets the caller cancel the search and ends it after the time limit as well', async () => {
        const service = new AssetsApiService();
        const get = vi.spyOn(service, 'get').mockResolvedValue({content: [], page: {size: 12, number: 0, totalElements: 0, totalPages: 0}} as never);
        const timeLimit = new AbortController();
        const timeout = vi.spyOn(AbortSignal, 'timeout').mockReturnValue(timeLimit.signal);
        const first = new AbortController();

        await service.search(42, 'logo', {page: 0, size: 12}, {abort: first.signal});
        await service.search(42, 'logo', {page: 0, size: 12}, {abort: new AbortController().signal});
        timeout.mockRestore();

        const [cancelled, timedOut] = get.mock.calls.map((call) => call[1]?.abort);
        expect([cancelled?.aborted, timedOut?.aborted]).toEqual([false, false]);
        first.abort();
        expect([cancelled?.aborted, timedOut?.aborted]).toEqual([true, false]);
        // Without the time limit the table would wait for an answer that never comes.
        timeLimit.abort(new DOMException('The operation timed out.', 'TimeoutError'));
        expect(timedOut?.aborted).toBe(true);
    });

    it('passes the sorting of the table on to the search', async () => {
        const service = new AssetsApiService();
        const get = vi.spyOn(service, 'get').mockResolvedValue({content: [], page: {size: 24, number: 0, totalElements: 0, totalPages: 0}} as never);

        await service.search(42, 'logo', {page: 0, size: 24, sort: 'updated', order: 'desc'});

        expect(get.mock.calls[0][1]).toEqual({query: {search: 'logo', page: 0, size: 24, sort: 'updated,desc'}});
    });
});
