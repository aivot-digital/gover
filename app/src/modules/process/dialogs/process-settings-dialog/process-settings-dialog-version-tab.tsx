import {sortThemesByName} from '../../../themes/utils/sort-themes-by-name';
import {CaseNumberType} from '../../enums/case-number-type';
import React, {forwardRef, useCallback, useEffect, useImperativeHandle, useMemo, useState} from 'react';
import {Alert, Box, Grid, Skeleton, Stack} from '@mui/material';
import {ProcessVersionEntity} from '../../entities/process-version-entity';
import {ElementEditorSectionHeader} from '../../../../components/element-editor-section-header/element-editor-section-header';
import {TextFieldComponent} from '../../../../components/text-field/text-field-component';
import {RadioFieldComponent} from '../../../../components/radio-field/radio-field-component';
import {identifierTemplateHint, identifierTemplateLimits, validateIdentifierTemplate} from '../../../../utils/identifier-template-utils';
import {ProcessStatus} from '../../enums/process-status';
import {deepEquals} from '../../../../utils/equality-utils';
import {ProcessDefinitionVersionApiService} from '../../services/process-definition-version-api-service';
import {useAppDispatch} from '../../../../hooks/use-app-dispatch';
import {showApiErrorSnackbar, showSuccessSnackbar} from '../../../../slices/snackbar-slice';
import {RichTextInputComponent} from '../../../../components/rich-text-input-component/rich-text-input-component';
import {VDepartmentShadowedEntity} from '../../../departments/entities/v-department-shadowed-entity';
import {DepartmentSelectField} from '../../../departments/components/department-select-field';
import {type ThemeResponseDTO} from '../../../themes/models/theme';
import {SelectFieldComponent} from '../../../../components/select-field/select-field-component';
import {type SelectFieldComponentOption} from '../../../../components/select-field/select-field-component-option';
import {Hint} from '../../../../components/hint/hint';
import {NumberFieldComponent} from '../../../../components/number-field/number-field-component';
import {RetentionTimeUnit} from '../../enums/retention-time-unit';
import {formatNumToGermanNum} from '../../../../utils/format-german-numbers';

interface ProcessSettingsDialogVersionTabProps {
    readOnly?: boolean;
    open: boolean;
    version: ProcessVersionEntity;
    departments: VDepartmentShadowedEntity[];
    themes: ThemeResponseDTO[] | null;
    onVersionChange: (version: ProcessVersionEntity) => void;
    onUnsavedChangesChange?: (hasUnsavedChanges: boolean) => void;
    onSavingChange?: (isSaving: boolean) => void;
    onValidationErrorChange?: (hasValidationError: boolean) => void;
}

export interface ProcessSettingsDialogVersionTabHandle {
    save: () => void;
    reset: () => void;
}

const caseNumberTypeOptions = [
    {
        label: 'Kompakte Zufallskennung (Crockford Base32)',
        subLabel:
            'Empfohlen. Zwölf zufällige Buchstaben und Ziffern, übersichtlich gruppiert, zum Beispiel 7K3M-9X2Q-4R8T. Leicht verwechselbare Buchstaben wie O, I und L werden nicht verwendet. Das erleichtert das Ablesen und Weitergeben, etwa am Telefon. Bei der Suche sind Groß- und Kleinschreibung sowie Bindestriche unerheblich.',
        value: CaseNumberType.CrockfordBase32,
    },
    {
        label: 'Zufällige Kennung (UUID v4)',
        subLabel:
            'Zufällig erzeugte Kennung mit 36 Zeichen einschließlich Bindestrichen. Sie enthält keinen Erstellungszeitpunkt.',
        value: CaseNumberType.UuidV4,
    },
    {
        label: 'Zeitlich sortierbare Kennung (UUID v7)',
        subLabel:
            'Kennung mit 36 Zeichen einschließlich Bindestrichen, die Erstellungszeitpunkt und Zufallswerte verbindet. Kennungen dieses Typs lassen sich nach ihrer Erstellungszeit sortieren.',
        value: CaseNumberType.UuidV7,
    },
    {
        label: 'Eigene Formatvorlage',
        subLabel:
            'Kennung mit selbst festgelegtem Aufbau, beispielsweise aus einem Präfix, dem Jahr und einem Zähler.',
        value: CaseNumberType.Template,
    },
];

const caseNumberCounterHint = 'Vorgänge mit demselben ausgewerteten Text vor und nach dem Zähler und derselben Stellenbreite ' +
    'zählen über Prozesse und Prozessversionen hinweg gemeinsam. Gibt es für eine Kombination noch keine Kennung, beginnt ihr Zähler bei 1. ' +
    'Das kann bei einem Minutenwechsel passieren, wenn die Vorlage %m enthält. Vorhandene Testvorgänge zählen mit.';

const PROCESS_VERSION_NOTES_MAX_LENGTH = 2048;
// Matches the backend bounds, which equal those of task deadlines.
const MAX_INSTANCE_DEADLINE_DAYS = 3652;
const MAX_RETENTION_TIME_VALUES: Record<RetentionTimeUnit, number> = {
    [RetentionTimeUnit.Days]: 36_524,
    [RetentionTimeUnit.Weeks]: 5_217,
    [RetentionTimeUnit.Months]: 1_200,
    [RetentionTimeUnit.Years]: 100,
};
const retentionTimeUnitOptions: SelectFieldComponentOption<RetentionTimeUnit>[] = [
    {value: RetentionTimeUnit.Days, label: 'Tage'},
    {value: RetentionTimeUnit.Weeks, label: 'Wochen'},
    {value: RetentionTimeUnit.Months, label: 'Monate'},
    {value: RetentionTimeUnit.Years, label: 'Jahre'},
];

export const ProcessSettingsDialogVersionTab = forwardRef<
    ProcessSettingsDialogVersionTabHandle,
    ProcessSettingsDialogVersionTabProps
>(function ProcessSettingsDialogVersionTab(props, ref) {
    const dispatch = useAppDispatch();

    const {
        open,
        readOnly = false,
        version,
        departments,
        themes,
        onVersionChange,
        onUnsavedChangesChange,
        onSavingChange,
        onValidationErrorChange,
    } = props;

    const [draft, setDraft] = useState<ProcessVersionEntity>(version);
    const [isSaving, setIsSaving] = useState(false);
    const [numberInputRevision, setNumberInputRevision] = useState(0);
    const [caseNumberTemplateHasBlurred, setCaseNumberTemplateHasBlurred] = useState(false);

    const isEditable = version.status === ProcessStatus.Drafted && !readOnly;
    const caseNumberType = draft.caseNumberType;
    const themeOptions = useMemo<SelectFieldComponentOption[]>(() => {
        return sortThemesByName(themes ?? []).map((theme) => ({
            value: theme.id.toString(),
            label: theme.name,
        }));
    }, [themes]);
    const departmentsById = useMemo(() => {
        return new Map(departments.map((department) => [department.id, department]));
    }, [departments]);
    const getDepartmentById = (departmentId: number | null | undefined) => {
        return departmentId != null ? departmentsById.get(departmentId) : undefined;
    };
    const legalSupportDepartment = getDepartmentById(draft.legalSupportDepartmentId);
    const technicalSupportDepartment = getDepartmentById(draft.technicalSupportDepartmentId);
    const imprintDepartment = getDepartmentById(draft.imprintDepartmentId);
    const privacyDepartment = getDepartmentById(draft.privacyDepartmentId);
    const accessibilityDepartment = getDepartmentById(draft.accessibilityDepartmentId);

    useEffect(() => {
        if (open) {
            setDraft(version);
            setNumberInputRevision((revision) => revision + 1);
            setCaseNumberTemplateHasBlurred(false);
        }
    }, [open, version]);

    const publicTitleError = useMemo(() => {
        const title = draft.publicTitle.trim();

        if (title.length === 0) {
            return 'Bitte geben Sie eine öffentliche Bezeichnung an.';
        }

        if (title.length < 3) {
            return 'Die öffentliche Bezeichnung muss mindestens 3 Zeichen lang sein.';
        }

        if (title.length > 96) {
            return 'Die öffentliche Bezeichnung darf maximal 96 Zeichen lang sein.';
        }

        return undefined;
    }, [draft.publicTitle]);

    const caseNumberTemplateError = useMemo(() => {
        if (caseNumberType !== CaseNumberType.Template) {
            return undefined;
        }

        return validateIdentifierTemplate(draft.caseNumberTemplate?.trim(), 'caseNumber');
    }, [caseNumberType, draft.caseNumberTemplate]);

    const notesError = useMemo(() => {
        if ((draft.notes?.length ?? 0) > PROCESS_VERSION_NOTES_MAX_LENGTH) {
            return `Die Notizen dürfen maximal ${PROCESS_VERSION_NOTES_MAX_LENGTH} Zeichen lang sein.`;
        }

        return undefined;
    }, [draft.notes]);

    // Drafts may be saved without a retention period; publication requires one (enforced by the backend).
    // Once either part is entered, both are needed.
    const hasRetentionInput = draft.retentionTimeValue != null || draft.retentionTimeUnit != null;

    const retentionTimeValueError = useMemo(() => {
        const value = draft.retentionTimeValue;
        if (!isEditable || (value == null && draft.retentionTimeUnit == null)) {
            return undefined;
        }
        if (value == null) {
            return 'Geben Sie eine Aufbewahrungsdauer an.';
        }
        if (!Number.isInteger(value) || value < 1) {
            return 'Die Aufbewahrungsdauer muss eine positive ganze Zahl sein.';
        }
        if (draft.retentionTimeUnit != null && value > MAX_RETENTION_TIME_VALUES[draft.retentionTimeUnit]) {
            const unit = retentionTimeUnitOptions.find((option) => option.value === draft.retentionTimeUnit);
            return `Die Aufbewahrungsdauer darf maximal ${formatNumToGermanNum(MAX_RETENTION_TIME_VALUES[draft.retentionTimeUnit])} ${unit?.label} betragen.`;
        }
        return undefined;
    }, [draft.retentionTimeValue, draft.retentionTimeUnit, isEditable]);

    const retentionTimeUnitError = isEditable && draft.retentionTimeUnit == null && draft.retentionTimeValue != null
        ? 'Wählen Sie eine Zeiteinheit für die Aufbewahrungsfrist aus.'
        : undefined;

    const instanceDeadlineDaysError = useMemo(() => {
        const value = draft.instanceDeadlineDays;
        if (!isEditable || value == null) {
            return undefined;
        }
        if (!Number.isInteger(value) || value < 1 || value > MAX_INSTANCE_DEADLINE_DAYS) {
            return `Die Bearbeitungsfrist muss zwischen 1 und ${formatNumToGermanNum(MAX_INSTANCE_DEADLINE_DAYS)} Tagen liegen.`;
        }
        return undefined;
    }, [draft.instanceDeadlineDays, isEditable]);

    const hasValidationError = publicTitleError != null || caseNumberTemplateError != null || notesError != null
        || retentionTimeValueError != null || retentionTimeUnitError != null || instanceDeadlineDaysError != null;

    const hasUnsavedChanges = useMemo(() => {
        return !deepEquals(
            {
                publicTitle: version.publicTitle,
                caseNumberType: version.caseNumberType,
                caseNumberTemplate: version.caseNumberTemplate,
                notes: version.notes,
                retentionTimeValue: version.retentionTimeValue,
                retentionTimeUnit: version.retentionTimeUnit,
                instanceDeadlineDays: version.instanceDeadlineDays,
                themeId: version.themeId,
                legalSupportDepartmentId: version.legalSupportDepartmentId,
                technicalSupportDepartmentId: version.technicalSupportDepartmentId,
                imprintDepartmentId: version.imprintDepartmentId,
                privacyDepartmentId: version.privacyDepartmentId,
                accessibilityDepartmentId: version.accessibilityDepartmentId,
                processSpecificPrivacyStatement: version.processSpecificPrivacyStatement,
                processSpecificAccessibilityStatement: version.processSpecificAccessibilityStatement,
            },
            {
                publicTitle: draft.publicTitle,
                caseNumberType: draft.caseNumberType,
                caseNumberTemplate: draft.caseNumberTemplate,
                notes: draft.notes,
                retentionTimeValue: draft.retentionTimeValue,
                retentionTimeUnit: draft.retentionTimeUnit,
                instanceDeadlineDays: draft.instanceDeadlineDays,
                themeId: draft.themeId,
                legalSupportDepartmentId: draft.legalSupportDepartmentId,
                technicalSupportDepartmentId: draft.technicalSupportDepartmentId,
                imprintDepartmentId: draft.imprintDepartmentId,
                privacyDepartmentId: draft.privacyDepartmentId,
                accessibilityDepartmentId: draft.accessibilityDepartmentId,
                processSpecificPrivacyStatement: draft.processSpecificPrivacyStatement,
                processSpecificAccessibilityStatement: draft.processSpecificAccessibilityStatement,
            },
        );
    }, [
        draft.accessibilityDepartmentId,
        draft.caseNumberType,
        draft.caseNumberTemplate,
        draft.imprintDepartmentId,
        draft.instanceDeadlineDays,
        draft.legalSupportDepartmentId,
        draft.notes,
        draft.retentionTimeValue,
        draft.retentionTimeUnit,
        draft.privacyDepartmentId,
        draft.processSpecificAccessibilityStatement,
        draft.processSpecificPrivacyStatement,
        draft.publicTitle,
        draft.technicalSupportDepartmentId,
        draft.themeId,
        version.accessibilityDepartmentId,
        version.caseNumberType,
        version.caseNumberTemplate,
        version.imprintDepartmentId,
        version.instanceDeadlineDays,
        version.legalSupportDepartmentId,
        version.notes,
        version.retentionTimeValue,
        version.retentionTimeUnit,
        version.privacyDepartmentId,
        version.processSpecificAccessibilityStatement,
        version.processSpecificPrivacyStatement,
        version.publicTitle,
        version.technicalSupportDepartmentId,
        version.themeId,
    ]);

    useEffect(() => {
        onUnsavedChangesChange?.(hasUnsavedChanges);
    }, [hasUnsavedChanges, onUnsavedChangesChange]);

    useEffect(() => {
        return () => {
            onUnsavedChangesChange?.(false);
        };
    }, [onUnsavedChangesChange]);

    useEffect(() => {
        onSavingChange?.(isSaving);
    }, [isSaving, onSavingChange]);

    useEffect(() => {
        return () => {
            onSavingChange?.(false);
        };
    }, [onSavingChange]);

    useEffect(() => {
        onValidationErrorChange?.(hasValidationError);
    }, [hasValidationError, onValidationErrorChange]);

    useEffect(() => {
        return () => {
            onValidationErrorChange?.(false);
        };
    }, [onValidationErrorChange]);

    const handleSave = useCallback(() => {
        if (!isEditable || !hasUnsavedChanges || isSaving || hasValidationError) {
            return;
        }

        const nextVersion: ProcessVersionEntity = {
            ...version,
            publicTitle: draft.publicTitle.trim(),
            caseNumberType,
            caseNumberTemplate:
                caseNumberType === CaseNumberType.Template ? (draft.caseNumberTemplate?.trim() ?? '') : null,
            notes: draft.notes?.trim() === '' ? null : (draft.notes?.trim() ?? null),
            retentionTimeValue: draft.retentionTimeValue,
            retentionTimeUnit: draft.retentionTimeUnit,
            instanceDeadlineDays: draft.instanceDeadlineDays ?? null,
            themeId: draft.themeId,
            legalSupportDepartmentId: draft.legalSupportDepartmentId,
            technicalSupportDepartmentId: draft.technicalSupportDepartmentId,
            imprintDepartmentId: draft.imprintDepartmentId,
            privacyDepartmentId: draft.privacyDepartmentId,
            accessibilityDepartmentId: draft.accessibilityDepartmentId,
            processSpecificPrivacyStatement:
                draft.processSpecificPrivacyStatement?.trim() === ''
                    ? null
                    : (draft.processSpecificPrivacyStatement?.trim() ?? null),
            processSpecificAccessibilityStatement:
                draft.processSpecificAccessibilityStatement?.trim() === ''
                    ? null
                    : (draft.processSpecificAccessibilityStatement?.trim() ?? null),
        };

        setIsSaving(true);

        new ProcessDefinitionVersionApiService()
            .update(
                {
                    processDefinitionId: version.processId,
                    processDefinitionVersion: version.processVersion,
                },
                nextVersion,
            )
            .then((updatedVersion) => {
                onVersionChange(updatedVersion);
                setDraft(updatedVersion);
                dispatch(showSuccessSnackbar('Die versionsspezifischen Einstellungen wurden gespeichert.'));
            })
            .catch((error) => {
                dispatch(
                    showApiErrorSnackbar(
                        error,
                        'Die versionsspezifischen Einstellungen konnten nicht gespeichert werden.',
                    ),
                );
            })
            .finally(() => {
                setIsSaving(false);
            });
    }, [
        caseNumberType,
        dispatch,
        draft,
        hasUnsavedChanges,
        hasValidationError,
        isEditable,
        isSaving,
        onVersionChange,
        version,
    ]);

    const handleReset = useCallback(() => {
        setDraft(version);
        // NumberFieldComponent buffers its displayed text independently of the draft value.
        setNumberInputRevision((revision) => revision + 1);
        setCaseNumberTemplateHasBlurred(false);
    }, [version]);

    useImperativeHandle(
        ref,
        () => ({
            save: handleSave,
            reset: handleReset,
        }),
        [handleReset, handleSave],
    );

    return (
        <Stack spacing={3}>
            <ElementEditorSectionHeader
                title="Versionsspezifische Einstellungen"
                variant="h5"
                disableMarginTop
                maxWidth={680}
            >
                Die Angaben gelten für diese Prozessversion. Im Testmodus werden gespeicherte Änderungen bereits
                verwendet; für die öffentliche Nutzung gelten sie nach der Veröffentlichung.
            </ElementEditorSectionHeader>

            {version.status !== ProcessStatus.Drafted && (
                <Alert severity="info">
                    Versionsspezifische Einstellungen können nur in Entwurfsversionen geändert werden.
                </Alert>
            )}

            <TextFieldComponent
                label="Öffentliche Bezeichnung"
                value={draft.publicTitle}
                onChange={(val) => {
                    setDraft({
                        ...draft,
                        publicTitle: val ?? '',
                    });
                }}
                required
                disabled={!isEditable || isSaving}
                error={publicTitleError}
                minCharacters={3}
                maxCharacters={96}
                hint="Diese Bezeichnung wird öffentlich im Kontext der Prozessversion verwendet. Formulare können z. B. darauf zurückfallen, wenn das Formular-Prozesselement keine eigene öffentliche Bezeichnung hat."
            />

            <RichTextInputComponent
                label="Notizen zu dieser Prozessversion"
                value={draft.notes}
                onChange={(val) => {
                    setDraft({
                        ...draft,
                        notes: val,
                    });
                }}
                disabled={!isEditable || isSaving}
                error={notesError}
                hint="Halten Sie übergreifende Hinweise zur aktuell geöffneten Prozessversion fest, z. B. offene Punkte, Annahmen oder spätere Ergänzungen der Prozesskonfiguration."
            />

            <ElementEditorSectionHeader
                title="Bearbeitungsfrist"
                variant="h6"
                disableMarginTop
                disableMarginBottom
                maxWidth={680}
            >
                Die Frist beginnt mit dem Eingang eines Vorgangs und wird in Kalendertagen gezählt. Sobald 75 % der
                Frist verstrichen sind, wird der Vorgang als bald fällig hervorgehoben, nach Fristablauf als überschritten. Eine
                Überschreitung hat keine Auswirkungen auf den Prozessablauf. Fristen einzelner Aufgaben gelten
                unabhängig davon.
            </ElementEditorSectionHeader>

            <Box sx={{maxWidth: 680}}>
                <NumberFieldComponent
                    key={`instance-deadline-${numberInputRevision}`}
                    label="Bearbeitungsfrist"
                    hint="Ohne Angabe gilt für Vorgänge dieser Prozessversion keine Bearbeitungsfrist."
                    suffix={draft.instanceDeadlineDays === 1 ? 'Tag' : 'Tage'}
                    value={draft.instanceDeadlineDays}
                    onChange={(value) => {
                        setDraft({...draft, instanceDeadlineDays: value ?? null});
                    }}
                    decimalPlaces={0}
                    minValue={1}
                    maxValue={MAX_INSTANCE_DEADLINE_DAYS}
                    error={instanceDeadlineDaysError}
                    disabled={!isEditable || isSaving}
                />
            </Box>

            <ElementEditorSectionHeader
                title="Aufbewahrungsfrist"
                variant="h6"
                disableMarginTop
                disableMarginBottom
                maxWidth={680}
            >
                Nach Abschluss eines Vorgangs bleibt dieser für die angegebene Dauer gespeichert.
                Ist die Frist abgelaufen, werden der Vorgang und alle zugehörigen Anlagen gelöscht.
                In Prozesselementen der Kategorie Abschluss kann je nach Prozesspfad eine abweichende Frist festgelegt werden.
                Vor der Veröffentlichung muss eine Aufbewahrungsfrist festgelegt sein.
            </ElementEditorSectionHeader>

            <Grid container spacing={2} sx={{maxWidth: 680}}>
                <Grid size={{xs: 12, md: 6}}>
                    <NumberFieldComponent
                        key={numberInputRevision}
                        label="Aufbewahrungsdauer"
                        value={draft.retentionTimeValue}
                        onChange={(value) => {
                            setDraft({...draft, retentionTimeValue: value});
                        }}
                        decimalPlaces={0}
                        minValue={1}
                        maxValue={draft.retentionTimeUnit == null ? undefined : MAX_RETENTION_TIME_VALUES[draft.retentionTimeUnit]}
                        required={isEditable && hasRetentionInput}
                        showOptionalIndicator={false}
                        error={retentionTimeValueError}
                        disabled={!isEditable || isSaving}
                    />
                </Grid>
                <Grid size={{xs: 12, md: 6}}>
                    <SelectFieldComponent<RetentionTimeUnit>
                        label="Zeiteinheit"
                        value={draft.retentionTimeUnit}
                        onChange={(unit) => {
                            setDraft({...draft, retentionTimeUnit: unit});
                        }}
                        options={retentionTimeUnitOptions}
                        required={isEditable && hasRetentionInput}
                        showOptionalIndicator={false}
                        error={retentionTimeUnitError}
                        disabled={!isEditable || isSaving}
                    />
                </Grid>
            </Grid>

            <ElementEditorSectionHeader
                title="Erscheinungsbild"
                variant="h6"
                disableMarginTop
                disableMarginBottom
                maxWidth={680}
            >
                Das ausgewählte Erscheinungsbild gilt für die Formulare und Ansichten für Beteiligte dieser Prozessversion.
            </ElementEditorSectionHeader>

            <Box
                sx={{
                    maxWidth: 680,
                }}
            >
                {themes == null && (
                    <Skeleton
                        width="100%"
                        height={80}
                    />
                )}
                {themes != null && (
                    <SelectFieldComponent
                        label="Erscheinungsbild"
                        value={draft.themeId?.toString() ?? null}
                        onChange={(value) => {
                            setDraft({
                                ...draft,
                                themeId: value != null ? parseInt(value) : null,
                            });
                        }}
                        externalAction={
                            <Hint
                                summary="Sie können ein abweichendes Erscheinungsbild für die Formulare und Ansichten für Beteiligte dieser Prozessversion auswählen."
                                detailsTitle="Erscheinungsbild"
                                details={
                                    <>
                                        <p>
                                            Erscheinungsbilder werden nach folgendem Prioritätsprinzip angewendet. Der
                                            erste passende Eintrag in der folgenden Liste wird verwendet:
                                        </p>
                                        <ol>
                                            <li>Das Erscheinungsbild der Prozessversion</li>
                                            <li>
                                                Das Erscheinungsbild der verantwortlichen Organisationseinheit (nur in
                                                Formularen)
                                            </li>
                                            <li>
                                                Das Erscheinungsbild der betreuenden Organisationseinheit (nur in
                                                Formularen)
                                            </li>
                                            <li>Das Erscheinungsbild der verwaltenden Organisationseinheit</li>
                                            <li>Das globale Erscheinungsbild der Prosuna-Instanz</li>
                                        </ol>
                                        <p>
                                            Das Erscheinungsbild legt Farben, Logo und Favicon der Formulare und Ansichten für Beteiligte dieser
                                            Prozessversion fest.
                                        </p>
                                    </>
                                }
                            />
                        }
                        options={themeOptions}
                        disabled={!isEditable || isSaving}
                    />
                )}
            </Box>

            <ElementEditorSectionHeader
                title="Rechtliche Angaben"
                variant="h6"
                disableMarginTop
                disableMarginBottom
                maxWidth={680}
            >
                Rechtstexte werden auf Ebene der Organisationseinheiten hinterlegt und verwaltet. Diese Angaben gelten
                für alle Formulare dieser Prozessversion.
            </ElementEditorSectionHeader>

            <Grid
                container
                spacing={2}
            >
                <Grid
                    size={{
                        xs: 12,
                        lg: 4,
                    }}
                >
                    <DepartmentSelectField
                        label="Text für das Impressum"
                        value={imprintDepartment ?? null}
                        onChange={(department) => {
                            setDraft({
                                ...draft,
                                imprintDepartmentId: department?.id ?? null,
                            });
                        }}
                        required
                        disabled={!isEditable || isSaving}
                    />
                </Grid>
                <Grid
                    size={{
                        xs: 12,
                        lg: 4,
                    }}
                >
                    <DepartmentSelectField
                        label="Allgemeiner Teil der Datenschutzerklärung"
                        value={privacyDepartment ?? null}
                        onChange={(department) => {
                            setDraft({
                                ...draft,
                                privacyDepartmentId: department?.id ?? null,
                            });
                        }}
                        required
                        disabled={!isEditable || isSaving}
                    />
                </Grid>
                <Grid
                    size={{
                        xs: 12,
                        lg: 4,
                    }}
                >
                    <DepartmentSelectField
                        label="Allgemeiner Teil der Barrierefreiheitserklärung"
                        value={accessibilityDepartment ?? null}
                        onChange={(department) => {
                            setDraft({
                                ...draft,
                                accessibilityDepartmentId: department?.id ?? null,
                            });
                        }}
                        required
                        disabled={!isEditable || isSaving}
                    />
                </Grid>
                <Grid
                    size={{
                        xs: 12,
                        lg: 6,
                    }}
                >
                    <RichTextInputComponent
                        label="Prozessspezifischer Teil der Datenschutzerklärung"
                        value={draft.processSpecificPrivacyStatement}
                        hint="Beschreiben Sie hier die prozessspezifischen Datenschutzinformationen nach Art. 13 DSGVO, insbesondere konkret verarbeitete Daten, Zwecke, Rechtsgrundlagen, Empfänger, Speicherdauer und verantwortliche Stellen."
                        onChange={(value) => {
                            setDraft({
                                ...draft,
                                processSpecificPrivacyStatement: value,
                            });
                        }}
                        disabled={!isEditable || isSaving}
                    />
                </Grid>
                <Grid
                    size={{
                        xs: 12,
                        lg: 6,
                    }}
                >
                    <RichTextInputComponent
                        label="Prozessspezifischer Teil der Barrierefreiheitserklärung"
                        value={draft.processSpecificAccessibilityStatement}
                        onChange={(value) => {
                            setDraft({
                                ...draft,
                                processSpecificAccessibilityStatement: value,
                            });
                        }}
                        disabled={!isEditable || isSaving}
                    />
                </Grid>
            </Grid>

            <ElementEditorSectionHeader
                title="Kontakte"
                variant="h6"
                disableMarginTop
                disableMarginBottom
                maxWidth={680}
            >
                Kontaktinformationen werden auf Ebene der Organisationseinheit hinterlegt und verwaltet. Diese Angaben
                gelten für alle Formulare dieser Prozessversion.
            </ElementEditorSectionHeader>

            <Grid
                container
                spacing={2}
            >
                <Grid
                    size={{
                        xs: 12,
                        lg: 6,
                    }}
                >
                    <DepartmentSelectField
                        label="Fachlicher Support"
                        value={legalSupportDepartment ?? null}
                        onChange={(department) => {
                            setDraft({
                                ...draft,
                                legalSupportDepartmentId: department?.id ?? null,
                            });
                        }}
                        required
                        disabled={!isEditable || isSaving}
                    />
                </Grid>
                <Grid
                    size={{
                        xs: 12,
                        lg: 6,
                    }}
                >
                    <DepartmentSelectField
                        label="Technischer Support"
                        value={technicalSupportDepartment ?? null}
                        onChange={(department) => {
                            setDraft({
                                ...draft,
                                technicalSupportDepartmentId: department?.id ?? null,
                            });
                        }}
                        required
                        disabled={!isEditable || isSaving}
                    />
                </Grid>
            </Grid>

            <ElementEditorSectionHeader
                title="Vorgangskennung"
                variant="h6"
                disableMarginTop
                disableMarginBottom
                maxWidth={680}
            >
                Legen Sie fest, wie neue Vorgänge dieser Version eine Vorgangskennung erhalten.
            </ElementEditorSectionHeader>

            <RadioFieldComponent
                label="Typ der Vorgangskennung"
                value={caseNumberType}
                onChange={(val) => {
                    if (val == null) return;
                    setCaseNumberTemplateHasBlurred(false);
                    setDraft({
                        ...draft,
                        caseNumberType: val as CaseNumberType,
                        caseNumberTemplate: val === CaseNumberType.Template ? (draft.caseNumberTemplate ?? '') : null,
                    });
                }}
                options={caseNumberTypeOptions}
                required
                disabled={!isEditable || isSaving}
            />

            {caseNumberType === CaseNumberType.Template && (
                <TextFieldComponent
                    label="Formatvorlage für die Vorgangskennung"
                    value={draft.caseNumberTemplate}
                    onChange={(val) => {
                        setDraft({
                            ...draft,
                            caseNumberTemplate: val ?? '',
                        });
                    }}
                    onBlur={() => setCaseNumberTemplateHasBlurred(true)}
                    required
                    disabled={!isEditable || isSaving}
                    error={caseNumberTemplateHasBlurred || draft.caseNumberTemplate?.trim()
                        ? caseNumberTemplateError
                        : undefined}
                    maxCharacters={identifierTemplateLimits.caseNumber.templateLength}
                    hint={`${identifierTemplateHint} Die Vorgangskennung darf höchstens ${identifierTemplateLimits.caseNumber.identifierLength} Zeichen lang sein. Ein Beispiel ist VG-%YYYY-%I(6). ${caseNumberCounterHint}`}
                />
            )}
        </Stack>
    );
});
