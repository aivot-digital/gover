import {useCallback} from 'react';
import {useFileUploadAttachmentDownload} from '../../../components/file-upload-field/file-upload-attachment-download-context';
import {useAppDispatch} from '../../../hooks/use-app-dispatch';
import {showApiErrorSnackbar, showErrorSnackbar, showWarningSnackbar} from '../../../slices/snackbar-slice';
import {downloadBlobFile} from '../../../utils/download-utils';
import {getPreviewableAttachmentMediaType} from '../utils/process-attachment-preview';

interface AttachmentReference {
    key: string;
    fileName: string;
}

export function useProcessAttachmentActions() {
    const dispatch = useAppDispatch();
    const getAttachment = useFileUploadAttachmentDownload();

    const handleDownloadAttachment = useCallback(
        async (attachment: AttachmentReference): Promise<void> => {
            try {
                downloadBlobFile(attachment.fileName, await getAttachment(attachment.key));
            } catch (error) {
                dispatch(showApiErrorSnackbar(error, 'Die Datei konnte nicht heruntergeladen werden.'));
            }
        },
        [dispatch, getAttachment],
    );

    const handleViewAttachment = useCallback(
        async (attachment: AttachmentReference): Promise<void> => {
            const previewWindow = window.open('', '_blank');
            if (previewWindow == null) {
                dispatch(
                    showErrorSnackbar(
                        'Die Datei konnte nicht geöffnet werden. Bitte erlauben Sie Pop-ups für diese Seite.',
                    ),
                );
                return;
            }

            previewWindow.opener = null;
            previewWindow.document.title = attachment.fileName;
            previewWindow.document.body.textContent = 'Datei wird geladen …';

            try {
                const blob = await getAttachment(attachment.key, false);

                // A blob URL belongs to the application origin. Opening active content such as HTML or SVG
                // there would execute its scripts with the session of the current user, so only inert media
                // types are previewed. All other attachments are downloaded instead.
                const previewMediaType = getPreviewableAttachmentMediaType(blob.type);
                if (previewMediaType == null) {
                    previewWindow.close();
                    dispatch(showWarningSnackbar('Für diesen Dateityp ist keine Vorschau verfügbar. Die Datei wird heruntergeladen.'));
                    downloadBlobFile(attachment.fileName, blob);
                    return;
                }

                const objectUrl = URL.createObjectURL(new Blob([blob], {type: previewMediaType}));
                previewWindow.location.replace(objectUrl);

                window.setTimeout(() => {
                    URL.revokeObjectURL(objectUrl);
                }, 60_000);
            } catch (error) {
                previewWindow.close();
                dispatch(showApiErrorSnackbar(error, 'Die Datei konnte nicht angezeigt werden.'));
            }
        },
        [dispatch, getAttachment],
    );

    return {viewAttachment: handleViewAttachment, downloadAttachment: handleDownloadAttachment};
}
