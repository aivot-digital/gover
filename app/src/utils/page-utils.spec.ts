import {describe, expect, it, vi} from 'vitest';
import {type Page} from '../models/dtos/page';
import {listAllAsSinglePage, listAllPages} from './page-utils';

function page(content: number[], number: number, totalPages: number, totalElements: number): Page<number> {
    return {content, page: {size: 2, number, totalElements, totalPages}};
}

describe('listAllAsSinglePage', () => {
    it('returns the first page unchanged when it holds all entries', async () => {
        const firstPage = page([1, 2], 0, 1, 2);
        const fetchPage = vi.fn().mockResolvedValue(firstPage);

        await expect(listAllAsSinglePage(fetchPage)).resolves.toBe(firstPage);
        expect(fetchPage).toHaveBeenCalledTimes(1);
        expect(fetchPage).toHaveBeenCalledWith(0);
    });

    it('loads the remaining pages and combines them into one page', async () => {
        const fetchPage = vi.fn()
            .mockResolvedValueOnce(page([1, 2], 0, 3, 5))
            .mockResolvedValueOnce(page([3, 4], 1, 3, 5))
            .mockResolvedValueOnce(page([5], 2, 3, 5));

        await expect(listAllAsSinglePage(fetchPage)).resolves.toEqual({
            content: [1, 2, 3, 4, 5],
            page: {size: 5, number: 0, totalElements: 5, totalPages: 1},
        });
        expect(fetchPage.mock.calls).toEqual([[0], [1], [2]]);
    });

    it('accepts a response without page information', async () => {
        const response = {content: [1]} as Page<number>;

        await expect(listAllAsSinglePage(vi.fn().mockResolvedValue(response))).resolves.toBe(response);
    });
});

describe('listAllPages', () => {
    // Answers like the server: the page number of the response is the requested one, also beyond the last page.
    function serve(entries: number[], size: number) {
        return vi.fn(async (number: number): Promise<Page<number>> => ({
            content: entries.slice(number * size, (number + 1) * size),
            page: {size, number, totalElements: entries.length, totalPages: Math.ceil(entries.length / size)},
        }));
    }

    it('requests a single page when it holds all entries', async () => {
        const fetchPage = serve([1, 2], 2);

        await expect(listAllPages(fetchPage)).resolves.toEqual([1, 2]);
        expect(fetchPage.mock.calls).toEqual([[0]]);
    });

    it('requests a single page when there are no entries', async () => {
        const fetchPage = serve([], 2);

        await expect(listAllPages(fetchPage)).resolves.toEqual([]);
        expect(fetchPage.mock.calls).toEqual([[0]]);
    });

    it('stops after the last page', async () => {
        const fetchPage = serve([1, 2, 3, 4, 5], 2);

        await expect(listAllPages(fetchPage)).resolves.toEqual([1, 2, 3, 4, 5]);
        expect(fetchPage.mock.calls).toEqual([[0], [1], [2]]);
    });
});
