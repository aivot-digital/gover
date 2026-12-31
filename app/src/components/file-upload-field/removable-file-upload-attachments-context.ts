import {createContext, useContext} from 'react';

// 'all' lets unlocked upload fields remove every stored attachment, because the surrounding view keeps earlier versions.
export type RemovableFileUploadAttachments = ReadonlySet<string> | 'all';

// Upload fields protect stored attachments. A task view names those that its fields may remove, e.g. its own uploads.
const RemovableFileUploadAttachmentsContext = createContext<RemovableFileUploadAttachments>(new Set());

export const RemovableFileUploadAttachmentsProvider = RemovableFileUploadAttachmentsContext.Provider;

export function useRemovableFileUploadAttachments(): RemovableFileUploadAttachments {
    return useContext(RemovableFileUploadAttachmentsContext);
}
