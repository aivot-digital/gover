// An optional method, as in request span names, followed by an optional scheme and host.
const URL_PREFIX = /^(?:[A-Z]+ )?(?:[a-z][a-z0-9+.-]*:\/\/[^/?#]*)?/;
// Lowercase words, API versions, route parameters and wildcards. IDs and access keys practically never take this form,
// whatever their format, e.g. the random Base64URL access keys of process instances and tasks.
const KEPT_PATH_SEGMENT = /^(?:|[a-z]+(?:-[a-z]+)*|v\d+|:[A-Za-z]\w*\??|\*)$/;

/**
 * Removes the query string and fragment of a URL and replaces every path segment that is not a plain word with `:id`.
 * The result contains no access keys or login codes and stays the same for every record of a page or endpoint.
 */
export function toUrlTemplate(url: string): string {
    const prefix = URL_PREFIX.exec(url)?.[0] ?? '';
    const end = url.search(/[?#]/);
    return prefix + (end < 0 ? url : url.slice(0, end))
        .slice(prefix.length)
        .split('/')
        .map((segment) => KEPT_PATH_SEGMENT.test(segment) ? segment : ':id')
        .join('/');
}

export function createApiPath(path: string) {
    let hostname = AppConfig.apiHostname;
    if (hostname.endsWith('/')) {
        hostname = hostname.slice(0, -1);
    }
    if (path.startsWith('/')) {
        path = path.slice(1);
    }
    return `${hostname}/${path}`;
}

export function createStaffPath(path: string) {
    if (path.startsWith('/')) {
        path = path.slice(1);
    }
    return `${window.location.protocol}//${window.location.host}/staff/${path}`;
}

export function createCustomerPath(path: string) {
    if (path.startsWith('/')) {
        path = path.slice(1);
    }
    return `${window.location.protocol}//${window.location.host}/${path}`;
}
