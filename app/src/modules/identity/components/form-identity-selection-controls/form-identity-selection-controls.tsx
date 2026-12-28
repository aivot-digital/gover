import CheckCircle from '@aivot/mui-material-symbols-400-n25-outlined/CheckCircle';
import SwapHoriz from '@aivot/mui-material-symbols-400-n25-outlined/SwapHoriz';
import Mail from '@aivot/mui-material-symbols-400-n25-outlined/Mail';
import {
    Alert,
    Box,
    Button,
    Divider,
    FormControl,
    FormControlLabel,
    FormLabel,
    Radio,
    RadioGroup,
    Stack,
    TextField,
    Typography,
} from '@mui/material';
import {forwardRef, useCallback, useEffect, useImperativeHandle, useState} from 'react';
import type {AuthoredElementValues, DerivedRuntimeElementData} from '../../../../models/element-data';
import {createDerivedRuntimeElementData} from '../../../../models/element-data';
import {ElementDerivationContext} from '../../../elements/components/element-derivation-context';
import {useAppDispatch} from '../../../../hooks/use-app-dispatch';
import {normalizeEmailAddress} from '../../../../utils/email-address-utils';
import {isApiError} from '../../../../models/api-error';
import {showApiErrorSnackbar, showSuccessSnackbar} from '../../../../slices/snackbar-slice';
import {IdentityButton} from '../identity-button/identity-button';
import type {IdentityCommunicationState, IdentitySlot} from '../../models/identity-slot';
import type {IdentitySelectionApi} from '../../models/identity-selection-api';

export interface FormIdentitySelectionControlsProps {
    slot: IdentitySlot;
    api: IdentitySelectionApi;
    onChange: (slot: IdentitySlot) => void;
    saveMode?: 'explicit' | 'deferred';
    onStatusChange?: (slotId: string, status: FormIdentitySelectionControlsStatus | null) => void;
    beforeIdentityProviderStart?: (identityId: string) => Promise<boolean>;
    identityProviderAuthenticationDisabled?: boolean;
}

export interface FormIdentitySelectionControlsHandle {
    commitPendingSelection: () => Promise<boolean>;
    /** Persists a dirty draft; successful incomplete communication data returns true. */
    persistPendingSelection: () => Promise<boolean>;
}

export async function persistPendingIdentitySelections(
    controls: Iterable<readonly [string, FormIdentitySelectionControlsHandle]>,
    targetIdentityId: string,
): Promise<boolean> {
    for (const [identityId, control] of Array.from(controls)) {
        if (identityId !== targetIdentityId && !await control.persistPendingSelection()) {
            return false;
        }
    }
    return true;
}

export interface FormIdentitySelectionControlsStatus {
    hasSelection: boolean;
    canCommit: boolean;
    isBusy: boolean;
}

const emailPattern = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;
const codeLength = 6;

export const FormIdentitySelectionControls = forwardRef<
    FormIdentitySelectionControlsHandle,
    FormIdentitySelectionControlsProps
>(function FormIdentitySelectionControls(props, ref) {
    const {
        slot,
        api,
        beforeIdentityProviderStart,
        identityProviderAuthenticationDisabled = false,
        onChange,
        saveMode = 'explicit',
        onStatusChange,
    } = props;
    const dispatch = useAppDispatch();
    const [emailAddress, setEmailAddress] = useState(slot.emailAddress ?? '');
    const [emailError, setEmailError] = useState<string | null>(null);
    const [code, setCode] = useState('');
    const [codeError, setCodeError] = useState<string | null>(null);
    const [codeRequested, setCodeRequested] = useState(false);
    const [communication, setCommunication] = useState<IdentityCommunicationState | null>(slot.communication);
    const [selectedBindingId, setSelectedBindingId] = useState<number | null>(
        slot.communication?.selectedBindingId ?? null,
    );
    const [customerData, setCustomerData] = useState<AuthoredElementValues>(slot.communication?.customerData ?? {});
    const [derivedData, setDerivedData] = useState<DerivedRuntimeElementData>(
        slot.communication?.derivedData ?? createDerivedRuntimeElementData(),
    );
    const [communicationChanged, setCommunicationChanged] = useState(false);
    const [communicationValidationRevision, setCommunicationValidationRevision] = useState(0);
    const [busy, setBusy] = useState(false);

    useEffect(() => {
        setEmailAddress(slot.emailAddress ?? '');
        setEmailError(null);
        setCode('');
        setCodeError(null);
        setCommunication(slot.communication);
        setSelectedBindingId(slot.communication?.selectedBindingId ?? null);
        setCustomerData(slot.communication?.customerData ?? {});
        setDerivedData(slot.communication?.derivedData ?? createDerivedRuntimeElementData());
        setCommunicationChanged(false);
    }, [slot]);

    const replaceSlot = useCallback((nextSlot: IdentitySlot) => {
        onChange(nextSlot);
    }, [onChange]);

    const saveEmail = useCallback(async (): Promise<IdentitySlot | null> => {
        const normalizedEmail = emailAddress.trim();
        // The allowed addresses can include local domains such as *@intranet. Without a confirmation, a missing top-level
        // domain is more likely a typing error that nobody would notice.
        const isLocalAddress = slot.requiresEmailConfirmation && normalizeEmailAddress(normalizedEmail, true) != null;
        if (!emailPattern.test(normalizedEmail) && !isLocalAddress) {
            setEmailError('Geben Sie eine gültige E-Mail-Adresse ein.');
            return null;
        }

        setBusy(true);
        setEmailError(null);
        try {
            const nextSlot = await api.setEmailIdentity(slot.id, normalizedEmail);
            setCodeRequested(true);
            replaceSlot(nextSlot);
            return nextSlot;
        } catch (error) {
            dispatch(showApiErrorSnackbar(error, 'Die E-Mail-Adresse konnte nicht gespeichert werden.'));
            return null;
        } finally {
            setBusy(false);
        }
    }, [api, dispatch, emailAddress, replaceSlot, slot.id, slot.requiresEmailConfirmation]);

    const handleEmailSave = useCallback(async (): Promise<boolean> => {
        return (await saveEmail())?.isReady ?? false;
    }, [saveEmail]);

    const handleCodeResend = async () => {
        if (await saveEmail() != null) {
            dispatch(showSuccessSnackbar('Ein neuer Code wurde angefordert. Frühere Codes sind nicht mehr gültig.'));
        }
    };

    const handleCodeConfirm = useCallback(async (): Promise<boolean> => {
        setBusy(true);
        setCodeError(null);
        try {
            const nextSlot = await api.confirmEmailIdentity(slot.id, code);
            replaceSlot(nextSlot);
            return nextSlot.isReady;
        } catch (error) {
            if (isApiError(error) && error.status === 400 && error.displayableToUser) {
                setCodeError(error.message);
            } else {
                dispatch(showApiErrorSnackbar(error, 'Die E-Mail-Adresse konnte nicht bestätigt werden.'));
            }
            return false;
        } finally {
            setBusy(false);
        }
    }, [api, code, dispatch, replaceSlot, slot.id]);

    const handleClear = async () => {
        // Reset this form's selection only; the session at the identity provider remains active.
        setBusy(true);
        try {
            await api.clearIdentity(slot.id);
            replaceSlot({
                ...slot,
                identityType: null,
                emailAddress: null,
                isReady: false,
                communication: null,
                availableIdentityProviders: slot.availableIdentityProviders.map(provider => ({
                    ...provider,
                    isAuthenticatedWithThis: false,
                })),
            });
        } catch (error) {
            dispatch(showApiErrorSnackbar(error, 'Die Auswahl konnte nicht geändert werden. Bitte versuchen Sie es erneut.'));
        } finally {
            setBusy(false);
        }
    };

    const prepareCommunication = async (bindingId: number, values: AuthoredElementValues) => {
        const state = await api.deriveCommunication(slot.id, bindingId, values, ['ALL']);
        setCommunication(state);
        setDerivedData(state.derivedData);
        return state;
    };

    const handleBindingChange = async (value: string) => {
        const bindingId = Number(value);
        setSelectedBindingId(bindingId);
        setCustomerData({});
        setDerivedData(createDerivedRuntimeElementData());
        setCommunicationChanged(true);
        setCommunicationValidationRevision(0);
        setBusy(true);
        try {
            await prepareCommunication(bindingId, {});
        } catch (error) {
            dispatch(showApiErrorSnackbar(error, 'Der Kommunikationsweg konnte nicht vorbereitet werden.'));
        } finally {
            setBusy(false);
        }
    };

    const handleCommunicationDerive = async (
        values: AuthoredElementValues,
        skipErrorsForElementIds: string[],
    ) => {
        if (selectedBindingId == null) {
            return createDerivedRuntimeElementData();
        }
        const state = await api.deriveCommunication(
            slot.id,
            selectedBindingId,
            values,
            skipErrorsForElementIds,
        );
        // The layout is stable until the binding changes. Replacing it here would trigger another mount derivation.
        return state.derivedData;
    };

    const saveCommunication = useCallback(async (
        showValidationErrors: boolean,
    ): Promise<IdentityCommunicationState | null> => {
        if (selectedBindingId == null) {
            return null;
        }

        setBusy(true);
        try {
            const state = await api.selectCommunication(slot.id, selectedBindingId, customerData);
            setCommunication(state);
            setDerivedData(state.derivedData);
            setCommunicationChanged(false);
            if (showValidationErrors && !state.ready) {
                setCommunicationValidationRevision((current) => current + 1);
            }
            replaceSlot({
                ...slot,
                identityType: 'IdentityProvider',
                emailAddress: null,
                isReady: state.ready,
                communication: state,
            });
            return state;
        } catch (error) {
            dispatch(showApiErrorSnackbar(error, 'Die Angaben zum Kommunikationsweg konnten nicht gespeichert werden.'));
            return null;
        } finally {
            setBusy(false);
        }
    }, [api, customerData, dispatch, replaceSlot, selectedBindingId, slot]);

    const handleCommunicationSave = useCallback(async (): Promise<boolean> => {
        return (await saveCommunication(true))?.ready ?? false;
    }, [saveCommunication]);

    const normalizedEmailAddress = emailAddress.trim();
    const savedEmailAddress = slot.emailAddress?.trim() ?? '';
    const hasEmailDraft = normalizedEmailAddress.length > 0;
    const emailNeedsCommit = slot.identityType === 'Email'
        ? normalizedEmailAddress !== savedEmailAddress
        : slot.identityType == null && hasEmailDraft;
    // The code belongs to the saved address. While another address is entered, that address needs to be saved first.
    const emailNeedsCode = slot.identityType === 'Email'
        && slot.requiresEmailConfirmation
        && !slot.isReady
        && !emailNeedsCommit;
    const communicationNeedsCommit = slot.identityType === 'IdentityProvider'
        && (communicationChanged || !slot.isReady);
    const hasSelection = slot.identityType != null || hasEmailDraft;
    const canCommit = !busy && (
        emailNeedsCommit
            ? hasEmailDraft
            : communicationNeedsCommit
                ? selectedBindingId != null
                : emailNeedsCode
                    ? code.length === codeLength
                    : slot.isReady
    );

    const commitPendingSelection = useCallback(async (): Promise<boolean> => {
        if (busy) {
            return false;
        }
        if (emailNeedsCommit) {
            return handleEmailSave();
        }
        if (communicationNeedsCommit) {
            return handleCommunicationSave();
        }
        if (emailNeedsCode) {
            return handleCodeConfirm();
        }
        return slot.isReady;
    }, [
        busy,
        communicationNeedsCommit,
        emailNeedsCode,
        emailNeedsCommit,
        handleCodeConfirm,
        handleCommunicationSave,
        handleEmailSave,
        slot.isReady,
    ]);

    const persistPendingSelection = useCallback(async (): Promise<boolean> => {
        if (busy) {
            return false;
        }
        if (emailNeedsCommit) {
            // The server keeps an unconfirmed address, so its code can still be entered after the redirect.
            return await saveEmail() != null;
        }
        if (slot.identityType === 'IdentityProvider' && communicationChanged) {
            return await saveCommunication(false) != null;
        }
        return true;
    }, [
        busy,
        communicationChanged,
        emailNeedsCommit,
        saveCommunication,
        saveEmail,
        slot,
    ]);

    useImperativeHandle(ref, () => ({
        commitPendingSelection,
        persistPendingSelection,
    }), [commitPendingSelection, persistPendingSelection]);

    useEffect(() => {
        onStatusChange?.(slot.id, {
            hasSelection,
            canCommit,
            isBusy: busy,
        });
    }, [busy, canCommit, hasSelection, onStatusChange, slot.id]);

    useEffect(() => () => {
        onStatusChange?.(slot.id, null);
    }, [onStatusChange, slot.id]);

    const hasIdentityProvider = slot.availableIdentityProviders.length > 0;

    return (
        <Stack spacing={2.5} sx={{mt: 2}}>
            {
                hasIdentityProvider &&
                slot.availableIdentityProviders
                    .map(provider => (
                        <IdentityButton
                            key={`${slot.id}-${provider.identityProviderKey}`}
                            startUri={api.createIdentityProviderStartLink(
                                slot.id,
                                provider.identityProviderKey,
                                window.location.href,
                            )}
                            identityProviderName={provider.identityProviderName}
                            identityProviderType={provider.identityProviderType}
                            identityProviderAssetKey={provider.identityProviderAssetKey}
                            isAuthenticated={provider.isAuthenticatedWithThis}
                            beforeStart={beforeIdentityProviderStart == null
                                ? undefined
                                : () => beforeIdentityProviderStart(slot.id)}
                            disabled={busy || identityProviderAuthenticationDisabled}
                        />
                    ))
            }

            {
                slot.allowsEmail &&
                slot.availableIdentityProviders.every(provider => !provider.isAuthenticatedWithThis) &&
                <>
                    {
                        hasIdentityProvider &&
                        <Divider>oder</Divider>
                    }
                    <Box>
                        <Typography variant="subtitle2" sx={{display: 'flex', alignItems: 'center', gap: 1, mb: 1}}>
                            <Mail fontSize="small"/>
                            Nur E-Mail-Adresse verwenden
                        </Typography>
                        <Typography variant="body2" color="text.secondary" sx={{mb: 1.5}}>
                            Fahren Sie ohne Authentifizierung mit Ihrer E-Mail-Adresse fort. Diese wird ebenfalls zu
                            Kommunikationszwecken verwendet.
                            {slot.requiresEmailConfirmation && ' Sie bestätigen die Adresse mit einem Code, der per E-Mail gesendet wird.'}
                        </Typography>
                        <Stack direction={{xs: 'column', sm: 'row'}} spacing={1} sx={{alignItems: {sm: 'flex-start'}}}>
                            <TextField
                                type="email"
                                label="E-Mail-Adresse"
                                value={emailAddress}
                                required
                                fullWidth
                                error={emailError != null}
                                helperText={emailError ?? undefined}
                                disabled={busy}
                                slotProps={{htmlInput: {maxLength: 254}}}
                                onChange={(event) => {
                                    setEmailAddress(event.target.value);
                                    setEmailError(null);
                                    // The code field must not take the focus when the saved address is typed again.
                                    setCodeRequested(false);
                                }}
                            />
                            {
                                saveMode === 'explicit' &&
                                <Button
                                    variant="outlined"
                                    onClick={handleEmailSave}
                                    disabled={busy || emailAddress.trim().length === 0}
                                    sx={{minHeight: 56, whiteSpace: 'nowrap'}}
                                >
                                    Übernehmen
                                </Button>
                            }
                        </Stack>
                        {
                            emailNeedsCode &&
                            <Stack spacing={1.5} sx={{mt: 2}}>
                                <Alert severity="info">
                                    Geben Sie den {codeLength}-stelligen Code ein, der an {slot.emailAddress} gesendet
                                    wird. Er ist eine Stunde lang gültig. Wenn Sie keinen Code erhalten, prüfen Sie die
                                    E-Mail-Adresse und Ihren Spam-Ordner. Möglicherweise sind nur bestimmte
                                    E-Mail-Adressen zugelassen.
                                </Alert>
                                <Stack direction={{xs: 'column', sm: 'row'}} spacing={1} sx={{alignItems: {sm: 'flex-start'}}}>
                                    <TextField
                                        label="Code"
                                        value={code}
                                        required
                                        fullWidth
                                        autoFocus={codeRequested}
                                        autoComplete="one-time-code"
                                        error={codeError != null}
                                        helperText={codeError ?? undefined}
                                        disabled={busy}
                                        slotProps={{htmlInput: {inputMode: 'numeric'}}}
                                        onChange={(event) => {
                                            setCode(event.target.value.replace(/\D/g, '').slice(0, codeLength));
                                            setCodeError(null);
                                        }}
                                    />
                                    {
                                        saveMode === 'explicit' &&
                                        <Button
                                            variant="outlined"
                                            onClick={handleCodeConfirm}
                                            disabled={busy || code.length !== codeLength}
                                            sx={{minHeight: 56, whiteSpace: 'nowrap'}}
                                        >
                                            Bestätigen
                                        </Button>
                                    }
                                </Stack>
                                <Button
                                    variant="text"
                                    color="inherit"
                                    startIcon={<Mail/>}
                                    onClick={handleCodeResend}
                                    disabled={busy}
                                    sx={{alignSelf: 'flex-start'}}
                                >
                                    Code erneut senden
                                </Button>
                            </Stack>
                        }
                        {slot.identityType === 'Email' && slot.emailAddress != null && slot.isReady &&
                            <Alert severity="success" icon={<CheckCircle/>} sx={{mt: 1.5}}>
                                Nachrichten werden an {slot.emailAddress} gesendet.
                            </Alert>}
                    </Box>
                </>
            }

            {!hasIdentityProvider && !slot.allowsEmail &&
                <Alert severity="warning">
                    Für diese Identität steht aktuell keine Auswahlmöglichkeit zur Verfügung.
                </Alert>}

            {slot.identityType === 'IdentityProvider' && communication == null &&
                <Alert severity="warning">
                    Für dieses Konto steht derzeit kein Kommunikationsweg zur Verfügung.
                </Alert>}

            {
                slot.identityType === 'IdentityProvider' &&
                communication != null &&
                <>
                    <Divider/>

                    <Typography>
                        Bitte wählen Sie einen der nachfolgend angebotenen Kommunikationswege aus. Sie werden
                        vorrangig über den gewählten Kommunikationsweg kontaktiert. Andere Kontaktwege sind möglich.
                    </Typography>

                    <FormControl>
                        <FormLabel id={`${slot.id}-communication-provider-label`}>
                            Kommunikationsweg auswählen
                        </FormLabel>
                        <RadioGroup
                            aria-labelledby={`${slot.id}-communication-provider-label`}
                            value={selectedBindingId?.toString() ?? ''}
                            onChange={(_, value) => void handleBindingChange(value)}
                        >
                            {communication.choices.map(choice => (
                                <FormControlLabel
                                    key={choice.id}
                                    value={choice.id.toString()}
                                    control={<Radio/>}
                                    disabled={busy}
                                    label={<Box sx={{py: .5}}>
                                        <Typography sx={{fontWeight: 600}}>{choice.name}</Typography>
                                        {choice.description.trim().length > 0 &&
                                            <Typography variant="body2" color="text.secondary">
                                                {choice.description}
                                            </Typography>}
                                    </Box>}
                                />
                            ))}
                        </RadioGroup>
                    </FormControl>

                    {
                        selectedBindingId != null &&
                        communication.customerLayout != null &&
                        <ElementDerivationContext
                            key={`${selectedBindingId}-${communicationValidationRevision}`}
                            element={communication.customerLayout}
                            authoredElementValues={customerData}
                            derivedData={derivedData}
                            onAuthoredElementValuesChange={(values) => {
                                setCustomerData(values);
                                setCommunicationChanged(true);
                            }}
                            onDerivedDataChange={setDerivedData}
                            onDerive={(values, derivationOptions) => handleCommunicationDerive(values, derivationOptions.skipErrorsForElementIds)}
                            deriveOnMount={false}
                        />
                    }

                    {
                        saveMode === 'explicit' &&
                        <Button
                            variant="outlined"
                            onClick={handleCommunicationSave}
                            disabled={busy || selectedBindingId == null}
                        >
                            Angaben zum Kommunikationsweg übernehmen
                        </Button>
                    }
                </>
            }

            {
                slot.identityType != null &&
                <Button
                    variant="text"
                    color="inherit"
                    startIcon={<SwapHoriz/>}
                    onClick={() => void handleClear()}
                    disabled={busy}
                    sx={{alignSelf: 'flex-start'}}
                >
                    Auswahl ändern
                </Button>
            }
        </Stack>
    );
});
