import {type GridColumnDimensions, type GridSortModel} from '@mui/x-data-grid';

/**
 * What a person has set at the table of a file explorer: the rows per page, the order and the widths of columns.
 * These settings belong to the person, not to the storage provider whose content the table shows. They therefore
 * outlive the explorer of a provider, which makes way for a new one whenever another provider is to be shown.
 */
export interface ExplorerTablePreferences {
    pageSize: number;
    sortModel: GridSortModel;
    /** The widths the person dragged columns to, by the field of the column. */
    columnDimensions: Record<string, GridColumnDimensions>;
}

export const DEFAULT_EXPLORER_TABLE_PREFERENCES: ExplorerTablePreferences = {
    pageSize: 12,
    sortModel: [],
    columnDimensions: {},
};

/** Whether nothing was set anew, so that whoever keeps the preferences does not have to take them over. */
export function areSameTablePreferences(a: ExplorerTablePreferences, b: ExplorerTablePreferences): boolean {
    return a.pageSize === b.pageSize && a.sortModel === b.sortModel && a.columnDimensions === b.columnDimensions;
}
