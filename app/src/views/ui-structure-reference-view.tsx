import React from 'react';
import {Alert} from '@mui/material';
import type {BaseViewProps} from './base-view';
import type {UiStructureReferenceElement} from '../models/elements/form/content/ui-structure-reference-element';
import {useViewDispatcherContext, ViewDispatcherMode} from '../components/view-dispatcher/view-dispatcher.context';

/** Available structures replace the reference before rendering, so only references without a structure get here. */
export function UiStructureReferenceView(_: BaseViewProps<UiStructureReferenceElement, void>): React.ReactNode {
    const {mode} = useViewDispatcherContext();

    if (mode !== ViewDispatcherMode.Editor) {
        return null;
    }

    return (
        <Alert severity="info">
            Hier wird eine UI-Struktur übernommen. Wählen Sie in den Eigenschaften dieses Elements eine verfügbare
            Quelle aus, um die Struktur anzuzeigen.
        </Alert>
    );
}
