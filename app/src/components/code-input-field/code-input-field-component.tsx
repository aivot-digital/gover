import {Dialog, DialogContent, IconButton, Stack, type SxProps, type Theme, Tooltip} from '@mui/material';
import {useState} from 'react';
import OpenInFull from '@aivot/mui-material-symbols-400-n25-outlined/OpenInFull';
import {CodeEditor} from '../code-editor/code-editor';
import {type CodeEditorProps} from '../code-editor/code-editor-props';
import {type EndAction} from '../text-field/text-field-component-props';
import {isStringNullOrEmpty} from '../../utils/string-utils';
import {DialogTitleWithClose} from '../dialog-title-with-close/dialog-title-with-close';
import {FormField, type FormFieldLayoutProps} from '../form-field';
import {useNormalizedReactId} from '../../hooks/use-normalized-react-id';

const DEFAULT_EDITOR_HEIGHT = '240px';

export interface CodeInputFieldComponentProps extends FormFieldLayoutProps {
    label: string;
    value: string | null | undefined;
    onChange: (value: string | null) => void;
    onBlur?: (value: string | null) => void;
    hint?: string | null | undefined;
    error?: string | null | undefined;
    required?: boolean | null | undefined;
    disabled?: boolean | null | undefined;
    readOnly?: boolean | null | undefined;
    busy?: boolean | null | undefined;
    wordWrap?: boolean | null | undefined;
    preserveWhitespace?: boolean;
    language?: string | null | undefined;
    height?: string | null | undefined;
    controlSx?: SxProps<Theme> | null | undefined;
    editorAction?: EndAction;
    onEditorMount?: CodeEditorProps['onEditorMount'];
    typeHints?: CodeEditorProps['typeHints'];
}

export function CodeInputFieldComponent(props: CodeInputFieldComponentProps) {
    const {
        label,
        value,
        onChange,
        onBlur,
        hint,
        error,
        required,
        disabled,
        readOnly,
        busy,
        wordWrap,
        preserveWhitespace = false,
        language,
        height,
        controlSx,
        editorAction,
        typeHints,
    } = props;

    const generatedId = useNormalizedReactId();
    const controlId = props.id ?? `code-input-${generatedId}`;
    const dialogId = `${controlId}-dialog`;
    const dialogTitleId = `${dialogId}-title`;
    const isReadOnly = Boolean(disabled) || Boolean(readOnly) || Boolean(busy);
    const expandActionLabel = isReadOnly ? 'In großer Ansicht öffnen' : 'In großem Editor öffnen';
    const hasError = error != null && error.length > 0;
    const [isDialogOpen, setIsDialogOpen] = useState(false);

    const actionButton = editorAction != null ? (
        <Tooltip title={editorAction.tooltip} arrow>
            <span>
                <IconButton
                    size="small"
                    aria-label={editorAction.ariaLabel ?? editorAction.tooltip}
                    color={editorAction.color}
                    disabled={isReadOnly || editorAction.disabled}
                    onClick={editorAction.onClick}
                >
                    {editorAction.icon}
                </IconButton>
            </span>
        </Tooltip>
    ) : undefined;

    const handleChange = (nextValue: string) => {
        onChange(normalizeCodeInputValue(nextValue, preserveWhitespace));
    };

    const handleBlur = onBlur != null ? (nextValue: string) => {
        onBlur(normalizeCodeInputValue(nextValue, preserveWhitespace));
    } : undefined;

    const renderEditor = (
        editorHeight: string | null | undefined,
        id: string,
        ariaLabel: string,
        ariaLabelledBy?: string,
        ariaDescribedBy?: string,
    ) => (
        <CodeEditor
            id={id}
            ariaLabel={ariaLabel}
            ariaLabelledBy={ariaLabelledBy}
            ariaDescribedBy={ariaDescribedBy}
            value={value}
            onChange={handleChange}
            onBlur={handleBlur}
            disabled={disabled ?? false}
            readOnly={isReadOnly}
            busy={busy ?? false}
            required={required ?? false}
            wordWrap={wordWrap ?? undefined}
            error={hasError}
            language={language ?? undefined}
            height={editorHeight ?? DEFAULT_EDITOR_HEIGHT}
            actions={[]}
            onEditorMount={props.onEditorMount}
            sx={controlSx ?? undefined}
            typeHints={typeHints}
        />
    );

    return (
        <FormField
            id={controlId}
            label={label}
            hint={hint}
            error={error}
            required={Boolean(required)}
            disabled={Boolean(disabled)}
            readOnly={Boolean(readOnly)}
            busy={Boolean(busy)}
            ariaLabel={props.ariaLabel}
            ariaDescribedBy={props.ariaDescribedBy}
            margin={props.margin}
            showOptionalIndicator={props.showOptionalIndicator}
            sx={props.sx}
            externalAction={props.externalAction}
            labelAction={(field) => {
                const suppliedLabelAction = typeof props.labelAction === 'function'
                    ? props.labelAction(field)
                    : props.labelAction;

                return (
                    <Stack direction="row" spacing={0.5} sx={{alignItems: 'center'}}>
                        {suppliedLabelAction}
                        {!isDialogOpen && actionButton}
                        <Tooltip title={expandActionLabel} arrow>
                            <span>
                                <IconButton
                                    size="small"
                                    aria-label={`${label}: ${expandActionLabel}`}
                                    aria-haspopup="dialog"
                                    aria-controls={isDialogOpen ? dialogId : undefined}
                                    aria-expanded={isDialogOpen}
                                    disabled={field.busy}
                                    onClick={() => setIsDialogOpen(true)}
                                >
                                    <OpenInFull fontSize="small"/>
                                </IconButton>
                            </span>
                        </Tooltip>
                    </Stack>
                );
            }}
        >
            {(field) => (
                <>
                    {!isDialogOpen && renderEditor(
                        height,
                        field.controlId,
                        label,
                        field.labelId,
                        field.ariaProps['aria-describedby'],
                    )}

                    {isDialogOpen && (
                        <Dialog
                            open
                            onClose={() => setIsDialogOpen(false)}
                            fullWidth
                            maxWidth="xl"
                            slotProps={{paper: {id: dialogId, 'aria-labelledby': dialogTitleId}}}
                        >
                            <DialogTitleWithClose
                                onClose={() => setIsDialogOpen(false)}
                                endAdornment={actionButton}
                            >
                                <span id={dialogTitleId}>{label}</span>
                            </DialogTitleWithClose>

                            <DialogContent>
                                {renderEditor(
                                    'calc(100vh - 220px)',
                                    `${controlId}-dialog-editor`,
                                    `${label} im großen Editor`,
                                    undefined,
                                    field.ariaProps['aria-describedby'],
                                )}
                            </DialogContent>
                        </Dialog>
                    )}
                </>
            )}

        </FormField>
    );
}

function normalizeCodeInputValue(value: string, preserveWhitespace: boolean): string | null {
    if (preserveWhitespace ? value.length === 0 : isStringNullOrEmpty(value)) {
        return null;
    }

    return value;
}
