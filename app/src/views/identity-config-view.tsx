import {getConfigurationErrorMessages} from '../utils/configuration-error-utils';
import {ConfigurationErrorList} from './configuration-error-list';
import {Alert, Box, Button, Chip, Grid, Stack, Typography} from '@mui/material';
import React, {useEffect, useMemo, useState} from 'react';
import {alpha} from '@mui/material/styles';
import {BaseViewProps} from './base-view';
import {IdentityConfigElement, IdentityConfigElementSlot} from '../models/elements/form/input/identity-config-element';
import {IdentityProvidersApiService} from '../modules/identity/identity-providers-api-service';
import {hasDerivableAspects} from '../utils/has-derivable-aspects';
import {IdentityProviderListDTO} from '../modules/identity/models/identity-provider-list-dto';
import {isApiError} from '../models/api-error';
import Add from '@aivot/mui-material-symbols-400-n25-outlined/Add';
import AccountCircle from '@aivot/mui-material-symbols-400-n25-outlined/AccountCircle';
import {generateId} from '../utils/id-utils';
import {TextFieldComponent} from '../components/text-field/text-field-component';
import {CheckboxFieldComponent} from '../components/checkbox-field/checkbox-field-component';
import {ChipInputFieldComponent} from '../components/chip-input-field/chip-input-field-component';
import {RichTextInputComponent} from '../components/rich-text-input-component/rich-text-input-component';
import {IdentityProviderType} from '../modules/identity/enums/identity-provider-type';
import {DialogList, DialogListPropsDialogContentComponent} from '../components/dialog-list/dialog-list';
import {SelectFieldComponent} from '../components/select-field/select-field-component';
import {BundIdAccessLevelOptions} from '../modules/identity/enums/bund-id-access-level';
import {BayernIdAccessLevelOptions} from '../modules/identity/enums/bayern-id-access-level';
import {ShIdAccessLevelOptions} from '../modules/identity/enums/sh-id-access-level';
import {isStringNullOrEmpty} from '../utils/string-utils';
import {ElementEditorSectionHeader} from '../components/element-editor-section-header/element-editor-section-header';
import {FormFieldGroup} from '../components/form-field';
import {FormFieldTokens} from '../theming/form-field-tokens';

export function IdentityConfigView(props: BaseViewProps<IdentityConfigElement, IdentityConfigElementSlot[]>) {
    const {
        element,
        value,
        setValue,
        errors,
        errorDetails,
        isBusy: isGloballyDisabled,
        isDeriving,
    } = props;

    const [providers, setProviders] = useState<IdentityProviderListDTO[]>([]);
    const [providersError, setProvidersError] = useState<string>();
    const [isLoadingProviders, setIsLoadingProviders] = useState(true);

    useEffect(() => {
        setIsLoadingProviders(true);

        new IdentityProvidersApiService()
            .listAll()
            .then((res) => {
                setProviders(res.content);
            })
            .catch((err) => {
                if (isApiError(err) && err.displayableToUser) {
                    setProvidersError(err.message);
                } else {
                    setProvidersError('Beim Abruf der Identitätsanbieter ist ein unbekannter Fehler aufgetreten.');
                }
            })
            .finally(() => {
                setIsLoadingProviders(false);
            });
    }, []);

    const isReadOnly = useMemo(() => {
        return Boolean(element.disabled) || isGloballyDisabled;
    }, [element.disabled, isGloballyDisabled]);

    const isFieldBusy = useMemo(() => {
        return (isDeriving && hasDerivableAspects(element)) || isLoadingProviders;
    }, [element, isDeriving, isLoadingProviders]);

    const Component = useMemo(() => {
        return wrapIdentityConfigSlot(
            providers,
            element.optionalSlotsAllowed !== false,
            !isLoadingProviders && providersError == null,
        );
    }, [providers, element.optionalSlotsAllowed, isLoadingProviders, providersError]);

    const shouldShowEmptyState = (value?.length ?? 0) === 0;
    const messages = [
        ...getConfigurationErrorMessages(element.type, errors, errorDetails),
        ...(providersError ? [providersError] : []),
    ];
    const errorContent = messages.length > 0 ? <ConfigurationErrorList messages={messages}/> : undefined;

    const handleAddSlot = () => {
        if (element.maxSlots != null && element.maxSlots > 0 && (value?.length ?? 0) >= element.maxSlots) {
            return;
        }
        setValue([
            ...(value ?? []),
            {
                id: generateId(10),
                title: null,
                description: null,
                allowsMail: false,
                isOptional: false,
                options: [],
            },
        ]);
    };

    const handleSlotChanged = (edited: IdentityConfigElementSlot, original: IdentityConfigElementSlot) => {
        const slotIndex = value?.indexOf(original);

        if (slotIndex == null || slotIndex < 0) {
            return;
        }

        const changedValue = [
            ...(value ?? []),
        ];
        changedValue[slotIndex] = edited;
        setValue(changedValue);
    };

    const handleDelete = (item: IdentityConfigElementSlot) => {
        const slotIndex = value?.indexOf(item);

        if (slotIndex == null || slotIndex < 0) {
            return;
        }

        const changedValue = [
            ...(value ?? []),
        ];
        changedValue.splice(slotIndex, 1);
        setValue(changedValue);
    };

    return (
        <FormFieldGroup
            id={element.id}
            label={element.label ?? ''}
            hint={element.hint}
            error={errorContent}
            required={element.required ?? false}
            readOnly={isReadOnly}
            busy={isFieldBusy}
            labelAction={(
                <Button
                    size="small"
                    startIcon={<Add/>}
                    disabled={isReadOnly || isFieldBusy || (element.maxSlots != null && element.maxSlots > 0 && (value?.length ?? 0) >= element.maxSlots)}
                    onClick={handleAddSlot}
                >
                    Hinzufügen
                </Button>
            )}
        >

            {
                shouldShowEmptyState &&
                <Box
                    sx={(theme) => ({
                        px: 1.5,
                        py: 0.75,
                        minHeight: FormFieldTokens.controlMinHeight,
                        display: 'flex',
                        alignItems: 'center',
                        borderRadius: 1,
                        border: errors != null || providersError != null
                            ? '1px solid'
                            : '1px dashed',
                        borderColor: errors != null || providersError != null
                            ? theme.palette.error.main
                            : alpha(theme.palette.text.primary, 0.18),
                        textAlign: 'left',
                    })}
                >
                    <Stack
                        direction="row"
                        spacing={1}
                        sx={{
                            alignItems: "center"
                        }}
                    >
                        <AccountCircle
                            sx={{
                                flexShrink: 0,
                                fontSize: 20,
                                color: 'text.secondary',
                            }}
                        />
                        <Typography
                            variant="body2"
                            sx={{
                                color: "text.secondary",
                                minWidth: 0
                            }}>
                            {element.required
                                ? 'Mindestens eine Identität erforderlich.'
                                : 'Keine Identität vorhanden.'}
                        </Typography>
                    </Stack>
                </Box>
            }

            {
                !shouldShowEmptyState &&
                <Stack
                    direction="column"
                    spacing={2}
                >
                    <DialogList
                        dialogTitle="Identität bearbeiten"
                        dialogViewTitle="Identität ansehen"
                        getId={(i) => i.id ?? ''}
                        items={value ?? []}
                        title={getIdentityDisplayName}
                        subTitle={(i) => getIdentityConfigSubtitle(i, isReadOnly || isFieldBusy)}
                        dialogContentComponent={Component}
                        validate={validateIdentityTitle}
                        hasError={(item) => Object.keys(validateIdentityTitle(item)).length > 0}
                        onDialogSave={handleSlotChanged}
                        onDelete={handleDelete}
                        readOnly={isReadOnly}
                        busy={isFieldBusy}
                    />
                </Stack>
            }

        </FormFieldGroup>
    );
}

function wrapIdentityConfigSlot(
    providers: IdentityProviderListDTO[],
    optionalSlotsAllowed: boolean,
    providersLoaded: boolean,
): DialogListPropsDialogContentComponent<IdentityConfigElementSlot> {
    return (props: {
        item: IdentityConfigElementSlot,
        onChange: (item: IdentityConfigElementSlot) => void,
        readOnly?: boolean,
        busy?: boolean;
        validationErrors?: Record<string, string>;
    }) => (
        <IdentityConfigSlot
            item={props.item}
            onChange={props.onChange}
            providers={providers}
            providersLoaded={providersLoaded}
            optionalSlotsAllowed={optionalSlotsAllowed}
            validationErrors={props.validationErrors}
            disabled={props.readOnly || props.busy}
        />
    );
}

function getIdentityConfigSubtitle(item: IdentityConfigElementSlot, isReadonly: boolean): string {
    const optionCount = item.options?.length ?? 0;
    const providerText = optionCount === 1 ? '1 Identitätsanbieter' : `${optionCount} Identitätsanbieter`;

    return [
        item.isOptional === true ? 'Optional' : 'Verpflichtend',
        providerText,
        isReadonly ? 'Zum Anzeigen öffnen' : undefined,
    ]
        .filter((part) => part != null)
        .join(' · ');
}

function getIdentityDisplayName(identity: Pick<IdentityConfigElementSlot, 'title'>): string {
    const title = identity.title?.trim();

    return title != null && title.length > 0 ? title : 'Unbenannte Identität';
}

function IdentityConfigSlot(props: {
    item: IdentityConfigElementSlot;
    onChange: (value: IdentityConfigElementSlot) => void;
    disabled?: boolean;
    providers: IdentityProviderListDTO[];
    providersLoaded: boolean;
    optionalSlotsAllowed: boolean;
    validationErrors?: Record<string, string>;
}) {
    const {
        item,
        onChange,
        disabled = false,
        providers,
        providersLoaded,
        optionalSlotsAllowed,
    } = props;

    const hasAllowedMailAddresses = (item.allowedMailAddresses?.length ?? 0) > 0;

    // A disabled provider stays visible while selected, so it can still be removed from the identity.
    const visibleProviders = providers.filter((provider) => provider.isEnabled || item.options?.some((option) => option.identityProviderKey === provider.key));

    return (
        <Stack
            spacing={3.5}
            sx={{
                pt: 1,
            }}
        >
            <Box>
                <Grid
                    container
                    spacing={2}
                    sx={{
                        alignItems: "flex-start"
                    }}
                >
                    <Grid size={{xs: 12}}>
                        <TextFieldComponent
                            label="Titel"
                            error={props.validationErrors?.title}
                            hint="Dieser Titel wird der ausfüllenden Person angezeigt."
                            value={item.title}
                            onChange={(val) => {
                                onChange({
                                    ...item,
                                    title: val ?? '',
                                });
                            }}
                            required={true}
                            disabled={disabled}
                            muiPassTroughProps={{
                                margin: 'none',
                            }}
                        />
                    </Grid>

                    <Grid size={{xs: 12}}>
                        {/* Customers see the description as written, so it offers no variables. In a form, no process
                            data exists yet when the description is shown. */}
                        <RichTextInputComponent
                            label="Beschreibung"
                            hint="Optionale Beschreibung, die der ausfüllenden Person angezeigt wird. Sie kann erklären, warum eine Anmeldung mit dieser Identität sinnvoll oder notwendig ist."
                            value={item.description}
                            onChange={(val) => {
                                onChange({
                                    ...item,
                                    description: isStringNullOrEmpty(val) ? null : val,
                                });
                            }}
                            disabled={disabled}
                            sx={{
                                mb: 0,
                            }}
                        />
                    </Grid>
                </Grid>
            </Box>

            <Box>
                <Typography
                    variant="h5"
                    component="div"
                    sx={{
                        mb: 2,
                    }}
                >
                    Einstellungen
                </Typography>

                <Grid
                    container
                    spacing={2}
                >
                    {(optionalSlotsAllowed || item.isOptional === true) &&
                        <Grid size={{xs: 12, md: 6}}>
                            <CheckboxFieldComponent
                                label="Optional"
                                hint="Ist eine Identität optional, muss sie nicht angegeben werden."
                                variant="switch"
                                value={item.isOptional ?? false}
                                onChange={(val) => {
                                    onChange({
                                        ...item,
                                        isOptional: val,
                                    });
                                }}
                                sx={{my: 0}}
                                disabled={disabled}
                            />
                        </Grid>
                    }

                    <Grid
                        size={{
                            xs: 12,
                            md: 6,
                        }}
                    >
                        <CheckboxFieldComponent
                            label="E-Mail-Adresse zulassen"
                            hint="Statt einer Anmeldung über einen Identitätsanbieter kann lediglich eine E-Mail-Adresse angegeben werden. Nachrichten werden dann direkt per E-Mail versendet."
                            variant="switch"
                            value={item.allowsMail ?? false}
                            onChange={(val) => {
                                onChange({
                                    ...item,
                                    allowsMail: val,
                                });
                            }}
                            sx={{
                                my: 0,
                            }}
                            disabled={disabled}
                        />
                    </Grid>

                    {
                        item.allowsMail === true &&
                        <>
                            <Grid size={{xs: 12}}>
                                <CheckboxFieldComponent
                                    label="E-Mail-Adresse bestätigen lassen"
                                    hint={hasAllowedMailAddresses
                                        ? 'Die Bestätigung ist immer aktiv, wenn erlaubte E-Mail-Adressen festgelegt sind.'
                                        : 'An die angegebene E-Mail-Adresse wird ein Code gesendet. Die Identität gilt erst nach Eingabe des Codes als angegeben.'}
                                    variant="switch"
                                    value={hasAllowedMailAddresses || (item.requiresMailConfirmation ?? false)}
                                    onChange={(val) => {
                                        onChange({
                                            ...item,
                                            requiresMailConfirmation: val,
                                        });
                                    }}
                                    sx={{my: 0}}
                                    disabled={disabled || hasAllowedMailAddresses}
                                />
                            </Grid>

                            <Grid size={{xs: 12}}>
                                <ChipInputFieldComponent
                                    label="Erlaubte E-Mail-Adressen"
                                    hint="Geben Sie einzelne E-Mail-Adressen oder mit *@beispiel.de alle Adressen einer Domain an. Bei einzelnen E-Mail-Adressen wird vor dem @ zwischen Groß- und Kleinschreibung unterschieden. Andere Adressen erhalten keinen Code. Ohne Eintrag sind alle E-Mail-Adressen erlaubt. Die Liste gilt nicht für Anmeldungen über Identitätsanbieter."
                                    value={item.allowedMailAddresses}
                                    pasteSeparators={['\n', ',', ';']}
                                    onChange={(val) => {
                                        onChange({
                                            ...item,
                                            allowedMailAddresses: val == null || val.length === 0 ? null : val,
                                        });
                                    }}
                                    disabled={disabled}
                                />
                            </Grid>

                            {
                                hasAllowedMailAddresses &&
                                item.isOptional === true &&
                                <Grid size={{xs: 12}}>
                                    <Alert severity="warning">
                                        Diese Identität ist optional. Das Formular kann daher auch ohne eine erlaubte
                                        E-Mail-Adresse genutzt werden.
                                    </Alert>
                                </Grid>
                            }
                        </>
                    }
                </Grid>
            </Box>

            <Box>
                <ElementEditorSectionHeader
                    title="Aktive Identitätsanbieter"
                    variant={"h5"}
                    disableMarginTop
                >
                    Legen Sie fest, welche Anbieter für diese Identität angeboten werden und welches Vertrauensniveau
                    mindestens erforderlich ist.
                </ElementEditorSectionHeader>

                <Grid
                    container
                    spacing={2}
                    sx={{mt: 4}}
                >
                    {providersLoaded && visibleProviders.length === 0 &&
                        <Grid size={{xs: 12}}>
                            <Alert severity="info">
                                Derzeit sind keine Identitätsanbieter aktiv. Daher stehen keine Anbieter zur Auswahl.
                            </Alert>
                        </Grid>}
                    {
                        visibleProviders
                            .map((providerOption) => (
                                <Grid
                                    key={providerOption.key}
                                    size={{
                                        xs: 12,
                                        md: 6,
                                    }}
                                >
                                    <ProviderOption
                                        provider={providerOption}
                                        item={item}
                                        onChange={onChange}
                                        disabled={disabled}
                                    />
                                </Grid>
                            ))

                    }
                </Grid>
            </Box>

            <Box>
                <ElementEditorSectionHeader
                    title="Referenz im Prozess"
                    variant="h5"
                    disableMarginTop
                />

                <Grid container spacing={2}>
                    <Grid size={{xs: 12, md: 6}}>
                        <TextFieldComponent
                            label="Eindeutiger Schlüssel"
                            hint="Über diesen Schlüssel wird die Identität im Prozess referenziert. Er wird automatisch vergeben und kann bei Bedarf angepasst werden."
                            value={item.id}
                            onChange={(val) => {
                                onChange({
                                    ...item,
                                    id: val ?? '',
                                });
                            }}
                            pattern={{
                                regex: '[a-zA-Z0-9_]+',
                                message: 'Der eindeutige Schlüssel darf nur Buchstaben von A bis Z, Zahlen und Unterstriche enthalten.',
                            }}
                            minCharacters={1}
                            maxCharacters={32}
                            muiPassTroughProps={{
                                margin: 'none',
                            }}
                            required={true}
                            disabled={disabled}
                        />
                    </Grid>
                </Grid>
            </Box>
        </Stack>
    );
}

function ProviderOption(props: {
    provider: IdentityProviderListDTO;
    item: IdentityConfigElementSlot;
    onChange: (value: IdentityConfigElementSlot) => void;
    disabled: boolean;
}) {
    const {
        provider: provider,
        item,
        onChange,
        disabled,
    } = props;

    const relatedOption = item.options?.find(opt => opt.identityProviderKey === provider.key);
    const selected = relatedOption != null;

    const handleToggle = (checked: boolean) => {
        if (checked) {
            onChange({
                ...item,
                options: [
                    ...(item.options ?? []),
                    {
                        identityProviderKey: provider.key,
                        additionalScopes: [],
                    },
                ],
            });
        } else {
            onChange({
                ...item,
                options: (item.options ?? [])
                    .filter(i => i.identityProviderKey !== provider.key),
            });
        }
    };

    const handleScopesChange = (scopeValue: string | null) => {
        onChange({
            ...item,
            options: (item.options ?? [])
                .map((opt) =>
                    opt.identityProviderKey === provider.key
                        ? {
                            ...opt,
                            additionalScopes: scopeValue == null ? [] : [scopeValue],
                        }
                        : opt,
                ),
        });
    };

    return (
        <Stack
            direction="column"
            spacing={1.5}
            sx={{
                height: '100%',
                p: 1.5,
                border: '1px solid',
                borderColor: 'divider',
                borderRadius: 1,
            }}
        >
            <CheckboxFieldComponent
                label={provider.name}
                labelAction={!provider.isEnabled
                    ? <Chip label="Deaktiviert" size="small" color="warning" variant="outlined"/>
                    : provider.isTestProvider ? <Chip label="Testsystem" size="small" color="info" variant="outlined"/> : undefined}
                hint={!provider.isEnabled
                    ? 'Dieser Identitätsanbieter ist deaktiviert und wird Beteiligten nicht angeboten.'
                    : provider.isTestProvider ? 'Dieser Identitätsanbieter ist für Tests vorgesehen.' : undefined}
                value={selected}
                onChange={handleToggle}
                variant="switch"
                disabled={disabled}
            />
            {
                selected &&
                provider.type === IdentityProviderType.BayernID &&
                <SelectFieldComponent
                    label="Mindest-Vertrauensniveau"
                    value={relatedOption?.additionalScopes?.[0]}
                    onChange={handleScopesChange}
                    options={BayernIdAccessLevelOptions}
                    required={true}
                    disabled={disabled}
                />
            }
            {
                selected &&
                provider.type === IdentityProviderType.BundID &&
                <SelectFieldComponent
                    label="Mindest-Vertrauensniveau"
                    value={relatedOption?.additionalScopes?.[0]}
                    onChange={handleScopesChange}
                    options={BundIdAccessLevelOptions}
                    required={true}
                    disabled={disabled}
                />
            }
            {
                selected &&
                provider.type === IdentityProviderType.SHID &&
                <SelectFieldComponent
                    label="Mindest-Vertrauensniveau"
                    value={relatedOption?.additionalScopes?.[0]}
                    onChange={handleScopesChange}
                    options={ShIdAccessLevelOptions}
                    required={true}
                    disabled={disabled}
                />
            }
        </Stack>
    );
}

function validateIdentityTitle(item: IdentityConfigElementSlot): Record<string, string> {
    return item.title?.trim() ? {} : {title: 'Geben Sie einen Titel für die Identität an.'};
}
