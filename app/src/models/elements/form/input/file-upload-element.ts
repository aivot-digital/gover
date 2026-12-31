import {BaseInputElement} from '../base-input-element';
import {ElementType} from '../../../../data/element-type/element-type';

export interface FileUploadElement extends BaseInputElement<ElementType.FileUpload> {
    extensions: string[] | null | undefined;
    isMultifile: boolean | null | undefined;
    maxFiles: number | null | undefined;
    minFiles: number | null | undefined;
    submittedFileName: string | null | undefined;
}

export interface FileUploadElementItem {
    name: string;
    originalFileName?: string | null;
    uri: string;
    /** Missing if a mapping or script references a stored attachment without its size. */
    size: number | null;
}

/** Adds a selected file to a request. The server expects its original name, because a field can store it under another one. */
export function appendSelectedFile(formData: FormData, file: FileUploadElementItem, content: Blob): void {
    formData.append('files', content, file.originalFileName?.trim() ? file.originalFileName : file.name);
    formData.append('fileUris', file.uri);
}

export function isFileUploadElementItem(obj: any): obj is FileUploadElementItem {
    return obj != null && obj.name != null && obj.uri != null && obj.size != null;
}
