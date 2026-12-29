import {Box, Button, Grid, Stack, Typography} from '@mui/material';
import React, {type ReactNode, useCallback, useEffect, useMemo, useRef, useState} from 'react';
import {useGenericDetailsPageContext} from '../../../../components/generic-details-page/generic-details-page-context';
import {TextFieldComponent} from '../../../../components/text-field/text-field-component';
import {useNavigate} from 'react-router-dom';
import {StorageProvidersApiService} from '../../storage-providers-api-service';
import {SelectFieldComponent} from '../../../../components/select-field/select-field-component';
import SaveOutlinedIcon from '@aivot/mui-material-symbols-400-n25-outlined/Save';
import {useAppDispatch} from '../../../../hooks/use-app-dispatch';
import {showApiErrorSnackbar, showErrorSnackbar, showSuccessSnackbar} from '../../../../slices/snackbar-slice';
import {type StorageProviderAdditionalData} from './storage-provider-details-page-additional-data';
import {useFormManager} from '../../../../hooks/use-form-manager';
import {useChangeBlocker} from '../../../../hooks/use-change-blocker-2';
import * as yup from 'yup';
import {prosunaSchemaToYup, mapFormManagerErrorsToComputedErrors} from '../../../../utils/prosuna-schema-to-yup';
import {GenericDetailsSkeleton} from '../../../../components/generic-details-page/generic-details-skeleton';
import {type StorageProviderDefinition} from '../../entities/storage-provider-definition';
import {createStorageProviderDefinitionOption} from '../../utils/storage-provider-definition-utils';
import {type StorageProviderEntity, StorageProviderMetadataAttribute} from '../../entities/storage-provider-entity';
import {ElementDerivationContext} from '../../../elements/components/element-derivation-context';
import {StorageProviderType, StorageProviderTypeLabels, StorageProviderTypes} from '../../enums/storage-provider-type';
import Tooltip from '@mui/material/Tooltip';
import HelpIconOutlined from '@aivot/mui-material-symbols-400-n25-outlined/Help';
import {AlertComponent} from '../../../../components/alert/alert-component';
import {ExpandableCodeBlock} from '../../../../components/expandable-code-block/expandable-code-block';
import {NumberFieldComponent} from '../../../../components/number-field/number-field-component';
import {TableFieldComponent2} from '../../../../components/table-field/table-field-component-2';
import Delete from '@aivot/mui-material-symbols-400-n25-outlined/Delete';
import {bytesToMegabytes, formatMegabytes, megabytesToBytes} from '../../../../utils/bytes-megabytes-conversion';
import {ConfirmDialog} from '../../../../dialogs/confirm-dialog/confirm-dialog';
import {CheckboxFieldComponent} from '../../../../components/checkbox-field/checkbox-field-component';
import {StatusTable} from '../../../../components/status-table/status-table';
import Sync from '@aivot/mui-material-symbols-400-n25-outlined/Sync';
import {
    ComputedElementErrors,
    DerivedRuntimeElementData,
    isDerivedRuntimeElementData,
} from '../../../../models/element-data';
import {useStorageProviderDetailsPageSyncContext} from './storage-provider-details-page';
import {Hint} from '../../../../components/hint/hint';
import {StorageProviderStatus} from '../../enums/storage-provider-status';
import {isApiError} from '../../../../models/api-error';
import {selectSystemConfigValue} from '../../../../slices/system-config-slice';
import {useAppSelector} from '../../../../hooks/use-app-selector';
import {getLatestProviderDefinitions} from '../../../../utils/provider-definition-utils';
import {Permission} from '../../../../data/permissions/permission';
import {formatMissingPermissionTooltip} from '../../../permissions/utils/permission-utils';
import {useHasSystemPermission} from '../../../permissions/hooks/use-permissions';
import {DisabledTooltip} from '../../../../components/disabled-tooltip/disabled-tooltip';
import {formatInstantInApplicationTimeZone} from '../../../../utils/temporal-utils';
import {DocumentationLink} from '../../../../components/documentation-link/documentation-link';

const DefaultStorageProcessAttachmentsSystemConfigDefinitionKey = 'storage.attachments.default_storage_provider';
const DefaultStorageAssetsSystemConfigDefinitionKey = 'storage.assets.default_storage_provider';

function getIndexedFieldError(
    errors: Record<string, any> | undefined,
    fieldName: string,
    message: string,
): string | undefined {
    if (!errors) return undefined;

    return Object.keys(errors).some(k => k.startsWith(`${fieldName}[`))
        ? message
        : undefined;
}

export const _StorageProviderSchema = {
    name: yup.string().typeError('Bitte geben Sie einen Text ein.')
        .trim()
        .min(3, 'Der Name des Speicheranbieters muss mindestens 3 Zeichen lang sein.')
        .max(96, 'Der Name des Speicheranbieters darf maximal 96 Zeichen lang sein.')
        .required('Der Name des Speicheranbieters ist ein Pflichtfeld.'),
    description: yup.string().typeError('Bitte geben Sie einen Text ein.')
        .trim()
        .min(10, 'Die Beschreibung muss mindestens 10 Zeichen lang sein.')
        .max(500, 'Die Beschreibung darf maximal 500 Zeichen lang sein.')
        .required('Die Beschreibung des Speicheranbieters ist ein Pflichtfeld.'),
    storageProviderDefinitionKey: yup.string().typeError('Wählen Sie einen gültigen Speichertyp aus.')
        .trim()
        .required('Bitte wählen Sie einen Speichertyp aus.'),
    storageProviderDefinitionVersion: yup.number().typeError('Wählen Sie eine gültige Version des Speicheranbieters aus.')
        .min(1, 'Die Version des Speicheranbieters muss mindestens 1 sein.')
        .required('Die Version des Speicheranbieters ist ein Pflichtfeld.'),
    type: yup.string().typeError('Wählen Sie einen gültigen Verwendungszweck für den Speicheranbieter aus.')
        .trim()
        .required('Der Typ des Speicheranbieters ist ein Pflichtfeld.'),
    maxFileSizeInBytes: yup.number().typeError('Bitte geben Sie eine gültige Zahl ein.')
        .min(0, 'Die maximale Dateigröße muss mindestens 0 Bytes betragen.')
        .required('Die maximale Dateigröße ist ein Pflichtfeld.'),
    readOnlyStorage: yup.boolean().nonNullable('Geben Sie an, ob der Speicheranbieter schreibgeschützt ist.').typeError('Geben Sie an, ob der Speicheranbieter schreibgeschützt ist.')
        .optional(),
    testProvider: yup.boolean().nonNullable('Geben Sie an, ob der Speicheranbieter im Testbetrieb verwendet wird.').typeError('Geben Sie an, ob der Speicheranbieter im Testbetrieb verwendet wird.')
        .default(false),
    metadataAttributes: yup.array().nonNullable('Die Einträge haben ein ungültiges Format.').typeError('Die Einträge haben ein ungültiges Format.')
        .of(
            yup.object({
                label: yup.string().nonNullable('Bitte geben Sie einen Text ein.').typeError('Bitte geben Sie einen Text ein.').trim(),
                description: yup.string().nonNullable('Bitte geben Sie einen Text ein.').typeError('Bitte geben Sie einen Text ein.').trim(),
                key: yup.string().nonNullable('Bitte geben Sie einen Text ein.').typeError('Bitte geben Sie einen Text ein.').trim(),
            }).nonNullable('Die Angaben haben ein ungültiges Format.').typeError('Die Angaben haben ein ungültiges Format.').test('row-completeness', 'Bitte geben Sie mind. Titel und Feldname an oder löschen Sie die Zeile.', function (row) {
                if (!row) return true;

                const {label, description, key} = row;

                const isAnyFilled = !!label?.trim() || !!key?.trim();
                const areAllFilled = !!label?.trim() && !!key?.trim();

                if (!isAnyFilled) {
                    return this.createError({message: 'Bitte füllen Sie die Felder aus oder löschen Sie die Zeile.'});
                }

                if (!areAllFilled) {
                    return this.createError({message: 'Bitte geben Sie mind. Titel und Feldname an oder löschen Sie die Zeile.'});
                }

                return true;
            }),
        ),
};

export function StorageProviderDetailsPageIndex(): ReactNode {
    const dispatch = useAppDispatch();
    const navigate = useNavigate();
    const {registerSyncPreparationHandler} = useStorageProviderDetailsPageSyncContext();
    const canDeleteStorageProvider = useHasSystemPermission(Permission.STORAGE_PROVIDER_DELETE);

    const [storageProviderSchema, setStorageProviderSchema] = useState<any>(_StorageProviderSchema);
    const [derivedElementData, setDerivedElementData] = useState<DerivedRuntimeElementData | null>(null);
    const [clientSideValidationErrors, setClientSideValidationErrors] = useState<ComputedElementErrors | null>(null);
    const [maxFileSizeApiError, setMaxFileSizeApiError] = useState<string | null>(null);
    // A provider limit above the system-wide limit is rejected, so name the actual value.
    const systemUploadLimitText = AppConfig.maxUploadFileSizeInBytes > 0
        ? `Die systemweite Uploadgrenze von ${formatMegabytes(AppConfig.maxUploadFileSizeInBytes)} je Datei gilt weiterhin.`
        : 'Systemweite Uploadgrenzen gelten weiterhin.';
    const maxFileSizeHint = `Maximale Dateigröße pro Datei. 0 bedeutet: keine zusätzliche Größenbegrenzung durch diesen Speicheranbieter. ${systemUploadLimitText}`;

    const {
        item: originalStorageProvider,
        setItem: setOriginalStorageProvider,
        additionalData,
        isBusy,
        setIsBusy,
        isEditable,
        isExistingItem,
    } = useGenericDetailsPageContext<StorageProviderEntity, StorageProviderAdditionalData>();

    // Extract the id of the storage provider for later usage.
    const {
        id: storageProviderId,
    } = originalStorageProvider ?? {
        id: null,
    };

    // Check if this provider is the default attachment storage
    const defaultAttachmentStorage = useAppSelector(selectSystemConfigValue(DefaultStorageProcessAttachmentsSystemConfigDefinitionKey));
    const isDefaultAttachmentStorage = useMemo(() => defaultAttachmentStorage === storageProviderId?.toString(), [defaultAttachmentStorage, storageProviderId]);

    // Check if this is the default asset storage
    const defaultAssetStorage = useAppSelector(selectSystemConfigValue(DefaultStorageAssetsSystemConfigDefinitionKey));
    const isDefaultAssetStorage = useMemo(() => defaultAssetStorage === storageProviderId?.toString(), [defaultAssetStorage, storageProviderId]);


    // Store the state of the initial derivation to prevent the change blocker from firing after the first derivation.
    const [initialDerivationDone, setInitialDerivationDone] = useState(false);

    // Reset the initial derivation done, when the id of the storage provider is changed.
    useEffect(() => {
        setInitialDerivationDone(false);
    }, [storageProviderId]);

    const {
        currentItem: editedStorageProvider,
        errors,
        hasNotChanged,
        handleInputBlur,
        handleInputChange,
        handleInputPatch,
        validate,
        reset,
    } = useFormManager<StorageProviderEntity>(originalStorageProvider, yup.object(storageProviderSchema).nonNullable('Die Angaben haben ein ungültiges Format.').typeError('Die Angaben haben ein ungültiges Format.') as any, true);

    const {
        storageProviderDefinitionKey,
        storageProviderDefinitionVersion,
    } = editedStorageProvider ?? {
        storageProviderDefinitionKey: '',
        storageProviderDefinitionVersion: 0,
    };

    const definitions: StorageProviderDefinition[] = useMemo(() => {
        return additionalData?.definitions ?? [];
    }, [additionalData]);
    const latestDefinitions = useMemo(() => getLatestProviderDefinitions(definitions), [definitions]);

    const definition: StorageProviderDefinition | undefined = useMemo(() => {
        return definitions.find((def) => (
            def.key === storageProviderDefinitionKey &&
            def.version === storageProviderDefinitionVersion
        ));
    }, [definitions, storageProviderDefinitionKey, storageProviderDefinitionVersion]);

    useEffect(() => {
        setMaxFileSizeApiError(null);
    }, [editedStorageProvider?.maxFileSizeInBytes]);

    useEffect(() => {
        if (definition?.providerConfigLayout != null) {
            setStorageProviderSchema({
                ..._StorageProviderSchema,
                configuration: yup.object().nonNullable('Die Angaben haben ein ungültiges Format.').typeError('Die Angaben haben ein ungültiges Format.').shape(
                    prosunaSchemaToYup(definition.providerConfigLayout, derivedElementData?.elementStates ?? {}),
                ),
            });
        } else {
            setStorageProviderSchema(_StorageProviderSchema);
        }
    }, [definition, derivedElementData?.elementStates]);

    useEffect(() => {
        if (
            definition?.providerConfigLayout == null ||
            editedStorageProvider == null ||
            Object.keys(errors).length === 0
        ) {
            setClientSideValidationErrors(null);
            return;
        }

        const computedErrors = mapFormManagerErrorsToComputedErrors(
            definition.providerConfigLayout,
            editedStorageProvider.configuration ?? {},
            errors,
            {rootPath: 'configuration'},
        );

        setClientSideValidationErrors(Object.keys(computedErrors).length === 0 ? null : computedErrors);
    }, [definition?.providerConfigLayout, editedStorageProvider, errors]);

    const {
        dialog: changeBlockerDialog,
    } = useChangeBlocker({
        original: originalStorageProvider,
        edited: editedStorageProvider,
        useDeepEquals: true,
    });

    const [showConfirmDialog, setShowConfirmDialog] = useState(false);
    const [showSyncConfirmDialog, setShowSyncConfirmDialog] = useState(false);
    const syncPreparationResolverRef = useRef<((result: boolean) => void) | null>(null);
    const hasNotChangedRef = useRef(hasNotChanged);
    const resetRef = useRef(reset);

    // Keep the latest form state available without re-registering the sync callback on every render.
    useEffect(() => {
        hasNotChangedRef.current = hasNotChanged;
        resetRef.current = reset;
    }, [hasNotChanged, reset]);

    const handleSave = async (): Promise<boolean> => {
        if (editedStorageProvider == null) {
            return false;
        }

        setMaxFileSizeApiError(null);
        const validationResult = validate();

        if (!validationResult) {
            dispatch(showErrorSnackbar('Bitte überprüfen Sie Ihre Eingaben.'));
            return false;
        }

        setIsBusy(true);

        const apiService = new StorageProvidersApiService();

        try {
            if (editedStorageProvider.id === 0) {
                const newProvider = await apiService.create(editedStorageProvider);

                setOriginalStorageProvider(newProvider);
                reset();

                dispatch(showSuccessSnackbar('Neuer Speicheranbieter erfolgreich angelegt.'));

                setTimeout(() => {
                    void navigate(`/storage-providers/${newProvider.id}`, {replace: true});
                }, 0);
            } else {
                const updatedProvider = await apiService.update(editedStorageProvider.id, editedStorageProvider);

                setOriginalStorageProvider(updatedProvider);
                reset();

                dispatch(showSuccessSnackbar('Änderungen am Speicheranbieter erfolgreich gespeichert.'));
            }

            return true;
        } catch (err) {
            if (isApiError(err) && isDerivedRuntimeElementData(err.details)) {
                setClientSideValidationErrors(err.details.elementStates);

                const maxFileSizeError = err.details.elementStates.maxFileSizeInBytes?.error;
                setMaxFileSizeApiError(typeof maxFileSizeError === 'string' ? maxFileSizeError : null);
            } else {
                dispatch(showApiErrorSnackbar(err, 'Der Speicheranbieter konnte nicht gespeichert werden.'));
            }
            return false;
        } finally {
            setIsBusy(false);
        }
    };

    const resolveSyncPreparation = useCallback((result: boolean) => {
        setShowSyncConfirmDialog(false);
        syncPreparationResolverRef.current?.(result);
        syncPreparationResolverRef.current = null;
    }, []);

    useEffect(() => {
        registerSyncPreparationHandler(async () => {
            if (hasNotChangedRef.current) {
                // Derivation can leave a synthetic edited snapshot behind even when nothing is actually unsaved.
                resetRef.current();
                return true;
            }

            return await new Promise<boolean>((resolve) => {
                syncPreparationResolverRef.current = resolve;
                setShowSyncConfirmDialog(true);
            });
        });

        return () => {
            registerSyncPreparationHandler(null);
            syncPreparationResolverRef.current?.(false);
            syncPreparationResolverRef.current = null;
        };
    }, [registerSyncPreparationHandler]);

    const handleSyncWithDiscard = useCallback(() => {
        reset();
        resolveSyncPreparation(true);
    }, [reset, resolveSyncPreparation]);

    if (editedStorageProvider == null) {
        return (
            <GenericDetailsSkeleton/>
        );
    }

    const handleDelete = async (): Promise<void> => {
        if (editedStorageProvider.id === 0 || !canDeleteStorageProvider) {
            return;
        }

        setIsBusy(true);

        try {
            await new StorageProvidersApiService().destroy(editedStorageProvider.id);
        } catch (error) {
            dispatch(showApiErrorSnackbar(error, 'Beim Löschen des Speicheranbieters ist ein Fehler aufgetreten.'));
            setIsBusy(false);
            return;
        }

        reset(); // prevent change blocker by resetting unsaved changes
        navigate('/storage-providers', {
            replace: true,
        });
        dispatch(showSuccessSnackbar('Der Speicheranbieter wurde erfolgreich gelöscht.'));
    };

    const inputsDisabled = editedStorageProvider.systemProvider || isBusy || !isEditable;
    const editPermission = isExistingItem === true ? Permission.STORAGE_PROVIDER_UPDATE : Permission.STORAGE_PROVIDER_CREATE;
    const editDisabledTooltip = !isEditable
        ? formatMissingPermissionTooltip(editPermission)
        : editedStorageProvider.systemProvider
            ? 'Systemanbieter können nicht bearbeitet werden.'
            : undefined;
    const defaultStorageDeleteDisabled = isDefaultAttachmentStorage || isDefaultAssetStorage;
    // Matches the backend, which only rejects the switch, so a read-only default can still be made writable.
    const readOnlyStorageLocked = defaultStorageDeleteDisabled && !originalStorageProvider?.readOnlyStorage;
    const deleteDisabledTooltip = !canDeleteStorageProvider
        ? formatMissingPermissionTooltip(Permission.STORAGE_PROVIDER_DELETE)
        : editedStorageProvider.systemProvider
            ? 'Systemanbieter können nicht gelöscht werden.'
            : defaultStorageDeleteDisabled
                ? 'Dieser Speicheranbieter ist als Standardanbieter für Anlagen von Vorgängen oder Dateien und Medien konfiguriert und kann nicht gelöscht werden.'
                : 'Löscht den Speicheranbieter. Bitte beachten Sie, dass die Ordner und Dateien des Speicheranbieters nicht gelöscht werden.';
    const attributesError = getIndexedFieldError(
        errors,
        'metadataAttributes',
        'Bitte füllen Sie alle Metadaten-Attribute mit mindestens dem Titel und Feldnamen aus.',
    );

    // Build StatusTable items array in a type-safe way
    const statusTableItems = [];
    if (editedStorageProvider.systemProvider) {
        statusTableItems.push({
            label: 'Systemanbieter',
            icon: <HelpIconOutlined color="primary"/>,
            children: 'Dieser Speicheranbieter ist ein Systemanbieter und kann nicht verändert werden.',
        });
    }

    if (isDefaultAttachmentStorage) {
        statusTableItems.push({
            label: 'Standardanbieter für Anlagen von Vorgängen',
            icon: <HelpIconOutlined color="primary"/>,
            children: 'Dieser Speicheranbieter ist als der Standardanbieter für Anlagen von Vorgängen konfiguriert und kann nicht gelöscht werden.',
        });
    }

    if (isDefaultAssetStorage) {
        statusTableItems.push({
            label: 'Standardanbieter für Dateien und Medien',
            icon: <HelpIconOutlined color="primary"/>,
            children: 'Dieser Speicheranbieter ist als der Standardanbieter für Dateien und Medien konfiguriert und kann nicht gelöscht werden.',
        });
    }

    const formattedLastSync = formatInstantInApplicationTimeZone(
        editedStorageProvider.lastSync,
        'dd.MM.yyyy – HH:mm:ss',
    );
    statusTableItems.push({
        label: 'Zuletzt synchronisiert',
        icon: <Sync/>,
        children: editedStorageProvider.lastSync == null
            ? 'Noch nicht synchronisiert'
            : formattedLastSync != null
                ? `${formattedLastSync} Uhr`
                : 'Unbekannt',
    });

    return (
        <Box>
            {
                editedStorageProvider.status == StorageProviderStatus.SyncFailed &&
                editedStorageProvider.statusMessage != null &&
                <AlertComponent
                    color="error"
                    title="Fehler bei der Synchronisierung des Speicheranbieters"
                    sx={{
                        mt: 0,
                        mb: 2,
                    }}
                >
                    Während der Synchronisierung mit dem Speicheranbieter ist ein Fehler aufgetreten.
                    Die folgende Fehlermeldung wurde protokolliert:

                    <ExpandableCodeBlock
                        value={editedStorageProvider.statusMessage}
                        sx={{
                            my: 2,
                        }}
                    />

                    Bitte beheben Sie das Problem mit dem Speicheranbieter, damit eine ordnungsgemäße Funktion
                    gewährleistet ist. Bitte starten Sie nach der Behebung des Problems manuell die Synchronisierung,
                    damit die Verbindung geprüft und der Fehlerstatus entfernt wird.
                </AlertComponent>
            }

            <Stack
                direction="row"
                spacing={1.5}
                useFlexGap
                sx={{mt: 1.5, mb: 1, alignItems: 'center', flexWrap: 'wrap'}}
            >
                <Typography variant="h5">
                    Speicheranbieter konfigurieren
                </Typography>

                <DocumentationLink url={definition?.documentationUrl}/>
            </Stack>
            <Typography sx={{mb: 3, maxWidth: 900}}>
                Konfigurieren Sie den Speicheranbieter, um ihn für die Ablage von Dateien zum angegebenen
                Verwendungszweck (Typ) nutzen zu können. Sie können die meisten Einstellungen jederzeit anpassen – bitte
                beachten Sie jedoch, dass bestehende Dateien bei einer Änderung des Speicherortes nicht automatisch
                migriert werden.
            </Typography>

            {isExistingItem &&
                <StatusTable
                    sx={{mt: 4, mb: 3}}
                    cardVariant="outlined"
                    items={statusTableItems}
                />
            }

            <Grid
                container={true}
                spacing={2}
            >
                <Grid
                    size={{
                        xs: 12,
                        md: 6,
                    }}
                >
                    <SelectFieldComponent
                        label="Speichertyp"
                        required={true}
                        value={editedStorageProvider.storageProviderDefinitionKey}
                        onChange={(value) => {
                            const selectedDefinition = latestDefinitions.find((candidate) => candidate.key === value);
                            handleInputPatch({
                                storageProviderDefinitionKey: value ?? '',
                                storageProviderDefinitionVersion: selectedDefinition?.version ?? 0,
                                configuration: {},
                            });
                        }}
                        options={latestDefinitions.map(createStorageProviderDefinitionOption)}
                        disabled={isExistingItem}
                        error={errors.storageProviderDefinitionKey}
                        hint="Bestimmt, welche Konfigurationsoberfläche nach der Auswahl des Speichertyps eingeblendet wird. Diese Einstellung kann nach dem initialen Speichern nicht mehr geändert werden."
                    />
                </Grid>
                <Grid
                    size={{
                        xs: 12,
                        md: 6,
                    }}
                >
                    <SelectFieldComponent
                        label="Version"
                        required={true}
                        value={editedStorageProvider.storageProviderDefinitionVersion.toString()}
                        onChange={(val) => {
                            if (val == null) {
                                handleInputChange('storageProviderDefinitionVersion')(0);
                            } else {
                                handleInputChange('storageProviderDefinitionVersion')(parseInt(val));
                            }
                        }}
                        options={definitions.filter((def) => {
                            return def.key === editedStorageProvider.storageProviderDefinitionKey;
                        }).map((def) => ({
                            value: def.version.toString(),
                            label: `Version ${def.version.toString()}`,
                        }))}
                        disabled={inputsDisabled || !editedStorageProvider.storageProviderDefinitionKey}
                        error={errors.storageProviderDefinitionVersion}
                        hint="Bestimmt, welche Version der Konfigurationsoberfläche und Einstellungsmöglichkeiten angezeigt werden."
                    />
                </Grid>
            </Grid>

            <Grid
                container={true}
                spacing={2}
            >
                <Grid
                    size={{
                        xs: 12,
                        md: 6,
                    }}
                >
                    <TextFieldComponent
                        label="Name"
                        required
                        value={editedStorageProvider.name}
                        onChange={handleInputChange('name')}
                        onBlur={handleInputBlur('name')}
                        disabled={inputsDisabled}
                        error={errors.name}
                        hint="Dient der internen Identifizierung des Speicheranbieters."
                    />
                </Grid>
                <Grid
                    size={{
                        xs: 12,
                        md: 6,
                    }}
                >
                    <SelectFieldComponent
                        label="Verwendungszweck"
                        required={true}
                        value={editedStorageProvider.type}
                        onChange={(val) => {
                            if (val == null) {
                                handleInputChange('type')(StorageProviderType.Assets);
                            } else {
                                handleInputChange('type')(val as StorageProviderType);
                            }
                        }}
                        options={StorageProviderTypes.map((type) => ({
                            value: type,
                            label: StorageProviderTypeLabels[type],
                        }))}
                        disabled={isExistingItem}
                        error={errors.type}
                        hint="Bestimmt die Art der gespeicherten Daten bzw. wo im System dieser Anbieter verwendet werden kann. Diese Einstellung kann nach der Erstellung nicht mehr geändert werden."
                    />
                </Grid>
                <Grid
                    size={{
                        xs: 12,
                        md: 6,
                    }}
                >
                    <TextFieldComponent
                        label="Interne Beschreibung"
                        required
                        value={editedStorageProvider.description}
                        onChange={handleInputChange('description')}
                        onBlur={handleInputBlur('description')}
                        multiline={true}
                        disabled={inputsDisabled}
                        error={errors.description}
                        hint="Interne Beschreibung des Speicheranbieters zur besseren Identifizierbarkeit. Sichtbar nur für Mitarbeiter:innen."
                        rows={6}
                    />
                </Grid>

                <Grid
                    size={{
                        xs: 12,
                        md: 6,
                    }}
                >
                    <CheckboxFieldComponent
                        label="Es handelt sich um einen schreibgeschützten Speicher, von welchem Dateien nur gelesen, aber nicht geschrieben werden können."
                        value={editedStorageProvider.readOnlyStorage}
                        onChange={handleInputChange('readOnlyStorage')}
                        variant="switch"
                        error={errors.readOnlyStorage}
                        disabled={inputsDisabled || readOnlyStorageLocked}
                        hint={readOnlyStorageLocked ? 'Dieser Speicheranbieter ist als Standardanbieter für Anlagen von Vorgängen oder Dateien und Medien konfiguriert und kann nicht schreibgeschützt werden.' : undefined}
                    />

                    <CheckboxFieldComponent
                        label="Es handelt sich um eine vorproduktive Konfiguration"
                        value={editedStorageProvider.testProvider}
                        onChange={handleInputChange('testProvider')}
                        variant="switch"
                        error={errors.testProvider}
                        disabled={inputsDisabled}
                        hint="Gibt an, ob diese Konfiguration für eine Testinstanz bestimmt ist. Das System verhindert den Einsatz von Testkonfigurationen in der Live-Umgebung, um Fehlkonfigurationen zu vermeiden."
                    />
                </Grid>
                <Grid
                    size={{
                        xs: 12,
                        md: 6,
                    }}
                >
                    <NumberFieldComponent
                        label="Maximale Dateigröße (in MB)"
                        value={bytesToMegabytes(editedStorageProvider.maxFileSizeInBytes)}
                        onChange={(mb) => handleInputChange('maxFileSizeInBytes')(megabytesToBytes(mb) as any)}
                        onBlur={(mb) => handleInputBlur('maxFileSizeInBytes')(megabytesToBytes(mb) as any)}
                        disabled={inputsDisabled}
                        error={errors.maxFileSizeInBytes ?? maxFileSizeApiError ?? undefined}
                        decimalPlaces={2}
                        suffix="MB"
                        hint={maxFileSizeHint}
                        externalAction={
                            <Hint
                                summary={maxFileSizeHint}
                                detailsTitle="Maximale Dateigröße"
                                details={
                                    <>
                                        <Typography
                                            sx={{
                                                marginBottom: 2
                                            }}
                                        >
                                            Speicheranbieter können in der Übertragung verschiedene Limitierungen haben.
                                            Um diesen Limitierungen gerecht zu werden, kann pro Speicheranbieter eine
                                            maximale Dateigröße spezifiziert werden.
                                            Die Angabe der maximalen Dateigröße erfolgt in Megabyte* und gilt pro Datei,
                                            welche an den Speicheranbieter von Prosuna übertragen wird.
                                            0 bedeutet: keine zusätzliche Größenbegrenzung durch diesen Speicheranbieter.
                                            {' '}
                                            {systemUploadLimitText}
                                        </Typography>
                                        <Typography
                                            sx={{
                                                marginBottom: 2
                                            }}
                                        >
                                            Die maximale Dateigröße wird unter anderem an den folgenden Stellen
                                            berücksichtigt:
                                            <ul>
                                                <li>Das Hochladen von Dateien und Medien</li>
                                                <li>Das Übertragen von Anlagen an einen Vorgang</li>
                                                <li>Das Erstellen von Anlagen in einem Vorgang z.B. durch eine
                                                    PDF-Generierung
                                                </li>
                                                <li>Das Importieren von Dateien als Anlagen in einen Vorgang</li>
                                                <li>Das Übertragen von Anlagen aus einem Vorgang in einen Speicheranbieter
                                                </li>
                                            </ul>
                                        </Typography>
                                        <Typography
                                            variant="caption"
                                            color="textSecondary"
                                        >
                                            *1 Megabyte entspricht 1.024 Kilobytes oder 1.048.576 Bytes.
                                        </Typography>
                                    </>
                                }
                            />
                        }
                    />
                </Grid>
            </Grid>

            {
                definition != null &&
                definition.providerConfigLayout != null &&
                <ElementDerivationContext
                    element={definition.providerConfigLayout}
                    authoredElementValues={editedStorageProvider.configuration}
                    onAuthoredElementValuesChange={handleInputChange('configuration')}
                    disabled={inputsDisabled}
                    computedErrors={clientSideValidationErrors}
                    suppressErrors={hasNotChanged}
                    onDerive={(authoredElementValues, derivationOptions, abort) => new StorageProvidersApiService()
                        .deriveDefinitionConfiguration(
                            definition.key,
                            definition.version,
                            authoredElementValues,
                            derivationOptions,
                            abort,
                        )}
                    onDerivationFinished={(derivedElementData) => {
                        setInitialDerivationDone(true);
                        setDerivedElementData(derivedElementData);
                    }}
                />
            }

            {
                definition != null &&
                definition.supportsMetadataAttributes &&
                <TableFieldComponent2<StorageProviderMetadataAttribute>
                    label="Metadaten-Attribute"
                    fields={[
                        {
                            key: 'label',
                            label: 'Titel',
                            type: 'string',
                            disabled: inputsDisabled,
                        },
                        {
                            key: 'description',
                            label: 'Beschreibung (optional)',
                            type: 'string',
                            disabled: inputsDisabled,
                        },
                        {
                            key: 'key',
                            label: 'Feldname',
                            type: 'string',
                            disabled: inputsDisabled,
                        },
                    ]}
                    hint="Geben Sie hier die optionalen Metadaten-Attribute ein, die für Dateien mitgegeben werden können."
                    createDefaultRow={() => ({
                        label: '',
                        key: '',
                        description: '',
                    })}
                    value={editedStorageProvider.metadataAttributes}
                    onChange={(value) => {
                        handleInputChange('metadataAttributes')(value ?? []);
                    }}
                    disabled={inputsDisabled}
                    addTooltip="Metadaten-Attribut hinzufügen"
                    deleteTooltip="Metadaten-Attribut löschen"
                    noRowsPlaceholder="Keine Metadaten-Attribute vorhanden"
                    helpDialog={{
                        title: 'Metadaten-Attribute',
                        content: (
                            <Box>
                                <Typography>
                                    Hier können Sie optionale Metadaten-Attribute definieren, die für Dateien mitgegeben
                                    werden können.
                                    Diese Attribute können beispielsweise in der Dateiansicht oder bei der Suche nach
                                    Dateien verwendet werden.
                                    Bitte beachten Sie, dass diese Einstellungen nur für den ausgewählten Anbieter
                                    gelten.
                                </Typography>
                                <ul style={{marginTop: '1rem', paddingLeft: '1.1rem'}}>
                                    <li>
                                        <strong>Titel</strong>
                                        – Anzeigename, der später in der Prosuna-Oberfläche
                                        erscheint (z.&nbsp;B. „E-Mail“ oder „Ersteller:in“).
                                    </li>

                                    <li>
                                        <strong>Feldname</strong>
                                        – Schlüssel in den Daten
                                        (z.&nbsp;B.{' '}
                                        <code>email</code>
                                        , <code>creator</code>, …)
                                    </li>
                                </ul>
                            </Box>
                        ),
                    }}
                    error={attributesError}
                    sx={{my: 4}}
                />
            }

            <Box
                sx={{
                    display: 'flex',
                    marginTop: 4,
                    gap: 2,
                }}
            >
                <DisabledTooltip
                    title={editDisabledTooltip}
                    disabled={inputsDisabled || hasNotChanged}
                >
                    <Button
                        onClick={handleSave}
                        disabled={inputsDisabled || hasNotChanged}
                        variant="contained"
                        color="primary"
                        startIcon={<SaveOutlinedIcon/>}
                    >
                        Speichern
                    </Button>
                </DisabledTooltip>

                {
                    editedStorageProvider.id !== 0 &&
                    originalStorageProvider != null &&
                    <DisabledTooltip
                        title={deleteDisabledTooltip}
                        disabled={isBusy || editedStorageProvider.systemProvider || !canDeleteStorageProvider || defaultStorageDeleteDisabled}
                        wrapperSx={{marginLeft: 'auto'}}
                    >
                        <Button
                            variant="outlined"
                            onClick={() => setShowConfirmDialog(true)}
                            disabled={isBusy || editedStorageProvider.systemProvider || !canDeleteStorageProvider || defaultStorageDeleteDisabled}
                            color="error"
                            startIcon={<Delete/>}
                        >
                            Löschen
                        </Button>
                    </DisabledTooltip>
                }
            </Box>

            {changeBlockerDialog}

            <ConfirmDialog
                title="Speicheranbieter löschen"
                onCancel={() => setShowConfirmDialog(false)}
                onConfirm={showConfirmDialog ? handleDelete : undefined}
                confirmationText={editedStorageProvider.name ?? ''}
                isDestructive
                confirmButtonText="Ja, endgültig löschen"
            >
                <Typography>
                    Möchten Sie diesen Speicheranbieter wirklich löschen? Diese Aktion kann nicht rückgängig gemacht
                    werden.
                </Typography>
                <AlertComponent
                    color="warning"
                    sx={{
                        mt: 2,
                    }}
                >
                    <Typography sx={{mb: 2}}>
                        Wenn der Speicheranbieter bereits für die Ablage von Dateien genutzt wurde, können diese Dateien
                        nach dem Löschen des Speicheranbieters nicht mehr erreicht werden. Bitte stellen Sie sicher,
                        dass
                        Sie alle Dateien migriert oder gelöscht haben, bevor Sie fortfahren.
                    </Typography>
                    <Typography>
                        Bitte beachten Sie außerdem: Die Ordner und Dateien des Speicheranbieters
                        werden <strong>nicht</strong> gelöscht.
                    </Typography>
                </AlertComponent>
            </ConfirmDialog>

            {
                showSyncConfirmDialog &&
                <ConfirmDialog
                    confirmButtonColor="error"
                    title="Ungespeicherte Änderungen"
                    onCancel={() => {
                        resolveSyncPreparation(false);
                    }}
                    onConfirm={handleSyncWithDiscard}
                    confirmButtonText="Verwerfen und synchronisieren"
                >
                    <Typography>
                        Es liegen ungespeicherte Änderungen vor. Wenn Sie jetzt synchronisieren, müssen diese zuerst
                        verworfen werden. Wenn Sie die Änderungen behalten möchten, brechen Sie ab und verwenden Sie
                        anschließend die reguläre Schaltfläche „Speichern“.
                    </Typography>
                </ConfirmDialog>
            }
        </Box>
    );
}
