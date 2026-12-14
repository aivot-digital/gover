import {Box, Button, Typography} from '@mui/material';
import React, {useContext, useEffect, useMemo, useRef} from 'react';
import {
    GenericDetailsPageContext,
    GenericDetailsPageContextType,
} from '../../../../components/generic-details-page/generic-details-page-context';
import {TextFieldComponent} from '../../../../components/text-field/text-field-component';
import {useApi} from '../../../../hooks/use-api';
import {useLocation, useNavigate} from 'react-router-dom';
import SaveOutlinedIcon from '@aivot/mui-material-symbols-400-n25-outlined/Save';
import {useAppDispatch} from '../../../../hooks/use-app-dispatch';
import {useFormManager} from '../../../../hooks/use-form-manager';
import {useChangeBlocker} from '../../../../hooks/use-change-blocker';
import * as yup from 'yup';
import {ObjectSchema} from 'yup';
import {GenericDetailsSkeleton} from '../../../../components/generic-details-page/generic-details-skeleton';
import {DataObjectSchema, ID_GEN_CUSTOM, ID_GEN_SERIAL, ID_GEN_UUID} from '../../models/data-object-schema';
import {ElementType} from '../../../../data/element-type/element-type';
import {DataObjectSchemasApiService} from '../../data-object-schemas-api-service';
import {RadioFieldComponent} from '../../../../components/radio-field/radio-field-component';
import {showApiErrorSnackbar, showErrorSnackbar, showSuccessSnackbar} from '../../../../slices/snackbar-slice';
import {useConfirm} from '../../../../providers/confirm-provider';
import {
    MultiCheckboxComponent,
    MultiCheckboxOptions,
} from '../../../../components/multi-checkbox-field/multi-checkbox-component';
import {flattenElements} from '../../../../utils/flatten-elements';
import {isAnyInputElement} from '../../../../models/elements/form/input/any-input-element';
import {generateComponentTitle} from '../../../../utils/generate-component-title';
import {isApiError} from '../../../../models/api-error';
import {generateElementWithDefaultValues} from '../../../../utils/generate-element-with-default-values';
import {TextFieldElement} from '../../../../models/elements/form/input/text-field-element';
import {SelectFieldComponent} from '../../../../components/select-field/select-field-component';
import Delete from '@aivot/mui-material-symbols-400-n25-outlined/Delete';
import {ElementDisplayContext} from '../../../../data/element-type/element-child-options';
import {
    UiDefinitionInputFieldComponent,
} from '../../../../components/ui-definition-input-field/ui-definition-input-field-component';
import {GroupLayout} from '../../../../models/elements/form/layout/group-layout';
import {Permission} from '../../../../data/permissions/permission';
import {formatMissingPermissionTooltip} from '../../../permissions/utils/permission-utils';
import {useHasSystemPermission} from '../../../permissions/hooks/use-permissions';
import {DisabledTooltip} from '../../../../components/disabled-tooltip/disabled-tooltip';
import {deepEquals} from '../../../../utils/equality-utils';
import {identifierTemplateHint, identifierTemplateLimits, validateIdentifierTemplate} from '../../../../utils/identifier-template-utils';

const ID_FIELD_ID = '$id';

const AllowedDisplayFieldTypes = [
    ElementType.Text,
    ElementType.PhoneNumber,
    ElementType.Email,
    ElementType.Number,
    ElementType.Duration,
    ElementType.Date,
    ElementType.Time,
    ElementType.Select,
    ElementType.Checkbox,
    ElementType.MultiCheckbox,
];

const idGenSchema = yup.string().typeError('Bitte geben Sie einen Text ein.')
    .max(identifierTemplateLimits.dataObjectId.templateLength, 'Die ID-Formatvorlage darf maximal 64 Zeichen lang sein.')
    .required('Die Angabe des ID-Typs ist ein Pflichtfeld.')
    .test('id-template', (value, context) => {
        if (value === ID_GEN_UUID || value === ID_GEN_SERIAL || value === ID_GEN_CUSTOM) {
            return true;
        }
        const message = validateIdentifierTemplate(value, 'dataObjectId');
        return message === undefined || context.createError({message});
    });

const dataModelKeyLength = {min: 3, max: 64};
const dataModelKeyFormatHint = 'Beginnen Sie mit einem Buchstaben (A–Z oder a–z). Danach sind zusätzlich Ziffern und Unterstriche erlaubt.';
const dataModelKeyHint = [
    'Dient dem Zugriff auf die Datenobjekte dieses Datenmodells.',
    `Verwenden Sie ${dataModelKeyLength.min} bis ${dataModelKeyLength.max} Zeichen.`,
    dataModelKeyFormatHint,
    'Der Schlüssel muss eindeutig sein und wird beim Anlegen des Datenmodells dauerhaft festgelegt.',
].join(' ');

export const YupSchema: ObjectSchema<Omit<DataObjectSchema, 'created' | 'updated' | 'displayFields'>> = yup.object({
    key: yup.string().typeError('Bitte geben Sie einen Text ein.')
        .trim()
        .min(dataModelKeyLength.min, `Der Schlüssel des Datenmodells muss mindestens ${dataModelKeyLength.min} Zeichen lang sein.`)
        .max(dataModelKeyLength.max, `Der Schlüssel des Datenmodells darf maximal ${dataModelKeyLength.max} Zeichen lang sein.`)
        .matches(/^[a-zA-Z][a-zA-Z0-9_]*$/, {message: dataModelKeyFormatHint, excludeEmptyString: true})
        .required('Der Schlüssel des Datenmodells ist ein Pflichtfeld.'),
    name: yup.string().typeError('Bitte geben Sie einen Text ein.')
        .trim()
        .min(3, 'Der Name des Datenmodells muss mindestens 3 Zeichen lang sein.')
        .max(96, 'Der Name des Datenmodells darf maximal 96 Zeichen lang sein.')
        .required('Der Name des Datenmodells ist ein Pflichtfeld.'),
    description: yup.string().typeError('Bitte geben Sie einen Text ein.')
        .trim()
        .min(10, 'Die Beschreibung muss mindestens 10 Zeichen lang sein.')
        .max(500, 'Die Beschreibung darf maximal 500 Zeichen lang sein.')
        .required('Die Beschreibung des Datenmodells ist ein Pflichtfeld.'),
    idGen: idGenSchema,
    schema: yup.mixed<GroupLayout>()
        .required('Bitte legen Sie eine UI-Definition mit mindestens einem Eingabefeld fest.')
        .test('has-data-field', 'Die UI-Definition muss mindestens ein Eingabefeld enthalten.', schema => (
            schema != null && schema.type === ElementType.GroupLayout &&
            flattenElements(schema).some(element => isAnyInputElement(element) && element.type !== ElementType.ReplicatingContainer)
        )),
}).nonNullable('Die Angaben haben ein ungültiges Format.').typeError('Die Angaben haben ein ungültiges Format.');

// SelectFieldComponent treats an empty value as unselected. Save the actual template in idGen.
const ID_GEN_TEMPLATE_OPTION = '__TEMPLATE__';

const IdGenOptions = [
    {
        label: 'UUID',
        subLabel: 'Global eindeutige Kennung mit 36 Zeichen (z. B. 550e8400-e29b-41d4-a716-446655440000). Wird beim Anlegen erzeugt.',
        value: ID_GEN_UUID,
    },
    {
        label: 'Seriell fortlaufend',
        subLabel: 'Automatisch inkrementierte/hochgezählte ganze Zahl (1, 2, 3 …).',
        value: ID_GEN_SERIAL,
    },
    {
        label: 'Manuell festgelegt',
        subLabel: `Die ID wird manuell beim Anlegen eingetragen. Das Schema benötigt hierfür ein Pflichtfeld mit der Element-ID „${ID_FIELD_ID}“.`,
        value: ID_GEN_CUSTOM,
    },
    {
        label: 'Formatvorlage',
        subLabel: 'Erzeugt fortlaufende IDs aus einer Formatvorlage, z. B. OBJ-%YYYY-%I(4) → OBJ-2026-0001.',
        value: ID_GEN_TEMPLATE_OPTION,
    },
];

export function DataObjectSchemaDetailsPageIndex() {
    const dispatch = useAppDispatch();
    const navigate = useNavigate();
    const canDeleteDataObjectSchema = useHasSystemPermission(Permission.OBJECT_SCHEMA_DELETE);

    const location = useLocation();

    const api = useApi();

    const {
        item: originalDataObject,
        setItem,
        isNewItem,
        isBusy,
        setIsBusy,
        isEditable,
    } = useContext<GenericDetailsPageContextType<DataObjectSchema, void>>(GenericDetailsPageContext);

    const {
        currentItem: currentDataObject,
        errors,
        hasNotChanged,
        handleInputPatch,
        handleInputBlur,
        handleInputChange,
        handleInputChangeWithValidation,
        validate,
        reset,
    } = useFormManager<DataObjectSchema>(originalDataObject, YupSchema as any, true);
    const generatedIdFieldRef = useRef<TextFieldElement | null>(null);

    useEffect(() => {
        generatedIdFieldRef.current = null;
    }, [originalDataObject, isNewItem]);

    const changeBlocker = useChangeBlocker(originalDataObject, currentDataObject, undefined, undefined, true);

    useEffect(() => {
        if (isNewItem && location.state != null) {
            handleInputPatch(location.state);
        }
    }, [isNewItem, location, originalDataObject]);

    const confirm = useConfirm();
    const editPermission = isNewItem ? Permission.OBJECT_SCHEMA_CREATE : Permission.OBJECT_SCHEMA_UPDATE;
    const editDisabledTooltip = !isEditable
        ? formatMissingPermissionTooltip(editPermission)
        : undefined;
    const deleteDisabledTooltip = !canDeleteDataObjectSchema
        ? formatMissingPermissionTooltip(Permission.OBJECT_SCHEMA_DELETE)
        : undefined;

    const availableDisplayFields: MultiCheckboxOptions[] = useMemo(() => {
        if (currentDataObject?.schema == null) {
            return [];
        }

        const elems = flattenElements(currentDataObject.schema, true);
        return elems
            .filter(e => isAnyInputElement(e) && AllowedDisplayFieldTypes.includes(e.type) && e.id !== ID_FIELD_ID)
            .map(e => ({
                label: generateComponentTitle(e),
                value: e.id,
            }));
    }, [currentDataObject]);

    if (currentDataObject == null) {
        return (
            <GenericDetailsSkeleton/>
        );
    }

    const idGenOption = IdGenOptions.find(option => option.value === currentDataObject.idGen)?.value ?? ID_GEN_TEMPLATE_OPTION;

    const isUnchangedGeneratedIdField = (field: GroupLayout['children'][number] | undefined) => (
        generatedIdFieldRef.current != null && field != null &&
        // The schema editor clones via JSON, dropping undefined properties even without an edit.
        deepEquals(generatedIdFieldRef.current, JSON.parse(JSON.stringify(field)))
    );

    const handleSave = () => {
        if (currentDataObject == null) {
            return;
        }

        if (isBusy || !isEditable) {
            return;
        }

        const validationResult = validate();

        if (!validationResult) {
            dispatch(showErrorSnackbar('Bitte überprüfen Sie Ihre Eingaben.'));
            return;
        }

        setIsBusy(true);

        if (isNewItem) {
            new DataObjectSchemasApiService(api)
                .create(currentDataObject)
                .then(newDataObjectSchema => {
                    setItem(newDataObjectSchema);
                    reset();

                    dispatch(showSuccessSnackbar('Neues Datenmodell erfolgreich angelegt.'));

                    // use setTimeout instead of useEffect to prevent unnecessary rerender
                    setTimeout(() => {
                        navigate(`/data-models/${newDataObjectSchema.key}`, {replace: true});
                    }, 0);
                })
                .catch(err => {
                    console.error(err);
                    if (isApiError(err) && err.displayableToUser) {
                        dispatch(showErrorSnackbar(err.message));
                    } else {
                        dispatch(showErrorSnackbar('Das Datenmodell konnte nicht gespeichert werden.'));
                    }
                })
                .finally(() => {
                    setIsBusy(false);
                });
        } else {
            new DataObjectSchemasApiService(api)
                .update(currentDataObject.key, currentDataObject)
                .then(updatedDataObjectSchema => {
                    setItem(updatedDataObjectSchema);
                    reset();

                    dispatch(showSuccessSnackbar('Änderungen am Datenmodell erfolgreich gespeichert.'));
                })
                .catch(err => {
                    dispatch(showApiErrorSnackbar(err, 'Das Datenmodell konnte nicht gespeichert werden.'));
                })
                .finally(() => {
                    setIsBusy(false);
                });
        }
    };

    const handleDelete = () => {
        if (originalDataObject == null || isNewItem || !canDeleteDataObjectSchema) {
            return;
        }

        confirm({
            title: 'Datenmodell löschen',
            children: (
                <Typography>
                    Möchten Sie das Datenmodell wirklich löschen?
                    Alle Datenobjekte, die diesem Modell zugeordnet sind, werden ebenfalls gelöscht.
                    Dieser Vorgang kann nicht rückgängig gemacht werden.
                </Typography>
            ),
            confirmButtonText: 'Datenmodell endgültig löschen',
            confirmationText: originalDataObject.key,
            isDestructive: true,
        })
            .then((confirmed) => {
                if (!confirmed) {
                    return;
                }

                setIsBusy(true);

                new DataObjectSchemasApiService(api)
                    .destroy(originalDataObject.key)
                    .then(() => {
                        reset(); // prevent change blocker by resetting unsaved changes
                        navigate('/data-models', {
                            replace: true,
                        });
                        dispatch(showSuccessSnackbar('Das Datenmodell wurde erfolgreich gelöscht.'));
                    })
                    .catch(err => {
                        console.error(err);
                        dispatch(showErrorSnackbar('Beim Löschen des Datenmodells ist ein Fehler aufgetreten. Bitte versuchen Sie es später erneut.'));
                        setIsBusy(false);
                    });
            });
    };

    return (
        <Box>
            <TextFieldComponent
                label="Eindeutiger Bezeichner"
                required
                value={currentDataObject.key}
                onChange={handleInputChange('key')}
                onBlur={handleInputBlur('key')}
                disabled={!isNewItem || isBusy || !isEditable}
                error={errors.key}
                maxCharacters={dataModelKeyLength.max}
                minCharacters={dataModelKeyLength.min}
                hint={dataModelKeyHint}
            />

            <TextFieldComponent
                label="Name"
                required
                value={currentDataObject.name}
                onChange={handleInputChange('name')}
                onBlur={handleInputBlur('name')}
                disabled={isBusy || !isEditable}
                error={errors.name}
                minCharacters={3}
                maxCharacters={96}
                hint="Name des Datenmodells zur internen Identifizierung."
            />

            <TextFieldComponent
                label="Beschreibung"
                required
                value={currentDataObject.description}
                onChange={handleInputChange('description')}
                onBlur={handleInputBlur('description')}
                multiline={true}
                disabled={isBusy || !isEditable}
                error={errors.description}
                minCharacters={10}
                maxCharacters={500}
                hint="Beschreibung des Datenmodells zum besseren Verständnis."
            />

            {
                !isNewItem &&
                <SelectFieldComponent
                    label="ID-Typ"
                    required
                    value={idGenOption}
                    onChange={() => {}}
                    options={IdGenOptions}
                    disabled={true}
                />
            }
            {
                isNewItem &&
                <RadioFieldComponent
                    label="ID-Typ"
                    required
                    value={idGenOption}
                    onChange={(val) => {
                        if (val === ID_GEN_CUSTOM) {
                            const schema = currentDataObject.schema ?? generateElementWithDefaultValues(ElementType.GroupLayout) as GroupLayout;
                            const hasIdField = (schema.children ?? []).some(c => c.id === ID_FIELD_ID);
                            if (hasIdField) {
                                handleInputChange('idGen')(ID_GEN_CUSTOM);
                                return;
                            }

                            const idField = {
                                ...generateElementWithDefaultValues(ElementType.Text),
                                id: ID_FIELD_ID,
                                name: 'ID',
                                label: 'ID',
                                hint: 'Eindeutige ID des Datenobjekts',
                                required: true,
                            } as TextFieldElement;
                            generatedIdFieldRef.current = JSON.parse(JSON.stringify(idField)) as TextFieldElement;
                            handleInputPatch({
                                idGen: ID_GEN_CUSTOM,
                                schema: {
                                    ...schema,
                                    children: [
                                        idField,
                                        ...(schema.children ?? []),
                                    ],
                                },
                            });
                        } else {
                            const idGen = val === ID_GEN_TEMPLATE_OPTION ? '' : (val ?? '');
                            const schema = currentDataObject.schema;
                            const idField = schema?.children?.find(c => c.id === ID_FIELD_ID);
                            if (schema != null && isUnchangedGeneratedIdField(idField)) {
                                handleInputPatch({
                                    idGen,
                                    schema: {...schema, children: schema.children.filter(c => c !== idField)},
                                });
                            } else {
                                handleInputChange('idGen')(idGen);
                            }
                            generatedIdFieldRef.current = null;
                        }
                    }}
                    options={IdGenOptions}
                    disabled={isBusy || !isEditable || !isNewItem}
                />
            }

            {
                idGenOption === ID_GEN_TEMPLATE_OPTION &&
                <TextFieldComponent
                    label="ID-Formatvorlage"
                    required
                    value={currentDataObject.idGen}
                    onChange={handleInputChange('idGen')}
                    onBlur={handleInputBlur('idGen')}
                    error={errors.idGen}
                    minCharacters={3}
                    maxCharacters={identifierTemplateLimits.dataObjectId.templateLength}
                    hint={`${identifierTemplateHint} Bei %I(n) legt n die Mindestanzahl der Ziffern fest. Die Datenobjekt-ID darf höchstens ${identifierTemplateLimits.dataObjectId.identifierLength} Zeichen lang sein. Ein Beispiel ist OBJ-%YYYY-%I(4).`}
                    disabled={isBusy || !isEditable || !isNewItem}
                />
            }

            <Box sx={{my: 3}}>
                <UiDefinitionInputFieldComponent
                    label="UI-Definition"
                    required
                    error={errors.schema}
                    hint="Die UI-Definition legt die Formularelemente zur Erfassung der Datenobjekte sowie deren Anordnung und Eingaberegeln fest."
                    value={currentDataObject.schema}
                    expectedRootType={ElementType.GroupLayout}
                    onChange={(schema) => {
                        const idField = (schema as GroupLayout | null)?.children?.find(c => c.id === ID_FIELD_ID);
                        if (!isUnchangedGeneratedIdField(idField)) {
                            // Once changed or removed by the user, the field is no longer ours to remove.
                            generatedIdFieldRef.current = null;
                        }
                        if (schema == null) {
                            handleInputChangeWithValidation('schema')(undefined);
                        } else {
                            handleInputChangeWithValidation('schema')(schema as GroupLayout);
                        }
                    }}
                    displayContext={ElementDisplayContext.DataObjectSchema}
                    disabled={isBusy || !isEditable}
                    onDerive={(schema, authoredElementValues, derivationOptions) => {
                        const schemasApi = new DataObjectSchemasApiService(api);
                        if (isNewItem || originalDataObject == null) {
                            return schemasApi.deriveNew(schema as GroupLayout, authoredElementValues, derivationOptions);
                        }
                        // The backend only derives an unsaved schema for users who may update it.
                        // Everyone else previews the stored schema.
                        return schemasApi.derive(
                            originalDataObject.key,
                            isEditable ? schema as GroupLayout : null,
                            authoredElementValues,
                            derivationOptions,
                        );
                    }}
                />

                {
                    availableDisplayFields.length > 0 &&
                    <MultiCheckboxComponent
                        label="Anzeigeattribute"
                        hint="Die Werte dieser Felder bzw. Attribute werden in Listenansichten zur Identifizierung angezeigt."
                        value={currentDataObject.displayFields ?? []}
                        onChange={(val) => {
                            handleInputChange('displayFields')(val ?? []);
                        }}
                        options={availableDisplayFields}
                        displayInline
                        disabled={isBusy || !isEditable}
                    />
                }
            </Box>

            <Box
                sx={{
                    display: 'flex',
                    marginTop: 2,
                    gap: 2,
                }}
            >
                <DisabledTooltip
                    title={editDisabledTooltip}
                    disabled={isBusy || hasNotChanged || !isEditable}
                >
                    <Button
                        onClick={handleSave}
                        disabled={isBusy || hasNotChanged || !isEditable}
                        variant="contained"
                        color="primary"
                        startIcon={<SaveOutlinedIcon/>}
                    >
                        Speichern
                    </Button>
                </DisabledTooltip>

                {
                    !isNewItem &&
                    <DisabledTooltip
                        title={deleteDisabledTooltip}
                        disabled={isBusy || !canDeleteDataObjectSchema}
                        wrapperSx={{marginLeft: 'auto'}}
                    >
                        <Button
                            variant="outlined"
                            onClick={handleDelete}
                            disabled={isBusy || !canDeleteDataObjectSchema}
                            color="error"
                            startIcon={<Delete/>}
                        >
                            Löschen
                        </Button>
                    </DisabledTooltip>
                }
            </Box>

            {changeBlocker.dialog}
        </Box>
    );
}
