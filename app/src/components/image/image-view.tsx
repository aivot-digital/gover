import {useContext} from 'react';
import {Box, Typography} from '@mui/material';
import {ImageElement} from '../../models/elements/form/content/image-element';
import {BaseViewProps} from '../../views/base-view';
import {ViewDispatcherContext, ViewDispatcherMode} from '../view-dispatcher/view-dispatcher.context';
import {resolveImageSource} from './image-source';

export function ImageView({element}: BaseViewProps<ImageElement, void>) {
    const isEditor = useContext(ViewDispatcherContext)?.mode === ViewDispatcherMode.Editor;
    const source = resolveImageSource(element.src);
    if (source == null && !isEditor) {
        return null;
    }

    const baseUrl = import.meta.env.BASE_URL;
    const placeholderSource = `${baseUrl}${baseUrl.endsWith('/') ? '' : '/'}assets/images/prosuna-beispiel-grafik.jpg`;
    const caption = source == null ? 'Beispielgrafik' : element.caption;

    return (
        <Box component={"figure"} sx={{m: 0}}>
            <img
                src={source ?? placeholderSource}
                alt={source == null ? '' : element.alt ?? undefined}
                width="100%"
            />
            {caption && (
                <Typography
                    component={"figcaption"}
                    variant="caption"
                    sx={{
                        color: "text.secondary",
                        display: "block",
                        mt: .5
                    }}>
                    {caption}
                </Typography>
            )}
        </Box>
    );
}
