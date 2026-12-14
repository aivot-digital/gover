import {SxProps} from '@mui/material';
import {AlertComponentProps} from '../alert/alert-component-props';
import {editor} from 'monaco-editor';

export interface CodeEditorProps {
    id?: string;
    label?: string;
    ariaLabel?: string;
    ariaLabelledBy?: string;
    ariaDescribedBy?: string;
    value?: string | null;
    onChange: (value: string) => void;
    onBlur?: (value: string) => void;
    disabled?: boolean;
    readOnly?: boolean;
    busy?: boolean;
    required?: boolean;
    error?: boolean;
    wordWrap?: boolean;
    height?: string;
    sx?: SxProps;
    language?: string;
    /** TypeScript declarations of the globals that this editor's script receives, registered while this editor is active. */
    typeHints?: {
        name: string;
        content: string;
    }[];
    alert?: AlertComponentProps;
    onEditorMount?: (editor: editor.IStandaloneCodeEditor) => void;
    toolbarContainer?: HTMLElement | null;
}
