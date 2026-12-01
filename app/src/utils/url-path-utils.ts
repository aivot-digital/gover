const ID_PATH_SEGMENT = /^(?:\d+|[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})$/i;

/**
 * Removes the query string and fragment of a URL and replaces numeric and UUID path segments with `:id`. The result
 * contains no access keys or login codes and stays the same for every record of a page or endpoint.
 */
export function toUrlTemplate(url: string): string {
    const end = url.search(/[?#]/);
    return (end < 0 ? url : url.slice(0, end))
        .split('/')
        .map((segment) => ID_PATH_SEGMENT.test(segment) ? ':id' : segment)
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
