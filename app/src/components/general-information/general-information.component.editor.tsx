import React from 'react';
import {type IntroductionStepElement} from '../../models/elements/steps/introduction-step-element';
import {FormGroup, Grid, InputLabel, Typography} from '@mui/material';
import {CheckboxTree} from '../checkbox-tree/checkbox-tree';
import {StringListInput} from '../string-list-input/string-list-input';
import {type CheckboxTreeOption} from '../checkbox-tree/checkbox-tree-option';
import {type BaseEditorProps} from '../../editors/base-editor';
import {TextFieldComponent} from '../text-field/text-field-component';
import {RichTextInputComponent} from '../rich-text-input-component/rich-text-input-component';
import {ElementEditorSectionHeader} from '../element-editor-section-header/element-editor-section-header';

const eligibleEntities: CheckboxTreeOption[] = [
    {
        label: 'Rechtspersonen',
        children: [
            'Natürliche Personen',
            {
                label: 'Juristische Personen des öffentlichen Rechts',
                children: [
                    {
                        label: 'Körperschaften',
                        children: [
                            'Gebietskörperschaften',
                            'Verbandskörperschaften',
                            'Personal- und Realkörperschaften',
                        ],
                    },
                    'Anstalten des öffentlichen Rechts',
                    'Öffentlich-rechtliche Stiftungen',
                ],
            },
            {
                label: 'Juristische Personen des privaten Rechts',
                children: [
                    'Vereine (e.V., a.V.)',
                    'Aktiengesellschaften (AG)',
                    'Kommanditgesellschaften auf Aktien (KGaA)',
                    'Gesellschaften mit beschränkter Haftung (GmbH, UG)',
                    'Eingetragene Genossenschaften (eG)',
                    'Europäische Gesellschaften (SE)',
                ],
            },
        ],
    },
    {
        label: 'Personengesellschaften',
        children: [
            'Offene Handelsgesellschaften (OHG)',
            'Kommanditgesellschaften (KG)',
            'Gesellschaft bürgerlichen Rechts (GbR)',
            'Partnerschaftsgesellschaften',
            'Partenreedereien',
            'Stille Gesellschaften',
        ],
    },
    {
        label: 'Gesamthandsgemeinschaften',
        children: [
            'Gütergemeinschaften',
            'Erbengemeinschaften',
            'Wohnungseigentümergemeinschaften',
        ],
    },
];

function orderEligiblePersons(value: string[]): string[] {
    const flattenTreeOptions = (options: CheckboxTreeOption[]): string[] => {
        const flattened: string[] = [];
        for (const option of options) {
            if (typeof option === 'string') {
                flattened.push(option);
            } else {
                flattened.push(option.label);
                flattened.push(...flattenTreeOptions(option.children));
            }
        }
        return flattened;
    };

    return flattenTreeOptions(eligibleEntities)
        .filter((opt) => value.includes(opt));
}

export function GeneralInformationComponentEditor(props: BaseEditorProps<IntroductionStepElement>) {
    return (
        <>
            <Grid
                container
                columnSpacing={4}
                rowSpacing={2}
                sx={{mt: 2}}
            >
                <Grid
                    size={{
                        xs: 12,
                        lg: 6,
                    }}
                >
                    <RichTextInputComponent
                        value={props.element.teaserText ?? ''}
                        label="Kurzbeschreibung"
                        hint="Beschreiben Sie kurz den Zweck des Formulars. Ein ergänzendes Logo können Sie in den Formulareinstellungen auswählen."
                        onChange={(val) => {
                            props.onPatch({
                                teaserText: val ?? undefined,
                            });
                        }}
                        disabled={!props.editable}
                    />
                </Grid>
            </Grid>
            <ElementEditorSectionHeader
                title="Informationen für ausfüllende Personen"
                variant={"h5"}
            />
            <Grid
                container
                columnSpacing={4}
            >
                <Grid
                    size={{
                        xs: 12,
                        lg: 6
                    }}>
                    <FormGroup
                        sx={{
                            mt: 2,
                            mb: 2,
                        }}
                    >
                        <InputLabel
                            sx={{
                                mb: 1,
                            }}
                        >Berechtigte Personen und Organisationen</InputLabel>
                        <CheckboxTree
                            options={eligibleEntities}
                            value={props.element.eligiblePersons ?? []}
                            onChange={(update) => {
                                props.onPatch({
                                    eligiblePersons: orderEligiblePersons(update),
                                });
                            }}
                            disabled={!props.editable}
                        />
                    </FormGroup>

                    <RichTextInputComponent
                        value={props.element.expectedCosts ?? ''}
                        label="Kosten"
                        onChange={(val) => {
                            props.onPatch({
                                expectedCosts: val ?? undefined,
                            });
                        }}
                        disabled={!props.editable}
                    />
                </Grid>
            </Grid>
            <ElementEditorSectionHeader
                title="Fristen"
                variant="h5"
            >
                Geben Sie die für dieses Formular gültigen Fristen an (soweit vorhanden), welche ausfüllenden Personen im Formular angezeigt werden.
            </ElementEditorSectionHeader>
            <Grid
                container
                columnSpacing={4}
            >
                <Grid
                    size={{
                        xs: 12,
                        lg: 6,
                    }}
                >
                    <TextFieldComponent
                        label="Fristen des Formulars"
                        multiline
                        value={props.element.expiring ?? ''}
                        onChange={(val) => {
                            props.onPatch({
                                expiring: val,
                            });
                        }}
                        disabled={!props.editable}
                    />
                </Grid>
            </Grid>
            <ElementEditorSectionHeader
                title="Dokumente zum Formular"
                variant={"h5"}
            />
            <StringListInput
                label="Relevante Dokumente"
                hint="Geben Sie hier Dokumente an, die ausfüllende Personen vor dem Ausfüllen lesen sollten."
                addLabel="Dokument hinzufügen"
                noItemsHint="Keine relevanten Dokumente angegeben"
                value={props.element.supportingDocuments ?? undefined}
                onChange={(supportingDocuments) => {
                    props.onPatch({
                        supportingDocuments,
                    });
                }}
                allowEmpty={true}
                disabled={!props.editable}
            />
            <StringListInput
                label="Benötigte Dokumente"
                hint="Geben Sie hier Dokumente an, die ausfüllende Personen übermitteln müssen."
                addLabel="Dokument hinzufügen"
                noItemsHint="Keine benötigten Dokumente angegeben"
                value={props.element.documentsToAttach ?? undefined}
                onChange={(supportingDocuments) => {
                    props.onPatch({
                        documentsToAttach: supportingDocuments,
                    });
                }}
                allowEmpty={true}
                disabled={!props.editable}
            />

            <ElementEditorSectionHeader
                title="Informationen zum Datenschutz"
                variant="h5"
            />
            <Grid
                container
                columnSpacing={4}
            >
                <Grid
                    size={{
                        xs: 12,
                        lg: 6,
                    }}
                >
                    <TextFieldComponent
                        value={props.element.privacyText ?? ''}
                        label="Text zu den Datenschutzhinweisen"
                        multiline
                        onChange={(val) => {
                            props.onPatch({
                                privacyText: val,
                            });
                        }}
                        disabled={!props.editable}
                    />

                    <Typography
                        variant={'caption'}
                        sx={{
                            color: 'text.secondary'
                        }}
                    >
                        Wenn Sie innerhalb der Informationen zum Datenschutz auf die Datenschutzerklärung verlinken möchten,
                        umschließen Sie den entsprechenden Text für den Link mit {'{privacy}'} und {'{/privacy}'}. Zum
                        Beispiel wie im Standard-Text: <i>Bitte beachten Sie die {'{privacy}Hinweise zum Datenschutz{/privacy}'}.</i>
                    </Typography>
                </Grid>
            </Grid>
        </>
    );
}
