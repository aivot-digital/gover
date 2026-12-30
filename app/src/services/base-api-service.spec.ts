import {afterEach, describe, expect, it, vi} from 'vitest';
import {AuthService} from './auth-service';
import {BaseApiService, withTimeLimit} from './base-api-service';

describe('BaseApiService writes', () => {
    it('does not send a discarded write when the pending authentication refresh completes', async () => {
        const refresh = Promise.withResolvers<void>();
        vi.spyOn(AuthService, 'isAccessTokenValid').mockReturnValue(false);
        const refreshAuth = vi.spyOn(AuthService, 'refresh').mockReturnValue(refresh.promise);
        const fetch = vi.spyOn(globalThis, 'fetch').mockResolvedValue(Response.json({}));
        const controller = new AbortController();

        const save = new BaseApiService().put('/api/test', {}, {abortBeforeSend: controller.signal});
        expect(refreshAuth).toHaveBeenCalledOnce();
        controller.abort();
        refresh.resolve();

        await expect(save).rejects.toBe(controller.signal.reason);
        expect(fetch).not.toHaveBeenCalled();
    });

    it('delivers a confirmed write whose editor was discarded after dispatch', async () => {
        const response = Promise.withResolvers<Response>();
        vi.spyOn(AuthService, 'isAccessTokenValid').mockReturnValue(true);
        vi.spyOn(AuthService, 'getCsrfToken').mockReturnValue('csrf-token');
        const fetch = vi.spyOn(globalThis, 'fetch').mockReturnValue(response.promise);
        const controller = new AbortController();

        const save = new BaseApiService().put('/api/test', {}, {abortBeforeSend: controller.signal});
        expect(fetch).toHaveBeenCalledOnce();
        const networkSignal = fetch.mock.calls[0][1]?.signal;
        controller.abort();
        expect(networkSignal?.aborted).toBe(false);
        response.resolve(Response.json({lockVersion: 3}));

        await expect(save).resolves.toEqual({lockVersion: 3});
    });

    it('limits the waiting time of ordinary requests but not of uploads', async () => {
        vi.spyOn(AuthService, 'isAccessTokenValid').mockReturnValue(true);
        vi.spyOn(AuthService, 'getCsrfToken').mockReturnValue('csrf-token');
        const fetch = vi.spyOn(globalThis, 'fetch').mockImplementation(async () => Response.json({}));

        await new BaseApiService().put('/api/test', {});
        await new BaseApiService().postFormData('/api/upload', new FormData());
        await new BaseApiService().putFormData('/api/upload', new FormData());

        expect(fetch.mock.calls.map(([, init]) => init?.signal != null)).toEqual([true, false, false]);
    });
});

describe('withTimeLimit', () => {
    afterEach(() => {
        vi.restoreAllMocks();
    });

    it('ends a request its caller can cancel after the time limit of ordinary requests as well', () => {
        const timeLimit = new AbortController();
        const timeout = vi.spyOn(AbortSignal, 'timeout').mockReturnValue(timeLimit.signal);
        const caller = new AbortController();

        const signal = withTimeLimit(caller.signal);

        expect(timeout).toHaveBeenCalledWith(60_000);
        expect(signal.aborted).toBe(false);
        timeLimit.abort(new DOMException('The operation timed out.', 'TimeoutError'));
        expect(signal.aborted).toBe(true);
        // The reason tells a time limit from a cancellation, which is reported differently.
        expect((signal.reason as DOMException).name).toBe('TimeoutError');
    });

    it('still ends the request when its caller cancels it', () => {
        const caller = new AbortController();
        const signal = withTimeLimit(caller.signal);

        caller.abort();

        expect(signal.aborted).toBe(true);
        expect((signal.reason as DOMException).name).toBe('AbortError');
    });
});

describe('BaseApiService requests that wait for the renewal of the session', () => {
    /** A session that has to be renewed before the next request, and a renewal that is never answered. */
    function pendingRenewal() {
        vi.spyOn(AuthService, 'isAccessTokenValid').mockReturnValue(false);
        return vi.spyOn(AuthService, 'refresh').mockReturnValue(new Promise<void>(() => undefined));
    }

    it('ends a request with a time limit once the limit is over, although the renewal is not answered', async () => {
        vi.spyOn(console, 'log').mockImplementation(() => undefined);
        pendingRenewal();
        const fetch = vi.spyOn(globalThis, 'fetch').mockResolvedValue(Response.json({}));
        const timeLimit = new AbortController();

        const search = new BaseApiService().get('/api/test', {abort: timeLimit.signal});
        timeLimit.abort(new DOMException('The operation timed out.', 'TimeoutError'));

        // It ends like a request whose answer did not arrive in time, so that its caller can offer another attempt.
        await expect(search).rejects.toMatchObject({status: 504, details: {reason: 'timeout'}});
        expect(fetch).not.toHaveBeenCalled();
    });

    it('ends a request its caller cancels while the renewal is not answered', async () => {
        vi.spyOn(console, 'log').mockImplementation(() => undefined);
        pendingRenewal();
        const fetch = vi.spyOn(globalThis, 'fetch').mockResolvedValue(Response.json({}));
        const controller = new AbortController();

        const request = new BaseApiService().get('/api/test', {abort: controller.signal});
        controller.abort();

        await expect(request).rejects.toBe(controller.signal.reason);
        expect(fetch).not.toHaveBeenCalled();
    });

    it('does not start a renewal for a request that is cancelled already', async () => {
        vi.spyOn(console, 'log').mockImplementation(() => undefined);
        const renewal = pendingRenewal();
        const fetch = vi.spyOn(globalThis, 'fetch').mockResolvedValue(Response.json({}));
        const controller = new AbortController();
        controller.abort();

        await expect(new BaseApiService().get('/api/test', {abort: controller.signal})).rejects.toBe(controller.signal.reason);

        expect(renewal).not.toHaveBeenCalled();
        expect(fetch).not.toHaveBeenCalled();
    });

    it('sends a request with a signal once the renewal is answered', async () => {
        const renewal = Promise.withResolvers<void>();
        vi.spyOn(AuthService, 'isAccessTokenValid').mockReturnValue(false);
        vi.spyOn(AuthService, 'refresh').mockReturnValue(renewal.promise);
        const fetch = vi.spyOn(globalThis, 'fetch').mockResolvedValue(Response.json({hits: 3}));
        const controller = new AbortController();

        const request = new BaseApiService().get('/api/test', {abort: controller.signal});
        expect(fetch).not.toHaveBeenCalled();
        renewal.resolve();

        await expect(request).resolves.toEqual({hits: 3});
        expect(fetch.mock.calls.map(([, init]) => init?.signal)).toEqual([controller.signal]);
    });

    it('still sends the request after a renewal that failed', async () => {
        vi.spyOn(AuthService, 'isAccessTokenValid').mockReturnValue(false);
        vi.spyOn(AuthService, 'refresh').mockRejectedValue(new Error('The renewal failed.'));
        // Every request gets an answer of its own; the content of an answer can only be read once.
        const fetch = vi.spyOn(globalThis, 'fetch').mockImplementation(async () => Response.json({hits: 3}));

        // What a failed renewal means for the request is told by the answer to the request.
        await expect(new BaseApiService().get('/api/test', {abort: new AbortController().signal})).resolves.toEqual({hits: 3});
        await expect(new BaseApiService().get('/api/test')).resolves.toEqual({hits: 3});

        expect(fetch).toHaveBeenCalledTimes(2);
    });

    it('lets a request without a signal wait for the renewal', async () => {
        const renewal = Promise.withResolvers<void>();
        vi.spyOn(AuthService, 'isAccessTokenValid').mockReturnValue(false);
        vi.spyOn(AuthService, 'refresh').mockReturnValue(renewal.promise);
        const fetch = vi.spyOn(globalThis, 'fetch').mockResolvedValue(Response.json({hits: 3}));

        const request = new BaseApiService().get('/api/test');
        await Promise.resolve();
        expect(fetch).not.toHaveBeenCalled();
        renewal.resolve();

        await expect(request).resolves.toEqual({hits: 3});
        expect(fetch).toHaveBeenCalledOnce();
    });
});

describe('BaseApiService uploads', () => {
    afterEach(() => {
        AppConfig.maxUploadTotalSizeInBytes = -1;
    });

    it('rejects files above the total upload limit before sending them', async () => {
        AppConfig.maxUploadTotalSizeInBytes = 1.5 * 1024 * 1024;
        vi.spyOn(AuthService, 'isAccessTokenValid').mockReturnValue(true);
        vi.spyOn(AuthService, 'getCsrfToken').mockReturnValue('csrf-token');
        const fetch = vi.spyOn(globalThis, 'fetch').mockClear().mockImplementation(async () => Response.json({}));

        const formData = new FormData();
        formData.append('inputs', '{}');
        formData.append('files', new Blob([new Uint8Array(1024 * 1024)]), 'a.pdf');
        formData.append('files', new Blob([new Uint8Array(512 * 1024)]), 'b.pdf');
        await new BaseApiService().postFormData('/api/upload', formData);
        expect(fetch).toHaveBeenCalledOnce();

        formData.append('files', new Blob([new Uint8Array(1)]), 'c.pdf');
        const rejection = {
            status: 413,
            message: 'Die Dateien sind zu groß. Alle Dateien zusammen dürfen höchstens 1,5 MB groß sein.',
            displayableToUser: true,
        };
        await expect(new BaseApiService().postFormData('/api/upload', formData)).rejects.toMatchObject(rejection);
        await expect(new BaseApiService().putFormData('/api/upload', formData)).rejects.toMatchObject(rejection);
        expect(fetch).toHaveBeenCalledOnce();
    });
});
