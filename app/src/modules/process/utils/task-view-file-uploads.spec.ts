import {describe, expect, it, vi} from 'vitest';
import {ElementType} from '../../../data/element-type/element-type';
import {createDerivedRuntimeElementData, literalAuthoredValue} from '../../../models/element-data';
import type {AnyElement} from '../../../models/elements/any-element';
import {
    collectStoredTaskViewFileUploadItems,
    collectTaskViewFileUploads,
    haveTaskViewFileUploadItemsChanged,
    replaceStoredTaskViewFileUploadItems,
} from './task-view-file-uploads';

describe('collectTaskViewFileUploads', () => {
    const layout = {
        id: 'root',
        type: ElementType.GroupLayout,
        children: [
            {id: 'visibleUpload', type: ElementType.FileUpload},
            {id: 'hiddenUpload', type: ElementType.FileUpload},
        ],
    } as AnyElement;
    const visibleFile = {name: 'visible.pdf', size: 1, uri: 'blob:visible'};
    const hiddenFile = {name: 'hidden.pdf', size: 2, uri: 'blob:hidden'};
    const values = {
        visibleUpload: literalAuthoredValue([visibleFile]),
        hiddenUpload: literalAuthoredValue([hiddenFile]),
    };

    it('should not derive values without files to send', async () => {
        const derive = vi.fn();

        const files = await collectTaskViewFileUploads(layout, {
            visibleUpload: literalAuthoredValue([{name: 'stored.pdf', size: 3, uri: 'process-instance-attachment:stored'}]),
        }, derive);

        expect(files).toEqual([]);
        expect(derive).not.toHaveBeenCalled();
    });

    it('should derive the sent values and leave out the files of hidden upload fields', async () => {
        const derive = vi.fn().mockResolvedValue(createDerivedRuntimeElementData({
            elementStates: {
                visibleUpload: {visible: true},
                hiddenUpload: {visible: false},
            },
        }));

        const files = await collectTaskViewFileUploads(layout, values, derive);

        expect(derive).toHaveBeenCalledWith(values);
        expect(files).toEqual([visibleFile]);
    });

    it('should leave out a discarded replacement in an upload field that the server locked', async () => {
        const derive = vi.fn().mockResolvedValue(createDerivedRuntimeElementData({
            effectiveValues: {
                visibleUpload: [visibleFile],
                hiddenUpload: [{name: 'original.pdf', size: 3, uri: 'process-instance-attachment:original'}],
            },
            elementStates: {
                visibleUpload: {visible: true, disabled: false},
                hiddenUpload: {visible: true, disabled: true},
            },
        }));

        expect(await collectTaskViewFileUploads(layout, values, derive)).toEqual([visibleFile]);
    });

    it('should send the files of upload fields that only the dynamic structure of the derived data contains', async () => {
        const dynamicLayout = {id: 'root', type: ElementType.GroupLayout, children: [{id: 'placeholder', type: ElementType.FileUpload}]} as AnyElement;
        const dynamicValues = {proof: literalAuthoredValue([visibleFile]), subject: literalAuthoredValue('Betreff')};
        const derive = vi.fn().mockResolvedValue(createDerivedRuntimeElementData({
            elementStates: {root: {override: {...dynamicLayout, children: [{id: 'proof', type: ElementType.FileUpload}]} as AnyElement}},
        }));

        expect(await collectTaskViewFileUploads(dynamicLayout, dynamicValues, derive)).toEqual([visibleFile]);
        derive.mockRejectedValue(new Error('network'));
        expect(await collectTaskViewFileUploads(dynamicLayout, dynamicValues, derive)).toEqual([visibleFile]);
    });

    it('should send all files when the derivation fails', async () => {
        const derive = vi.fn().mockRejectedValue(new Error('network'));

        const files = await collectTaskViewFileUploads(layout, values, derive);

        expect(files).toEqual([visibleFile, hiddenFile]);
    });
});

describe('stored task view file upload items', () => {
    const keptFile = {name: 'kept.pdf', size: 1, uri: 'process-instance-attachment:kept'};
    const firstRowFile = {name: 'first.pdf', size: 2, uri: 'blob:first'};
    const secondRowFile = {name: 'second.pdf', size: 3, uri: 'blob:second'};
    const storedFirstRowFile = {name: 'first.pdf', size: 2, uri: 'process-instance-attachment:first'};
    const storedSecondRowFile = {name: 'second.pdf', size: 3, uri: 'process-instance-attachment:second'};
    const sentValues = {
        upload: literalAuthoredValue([keptFile]),
        rows: literalAuthoredValue([
            {id: 'row-1', values: {rowUpload: literalAuthoredValue([firstRowFile])}},
            {id: 'row-2', values: {rowUpload: literalAuthoredValue([secondRowFile])}},
        ]),
    };

    it('should pair the transient items of each row with the stored items at the same position', () => {
        const storedItems = collectStoredTaskViewFileUploadItems(sentValues, {
            upload: literalAuthoredValue([keptFile]),
            rows: literalAuthoredValue([
                {id: 'row-1', values: {rowUpload: literalAuthoredValue([storedFirstRowFile])}},
                {id: 'row-2', values: {rowUpload: literalAuthoredValue([storedSecondRowFile])}},
            ]),
        });

        expect(storedItems).toEqual([
            {path: 'rows/row-1/rowUpload', sentItem: firstRowFile, storedItem: storedFirstRowFile},
            {path: 'rows/row-2/rowUpload', sentItem: secondRowFile, storedItem: storedSecondRowFile},
        ]);
    });

    it('should pair no items of an upload field whose transient items the backend discarded', () => {
        const storedItems = collectStoredTaskViewFileUploadItems(sentValues, {
            upload: literalAuthoredValue([keptFile]),
            rows: literalAuthoredValue([
                {id: 'row-1', values: {}},
                {id: 'row-2', values: {rowUpload: literalAuthoredValue([storedSecondRowFile])}},
            ]),
        });

        expect(storedItems).toEqual([{path: 'rows/row-2/rowUpload', sentItem: secondRowFile, storedItem: storedSecondRowFile}]);
    });

    it('should pair the items of a row by its ID if the backend left out the row before it', () => {
        const storedItems = collectStoredTaskViewFileUploadItems(sentValues, {
            rows: literalAuthoredValue([{id: 'row-2', values: {rowUpload: literalAuthoredValue([storedSecondRowFile])}}]),
        });

        expect(storedItems).toEqual([{path: 'rows/row-2/rowUpload', sentItem: secondRowFile, storedItem: storedSecondRowFile}]);
    });

    describe('with copies of a file, which share its URI', () => {
        const original = {name: 'Original.pdf', size: 1, uri: 'blob:shared'};
        const copy = {name: 'Kopie.pdf', size: 1, uri: 'blob:shared'};
        const storedOriginal = {name: 'Original.pdf', size: 1, uri: 'process-instance-attachment:original'};
        const storedCopy = {name: 'Kopie.pdf', size: 1, uri: 'process-instance-attachment:copy'};
        const rowWith = (id: string, file: unknown) => ({id, values: {rowUpload: literalAuthoredValue([file])}});

        it.each([
            ['another field', [original], [rowWith('row-1', copy)], [storedOriginal], [rowWith('row-1', storedCopy)]],
            ['another field under the same name', [original], [rowWith('row-1', original)], [storedOriginal], [rowWith('row-1', storedCopy)]],
            ['the same field', [original, copy], [], [storedOriginal, storedCopy], []],
            ['the same field under the same name', [original, original], [], [storedOriginal, storedCopy], []],
            ['rows that share an ID', [], [rowWith('row-1', original), rowWith('row-1', original)], [], [rowWith('row-1', storedOriginal), rowWith('row-1', storedCopy)]],
        ])('should keep the stored items apart in %s', (_, upload, rows, storedUpload, storedRows) => {
            const sent = {upload: literalAuthoredValue(upload), rows: literalAuthoredValue(rows)};
            const stored = {upload: literalAuthoredValue(storedUpload), rows: literalAuthoredValue(storedRows)};

            expect(replaceStoredTaskViewFileUploadItems(sent, collectStoredTaskViewFileUploadItems(sent, stored))).toEqual(stored);
        });

        it('should follow the items if files and rows were removed or moved during the save', () => {
            const storedItems = collectStoredTaskViewFileUploadItems({
                upload: literalAuthoredValue([original, copy]),
                rows: literalAuthoredValue([rowWith('row-1', original), rowWith('row-2', copy)]),
            }, {
                upload: literalAuthoredValue([storedOriginal, storedCopy]),
                rows: literalAuthoredValue([rowWith('row-1', storedFirstRowFile), rowWith('row-2', storedSecondRowFile)]),
            });

            expect(replaceStoredTaskViewFileUploadItems({
                upload: literalAuthoredValue([copy]),
                rows: literalAuthoredValue([rowWith('row-2', copy), rowWith('row-1', original)]),
            }, storedItems)).toEqual({
                upload: literalAuthoredValue([storedCopy]),
                rows: literalAuthoredValue([rowWith('row-2', storedSecondRowFile), rowWith('row-1', storedFirstRowFile)]),
            });
        });

        it('should keep a copy transient that was not part of the save', () => {
            const storedItems = collectStoredTaskViewFileUploadItems(
                {upload: literalAuthoredValue([original])},
                {upload: literalAuthoredValue([storedOriginal])},
            );

            expect(replaceStoredTaskViewFileUploadItems({
                upload: literalAuthoredValue([storedOriginal, original]),
                rows: literalAuthoredValue([rowWith('row-1', copy)]),
            }, storedItems)).toEqual({
                upload: literalAuthoredValue([storedOriginal, original]),
                rows: literalAuthoredValue([rowWith('row-1', copy)]),
            });
        });
    });

    it('should replace only the transient items of a stored row and keep rows changed during the save', () => {
        const values = replaceStoredTaskViewFileUploadItems({
            upload: literalAuthoredValue([keptFile]),
            rows: literalAuthoredValue([
                {id: 'row-2', values: {rowUpload: literalAuthoredValue([secondRowFile])}},
                {id: 'row-3', values: {rowUpload: literalAuthoredValue([firstRowFile])}},
            ]),
        }, [{path: 'rows/row-2/rowUpload', sentItem: secondRowFile, storedItem: storedSecondRowFile}]);

        expect(values).toEqual({
            upload: literalAuthoredValue([keptFile]),
            rows: literalAuthoredValue([
                {id: 'row-2', values: {rowUpload: literalAuthoredValue([storedSecondRowFile])}},
                {id: 'row-3', values: {rowUpload: literalAuthoredValue([firstRowFile])}},
            ]),
        });
    });

    it('should leave other lists as they are', () => {
        const values = {
            options: literalAuthoredValue(['a', 'b']),
            table: literalAuthoredValue([{column: 'Wert'}, {}]),
        };

        expect(replaceStoredTaskViewFileUploadItems(values, [
            {path: 'table', sentItem: firstRowFile, storedItem: storedFirstRowFile},
        ])).toEqual(values);
    });

    it('should detect stored, removed and reordered file items but ignore other values', () => {
        const values = {
            upload: literalAuthoredValue([keptFile, storedFirstRowFile]),
            subject: literalAuthoredValue('Betreff'),
        };

        expect(haveTaskViewFileUploadItemsChanged(values, {...values, subject: literalAuthoredValue('Neu')})).toBe(false);
        expect(haveTaskViewFileUploadItemsChanged(values, {...values, upload: literalAuthoredValue([keptFile])})).toBe(true);
        expect(haveTaskViewFileUploadItemsChanged(values, {
            ...values,
            upload: literalAuthoredValue([storedFirstRowFile, keptFile]),
        })).toBe(true);
        expect(haveTaskViewFileUploadItemsChanged({
            upload: literalAuthoredValue([keptFile, firstRowFile]),
        }, values)).toBe(true);
    });
});
