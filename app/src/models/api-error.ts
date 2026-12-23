import {toUrlTemplate} from '../utils/url-path-utils';

export interface ApiError {
    status: number;
    message: string;
    details: any | null | undefined;
    displayableToUser: boolean;
    /** Frontend only: the failed request as method and URL template, e.g. `GET /api/teams/:id/`, for error grouping. */
    operation?: string;
}

export const API_ERROR_REASON_NETWORK_UNREACHABLE = 'network_unreachable';
export const API_ERROR_REASON_TIMEOUT = 'timeout';
export const API_ERROR_REASON_LOCK_VERSION_CONFLICT = 'lock_version_conflict';

export async function createApiError(response: Response, method?: string): Promise<ApiError> {
    const operation = getOperation(response, method);
    // Try to parse the error response as json
    let details: any = null;
    let strBody: string | null = null;
    try {
        strBody = await response.text();
        const jsonBody = JSON.parse(strBody);
        if (isApiError(jsonBody)) {
            // Overwrite the status code of the api error, to make sure to match the status code with the response status code.
            return {
                ...jsonBody,
                status: response.status,
                operation,
            };
        } else {
            details = jsonBody;
        }
    } catch (ignored) {
        // failed to parse as json try text
        try {
            details = strBody;
        } catch (error) {
            details = `Es sind keine Fehlerdetails verfügbar. Die Antwort konnte weder als JSON noch als Text gelesen werden. Technische Informationen: ${error}`;
        }
    }

    // A reverse proxy can reject large uploads before Prosuna sees them, so its limits are unknown here.
    if (response.status === 413) {
        return {
            status: response.status,
            message: 'Die Dateien sind zu groß.',
            details: details,
            displayableToUser: true,
            operation,
        };
    }

    return {
        status: response.status,
        message: 'Der Server hat die Anfrage mit einem Fehler beantwortet.',
        details: details,
        displayableToUser: false,
        operation,
    };
}

// Responses created for network failures have no URL.
function getOperation(response: Response, method?: string): string | undefined {
    if (response.url === '') {
        return undefined;
    }
    const path = toUrlTemplate(new URL(response.url).pathname);
    return method != null ? `${method} ${path}` : path;
}

export function isApiError(error: any): error is ApiError {
    return (
        error != null &&
        error.status != null &&
        typeof error.status === 'number' &&
        error.message != null &&
        typeof error.message === 'string' &&
        typeof error.displayableToUser === 'boolean'
    );
}

/** A connection can also drop while reading a successful response body, before an ApiError is available. */
export function isRetryableReadError(error: unknown): boolean {
    if (isApiError(error)) {
        return error.status === 408 || error.status === 429 || error.status >= 500;
    }
    return error instanceof TypeError || (error instanceof DOMException && error.name === 'TimeoutError');
}

function hasApiErrorReason(error: any, reason: string): boolean {
    return (
        isApiError(error) &&
        error.details != null &&
        typeof error.details === 'object' &&
        !Array.isArray(error.details) &&
        error.details.reason === reason
    );
}

/**
 * The record was changed after it was loaded, so the save was rejected.
 * The message of the error asks the person to reload the record and is meant to be shown as is.
 */
export function isLockVersionConflictError(error: any): error is ApiError {
    return hasApiErrorReason(error, API_ERROR_REASON_LOCK_VERSION_CONFLICT) && error.status === 409;
}

export function isApiUnreachableError(error: any): boolean {
    return hasApiErrorReason(error, API_ERROR_REASON_NETWORK_UNREACHABLE);
}

export function isOfflineApiError(error: any): boolean {
    if (!isApiUnreachableError(error)) {
        return false;
    }

    const offlineAtErrorTime = error.details?.online === false;
    const offlineNow = typeof navigator !== 'undefined' && navigator.onLine === false;

    return offlineAtErrorTime || offlineNow;
}
