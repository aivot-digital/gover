import type {AuthoredElementValues, DerivedRuntimeElementData} from '../../../models/element-data';
import type {AnyElement} from '../../../models/elements/any-element';
import {type FileUploadElementItem, isFileUploadElementItem} from '../../../models/elements/form/input/file-upload-element';
import {collectTransientFileUploadItems, isTransientFileUploadItem, mapFileUploadItems} from '../../../utils/element-data-utils';

/**
 * Collects the files that a task view update sends for the authored values.
 *
 * The values are derived first only when they contain files to send, so updates without new files cost no extra
 * request. The files of hidden upload fields are then left out. If the derivation fails, all files are sent, because
 * the backend discards the files of upload fields it does not take but rejects an update that lacks a needed file.
 */
export async function collectTaskViewFileUploads(
    layout: AnyElement,
    values: AuthoredElementValues,
    derive: (values: AuthoredElementValues) => Promise<DerivedRuntimeElementData>,
): Promise<FileUploadElementItem[]> {
    const allFiles = collectTransientFileUploadItems(layout, values);
    if (allFiles.length === 0) {
        return allFiles;
    }

    let derivedData: DerivedRuntimeElementData;
    try {
        derivedData = await derive(values);
    } catch {
        return allFiles;
    }

    return collectTransientFileUploadItems(layout, values, derivedData);
}

/** A file that an update stored, with the upload field that sent it. Copies of a file share its URI, also in other fields. */
export interface StoredTaskViewFileUploadItem {
    path: string;
    sentItem: FileUploadElementItem;
    storedItem: FileUploadElementItem;
}

/**
 * Pairs the transient file items of sent values with the stored items that the backend returned for them.
 *
 * The backend replaces the transient items of an upload field in place, so the items pair by field path and position.
 * Upload fields whose transient items the backend discarded have a different item count and pair no items.
 */
export function collectStoredTaskViewFileUploadItems(
    sentValues: AuthoredElementValues,
    storedValues: AuthoredElementValues,
): StoredTaskViewFileUploadItem[] {
    const storedItemsByPath = collectFileUploadItemsByPath(storedValues);
    const pairs: StoredTaskViewFileUploadItem[] = [];

    for (const [path, sentItems] of collectFileUploadItemsByPath(sentValues)) {
        const storedItems = storedItemsByPath.get(path);
        if (storedItems == null || storedItems.length !== sentItems.length) {
            continue;
        }

        sentItems.forEach((sentItem, index) => {
            const storedItem = storedItems[index];
            if (isTransientFileUploadItem(sentItem) && isFileUploadElementItem(storedItem) && !isTransientFileUploadItem(storedItem)) {
                pairs.push({path, sentItem, storedItem});
            }
        });
    }

    return pairs;
}

/**
 * Replaces transient file items with their stored items, so later updates reference the stored attachments instead of
 * uploading the files again. A copy that no update has sent for its own field yet stays transient.
 */
export function replaceStoredTaskViewFileUploadItems(
    values: AuthoredElementValues,
    storedFiles: StoredTaskViewFileUploadItem[],
): AuthoredElementValues {
    if (storedFiles.length === 0) {
        return values;
    }

    return mapFileUploadItems(values, (items, path) => {
        // Each stored item is used once. Its position can differ, because files can be removed during the update.
        const usedUris = new Set(items.map((item) => (isFileUploadElementItem(item) ? item.uri : null)));
        const available = storedFiles.filter((file) => file.path === path && !usedUris.has(file.storedItem.uri));

        return items.map((item) => {
            const index = available.findIndex(({sentItem}) => (
                isFileUploadElementItem(item) && item.uri === sentItem.uri && item.name === sentItem.name
            ));
            return index < 0 ? item : available.splice(index, 1)[0].storedItem;
        });
    });
}

/**
 * Whether the file items of the upload fields differ, e.g. because an update stored files or removed stored ones.
 */
export function haveTaskViewFileUploadItemsChanged(
    previousValues: AuthoredElementValues,
    values: AuthoredElementValues,
): boolean {
    const collectUris = (fileValues: AuthoredElementValues) => [...collectFileUploadItemsByPath(fileValues).values()]
        .flat()
        .map((item) => (isFileUploadElementItem(item) ? item.uri : null));
    const previousUris = collectUris(previousValues);
    const uris = collectUris(values);

    return previousUris.length !== uris.length || previousUris.some((uri, index) => uri !== uris[index]);
}

function collectFileUploadItemsByPath(values: AuthoredElementValues): Map<string, unknown[]> {
    const itemsByPath = new Map<string, unknown[]>();

    // Used as a walk only, because it passes the path with the rows.
    mapFileUploadItems(values, (items, path) => {
        itemsByPath.set(path, items);
        return items;
    });

    return itemsByPath;
}
