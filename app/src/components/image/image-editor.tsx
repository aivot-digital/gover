import {type ImageElement} from '../../models/elements/form/content/image-element';
import {type BaseEditorProps} from '../../editors/base-editor';
import {TextFieldComponent} from '../text-field/text-field-component';
import {isStringNotNullOrEmpty, isStringNullOrEmpty} from '../../utils/string-utils';
import {Alert, AlertTitle, Grid, Typography} from '@mui/material';
import AccessibilityNewIcon from '@aivot/mui-material-symbols-400-n25-outlined/AccessibilityNew';
import {ImageSelector} from '../../modules/assets/components/image-selector';
import {AssetsApiService} from '../../modules/assets/assets-api-service';
import {Permission} from '../../data/permissions/permission';
import {useHasSystemPermission} from '../../modules/permissions/hooks/use-permissions';
import {getImageAssetKey} from './image-source';

export function ImageEditor(props: BaseEditorProps<ImageElement>) {
    const canReadAssets = useHasSystemPermission(Permission.ASSET_READ);
    const imageAssetKey = getImageAssetKey(props.element.src);
    const imageError = imageAssetKey == null && isStringNotNullOrEmpty(props.element.src)
        ? 'Wählen Sie eine öffentliche Bilddatei aus „Dateien und Medien“ aus, um die Verknüpfung zu aktualisieren.'
        : props.configurationErrors?.src?.join(' ');

    return (
        <>
            <ImageSelector
                value={imageAssetKey}
                label="Bilddatei"
                selectLabel="Bild auswählen"
                hint={props.editable && !canReadAssets
                    ? 'Für die Bildauswahl benötigen Sie die Berechtigung „Dateien und Medien anzeigen“.'
                    : 'Wählen Sie ein öffentliches Bild aus „Dateien und Medien“ aus.'}
                error={imageError}
                onChange={(key) => props.onPatch({
                    src: key == null ? null : AssetsApiService.getPublicAssetPath(key),
                })}
                disabled={!props.editable}
                readOnly={!canReadAssets}
                required={props.element.override?.type == null}
                size={{aspectRatio: 1.5}}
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
                        value={props.element.caption ?? ''}
                        label="Bildbeschreibung (Caption)"
                        onChange={(val) => {
                            props.onPatch({
                                caption: val,
                            });
                        }}
                        hint="Die Bildbeschreibung erscheint unter dem Bild und ergänzt Informationen, z. B. Erläuterungen oder Urheberangaben."
                        disabled={!props.editable}
                    />
                </Grid>
                <Grid
                    size={{
                        xs: 12,
                        lg: 6,
                    }}
                >
                    <TextFieldComponent
                        value={props.element.alt ?? ''}
                        label="Alternativtext (Alt-Text)"
                        onChange={(val) => {
                            props.onPatch({
                                alt: val,
                            });
                        }}
                        hint="Beschreiben Sie den relevanten Bildinhalt kurz und aussagekräftig. Der Alternativtext unterstützt die Nutzung mit Screenreadern."
                        error={isStringNullOrEmpty(props.element.alt) && imageAssetKey != null ? 'Bitte geben Sie einen aussagekräftigen Alternativtext für das Bild an.' : undefined}
                        disabled={!props.editable}
                    />
                </Grid>
            </Grid>
            <Alert
                severity="info"
                sx={{mt: 4}}
                icon={<AccessibilityNewIcon />}
            >
                <AlertTitle>Hinweise zu Darstellung und Barrierefreiheit</AlertTitle>
                <Typography
                    component="h3"
                    variant="subtitle2"
                    sx={{mt: 1.5, mb: 0.5}}
                >
                    Darstellung auf hellen und dunklen Hintergründen
                </Typography>
                <Typography sx={{maxWidth: 860}}>
                    Bilder werden in der hellen und dunklen Darstellung unverändert verwendet. Verwenden Sie
                    insbesondere für Grafiken und Diagramme möglichst eine Bilddatei mit eigenem, deckendem
                    Hintergrund. Stellen Sie bei transparenten Bildern sicher, dass alle wichtigen Inhalte auf hellen
                    wie dunklen Flächen gut erkennbar bleiben.
                </Typography>

                <Typography
                    component="h3"
                    variant="subtitle2"
                    sx={{mt: 2, mb: 0.5}}
                >
                    Barrierefreiheit
                </Typography>
                <Typography sx={{maxWidth: 860}}>
                    Grafische Elemente, die für das Verständnis erforderlich sind, müssen nach den
                    {' '}<abbr title="Web Content Accessibility Guidelines">WCAG</abbr> 2.2 in der Regel mit
                    mindestens 3:1 zu angrenzenden Farben kontrastieren. Verwenden Sie für wichtige Informationen
                    möglichst echten Text statt Schrift in Bildern und hinterlegen Sie einen aussagekräftigen
                    Alternativtext.
                </Typography>
            </Alert>
        </>
    );
}
