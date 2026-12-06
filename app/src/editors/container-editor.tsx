import React, {useContext, useEffect, useState} from 'react';
import {type BaseEditorProps} from './base-editor';
import {type GroupLayout} from '../models/elements/form/layout/group-layout';
import {type MarketplaceDetailModule} from '../models/entities/marketplace-detail-module';
import {Button, Grid, Paper} from '@mui/material';
import {AlertComponent} from '../components/alert/alert-component';
import LinkOffOutlinedIcon from '@aivot/mui-material-symbols-400-n25-outlined/LinkOff';
import {ConfirmDialog} from '../dialogs/confirm-dialog/confirm-dialog';
import {MarketplaceModuleInfoTable} from '../components/marketplace-module-info-table/marketplace-module-info-table';
import {ElementTreeContext} from '../components/element-tree-2/element-tree-context';
import {type MarketplaceLinkSource, MarketplaceModulesApiService} from '../modules/elements/marketplace-modules-api-service';
import {type AnyInputElement, isAnyInputElement} from '../models/elements/form/input/any-input-element';
import {CheckboxFieldComponent} from '../components/checkbox-field/checkbox-field-component';
import {TextFieldComponent} from '../components/text-field/text-field-component';

export function ContainerEditor(props: BaseEditorProps<GroupLayout>) {
    const [confirmRemoveMarketplace, setConfirmRemoveMarketplace] = useState<() => void>();
    const source = useContext(ElementTreeContext)?.marketplaceLinkSource;
    const link = props.element.marketplaceLink;

    if (link == null) {
        return null;
    }

    const handleRemoveMarketplaceInformation = (): void => {
        setConfirmRemoveMarketplace(() => () => {
            props.onPatch({
                marketplaceLink: null,
            });
            setConfirmRemoveMarketplace(undefined);
        });
    };

    const onlyInputChild: AnyInputElement | null = props.element.children.length === 1 && isAnyInputElement(props.element.children[0]) ? props.element.children[0] : null;

    return (
        <>
            {
                onlyInputChild != null &&
                <Grid
                    container
                    columnSpacing={4}
                >
                    <Grid
                        size={{
                            xs: 12,
                            lg: 6,
                        }}>
                        <TextFieldComponent
                            value={onlyInputChild.destinationKey ?? undefined}
                            label="HTTP-Schnittstellen-Schlüssel"
                            onChange={(val) => {
                                props.onPatch({
                                    children: [
                                        {
                                            ...onlyInputChild,
                                            destinationKey: val,
                                        },
                                    ],
                                });
                            }}
                            hint="Dieser Schlüssel wird verwendet, wenn die Daten an eine HTTP-Schnittstelle gesendet werden."
                            disabled={!props.editable}
                        />
                    </Grid>
                    <Grid
                        size={{
                            xs: 12,
                            lg: 6,
                        }}>
                        <CheckboxFieldComponent
                            label="Pflichtangabe"
                            value={onlyInputChild.required ?? false}
                            onChange={(val) => {
                                props.onPatch({
                                    children: [
                                        {
                                            ...onlyInputChild,
                                            required: val,
                                        },
                                    ],
                                });
                            }}
                            disabled={!props.editable}
                        />
                    </Grid>
                </Grid>
            }
            <AlertComponent
                color="info"
                title="Marktplatz-Baustein"
            >
                Bei diesem Element handelt es sich um einen Marktplatz-Baustein.
                Es kann nicht bearbeitet werden.
                Für eine Bearbeitung müssen Sie die Verknüpfung zum Marktplatz-Baustein aufheben.
                Mehr Informationen hierzu finden Sie in der <a
                href="https://docs.prosuna.de"
                target="_blank"
                style={{color: 'inherit'}}
                rel="noreferrer noopener"
            >Dokumentation</a>.
            </AlertComponent>
            {props.editable &&
                <Button
                    fullWidth
                    variant="outlined"
                    startIcon={<LinkOffOutlinedIcon/>}
                    onClick={handleRemoveMarketplaceInformation}
                    color="error"
                >
                    Verknüpfung auflösen
                </Button>
            }
            {source != null &&
                <LinkedMarketplaceModule
                    key={JSON.stringify([source, props.element.id, link.marketplaceId])}
                    source={source}
                    elementId={props.element.id}
                    moduleId={link.marketplaceId}
                    currentVersion={link.marketplaceVersion}
                />
            }
            <ConfirmDialog
                confirmButtonColor="error"
                confirmButtonText="Verknüpfung auflösen"
                title="Verknüpfung auflösen"
                onConfirm={confirmRemoveMarketplace}
                onCancel={() => {
                    setConfirmRemoveMarketplace(undefined);
                }}
            >
                Die Verknüpfung zum Marktplatz-Baustein wird entfernt.
                Das Element kann anschließend lokal bearbeitet werden.
            </ConfirmDialog>
        </>
    );
}

interface LinkedMarketplaceModuleProps {
    source: MarketplaceLinkSource;
    elementId: string;
    moduleId: string;
    currentVersion: string;
}

function LinkedMarketplaceModule({source, elementId, moduleId, currentVersion}: LinkedMarketplaceModuleProps) {
    const [module, setModule] = useState<MarketplaceDetailModule>();

    // The parent remounts this lookup after the source revision or stored link changes.
    useEffect(() => {
        const abort = new AbortController();
        new MarketplaceModulesApiService().retrieve(source, elementId, moduleId, abort.signal)
            .then((details) => {
                if (!abort.signal.aborted) {
                    setModule(details);
                }
            })
            .catch(() => undefined); // Editing and unlinking also work when metadata is unavailable.

        return () => abort.abort();
    }, []);

    if (module == null) {
        return null;
    }

    return (
        <Paper sx={{p: 2, mt: 4}}>
            <MarketplaceModuleInfoTable
                module={module}
                currentVersion={currentVersion}
            />
        </Paper>
    );
}
