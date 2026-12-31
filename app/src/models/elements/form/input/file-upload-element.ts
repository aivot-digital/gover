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

export function isFileUploadElementItem(obj: any): obj is FileUploadElementItem {
    return obj != null && obj.name != null && obj.uri != null && obj.size != null;
}
