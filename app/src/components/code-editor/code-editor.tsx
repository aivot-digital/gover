import {type Monaco} from '@monaco-editor/react';
import {MonacoEditor} from './monaco-editor';
import {type editor, type IDisposable} from 'monaco-editor';
import {Box, useTheme} from '@mui/material';
import React, {useCallback, useEffect, useRef, useState} from 'react';
import {createPortal} from 'react-dom';
import {CodeEditorProps} from './code-editor-props';
import {ActionsProps} from '../actions/actions-props';
import {Actions} from '../actions/actions';
import {AlertComponent} from '../alert/alert-component';
import {JavascriptApiService} from '../../modules/javascript/javascript-api-service';
import {getDisabledFieldBackground} from '../../theming/field-state-colors';
import {useNormalizedReactId} from '../../hooks/use-normalized-react-id';

let globalTypeHintsPromise: Promise<string> | undefined;

// The function provider declarations are the same for every editor, so they are loaded once and never removed.
function loadGlobalTypeHints(): Promise<string> {
    globalTypeHintsPromise ??= new JavascriptApiService().getTypes().catch((error: unknown) => {
        globalTypeHintsPromise = undefined;
        throw error;
    });
    return globalTypeHintsPromise;
}

let activeTypeHints: {owner: string; key: string; disposables: Array<IDisposable | undefined>} | undefined;

// Monaco's JavaScript worker resolves every extra lib for every model, so separate paths do not keep the globals of two
// editors apart. Only the editor that was focused or mounted last keeps its script context registered.
function activateTypeHints(monaco: Monaco, owner: string, key: string) {
    if (activeTypeHints?.owner === owner && activeTypeHints.key === key) {
        return;
    }

    activeTypeHints?.disposables.forEach((disposable) => disposable?.dispose());
    const hints = JSON.parse(key) as NonNullable<CodeEditorProps['typeHints']>;
    activeTypeHints = {
        owner,
        key,
        disposables: hints.map((hint) => monacoAddExtraLib(monaco, hint.content, `@types/${owner}/${hint.name}.d.ts`)),
    };
}

function deactivateTypeHints(owner: string) {
    if (activeTypeHints?.owner !== owner) {
        return;
    }

    activeTypeHints.disposables.forEach((disposable) => disposable?.dispose());
    activeTypeHints = undefined;
}

export function CodeEditor(props: CodeEditorProps & ActionsProps) {
    const theme = useTheme();
    const {
        onChange,
        value,
        typeHints,
        onEditorMount,
    } = props;

    const [monaco, setMonaco] = useState<Monaco>();
    const editorRef = useRef<editor.IStandaloneCodeEditor>(undefined);
    const onBlurRef = useRef<CodeEditorProps['onBlur']>(props.onBlur);
    const typeHintsDirectory = useNormalizedReactId();
    // Callers may pass a new array on every render. Register the declarations again only when their content changes.
    const typeHintsKey = JSON.stringify(typeHints ?? []);
    const typeHintsKeyRef = useRef(typeHintsKey);

    useEffect(() => {
        onBlurRef.current = props.onBlur;
    }, [props.onBlur]);

    useEffect(() => {
        if (monaco == null) {
            return;
        }

        loadGlobalTypeHints()
            .then((globalTypeHints) => monacoAddExtraLib(monaco, globalTypeHints, '@types/global.d.ts'))
            .catch(() => {
                // Type declarations improve IntelliSense but must not make the editor unusable.
            });
    }, [monaco]);

    useEffect(() => {
        typeHintsKeyRef.current = typeHintsKey;
        // Other editors pick up their changed declarations when they gain focus.
        if (monaco != null && activeTypeHints?.owner === typeHintsDirectory) {
            activateTypeHints(monaco, typeHintsDirectory, typeHintsKey);
        }
    }, [monaco, typeHintsDirectory, typeHintsKey]);

    useEffect(() => {
        if (monaco == null) {
            return;
        }

        // A newly shown editor takes over the script context, so a single editor has it without being focused first.
        activateTypeHints(monaco, typeHintsDirectory, typeHintsKeyRef.current);
        return () => deactivateTypeHints(typeHintsDirectory);
    }, [monaco, typeHintsDirectory]);

    const hasInlineActions = props.toolbarContainer == null && props.actions.length > 0;
    const hasTopContent = props.label != null || hasInlineActions;

    const handleEditorMount = useCallback((editor: editor.IStandaloneCodeEditor, monaco: Monaco) => {
        setMonaco(monaco);
        editorRef.current = editor;

        if (onEditorMount) {
            onEditorMount(editor);
        }

        const blurDisposable = editor.onDidBlurEditorText(() => {
            onBlurRef.current?.(editor.getValue());
        });
        const focusDisposable = editor.onDidFocusEditorText(() => {
            activateTypeHints(monaco, typeHintsDirectory, typeHintsKeyRef.current);
        });

        return () => {
            blurDisposable.dispose();
            focusDisposable.dispose();
        };
    }, [onEditorMount, typeHintsDirectory]);

    useEffect(() => {
        const activeEditor = editorRef.current;
        const nextValue = value ?? '';
        if (activeEditor == null || activeEditor.getValue() === nextValue) {
            return;
        }

        activeEditor.setValue(nextValue);
    }, [value]);

    const handleEditorChange = useCallback((value: string | undefined) => {
        onChange(value ?? '');
    }, [onChange]);
    const editorAriaLabel = props.ariaLabel ?? props.label ?? 'Code-Editor';
    const isInteractionDisabled = Boolean(props.disabled || props.readOnly || props.busy);

    return (
        <Box sx={props.sx}>
            {props.toolbarContainer != null && props.actions.length > 0 && createPortal(
                <Actions actions={props.actions}/>, props.toolbarContainer)}
            {
                props.alert &&
                <AlertComponent {...props.alert} />
            }
            {
                hasTopContent && (
                    <Box
                        sx={{
                            display: 'flex',
                            alignItems: 'center',
                        }}
                    >
                        <Box component="span"
                             sx={{fontWeight: 500}}>
                            {props.label}
                        </Box>

                        {hasInlineActions && <Box
                            sx={{
                                ml: 'auto',
                            }}
                        >
                            <Actions actions={props.actions}/>
                        </Box>}
                    </Box>
                )
            }
            <Box
                id={props.id}
                role="group"
                aria-label={props.ariaLabelledBy == null ? editorAriaLabel : undefined}
                aria-labelledby={props.ariaLabelledBy}
                aria-describedby={props.ariaDescribedBy}
                aria-disabled={props.disabled || props.busy || undefined}
                aria-readonly={props.readOnly || props.busy || undefined}
                aria-busy={props.busy || undefined}
                aria-required={props.required || undefined}
                aria-invalid={props.error || undefined}
                sx={{
                    mt: hasTopContent ? 2 : 0,
                    py: 2,
                    overflow: 'hidden',
                    border: '1px solid',
                    borderColor: props.error ? 'error.main' : 'divider',
                    borderRadius: 1,
                    backgroundColor: isInteractionDisabled
                        ? getDisabledFieldBackground
                        : 'transparent',
                    '&:focus-within': {
                        borderColor: props.error ? 'error.main' : 'primary.main',
                        boxShadow: (theme) => `0 0 0 1px ${
                            props.error ? theme.palette.error.main : theme.palette.primary.main
                        }`,
                    },
                    // Monaco paints its own surface and focus outline. The field wrapper owns both
                    // so its light/dark appearance and focus state match the other form controls.
                    '& .monaco-editor': {
                        backgroundColor: 'transparent !important',
                        outline: 'none !important',
                    },
                    '& .monaco-editor-background, & .monaco-editor .margin': {
                        backgroundColor: 'transparent !important',
                    },
                }}
            >
                {/* React Flow treats descendants of `.nokey` as editors and leaves their keyboard input untouched. */}
                <MonacoEditor
                    className="nokey"
                    height={props.height ?? 'max(100vh - 768px, 320px)'}
                    language={props.language ?? 'javascript'}
                    theme={theme.palette.mode === 'dark' ? 'vs-dark' : 'light'}
                    value={value ?? ''}
                    options={{
                        minimap: {
                            enabled: false,
                        },
                        readOnly: isInteractionDisabled,
                        ariaLabel: editorAriaLabel,
                        wordWrap: props.wordWrap ? 'on' : 'off',
                    }}
                    onMount={handleEditorMount}
                    onChange={handleEditorChange}
                />
            </Box>
        </Box>
    );
}

function monacoAddExtraLib(monaco: Monaco, content: string, path: string): IDisposable | undefined {
    return monaco.typescript?.javascriptDefaults?.addExtraLib(content, path);
}
