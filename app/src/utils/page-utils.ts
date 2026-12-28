import {Page} from '../models/dtos/page';

export async function listAllPages<T>(
    fetchPage: (page: number) => Promise<Page<T>>,
): Promise<T[]> {
    const items: T[] = [];
    let currentPage = 0;
    let hasMore = true;

    while (hasMore) {
        const response = await fetchPage(currentPage);
        items.push(...response.content);
        hasMore = isNotLastPage(response);
        currentPage += 1;
    }

    return items;
}

export function isNotLastPage(page: Page<unknown>): boolean {
    // The page number starts at 0, so the last page has the number totalPages - 1.
    return page.page.number + 1 < page.page.totalPages;
}

/**
 * Loads all pages of a list and returns them as a single page. Callers that ask for all entries would otherwise
 * silently work with the first page only.
 */
export async function listAllAsSinglePage<T>(
    fetchPage: (page: number) => Promise<Page<T>>,
): Promise<Page<T>> {
    const firstPage = await fetchPage(0);
    const totalPages = firstPage.page?.totalPages ?? 1;
    if (totalPages <= 1) {
        return firstPage;
    }

    const content = [...firstPage.content];
    for (let page = 1; page < totalPages; page++) {
        const nextPage = await fetchPage(page);
        content.push(...nextPage.content);
    }

    return {
        content,
        page: {
            size: content.length,
            number: 0,
            totalElements: content.length,
            totalPages: 1,
        },
    };
}
