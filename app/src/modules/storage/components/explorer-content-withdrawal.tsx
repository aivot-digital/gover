import {Alert, Button, type SxProps, type Theme} from '@mui/material';
import {type ReactNode} from 'react';
import {isApiError} from '../../../models/api-error';

/**
 * Why a file explorer stops showing the content of a storage provider altogether. A refused access says that what
 * was loaded before may not be seen any more, and a storage provider that is not found has no content left to show.
 * That sets both apart from a passing failure, after which the loaded content stays.
 */
export type ContentWithdrawal = 'access-refused' | 'provider-not-found';

/** Whether the server refused the access: to someone who is not signed in or who lacks the permission. */
export function isAccessRefused(error: unknown): boolean {
    return isApiError(error) && (error.status === 401 || error.status === 403);
}

/** The withdrawal an answer of the server stands for, if it stands for one. */
export function getContentWithdrawal(error: unknown): ContentWithdrawal | undefined {
    if (isAccessRefused(error)) {
        return 'access-refused';
    }

    // The folders and the search of a storage provider answer "not found" for the provider only: a folder that does
    // not exist is answered with an empty list.
    return isApiError(error) && error.status === 404 ? 'provider-not-found' : undefined;
}

interface WithdrawnContentNoticeProps {
    withdrawal: ContentWithdrawal;
    /** Starts the file explorer anew. Only an answer of the server brings content back. */
    onRetry: () => void;
    sx?: SxProps<Theme>;
}

/** Stands in for a file explorer whose content was withdrawn, so that nothing loaded before can be seen or selected. */
export function WithdrawnContentNotice(props: WithdrawnContentNoticeProps): ReactNode {
    return (
        <Alert
            severity="error"
            action={(
                <Button
                    color="inherit"
                    size="small"
                    onClick={props.onRetry}
                >
                    Erneut versuchen
                </Button>
            )}
            sx={props.sx}
        >
            {props.withdrawal === 'access-refused'
                ? 'Der Server hat den Zugriff auf diesen Speicheranbieter abgelehnt. Seine Inhalte werden deshalb nicht mehr angezeigt.'
                : 'Dieser Speicheranbieter wurde nicht gefunden. Seine Inhalte werden deshalb nicht mehr angezeigt.'}
        </Alert>
    );
}
