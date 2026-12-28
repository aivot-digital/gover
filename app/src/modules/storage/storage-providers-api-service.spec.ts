import {describe, expect, it, vi} from 'vitest';
import {StorageProvidersApiService} from './storage-providers-api-service';

const emptyPage = {content: [], page: {size: 12, number: 0, totalElements: 0, totalPages: 0}};

describe('StorageProvidersApiService', () => {
    it('requests one page of search hits in the page size of the table', async () => {
        const service = new StorageProvidersApiService();
        const get = vi.spyOn(service, 'get').mockResolvedValue(emptyPage as never);

        await service.search(42, 'logo', {page: 2, size: 12});

        expect(get.mock.calls[0]).toEqual(['/api/storage-providers/42/search/', {query: {search: 'logo', page: 2, size: 12}}]);
        // The server does not know "limit"; it would answer with its own default page size.
        expect(get.mock.calls[0][1]?.query).not.toHaveProperty('limit');
    });

    it('passes the sorting of the table on to the search', async () => {
        const service = new StorageProvidersApiService();
        const get = vi.spyOn(service, 'get').mockResolvedValue(emptyPage as never);

        await service.search(42, 'logo', {page: 0, size: 24, sort: 'filename', order: 'asc'});

        expect(get.mock.calls[0][1]).toEqual({query: {search: 'logo', page: 0, size: 24, sort: 'filename,asc'}});
    });

    it('encodes the names of a folder path, so that characters like "#" and "?" stay part of the name', async () => {
        const service = new StorageProvidersApiService();
        const get = vi.spyOn(service, 'get').mockResolvedValue([] as never);

        await service.getFolder(42, '/Archiv#2026/Was ist das?/');

        // Unencoded, the address would end at "#" and the server would list the folder "Archiv".
        expect(get.mock.calls[0][0]).toBe('/api/storage-providers/42/folders/Archiv%232026/Was%20ist%20das%3F/');
    });

    it('requests the root folder without a path', async () => {
        const service = new StorageProvidersApiService();
        const get = vi.spyOn(service, 'get').mockResolvedValue([] as never);

        await service.getFolder(42, '/');

        expect(get.mock.calls[0][0]).toBe('/api/storage-providers/42/folders/');
    });

    it('lets the caller cancel the search', async () => {
        const service = new StorageProvidersApiService();
        const get = vi.spyOn(service, 'get').mockResolvedValue(emptyPage as never);
        const controller = new AbortController();

        await service.search(42, 'logo', {page: 0, size: 12}, {abort: controller.signal});

        const signal = get.mock.calls[0][1]?.abort;
        expect(signal?.aborted).toBe(false);
        controller.abort();
        expect(signal?.aborted).toBe(true);
        expect(get.mock.calls[0][1]?.query).toEqual({search: 'logo', page: 0, size: 12});
    });

    it('ends a search that can be cancelled after the time limit as well', async () => {
        const service = new StorageProvidersApiService();
        const get = vi.spyOn(service, 'get').mockResolvedValue(emptyPage as never);
        const timeLimit = new AbortController();
        const timeout = vi.spyOn(AbortSignal, 'timeout').mockReturnValue(timeLimit.signal);

        await service.search(42, 'logo', {page: 0, size: 12}, {abort: new AbortController().signal});
        timeout.mockRestore();

        // Without the time limit the table would wait for an answer that never comes.
        const signal = get.mock.calls[0][1]?.abort;
        expect(signal?.aborted).toBe(false);
        timeLimit.abort(new DOMException('The operation timed out.', 'TimeoutError'));
        expect(signal?.aborted).toBe(true);
    });
});
