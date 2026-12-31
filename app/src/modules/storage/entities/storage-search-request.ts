/** One page of the search hits of a storage provider, in the size and order the table shows them. */
export interface StorageSearchRequest {
    /** Number of the page, starting at 0. */
    page: number;
    /** Hits per page. */
    size: number;
    /** Property of the hits to sort by. Without it the server lists folders first and sorts by name. */
    sort?: string;
    order?: 'asc' | 'desc';
}

/** The sorting in the form the search endpoints expect, for example `filename,asc`. */
export function toStorageSearchSort(request: StorageSearchRequest): string | undefined {
    return request.sort != null ? `${request.sort},${request.order ?? 'asc'}` : undefined;
}
