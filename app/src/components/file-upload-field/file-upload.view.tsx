import React, {useMemo, useRef, useState} from 'react';
import {FileUploadElement, FileUploadElementItem} from '../../models/elements/form/input/file-upload-element';
import {useAppDispatch} from '../../hooks/use-app-dispatch';
import {showApiErrorSnackbar, showErrorSnackbar} from '../../slices/snackbar-slice';
import {humanizeFileSize} from '../../utils/humanization-utils';
import {formatMegabytes} from '../../utils/bytes-megabytes-conversion';
import {BaseViewProps} from '../../views/base-view';
import {useOptionalProcessTaskViewAttachmentContext} from '../../modules/process/pages/details/process-task-view-attachment-context';
import {hasDerivableAspects} from '../../utils/has-derivable-aspects';
import Delete from '@aivot/mui-material-symbols-400-n25-outlined/Delete';
import Download from '@aivot/mui-material-symbols-400-n25-outlined/Download';
import {FileUploadFieldLayout, type FileUploadListItemAction} from './file-upload-field-layout';
import {useFileUploadAttachmentDownload} from './file-upload-attachment-download-context';
import {useRemovableFileUploadAttachments} from './removable-file-upload-attachments-context';

const PROCESS_INSTANCE_ATTACHMENT_URI_PREFIX = 'process-instance-attachment:';

export function FileUploadView(props: BaseViewProps<FileUploadElement, FileUploadElementItem[]>) {
    const {
        element,
        setValue,
        value,
        errors,
        isBusy: isGloballyDisabled,
        isDeriving,
    } = props;

    const {
        disabled,
        extensions,
    } = element;

    const isDisabled = useMemo(() => {
        return disabled || isGloballyDisabled;
    }, [disabled, isGloballyDisabled]);

    const isBusy = useMemo(() => {
        return isDeriving && hasDerivableAspects(element);
    }, [isDeriving, element]);

    const dispatch = useAppDispatch();
    const removableAttachmentKeys = useRemovableFileUploadAttachments();
    const downloadAttachment = useFileUploadAttachmentDownload();
    const attachmentContext = useOptionalProcessTaskViewAttachmentContext();
    const inputRef = useRef<HTMLInputElement | null>(null);
    const [isFocused, setIsFocused] = useState(false);
    const [isDraggedOver, setIsDraggedOver] = useState(false);

    const handleChange = (event: React.ChangeEvent<HTMLInputElement>) => {
        if (event.target.files != null && event.target.files.length > 0) {
            handleAdd(event.target.files);
        }

        if (inputRef.current != null) {
            inputRef.current.files = null;
            inputRef.current.value = '';
        }
    };

    const isRemovable = (file: FileUploadElementItem): boolean => {
        if (!isProcessInstanceAttachment(file)) {
            return true;
        }

        if (removableAttachmentKeys === 'all') {
            return !isDisabled;
        }

        const attachmentKey = resolveProcessInstanceAttachmentKey(file);
        return attachmentKey != null && removableAttachmentKeys.has(attachmentKey);
    };

    const handleRemove = (file: FileUploadElementItem) => {
        // Other persisted process attachments are backend-owned; removing them here would only corrupt the form value.
        if (!isRemovable(file)) {
            return;
        }

        if (value != null) {
            const index = value.indexOf(file);
            if (index >= 0) {
                const updatedFiles = [...value];
                updatedFiles.splice(index, 1);
                setValue(updatedFiles.length > 0 ? updatedFiles : null);
                if (file.uri.startsWith('blob:')) {
                    URL.revokeObjectURL(file.uri);
                }
            }
        }
    };

    const handleDownload = async (file: FileUploadElementItem) => {
        const attachmentKey = resolveProcessInstanceAttachmentKey(file);
        if (attachmentKey == null) {
            return;
        }

        try {
            const blob = await downloadAttachment(attachmentKey);
            const objectUrl = URL.createObjectURL(blob);

            const link = document.createElement('a');
            link.href = objectUrl;
            link.download = file.name;
            link.style.display = 'none';

            document.body.appendChild(link);
            link.click();
            link.remove();

            URL.revokeObjectURL(objectUrl);
        } catch (error) {
            dispatch(showApiErrorSnackbar(error, 'Die Anlage konnte nicht heruntergeladen werden.'));
        }
    };

    const handleDrop: React.DragEventHandler<HTMLDivElement> = (event) => {
        if (!isDisabled) {
            handleAdd(event.dataTransfer.files);
        }
        setIsDraggedOver(false);
    };

    const handleAdd = (originalFileList: FileList) => {
        const cleanedFiles: File[] = [];
        const maxFileSize = AppConfig.maxAttachmentFileSizeInBytes;
        for (let i = 0; i < originalFileList.length; i++) {
            const file = originalFileList[i];

            // Rejecting the file here spares sending it with the whole submission only for the backend to reject it.
            if (maxFileSize > 0 && file.size > maxFileSize) {
                dispatch(showErrorSnackbar(`Die Datei „${file.name}“ ist zu groß. Jede Datei darf höchstens ${formatMegabytes(maxFileSize)} groß sein.`));
                continue;
            }

            if (extensions == null || extensions.length === 0) {
                cleanedFiles.push(file);
            } else {
                const fileExtension = file.name.split('.').pop();

                if (fileExtension == null || extensions.every(ext => ext.toLowerCase() !== fileExtension.toLowerCase())) {
                    dispatch(showErrorSnackbar('Die Datei „' + file.name + '“ hat eine nicht erlaubte Dateiendung.'));
                } else {
                    cleanedFiles.push(file);
                }
            }
        }

        const maxFiles = element.isMultifile ? (element.maxFiles != null && element.maxFiles > 0 ? element.maxFiles : null) : 1;

        const fileUploadItems: FileUploadElementItem[] = [
            ...(value ?? []),
        ];
        let addedItems = 0;
        for (let i = 0; (i < cleanedFiles.length && (maxFiles == null || fileUploadItems.length < maxFiles)); i++) {
            const file = cleanedFiles[i];
            fileUploadItems.push({
                name: file.name,
                originalFileName: file.name,
                uri: URL.createObjectURL(file),
                size: file.size,
            });
            addedItems++;
        }

        if (addedItems < cleanedFiles.length) {
            dispatch(showErrorSnackbar('Einige Dateien konnten nicht hinzugefügt werden, da die maximale Anzahl an Dateien erreicht ist.'));
        }

        setValue(fileUploadItems.length > 0 ? fileUploadItems : null);
    };

    const fileMaximumReached = (
        element.isMultifile &&
        element.maxFiles != null &&
        element.maxFiles > 0 &&
        (value ?? []).length >= element.maxFiles
    ) || (
        !element.isMultifile &&
        (value ?? []).length >= 1
    );

    return (
        <FileUploadFieldLayout
            label={element.label ?? ''}
            required={element.required ?? undefined}
            disabled={isDisabled}
            busy={isBusy}
            error={errors != null && errors.length > 0 ? errors.join(', ') : undefined}
            hint={element.hint}
            fileCount={(value ?? []).length}
            minFiles={element.minFiles}
            maxFiles={element.maxFiles}
            items={(value ?? []).map(file => {
                const isPersistedAttachment = isProcessInstanceAttachment(file);
                // Mappings and scripts can reference stored attachments without their size.
                const size = file.size ?? attachmentContext?.attachments
                    .find((attachment) => attachment.key === resolveProcessInstanceAttachmentKey(file))?.sizeInBytes;
                const actions: FileUploadListItemAction[] = [];
                if (isPersistedAttachment) {
                    actions.push({
                        label: `${file.name} herunterladen`,
                        icon: <Download fontSize="small" />,
                        onAction: () => void handleDownload(file),
                    });
                }
                if (isRemovable(file)) {
                    actions.push({
                        label: `${file.name} entfernen`,
                        icon: <Delete fontSize="small" />,
                        color: 'error',
                        disabled: isDisabled || isBusy,
                        onAction: () => handleRemove(file),
                    });
                }

                return {
                    key: file.uri,
                    name: file.name,
                    size: size != null ? humanizeFileSize(size) : undefined,
                    detail: isPersistedAttachment && file.originalFileName != null
                        ? `Hochgeladen als ${file.originalFileName}`
                        : undefined,
                    actions,
                };
            })}
            showInput={!fileMaximumReached}
            inputAreaProps={{
                inputRef,
                multiple: element.isMultifile ?? undefined,
                extensions: element.extensions,
                sizeLimitHint: getSizeLimitHint(),
                disabled: isDisabled || isBusy,
                error: errors != null && errors.length > 0,
                focused: isFocused,
                draggedOver: isDraggedOver,
                onChange: handleChange,
                onFocus: () => setIsFocused(true),
                onBlur: () => setIsFocused(false),
                onDragOver: (event) => {
                    event.preventDefault();
                    if (!isBusy && !isDisabled) {
                        setIsDraggedOver(true);
                    }
                },
                onDragLeave: (event) => {
                    event.preventDefault();
                    setIsDraggedOver(false);
                },
                onDrop: (event) => {
                    event.preventDefault();
                    if (!isBusy && !isDisabled) {
                        handleDrop(event);
                    }
                },
            }}
        />
    );
}

function getSizeLimitHint(): string | undefined {
    const maxFileSize = AppConfig.maxAttachmentFileSizeInBytes;
    const maxTotalSize = AppConfig.maxUploadTotalSizeInBytes;
    // The limit per file already includes the total limit, so without it there is no limit at all.
    if (maxFileSize <= 0) {
        return undefined;
    }

    const fileLimit = `Höchstens ${formatMegabytes(maxFileSize)} je Datei`;
    return maxTotalSize > 0
        ? `${fileLimit}, alle Dateien zusammen höchstens ${formatMegabytes(maxTotalSize)}`
        : fileLimit;
}

function isProcessInstanceAttachment(file: FileUploadElementItem): boolean {
    return file.uri.startsWith(PROCESS_INSTANCE_ATTACHMENT_URI_PREFIX);
}

function resolveProcessInstanceAttachmentKey(file: FileUploadElementItem): string | null {
    if (!file.uri.startsWith(PROCESS_INSTANCE_ATTACHMENT_URI_PREFIX)) {
        return null;
    }

    const attachmentKey = file.uri.slice(PROCESS_INSTANCE_ATTACHMENT_URI_PREFIX.length).trim();
    return attachmentKey.length === 0 ? null : attachmentKey;
}
