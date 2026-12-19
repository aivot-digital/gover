import {Alert, Box, Button, Skeleton, Stack, Typography} from '@mui/material';
import React, {type ReactNode, useEffect, useState} from 'react';
import {Navigate, useSearchParams} from 'react-router-dom';
import {ElementEditorSectionHeader} from '../../../../../../../components/element-editor-section-header/element-editor-section-header';
import {isApiError} from '../../../../../../../models/api-error';
import {type GroupLayout} from '../../../../../../../models/elements/form/layout/group-layout';
import {ElementDerivationContext} from '../../../../../../elements/components/element-derivation-context';
import {ProcessNodeApiService} from '../../../../../services/process-node-api-service';
import {useProcessDetailsPageContext} from '../../../process-details-page-context';
import {getProcessNodeEditURL} from '../../../process-details-page';
import {useProcessNodeEditorContext} from '../process-node-editor-context';
import {Permission} from '../../../../../../../data/permissions/permission';
import {useHasProcessPermission} from '../../../../../../permissions/hooks/use-permissions';
import {ManualTriggerDialog} from '../../../../../dialogs/manual-trigger-dialog';
import {MANUAL_TRIGGER_PROVIDER} from '../../../../../services/manual-trigger-api-service';

type TestingLayoutState =
    | {status: 'loading'}
    | {status: 'loaded'; layout: GroupLayout | null}
    | {status: 'failed'; message: string};

export function ProcessNodeEditorTestingTab(): ReactNode {
    const {node, originalNode, testClaim} = useProcessNodeEditorContext();
    const [showStart, setShowStart] = useState(false);
    const canTest = useHasProcessPermission(node.processId, Permission.PROCESS_DEFINITION_PUBLISH_TEST);
    const manual = node.processNodeDefinitionKey === MANUAL_TRIGGER_PROVIDER && node.processNodeDefinitionVersion === 1;
    const {onShowTestInstances} = useProcessDetailsPageContext();
    const [searchParams] = useSearchParams();

    if (testClaim == null) {
        return <Navigate replace to={getProcessNodeEditURL(node.processId, node.processVersion, node.id, searchParams)}/>;
    }

    return (
        <Box sx={{
            pt: 1,
            pb: 2,
            '& .richtext-component-content > h5': {
                typography: 'body2',
                fontWeight: 700,
                mt: 3,
                mb: 1,
                '&:first-child': {mt: 1},
            },
        }}>
            <ElementEditorSectionHeader title="Prozesselement testen" disableMarginTop sx={{mb: 1}}/>
            <TestingLayout
                key={`${node.id}:${testClaim.id}:${originalNode?.updated ?? ''}`}
                nodeId={node.id}
                onShowTestInstances={onShowTestInstances}
                onStartTest={manual && canTest ? () => setShowStart(true) : undefined}
            />
            {manual && canTest && showStart && (
                <ManualTriggerDialog
                    key={`${node.id}:${testClaim.id}`}
                    test={{nodeId: node.id, testClaimId: testClaim.id}}
                    onClose={() => setShowStart(false)}
                />
            )}
        </Box>
    );
}

function TestingLayout({nodeId, onShowTestInstances, onStartTest}: {
    nodeId: number;
    onShowTestInstances: () => void;
    onStartTest?: () => void;
}): ReactNode {
    const [state, setState] = useState<TestingLayoutState>({status: 'loading'});

    useEffect(() => {
        if (state.status !== 'loading') return;

        let cancelled = false;
        new ProcessNodeApiService().getTesting(nodeId).then(
            (layout) => {
                if (!cancelled) setState({status: 'loaded', layout});
            },
            (error: unknown) => {
                if (!cancelled) {
                    const message = isApiError(error) && error.displayableToUser && error.message.trim().length > 0
                        ? error.message
                        : 'Die Testinformationen konnten nicht geladen werden.';
                    setState({status: 'failed', message});
                }
            },
        );
        return () => {
            cancelled = true;
        };
    }, [nodeId, state.status]);

    if (state.status === 'loading') {
        return (
            <Stack role="status" aria-label="Testinformationen werden geladen" spacing={2}>
                <Box aria-hidden>
                    <Skeleton variant="text" height={22} width="94%"/>
                    <Skeleton variant="text" height={22} width="86%"/>
                    <Skeleton variant="text" height={22} width="62%"/>
                </Box>
                <Skeleton aria-hidden variant="rounded" height={36} width={160}/>
                <Box aria-hidden>
                    <Skeleton variant="text" height={22} width="34%" sx={{mb: 1}}/>
                    <Box sx={{display: 'flex', gap: 2, p: 1.5, border: 1, borderColor: 'divider', borderRadius: 1}}>
                        <Box sx={{flex: 1, minWidth: 0}}>
                            <Skeleton variant="text" height={20} width="92%"/>
                            <Skeleton variant="text" height={20} width="67%"/>
                        </Box>
                        <Skeleton variant="rounded" width={24} height={24}/>
                    </Box>
                </Box>
            </Stack>
        );
    }

    if (state.status === 'failed') {
        return (
            <Stack spacing={1.5} sx={{alignItems: 'flex-start'}}>
                <Alert severity="error" sx={{alignSelf: 'stretch'}}>
                    {state.message}
                </Alert>
                <Button variant="outlined" onClick={() => setState({status: 'loading'})}>
                    Erneut laden
                </Button>
            </Stack>
        );
    }

    if (state.layout == null || state.layout.children.length === 0) {
        return (
            <Stack spacing={2} sx={{alignItems: 'flex-start'}}>
                <Typography variant="body2">
                    Erproben Sie dieses Prozesselement im Ablauf eines Testvorgangs. Öffnen Sie einen Testvorgang,
                    um zu sehen, ob und wie das Element ausgeführt wurde.
                </Typography>
                <Button variant="outlined" onClick={onShowTestInstances}>
                    Testvorgänge anzeigen
                </Button>
            </Stack>
        );
    }

    return (
        <>
            <ElementDerivationContext
                element={state.layout}
                authoredElementValues={{}}
                onAuthoredElementValuesChange={() => {
                    // Testing layouts have no persistent form values.
                }}
            />
            {onStartTest && (
                <Stack direction="row" spacing={1} sx={{mt: 3}}>
                    <Button variant="contained" onClick={onStartTest}>Testvorgang starten</Button>
                    <Button variant="outlined" onClick={onShowTestInstances}>Testvorgänge anzeigen</Button>
                </Stack>
            )}
        </>
    );
}
