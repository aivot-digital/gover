import {AuthService} from './auth-service';
import {
    API_ERROR_REASON_NETWORK_UNREACHABLE,
    API_ERROR_REASON_TIMEOUT,
    ApiError,
    createApiError,
} from '../models/api-error';
import {formatMegabytes} from '../utils/bytes-megabytes-conversion';
import {createApiPath} from '../utils/url-path-utils';
import {isStringNotNullOrEmpty} from '../utils/string-utils';

export type QueryParams = Record<string, string | number | boolean | string[] | undefined | null> | URLSearchParams;

export interface RequestOptions {
    abort?: AbortSignal;
    /** Cancels a request waiting for authentication while preserving the response of an already dispatched write. */
    abortBeforeSend?: AbortSignal;
    headers?: Record<string, string | null>;
    query?: QueryParams;
    doNotHandleStatusCodes?: boolean;
    skipAuthCheck?: boolean;
}

const DEFAULT_TIMEOUT = 1000 * 60; // 1 Minute
export const API_EVENT_UNREACHABLE = 'api-event-unreachble';

/**
 * The signal for a request that its caller can cancel and that still ends after the time limit of ordinary requests.
 * A request with a signal of its own has no time limit: it would wait for an answer that never comes.
 */
export function withTimeLimit(abort: AbortSignal): AbortSignal {
    return AbortSignal.any([abort, AbortSignal.timeout(DEFAULT_TIMEOUT)]);
}

/**
 * Waits until the promise has settled, however it ends, or until the signal fires, whichever comes first. Without a
 * signal it waits for the promise alone.
 */
function settledOrAborted(promise: Promise<unknown>, signal?: AbortSignal): Promise<void> {
    const settled = promise.then(() => undefined, () => undefined);
    if (signal == null) {
        return settled;
    }

    return new Promise<void>((resolve) => {
        const stopWaiting = (): void => {
            resolve();
        };
        signal.addEventListener('abort', stopWaiting, {once: true});
        void settled.then(() => {
            signal.removeEventListener('abort', stopWaiting);
            resolve();
        });
    });
}

export class BaseApiService {
    private readonly auth = AuthService;

    public async get<T>(path: string, options?: RequestOptions): Promise<T> {
        const response = await this.fetch('GET', path, undefined, options);
        return await response.json() as T;
    }

    public async getBlob(path: string, options?: RequestOptions): Promise<Blob> {
        const response = await this.fetch('GET', path, undefined, {
            ...options,
            headers: {
                ...options?.headers,
                'Accept': 'application/octet-stream',
            },
        });
        return await response.blob();
    }

    public async postBlob<T>(path: string, body: T, options?: RequestOptions): Promise<Blob> {
        const response = await this.fetch('POST', path, JSON.stringify(body), {
            ...options,
            headers: {
                ...options?.headers,
                'Accept': 'application/octet-stream',
            },
        });
        return await response.blob();
    }

    public async post<T, R>(path: string, body: T, options?: RequestOptions): Promise<R> {
        const response = await this.fetch('POST', path, JSON.stringify(body), options);
        return await response.json() as R;
    }

    public async postXml<T, R>(path: string, body: ArrayBuffer | string, options?: RequestOptions): Promise<R> {
        const response = await this.fetch('POST', path, body, {
            ...options,
            headers: {
                ...options?.headers,
                'Content-Type': 'application/xml',
                'Accept': 'application/json',
            },
        });
        return await response.json() as R;
    }

    public async postFormData<R>(path: string, formData: FormData, options?: RequestOptions): Promise<R> {
        const response = await this.fetch('POST', path, formData,  {
            ...options,
            headers: {
                ...options?.headers,
                'Content-Type': null, // Let the browser set the correct Content-Type with boundary
            },
        });
        return await response.json() as R;
    }

    public async putFormData<R>(path: string, formData: FormData, options?: RequestOptions): Promise<R> {
        const response = await this.fetch('PUT', path, formData,  {
            ...options,
            headers: {
                ...options?.headers,
                'Content-Type': null, // Let the browser set the correct Content-Type with boundary
            },
        });
        return await response.json() as R;
    }

    public async postFormUrlEncoded<R>(path: string, formData: URLSearchParams, options?: RequestOptions): Promise<R> {
        const response = await this.fetch('POST', path, formData.toString(), {
            ...options,
            headers: {
                ...options?.headers,
                'Content-Type': 'application/x-www-form-urlencoded;charset=UTF-8',
            },
        });

        return await response.json() as R;
    }

    public async put<T, R>(path: string, body: T, options?: RequestOptions): Promise<R> {
        const response = await this.fetch('PUT', path, JSON.stringify(body), options);
        return await response.json() as R;
    }

    public async putWithoutResponse<T>(path: string, body: T, options?: RequestOptions): Promise<void> {
        await this.fetch('PUT', path, JSON.stringify(body), options);
    }

    public async delete(path: string, options?: RequestOptions): Promise<void> {
        await this.fetch('DELETE', path, undefined, options);
    }

    public async fetch(method: string, path: string, body?: any, options?: RequestOptions): Promise<Response> {
        options?.abortBeforeSend?.throwIfAborted();
        if (body instanceof FormData) {
            requireWithinTotalUploadLimit(body);
        }

        if (!options?.skipAuthCheck && (!this.auth.isAccessTokenValid() || (this.requiresCsrfProtection(method) && this.auth.getCsrfToken() == null))) {
            // The renewal of the session has no time limit. A request that brings a signal does not wait for it any
            // longer than for its own answer: once the signal fires it ends, as it would after having been sent. A
            // renewal that failed is ignored here; the answer to the request tells what that means.
            if (options?.abort?.aborted !== true) {
                await settledOrAborted(this.auth.refresh(), options?.abort);
            }
        }

        const defaultHeaders = this.createDefaultHeaders();
        if (this.requiresCsrfProtection(method)) {
            const csrfToken = this.auth.getCsrfToken();
            if (csrfToken != null) {
                defaultHeaders['X-CSRF-TOKEN'] = csrfToken;
            }
        }

        options?.abortBeforeSend?.throwIfAborted();
        let response: Response;
        try {
            // A request whose signal fired while it waited for the renewal is not sent any more.
            options?.abort?.throwIfAborted();
            response = await fetch(this.combineUrl(path, options), {
                method: method,
                headers: this.combineHeaders(defaultHeaders, options),
                // Uploads can take longer than any fixed limit on slow connections; a lost connection still ends them.
                signal: options?.abort ?? (body instanceof FormData ? undefined : AbortSignal.timeout(DEFAULT_TIMEOUT)),
                body: body,
            });
        } catch (error: any) {
            response = handleFetchError(error, options);
        }

        if (response.status >= 400) {
            if (options?.doNotHandleStatusCodes !== true) {
                if (response.status === 401) {
                    this.auth.logout();
                }
            }
            throw await createApiError(response, method);
        }

        return response;
    }

    private requiresCsrfProtection(method: string): boolean {
        return !['GET', 'HEAD', 'OPTIONS', 'TRACE'].includes(method.toUpperCase());
    }

    protected combineUrl(path: string, options?: RequestOptions): string {
        return this.createPath(path, options?.query);
    }

    public createPath(path: string, queryParams?: QueryParams): string {
        if (queryParams == null) {
            return createApiPath(path);
        }

        let queryStr: string;
        if (queryParams instanceof URLSearchParams) {
            queryStr = queryParams.toString();
        } else {
            const params = new URLSearchParams();
            for (const [key, value] of Object.entries(queryParams)) {
                if (value != null) {
                    if (Array.isArray(value)) {
                        for (const v of value) {
                            params.append(key, v);
                        }
                    } else {
                        params.append(key, String(value));
                    }
                }
            }
            queryStr = params.toString();
        }

        if (queryStr.length === 0) {
            return createApiPath(path);
        }

        return createApiPath(`${path}?${queryStr}`);
    }

    protected combineHeaders(def: Record<string, any>, options?: RequestOptions): Record<string, string> {
        const protoHeaders = {
            ...def,
            ...options?.headers,
        };

        const headers: Record<string, string> = {};
        for (const [key, value] of Object.entries(protoHeaders)) {
            if (isStringNotNullOrEmpty(value)) {
                headers[key] = String(value);
            }
        }

        return headers;
    }

    protected createDefaultHeaders(): Record<string, string> {
        return {
            'Content-Type': 'application/json',
            'Accept': 'application/json',
        };
    }
}

/** Rejects an upload that the backend would only reject after receiving all files. */
function requireWithinTotalUploadLimit(formData: FormData): void {
    const maxTotalSize = AppConfig.maxUploadTotalSizeInBytes;
    // The backend also counts the other form data, so it can still reject an upload just below the limit.
    let totalSize = 0;
    for (const value of formData.values()) {
        if (value instanceof Blob) {
            totalSize += value.size;
        }
    }

    if (maxTotalSize > 0 && totalSize > maxTotalSize) {
        const error: ApiError = {
            status: 413,
            message: `Die Dateien sind zu groß. Alle Dateien zusammen dürfen höchstens ${formatMegabytes(maxTotalSize)} groß sein.`,
            details: null,
            displayableToUser: true,
        };
        throw error;
    }
}

export function handleFetchError(error: any, options?: RequestOptions): Response {
    if (error.name === 'AbortError' && options?.abort?.aborted) {
        console.log('Request aborted');
    } else {
        console.log(error.message);
        console.log(error.name);
        console.log(JSON.stringify(error));
    }

    if (error.name === 'TimeoutError') {
        const payload: ApiError = {
            status: 504,
            details: {
                reason: API_ERROR_REASON_TIMEOUT,
                online: typeof navigator !== 'undefined' ? navigator.onLine : undefined,
            },
            message: 'Die Antwort des Servers ist nicht rechtzeitig eingegangen. Prüfen Sie den aktuellen Stand, bevor Sie die Aktion erneut ausführen.',
            displayableToUser: true,
        };

        return Response.json(payload, {
            status: 504,
            statusText: 'Gateway Timeout',
            headers: {},
        });
    }

    if (error.name === 'TypeError') {
        dispatchApiUnreachableEvent();

        const payload: ApiError = {
            status: 503,
            details: {
                reason: API_ERROR_REASON_NETWORK_UNREACHABLE,
                online: typeof navigator !== 'undefined' ? navigator.onLine : undefined,
            },
            message: 'Der Server ist nicht erreichbar. Bitte prüfen Sie Ihre Internetverbindung.',
            displayableToUser: true,
        };

        return Response.json(payload, {
            status: 503,
            statusText: 'Service Unavailable',
            headers: {},
        });
    }

    throw error;
}

export function dispatchApiUnreachableEvent(): void {
    window.dispatchEvent(new Event(API_EVENT_UNREACHABLE));
}
