import {describe, expect, it, vi} from 'vitest';
import {AssetsApiService, UnaddressableStoragePathError} from './assets-api-service';
import {isApiError} from '../../models/api-error';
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

    it('lets the caller cancel the loading of a file and ends it after the time limit as well', async () => {
        const service = new AssetsApiService();
        const get = vi.spyOn(service, 'get').mockResolvedValue(viewItem as never);
        const timeLimit = new AbortController();
        const timeout = vi.spyOn(AbortSignal, 'timeout').mockReturnValue(timeLimit.signal);
        const first = new AbortController();

        await service.retrieveInStorageProvider('/images/existing.pdf', 42, {abort: first.signal});
        await service.retrieveInStorageProvider('/images/existing.pdf', 42, {abort: new AbortController().signal});
        timeout.mockRestore();

        const [cancelled, timedOut] = get.mock.calls.map((call) => call[1]?.abort);
        expect([cancelled?.aborted, timedOut?.aborted]).toEqual([false, false]);
        first.abort();
        expect([cancelled?.aborted, timedOut?.aborted]).toEqual([true, false]);
        // A request with a signal of its own has no time limit: it would wait for an answer that never comes, or
        // for a session renewal that is never answered.
        timeLimit.abort(new DOMException('The operation timed out.', 'TimeoutError'));
        expect(timedOut?.aborted).toBe(true);
    });

    it('leaves the loading of a file without a signal to the time limit of ordinary requests', async () => {
        const service = new AssetsApiService();
        const get = vi.spyOn(service, 'get').mockResolvedValue(viewItem as never);

        await service.retrieveInStorageProvider('/images/existing.pdf', 42);

        expect(get.mock.calls[0][1]?.abort).toBeUndefined();
    });

    it('loads the file of a key without its path in the address of the request', async () => {
        const service = new AssetsApiService();
        // The server rejects an address with a semicolon in it, so this file cannot be asked for by its path.
        const listed = {...viewItem, pathFromRoot: '/listen/Gemeinden; Stand 2030.csv', filename: 'Gemeinden; Stand 2030.csv'};
        const get = vi.spyOn(service, 'get').mockResolvedValue(listed as never);

        const loaded = await service.retrieveAssetByKey('key-1');

        expect(get.mock.calls[0][0]).toBe('/api/assets-by-key/key-1/');
        // The answer states the file as the answer for its path would.
        expect(loaded).toMatchObject({
            key: 'key-1',
            storageProviderId: 42,
            storagePathFromRoot: '/listen/Gemeinden; Stand 2030.csv',
            updated: UPDATED,
            isPrivate: false,
            missing: false,
        });
    });

    it('lets the caller cancel the loading of the file of a key and ends it after the time limit as well', async () => {
        const service = new AssetsApiService();
        const get = vi.spyOn(service, 'get').mockResolvedValue(viewItem as never);
        const timeLimit = new AbortController();
        const timeout = vi.spyOn(AbortSignal, 'timeout').mockReturnValue(timeLimit.signal);
        const first = new AbortController();

        await service.retrieveAssetByKey('key-1', {abort: first.signal});
        await service.retrieveAssetByKey('key-1', {abort: new AbortController().signal});
        timeout.mockRestore();

        const [cancelled, timedOut] = get.mock.calls.map((call) => call[1]?.abort);
        expect([cancelled?.aborted, timedOut?.aborted]).toEqual([false, false]);
        first.abort();
        expect([cancelled?.aborted, timedOut?.aborted]).toEqual([true, false]);
        // The file picker waits for this answer and cannot be closed meanwhile, as for the file of a path.
        timeLimit.abort(new DOMException('The operation timed out.', 'TimeoutError'));
        expect(timedOut?.aborted).toBe(true);
    });

    it('leaves the loading of the file of a key without a signal to the time limit of ordinary requests', async () => {
        const service = new AssetsApiService();
        const get = vi.spyOn(service, 'get').mockResolvedValue(viewItem as never);

        await service.retrieveAssetByKey('key-1');

        expect(get.mock.calls[0][1]?.abort).toBeUndefined();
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

    it('hands on the signal that keeps a change from being sent', async () => {
        const service = new AssetsApiService();
        const putFormData = vi.spyOn(service, 'putFormData').mockResolvedValue(viewItem as never);
        const discarded = new AbortController();

        // The file picker does not send the publication of a selection that was discarded while the request
        // still waited to be sent. A change that was sent by then is carried out and answered.
        await service.updateInStorageProvider('/images/existing.pdf', {...asset, isPrivate: false}, 42, undefined, {
            basedOnUpdated: UPDATED,
            abortBeforeSend: discarded.signal,
        });

        expect(putFormData.mock.calls[0][2]).toEqual({query: {basedOnUpdated: UPDATED}, abortBeforeSend: discarded.signal});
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

describe('AssetsApiService with a folder without a name in the path', () => {
    const message = (path: string) =>
        `Der Pfad „${path}“ enthält einen Ordner ohne Namen. Prosuna kann auf Ordner und Dateien unter diesem Pfad nicht zugreifen. Korrigieren Sie den Pfad direkt im Speicher.`;

    function serviceWithoutRequests() {
        const service = new AssetsApiService();
        const fetch = vi.spyOn(service, 'fetch').mockRejectedValue(new Error('No request expected'));
        return {service, fetch};
    }

    it('refuses to list, create or delete the folder instead of addressing its parent', async () => {
        const {service, fetch} = serviceWithoutRequests();

        await expect(service.listFolderContent(42, '/backup//')).rejects.toThrow(message('/backup//'));
        await expect(service.createFolder(42, '/backup//neu')).rejects.toThrow(message('/backup//neu/'));
        await expect(service.deleteFolder(42, '/backup//')).rejects.toThrow(message('/backup//'));
        await expect(service.deleteFolder(42, '//')).rejects.toThrow(message('//'));

        expect(fetch).not.toHaveBeenCalled();
    });

    it('refuses to read, change, delete or download a file below it instead of another file', async () => {
        const {service, fetch} = serviceWithoutRequests();
        const path = '/backup//export.csv';
        const file = new File(['x'], 'export.csv');

        await expect(service.retrieveInStorageProvider(path, 42)).rejects.toThrow(message(path));
        await expect(service.upload(file, 42, path)).rejects.toThrow(message(path));
        await expect(service.updateInStorageProvider(path, asset, 42, file)).rejects.toThrow(message(path));
        await expect(service.updateMetadataInStorageProvider(path, {}, 42)).rejects.toThrow(message(path));
        await expect(service.destroyInStorageProvider(path, 42)).rejects.toThrow(message(path));
        await expect(service.downloadContentInStorageProvider(path, 42)).rejects.toThrow(message(path));

        expect(fetch).not.toHaveBeenCalled();
    });

    it('refuses to move or copy from or to such a path', async () => {
        const {service, fetch} = serviceWithoutRequests();

        await expect(service.moveInStorageProvider(42, '/backup//export.csv', '/ziel/export.csv')).rejects.toThrow(message('/backup//export.csv'));
        await expect(service.moveInStorageProvider(42, '/quelle/export.csv', '/backup//export.csv')).rejects.toThrow(message('/backup//export.csv'));
        await expect(service.copyInStorageProvider(42, '/backup//export.csv', '/ziel/export.csv')).rejects.toThrow(message('/backup//export.csv'));
        await expect(service.copyInStorageProvider(42, '/quelle/export.csv', '/backup//export.csv')).rejects.toThrow(message('/backup//export.csv'));

        expect(fetch).not.toHaveBeenCalled();
    });

    it('is an error the shared handling of API errors shows to the person', async () => {
        const {service} = serviceWithoutRequests();

        const error = await service.deleteFolder(42, '/backup//').catch((reason: unknown) => reason);

        expect(error).toBeInstanceOf(UnaddressableStoragePathError);
        expect(isApiError(error) && error.displayableToUser).toBe(true);
    });

    it('still addresses the root, a named folder and a file below it', async () => {
        const service = new AssetsApiService();
        const get = vi.spyOn(service, 'get').mockResolvedValue([] as never);
        const remove = vi.spyOn(service, 'delete').mockResolvedValue(undefined);

        await service.listFolderContent(42);
        await service.listFolderContent(42, '/backup/2030 Export/');
        await service.deleteFolder(42, 'backup');
        await service.destroyInStorageProvider('/backup/export.csv', 42);

        expect(get.mock.calls.map(call => call[0])).toEqual([
            '/api/assets/42/folders/',
            '/api/assets/42/folders/backup/2030%20Export/',
        ]);
        expect(remove.mock.calls.map(call => call[0])).toEqual([
            '/api/assets/42/folders/backup/',
            '/api/assets/42/files/backup/export.csv',
        ]);
    });

    it.each([
        ['/', true],
        ['/backup/', true],
        ['backup/export.csv', true],
        ['/backup//', false],
        ['/backup//export.csv', false],
        ['//backup/', false],
    ])('tells whether %s can be addressed', (path, addressable) => {
        expect(AssetsApiService.isAddressableStoragePath(path)).toBe(addressable);
    });
});
