import React, {useContext} from 'react';
import {Alert} from '@mui/material';
import {ViewDispatcherContext, ViewDispatcherMode} from '../components/view-dispatcher/view-dispatcher.context';

/**
 * Available structures replace the reference before rendering, so only references without a structure get here.
 * Summaries use the same hint and can be rendered without a view dispatcher.
 */
export function UiStructureReferenceView(): React.ReactNode {
    if (useContext(ViewDispatcherContext)?.mode !== ViewDispatcherMode.Editor) {
        return null;
    }

    return (
        <Alert severity="info">
            Hier wird eine UI-Struktur übernommen. Wählen Sie in den Eigenschaften dieses Elements eine verfügbare
            Quelle aus, um die Struktur anzuzeigen.
        </Alert>
    );
}
