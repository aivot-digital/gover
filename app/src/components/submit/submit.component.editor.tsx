import React from 'react';
import {type SubmitStepElement} from '../../models/elements/steps/submit-step-element';
import {type BaseEditorProps} from '../../editors/base-editor';
import {TextFieldComponent} from '../text-field/text-field-component';
import {StringListInput} from '../string-list-input/string-list-input';
import {RichTextInputComponent} from '../rich-text-input-component/rich-text-input-component';
import {DEFAULT_SUBMISSION_CONFIRMATION_TEXT} from '../submitted/default-submission-confirmation-text';
import {Box, Grid, Typography} from '@mui/material';

export function SubmitComponentEditor(props: BaseEditorProps<SubmitStepElement>) {
    return (
        <>
            <Grid
                container
                columnSpacing={4}
                sx={{mt: 2}}
            >
                <Grid
                    size={{
                        xs: 12,
                        lg: 6,
                    }}
                    sx={{mb: 2}}
                >
                    <RichTextInputComponent
                        value={props.element.textPreSubmit ?? ''}
                        label="Text vor der Übermittlung"
                        onChange={(val) => {
                            props.onPatch({
                                textPreSubmit: val ?? undefined,
                            });
                        }}
                        disabled={!props.editable}
                    />
                </Grid>
                <Grid
                    size={{
                        xs: 12,
                        lg: 6,
                    }}
                    sx={{mb: 2}}
                >
                    <RichTextInputComponent
                        value={props.element.textPostSubmit ?? ''}
                        label="Text nach der Übermittlung"
                        hint="Lassen Sie dieses Feld leer, um den Standardtext auf der Bestätigungsseite zu verwenden. Ein eigener Text ersetzt ihn."
                        onChange={(val) => {
                            props.onPatch({
                                textPostSubmit: val ?? undefined,
                            });
                        }}
                        disabled={!props.editable}
                    />
                    <Box component="details" sx={{mt: 1}}>
                        <Box component="summary" sx={{cursor: 'pointer', typography: 'body2', color: 'primary.main'}}>
                            Standardtext anzeigen
                        </Box>
                        <Typography variant="body2" sx={{mt: 1, p: 1.5, border: 1, borderColor: 'divider', borderRadius: 1}}>
                            {DEFAULT_SUBMISSION_CONFIRMATION_TEXT}
                        </Typography>
                    </Box>
                </Grid>

                <Grid
                    size={{
                        xs: 12,
                        lg: 6,
                    }}
                    sx={{mb: 2}}
                >
                    <TextFieldComponent
                        value={props.element.textProcessingTime ?? ''}
                        label="Bearbeitungszeit"
                        hint="Ungefähre Bearbeitungszeit der verantwortlichen und/oder betreuenden Stelle."
                        multiline
                        rows={4}
                        onChange={(val) => {
                            props.onPatch({
                                textProcessingTime: val,
                            });
                        }}
                        disabled={!props.editable}
                    />
                </Grid>
                <Grid
                    size={{
                        xs: 12,
                    }}
                    sx={{mb: 2}}
                >
                    <StringListInput
                        value={props.element.documentsToReceive ?? undefined}
                        label="Dokumente, die ausfüllende Personen erhalten"
                        onChange={(val) => {
                            props.onPatch({
                                documentsToReceive: val,
                            });
                        }}
                        hint="Dokumente, die von der verantwortlichen oder betreuenden Stelle ausgestellt werden. Geben Sie pro Zeile ein Dokument an."
                        disabled={!props.editable}
                        allowEmpty
                        addLabel="Dokument hinzufügen"
                        noItemsHint="Keine Dokumente angegeben"
                    />
                </Grid>
            </Grid>
        </>
    );
}
