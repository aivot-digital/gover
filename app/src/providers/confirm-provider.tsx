import React, {createContext, type ReactNode, useCallback, useContext, useState} from 'react';
import {ConfirmDialog} from '../dialogs/confirm-dialog/confirm-dialog';
import {type Theme, ThemeProvider, useTheme} from '@mui/material';

interface ConfirmDialogOptions {
    title: string;
    confirmationText?: string;
    inputLabel?: string;
    inputPlaceholder?: string;
    isDestructive?: boolean;
    confirmButtonText?: string;
    confirmButtonColor?: 'primary' | 'secondary' | 'success' | 'warning' | 'error';
    cancelButtonText?: string;
    hideCancelButton?: boolean;
    /** Offers a second way to confirm. The promise then also resolves to true, after this has been called. */
    onConfirmAlternative?: () => void;
    alternativeButtonText?: string;
    children?: React.ReactNode;
    theme?: Theme;
    width?: 'sm' | 'md' | 'lg' | 'xl';
    /**
     * Withdraws the question once it fires: the question is closed and answered like a cancelled one. For a question
     * about something that can cease to apply while it is open. Without a signal the question stays until it is
     * answered.
     */
    abort?: AbortSignal;
}

interface ConfirmContextProps {
    showConfirm: (options: ConfirmDialogOptions) => Promise<boolean>;
}

const ConfirmContext = createContext<ConfirmContextProps | null>(null);

export const useConfirm = () => {
    const context = useContext(ConfirmContext);
    const theme = useTheme();

    if (context == null) {
        throw new Error('useConfirm must be used within a ConfirmProvider');
    }

    return useCallback((options: ConfirmDialogOptions) => {
        // Preserve the caller's theme because the provider renders the dialog at app level.
        return context.showConfirm({
            theme: theme,
            ...options,
        });
    }, [context, theme]);
};

export const ConfirmProvider = ({children}: { children: ReactNode }): ReactNode => {
    const baseTheme = useTheme();
    const [dialogOptions, setDialogOptions] = useState<ConfirmDialogOptions | null>(null);
    const [resolveFn, setResolveFn] = useState<(value: boolean) => void>();

    const showConfirm = (options: ConfirmDialogOptions): Promise<boolean> => {
        return new Promise<boolean>((resolve) => {
            const {abort, ...shownOptions} = options;
            if (abort?.aborted === true) {
                // What the question is about no longer applies, so it is not asked.
                resolve(false);
                return;
            }

            setDialogOptions(shownOptions);
            setResolveFn(() => resolve);
            abort?.addEventListener('abort', () => {
                resolve(false);
                // By now the question can be answered and another one be shown, which is not closed with it.
                setDialogOptions((current) => (current === shownOptions ? null : current));
            }, {once: true});
        });
    };

    const handleConfirm = (): void => {
        if (resolveFn != null) {
            resolveFn(true);
        }
        setDialogOptions(null);
    };

    const handleCancel = (): void => {
        if (resolveFn != null) {
            resolveFn(false);
        }
        setDialogOptions(null);
    };

    return (
        <ConfirmContext.Provider value={{showConfirm}}>
            {children}
            {(dialogOptions != null) && (
                <ThemeProvider theme={dialogOptions.theme ?? baseTheme}>
                    <ConfirmDialog
                        {...dialogOptions}
                        onConfirm={handleConfirm}
                        onConfirmAlternative={dialogOptions.onConfirmAlternative == null ? undefined : () => {
                            dialogOptions.onConfirmAlternative?.();
                            handleConfirm();
                        }}
                        onCancel={handleCancel}
                    >
                        {dialogOptions.children}
                    </ConfirmDialog>
                </ThemeProvider>
            )}
        </ConfirmContext.Provider>
    );
};
