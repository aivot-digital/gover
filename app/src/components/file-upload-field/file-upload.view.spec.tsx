import React from 'react';
import {fireEvent, render, screen, waitFor} from '@testing-library/react';
import {afterEach, describe, expect, it, vi} from 'vitest';
import {ElementType} from '../../data/element-type/element-type';
import {createDerivedRuntimeElementData} from '../../models/element-data';
import type {FileUploadElement, FileUploadElementItem} from '../../models/elements/form/input/file-upload-element';
import type {ProcessInstanceAttachmentEntity} from '../../modules/process/entities/process-instance-attachment-entity';
import {ProcessTaskViewAttachmentProvider} from '../../modules/process/pages/details/process-task-view-attachment-context';
import {generateElementWithDefaultValues} from '../../utils/generate-element-with-default-values';
import {FileUploadAttachmentDownloadProvider} from './file-upload-attachment-download-context';
import {FileUploadView} from './file-upload.view';
import {type RemovableFileUploadAttachments, RemovableFileUploadAttachmentsProvider} from './removable-file-upload-attachments-context';

const dispatch = vi.hoisted(() => vi.fn());

vi.mock('../../hooks/use-app-dispatch', () => ({
    useAppDispatch: () => dispatch,
}));

const earlierDocument = {name: 'antrag.pdf', size: 5, uri: 'process-instance-attachment:earlier'};
const ownUpload = {name: 'nachweis.pdf', size: 3, uri: 'process-instance-attachment:own'};
const newUpload = {name: 'foto.png', size: 2, uri: 'blob:new'};

describe('FileUploadView', () => {
    afterEach(() => {
        AppConfig.maxAttachmentFileSizeInBytes = 0;
        AppConfig.maxUploadTotalSizeInBytes = -1;
        vi.unstubAllGlobals();
        dispatch.mockClear();
    });

    it('rejects files above the upload limit before they are added', () => {
        AppConfig.maxAttachmentFileSizeInBytes = 1.5 * 1024 * 1024;
        vi.stubGlobal('URL', {...URL, createObjectURL: () => 'blob:klein'});
        const setValue = vi.fn();
        const {container} = renderView([], setValue);

        // The file input itself has no accessible name in this setup.
        fireEvent.change(container.querySelector('input[type="file"]')!, {
            target: {
                files: [
                    new File([new Uint8Array(1.5 * 1024 * 1024 + 1)], 'gross.pdf'),
                    new File([new Uint8Array(1.5 * 1024 * 1024)], 'klein.pdf'),
                ],
            },
        });

        expect(setValue).toHaveBeenCalledWith([
            {name: 'klein.pdf', originalFileName: 'klein.pdf', uri: 'blob:klein', size: 1.5 * 1024 * 1024},
        ]);
        expect(dispatch).toHaveBeenCalledWith(expect.objectContaining({
            payload: expect.objectContaining({
                message: 'Die Datei „gross.pdf“ ist zu groß. Jede Datei darf höchstens 1,5 MB groß sein.',
            }),
        }));
    });

    it.each([
        {maxFileSize: 50, maxTotalSize: 500, hint: 'Höchstens 50 MB je Datei, alle Dateien zusammen höchstens 500 MB'},
        {maxFileSize: 50, maxTotalSize: -1, hint: 'Höchstens 50 MB je Datei'},
    ])('shows the upload limits before a file is selected: $hint', ({maxFileSize, maxTotalSize, hint}) => {
        AppConfig.maxAttachmentFileSizeInBytes = maxFileSize * 1024 * 1024;
        AppConfig.maxUploadTotalSizeInBytes = maxTotalSize * 1024 * 1024;

        const {container} = renderView([], vi.fn());

        expect(screen.getByText(hint)).toBeVisible();
        expect(container.querySelector('input[type="file"]')).toHaveAccessibleDescription(expect.stringContaining(hint));
    });

    it('shows no upload limits if there are none', () => {
        renderView([], vi.fn());

        expect(screen.queryByText(/Höchstens/)).not.toBeInTheDocument();
    });

    it('offers download and removal for the stored uploads of the task and protects other documents', () => {
        const setValue = vi.fn();
        renderView([earlierDocument, ownUpload, newUpload], setValue, new Set(['own']));

        expect(screen.getByRole('button', {name: 'antrag.pdf herunterladen'})).toBeEnabled();
        expect(screen.queryByRole('button', {name: 'antrag.pdf entfernen'})).not.toBeInTheDocument();
        expect(screen.getByRole('button', {name: 'nachweis.pdf herunterladen'})).toBeEnabled();
        expect(screen.getByRole('button', {name: 'nachweis.pdf herunterladen'})).not.toHaveClass('MuiIconButton-colorError');
        expect(screen.getByRole('button', {name: 'nachweis.pdf entfernen'})).toHaveClass('MuiIconButton-colorError');
        expect(screen.queryByRole('button', {name: 'foto.png herunterladen'})).not.toBeInTheDocument();
        expect(screen.getByRole('button', {name: 'foto.png entfernen'})).toBeEnabled();

        fireEvent.click(screen.getByRole('button', {name: 'nachweis.pdf entfernen'}));

        expect(setValue).toHaveBeenCalledWith([earlierDocument, newUpload]);
    });

    it('takes a missing size from the stored attachment and shows none if it is unknown', () => {
        const attachments = [{key: 'first', sizeInBytes: 2048}] as ProcessInstanceAttachmentEntity[];
        renderView([
            {name: 'Anlage-1.pdf', size: null, uri: 'process-instance-attachment:first'},
            {name: 'Anlage-2.pdf', size: null, uri: 'process-instance-attachment:second'},
        ], vi.fn(), undefined, undefined, {}, attachments);

        expect(screen.getByText('Anlage-1.pdf')).toBeVisible();
        expect(screen.getByText('2 KB')).toBeVisible();
        expect(screen.getByText('Anlage-2.pdf')).toBeVisible();
        expect(screen.queryByText(/Bytes/)).not.toBeInTheDocument();
    });

    it('lets unlocked fields remove every stored upload if the surrounding view keeps earlier versions', () => {
        const setValue = vi.fn();
        const {unmount} = renderView([earlierDocument], setValue, 'all');

        fireEvent.click(screen.getByRole('button', {name: 'antrag.pdf entfernen'}));
        expect(setValue).toHaveBeenCalledWith(null);
        unmount();

        renderView([earlierDocument], setValue, 'all', undefined, {disabled: true});
        expect(screen.getByRole('button', {name: 'antrag.pdf herunterladen'})).toBeEnabled();
        expect(screen.queryByRole('button', {name: 'antrag.pdf entfernen'})).not.toBeInTheDocument();
    });

    it('associates each repeated file input with its own label and hint', () => {
        const first = renderView([], vi.fn(), undefined, undefined, {id: 'proof', hint: 'Erster Nachweis'});
        const second = renderView([], vi.fn(), undefined, undefined, {id: 'proof', hint: 'Zweiter Nachweis'});
        const input = second.container.querySelector('input[type="file"]')!;
        expect(input.id).not.toBe(first.container.querySelector('input[type="file"]')!.id);
        expect(second.container.querySelector('label')!.control).toBe(input);
        expect(input).toHaveAccessibleName(/Nachweise/);
        expect(input).toHaveAccessibleDescription(/Zweiter Nachweis/);
    });

    it.each([false, true])('keeps downloads accessible at the file limit (multiple: %s)', async (isMultifile) => {
        const download = vi.fn().mockResolvedValue(new Blob(['content']));
        const files = isMultifile ? [earlierDocument, ownUpload] : [earlierDocument];
        renderView(files, vi.fn(), 'all', download, {disabled: true, isMultifile, maxFiles: files.length});

        const button = screen.getByRole('button', {name: 'antrag.pdf herunterladen'});
        expect(button).toBeEnabled();
        expect(button.closest('[aria-disabled="true"]')).toBeNull();
        expect(screen.getByRole('group', {name: /Nachweise/})).toContainElement(button);
        expect(screen.queryByRole('button', {name: /entfernen/})).not.toBeInTheDocument();
        fireEvent.click(button);
        await waitFor(() => expect(download).toHaveBeenCalledWith('earlier'));
    });

    it('protects stored uploads outside of task views', () => {
        renderView([ownUpload], vi.fn());

        expect(screen.getByRole('button', {name: 'nachweis.pdf herunterladen'})).toBeEnabled();
        expect(screen.queryByRole('button', {name: 'nachweis.pdf entfernen'})).not.toBeInTheDocument();
    });

    it('downloads stored uploads through the download that the surrounding view provides', async () => {
        const downloadAttachment = vi.fn().mockResolvedValue(new Blob(['content']));

        renderView([ownUpload], vi.fn(), undefined, downloadAttachment);
        fireEvent.click(screen.getByRole('button', {name: 'nachweis.pdf herunterladen'}));

        await waitFor(() => expect(downloadAttachment).toHaveBeenCalledWith('own'));
    });
});

function renderView(
    value: FileUploadElementItem[],
    setValue: (value: FileUploadElementItem[] | null) => void,
    removableAttachmentKeys?: RemovableFileUploadAttachments,
    downloadAttachment?: (attachmentKey: string) => Promise<Blob>,
    elementProps: Partial<FileUploadElement> = {},
    attachments?: ProcessInstanceAttachmentEntity[],
) {
    const element: FileUploadElement = {
        ...generateElementWithDefaultValues(ElementType.FileUpload) as FileUploadElement,
        label: 'Nachweise',
        isMultifile: true,
        ...elementProps,
    };
    const uploadView = (
        <FileUploadView
            element={element}
            isBusy={false}
            isDeriving={false}
            value={value}
            setValue={setValue}
            onBlur={vi.fn()}
            authoredElementValues={{}}
            onAuthoredElementValuesChange={vi.fn()}
            derivedData={createDerivedRuntimeElementData()}
            onDerive={vi.fn()}
            onEvent={vi.fn()}
            onResetErrors={vi.fn()}
            suppressErrors={false}
            derivationTriggerIdQueue={[]}
        />
    );
    const view = downloadAttachment == null
        ? uploadView
        : <FileUploadAttachmentDownloadProvider value={downloadAttachment}>{uploadView}</FileUploadAttachmentDownloadProvider>;

    const viewWithRemovableKeys = removableAttachmentKeys == null
        ? view
        : <RemovableFileUploadAttachmentsProvider value={removableAttachmentKeys}>{view}</RemovableFileUploadAttachmentsProvider>;

    return render(attachments == null
        ? viewWithRemovableKeys
        : (
            <ProcessTaskViewAttachmentProvider
                value={{
                    attachments,
                    attachmentSets: [],
                    isLoadingAttachments: false,
                    viewAttachment: vi.fn(),
                    downloadAttachment: vi.fn(),
                }}
            >
                {viewWithRemovableKeys}
            </ProcessTaskViewAttachmentProvider>
        ));
}
