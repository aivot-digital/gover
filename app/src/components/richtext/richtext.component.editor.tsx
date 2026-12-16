import React from 'react';
import {type RichtextElement} from '../../models/elements/form/content/richtext-element';
import {RichTextInputComponent} from '../rich-text-input-component/rich-text-input-component';
import {type BaseEditorProps} from '../../editors/base-editor';
import {Grid} from '@mui/material';
import {CheckboxFieldComponent} from '../checkbox-field/checkbox-field-component';

export function RichtextComponentEditor(props: BaseEditorProps<RichtextElement>) {
    return (
        <Grid
            container
            columnSpacing={4}
        >
            <Grid
                size={{
                    xs: 12,
                    lg: 6,
                }}>
                <RichTextInputComponent
                    label={'Anzuzeigender Text'}
                    error={props.configurationErrors?.content?.join(' ')}
                    required
                    value={props.element.content ?? ''}
                    onChange={(value) => {
                        props.onPatch({content: value ?? undefined});
                    }}
                    disabled={!props.editable}
                />
                <CheckboxFieldComponent
                    label="Langen Text kürzen"
                    hint="Die Textanzeige ist zunächst auf die Höhe von fünf Textzeilen begrenzt. Über „Mehr anzeigen“ lässt sich längerer Text vollständig aufklappen."
                    value={props.element.collapseLongText ?? false}
                    onChange={(collapseLongText) => props.onPatch({collapseLongText})}
                    disabled={!props.editable}
                />
            </Grid>
        </Grid>
    );
}
