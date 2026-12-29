import {describe, expect, it} from 'vitest';
import {createSearchItemLink} from './create-search-item-link';
import {type SearchItemResponseDto} from '../dtos/search-item-response-dto';

const assetLink = (id: string) => createSearchItemLink({id, originTable: 'assets'} as SearchItemResponseDto);

describe('createSearchItemLink for files', () => {
    it('links a file to its page within its folder', () => {
        expect(assetLink('7,/backup/export.csv')).toBe('/assets/providers/7/files/backup/export.csv?path=%2Fbackup%2F');
    });

    it('links a file below a folder without a name to that folder, not to the page of another file', () => {
        expect(assetLink('7,/backup//export.csv')).toBe('/assets/providers/7?path=%2Fbackup%2F%2F');
    });
});
