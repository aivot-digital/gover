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

    it('passes the signal that cancels the search on to the request', async () => {
        const service = new StorageProvidersApiService();
        const get = vi.spyOn(service, 'get').mockResolvedValue(emptyPage as never);
        const controller = new AbortController();

        await service.search(42, 'logo', {page: 0, size: 12}, {abort: controller.signal});

        expect(get.mock.calls[0][1]?.abort).toBe(controller.signal);
        expect(get.mock.calls[0][1]?.query).toEqual({search: 'logo', page: 0, size: 12});
    });
});
