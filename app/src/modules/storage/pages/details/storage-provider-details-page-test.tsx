import {Box, Button, Typography} from '@mui/material';
import React, {useContext, useEffect, useState} from 'react';
import {GenericDetailsPageContext, GenericDetailsPageContextType} from '../../../../components/generic-details-page/generic-details-page-context';
import ScienceOutlinedIcon from '@aivot/mui-material-symbols-400-n25-outlined/Science';
import {AlertComponent} from '../../../../components/alert/alert-component';
import type {StorageProviderEntity} from '../../entities/storage-provider-entity';
import {StorageProvidersApiService} from '../../storage-providers-api-service';
import {CheckboxFieldComponent} from '../../../../components/checkbox-field/checkbox-field-component';
import {ExpandableCodeBlock} from '../../../../components/expandable-code-block/expandable-code-block';
import {Permission} from '../../../../data/permissions/permission';
import {useHasSystemPermission} from '../../../permissions/hooks/use-permissions';
import {formatMissingPermissionTooltip} from '../../../permissions/utils/permission-utils';
import {DisabledTooltip} from '../../../../components/disabled-tooltip/disabled-tooltip';
import {isApiError} from '../../../../models/api-error';

interface StorageProviderTestResult {
    success: boolean;
    error?: string;
    /** Whether this test included the writability check. */
    writable: boolean;
}

export function StorageProviderDetailsPageTest() {
    const {
        item: storageProvider,
    } = useContext<GenericDetailsPageContextType<StorageProviderEntity, void>>(GenericDetailsPageContext);

    const [testResult, setTestResult] = useState<StorageProviderTestResult | null>(null);
    const [isTesting, setIsTesting] = useState(false);
    const [writable, setWritable] = useState(false);
    const canTestStorageProvider = useHasSystemPermission(Permission.STORAGE_PROVIDER_UPDATE);
    // A read-only provider is never written to, even if the check was selected before the provider became read-only.
    const checkWritable = writable && storageProvider?.readOnlyStorage !== true;

    useEffect(() => {
        setTestResult(null);
    }, [checkWritable]);

    const handleTest = async () => {
        if (!storageProvider) return;
        if (!canTestStorageProvider) return;

        setIsTesting(true);
        setTestResult(null);
        try {
            const api = new StorageProvidersApiService();
            const result = await api.testStorageProvider(storageProvider.id, checkWritable);
            setTestResult({...result, writable: checkWritable});
        } catch (e) {
            setTestResult({
                success: false,
                // The server explains why it refuses a test, for example the writability check of a read-only provider.
                error: isApiError(e) && e.displayableToUser ? e.message : 'Beim Testen des Speicheranbieters ist ein Fehler aufgetreten.',
                writable: checkWritable,
            });
        } finally {
            setIsTesting(false);
        }
    };

    return (
        <Box>
            <Typography
                variant="h5"
                sx={{mt: 1.5, mb: 1}}
            >
                Test des Speicheranbieters
            </Typography>

            <Typography sx={{mb: 2, maxWidth: 900}}>
                Um die korrekte Funktion eines Speicheranbieters sicherzustellen, können Sie hier einen Test durchführen.
                Technisch wird ein Health-Check durchgeführt, bei welchem Prosuna eine Anfrage an den Speicheranbieter sendet und prüft, ob eine erfolgreiche Verbindung aufgebaut werden kann.
            </Typography>
            <Typography sx={{mb: 1, maxWidth: 900}}>
                Optional kann auch die Beschreibbarkeit des Anbieters getestet werden. Je nach Speicheranbieter lädt Prosuna dafür eine Testdatei hoch und löscht sie wieder; der Test gelingt dann nur, wenn Prosuna Dateien anlegen und löschen darf. Aktivieren Sie diese Option nur, wenn Sie sicher sind, dass dies bei Ihrem Speicheranbieter keine Probleme verursacht.
            </Typography>

            <CheckboxFieldComponent
                label="Beschreibbarkeit testen (optional)"
                value={checkWritable}
                onChange={setWritable}
                disabled={!!storageProvider?.readOnlyStorage || !canTestStorageProvider}
                hint={
                    storageProvider?.readOnlyStorage
                        ? 'Diese Option ist deaktiviert, da der Speicheranbieter als schreibgeschützt (nur lesend) konfiguriert ist.'
                        : !canTestStorageProvider
                            ? formatMissingPermissionTooltip(Permission.STORAGE_PROVIDER_UPDATE)
                            : undefined
                }
            />

            <Box
                sx={{
                    mt: 2,
                    mb: 2,
                }}
            >
                <DisabledTooltip
                    title={formatMissingPermissionTooltip(Permission.STORAGE_PROVIDER_UPDATE)}
                    disabled={!canTestStorageProvider}
                >
                    <Button
                        onClick={handleTest}
                        variant="contained"
                        startIcon={<ScienceOutlinedIcon />}
                        disabled={storageProvider == null || isTesting || !canTestStorageProvider}
                    >
                        Speicheranbieter testen
                    </Button>
                </DisabledTooltip>
            </Box>

            {testResult && (
                <AlertComponent
                    color={testResult.success ? 'success' : 'error'}
                    title={testResult.success ? (testResult.writable ? 'Verbindung und Beschreibbarkeit erfolgreich getestet' : 'Verbindung erfolgreich getestet') : (testResult.writable ? 'Test von Verbindung und Beschreibbarkeit fehlgeschlagen' : 'Test der Verbindung fehlgeschlagen')}
                >
                    {testResult.success
                        ? testResult.writable
                            ? 'Die Verbindung zum Speicheranbieter war erfolgreich und der Anbieter ist beschreibbar.'
                            : 'Die Verbindung zum Speicheranbieter war erfolgreich.'
                        : (
                            <>
                                {testResult.writable
                                    ? 'Die Verbindung zum Speicheranbieter und dessen Beschreibbarkeit konnten nicht bestätigt werden.'
                                    : 'Die Verbindung zum Speicheranbieter konnte nicht bestätigt werden.'}
                                {testResult.error && (
                                    <ExpandableCodeBlock value={testResult.error} wrapLines sx={{ mt: 2 }} />
                                )}
                            </>
                        )
                    }
                </AlertComponent>
            )}
        </Box>
    );
}
