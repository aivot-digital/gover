import React, {useEffect, useRef, useState} from 'react';
import {useApi} from '../../../../hooks/use-api';
import {selectUser} from '../../../../slices/user-slice';
import {Box, Divider, FormControlLabel, Grid, Skeleton, Switch, Typography} from '@mui/material';
import {useAppDispatch} from '../../../../hooks/use-app-dispatch';
import {useAppSelector} from '../../../../hooks/use-app-selector';
import {UserConfigDefinition, UserConfigsApiService} from '../../../../services/user-configs-api-service';
import {showErrorSnackbar, showSuccessSnackbar} from '../../../../slices/snackbar-slice';

/**
 * Reads the channels of a stored setting. An empty selection is stored as null, which must not become a channel itself.
 */
function toChannels(value: unknown): string[] {
    const values = Array.isArray(value) ? value : [value];
    return values.filter((channel): channel is string => typeof channel === 'string' && channel.length > 0);
}

export function AccountDetailsPageNotifications() {
    const dispatch = useAppDispatch();
    const user = useAppSelector(selectUser);
    const api = useApi();
    const [isBusy, setIsBusy] = useState(false);
    const [definitions, setDefinitions] = useState<UserConfigDefinition[]>([]);
    const [userConfigs, setUserConfigs] = useState<Record<string, string[]>>({});
    const [savingKeys, setSavingKeys] = useState<string[]>([]);
    const switchToRefocus = useRef<{key: string; element: HTMLInputElement} | null>(null);

    useEffect(() => {
        const userConfigsApiService = new UserConfigsApiService(api);
        setIsBusy(true);

        Promise.all([
            userConfigsApiService.listDefinitions(),
            userConfigsApiService.list(user?.id ?? 'self', 0, 999)
        ])
            .then(([definitionsRes, userConfigsRes]) => {
                const filteredDefinitions = definitionsRes.filter(def => def.category === "Benachrichtigungen");
                setDefinitions(filteredDefinitions);

                const configMap: Record<string, string[]> = {};
                userConfigsRes.content.forEach(cfg => {
                    configMap[cfg.key] = toChannels(cfg.value);
                });
                setUserConfigs(configMap);
            })
            .catch(err => {
                console.error(err);
                dispatch(showErrorSnackbar('Fehler beim Abrufen der persönlichen Einstellungen.'));
            })
            .finally(() => setIsBusy(false));
    }, [user]);

    useEffect(() => {
        const changed = switchToRefocus.current;
        if (changed == null || savingKeys.includes(changed.key)) {
            return;
        }
        switchToRefocus.current = null;
        // Locking took the keyboard focus from the changed switch. It gets the focus back, unless the focus has moved
        // to another element in the meantime.
        if (document.activeElement === document.body || document.activeElement === changed.element) {
            changed.element.focus();
        }
    }, [savingKeys]);

    const handleChange = (changedSwitch: HTMLInputElement, key: string, channel: string, label: string, channelLabel: string) => {
        // One save per setting at a time: a failed save restores the state from before its change, which is only the
        // stored state as long as no newer change of the same setting was saved in the meantime.
        if (savingKeys.includes(key)) {
            return;
        }

        const currentValues = userConfigs[key] || [];
        const offeredChannels = definitions
            .find(def => def.key === key)
            ?.options
            .map(option => option.value) ?? [];
        // Only offered channels are saved, so values that are no channels, such as a stored "null", are dropped.
        const newValues = (currentValues.includes(channel)
            ? currentValues.filter(v => v !== channel)
            : [...currentValues, channel]).filter(v => offeredChannels.includes(v));

        setUserConfigs(prev => ({ ...prev, [key]: newValues }));
        setSavingKeys(prev => [...prev, key]);
        if (document.activeElement === changedSwitch) {
            switchToRefocus.current = {key, element: changedSwitch};
        }

        const userConfigsApiService = new UserConfigsApiService(api);
        userConfigsApiService.save(user?.id ?? 'self', key, newValues)
            .then(() => {
                const action = newValues.includes(channel) ? 'aktiviert' : 'deaktiviert';
                dispatch(showSuccessSnackbar(`Benachrichtigung "${label}" (${channelLabel}) ${action}.`));
            })
            .catch(() => {
                // The switch shows the stored state again, because the change was not saved.
                setUserConfigs(prev => ({ ...prev, [key]: currentValues }));
                dispatch(showErrorSnackbar(`Fehler beim Speichern der Benachrichtigungseinstellung: "${label}".`));
            })
            .finally(() => setSavingKeys(prev => prev.filter(savingKey => savingKey !== key)));
    };

    const groupedDefinitions = definitions.reduce<Record<string, UserConfigDefinition[]>>((acc, def) => {
        if (!acc[def.subCategory]) {
            acc[def.subCategory] = [];
        }
        acc[def.subCategory].push(def);
        return acc;
    }, {});

    return (
        <Box sx={{pt: 2}}>
            <Typography
                variant="h5"
                sx={{mb: 1}}
            >
                Benachrichtigungen
            </Typography>
            <Typography sx={{ mb: 2, maxWidth: 900 }}>
                Als Mitarbeiter:in und im Rahmen Ihrer Mitgliedschaften in Organisationseinheiten erhalten Sie Benachrichtigungen zu wichtigen Ereignissen und Aktivitäten in der Anwendung.
                Sie können den Erhalt dieser Benachrichtigungen individuell nach Ihren Bedürfnissen anpassen.
            </Typography>
            {isBusy ? (
                <Grid size={12}>
                    <Typography variant="h6" sx={{ mt: 2, mb: 1 }}>Optionen werden geladen...</Typography>
                    <Box sx={{borderRadius: 1, overflow: 'hidden', border: '1px solid', borderColor: 'divider'}}>
                        {[...Array(3)].map((_, index) => (
                            <Box key={index} sx={{ px: 2, py: 1 }}>
                                <Grid container spacing={2} sx={{
                                    alignItems: "center"
                                }}>
                                    <Grid size={8}>
                                        <Skeleton variant="text" width="60%" height={30} />
                                        <Skeleton variant="text" width="80%" height={20} sx={{ mt: 1, mb: 2 }} />
                                    </Grid>
                                    <Grid sx={{ display: 'flex', justifyContent: 'flex-end' }} size={4}>
                                        <Skeleton variant="rectangular" width="20%" height={40} />
                                    </Grid>
                                </Grid>
                                {index < 2 && <Divider sx={{ mt: 2 }} />}
                            </Box>
                        ))}
                    </Box>
                </Grid>
            ) : (
                Object.entries(groupedDefinitions).map(([subCategory, items]) => (
                    <Grid key={subCategory} size={12}>
                        <Typography variant="h6" sx={{ mt: 2, mb: 1.5 }}>{subCategory}</Typography>
                        <Box sx={{borderRadius: 1, overflow: 'hidden', border: '1px solid', borderColor: 'divider', mb: 3}}>
                            {items.map(({ key, label, description, options }, index) => (
                                <Box key={key}>
                                    <Grid
                                        container
                                        spacing={2}
                                        sx={{
                                            alignItems: "center",
                                            px: 2,
                                            pt: 1,
                                            pb: 1.5
                                        }}>
                                        <Grid size={8}>
                                            <Typography variant="subtitle1">{label}</Typography>
                                            <Typography variant="body2" sx={{
                                                color: "text.secondary"
                                            }}>{description}</Typography>
                                        </Grid>
                                        <Grid sx={{ display: 'flex', justifyContent: 'flex-end' }} size={4}>
                                            {options.map(({ label: optionLabel, value }) => (
                                                <FormControlLabel
                                                    key={value}
                                                    control={
                                                        <Switch
                                                            checked={userConfigs[key]?.includes(value) || false}
                                                            disabled={savingKeys.includes(key)}
                                                            onChange={event => handleChange(event.target, key, value, label, optionLabel)}
                                                        />
                                                    }
                                                    label={optionLabel}
                                                    sx={{ml: 1}}
                                                />
                                            ))}
                                        </Grid>
                                    </Grid>
                                    {index < items.length - 1 && <Divider />}
                                </Box>
                            ))}
                        </Box>
                    </Grid>
                ))
            )}
        </Box>
    );
}
