import {Box, Grid, Typography, useTheme} from '@mui/material';
import React from 'react';
import {MarkdownContent} from '../markdown-content/markdown-content';
import {stringOrUndefined} from '../../utils/string-utils';
import {type FormLayoutElement} from '../../models/elements/form-layout-element';
import {AssetsApiService} from '../../modules/assets/assets-api-service';

interface PreambleProps {
    text: string;
    form: Pick<FormLayoutElement, 'additionalLogoSrc' | 'additionalLogoAlt' | 'additionalLogoCaption'> | null;
}

function resolveLogoLink(logoLink?: string): string | undefined {
    const trimmedLogoLink = logoLink?.trim();

    if (trimmedLogoLink == null || trimmedLogoLink.length === 0) {
        return undefined;
    }

    if (/^(https?:\/\/|data:|blob:|\/)/i.test(trimmedLogoLink)) {
        return trimmedLogoLink;
    }

    return AssetsApiService.useAssetLink(trimmedLogoLink);
}

export function Preamble(props: PreambleProps) {
    const theme = useTheme();
    const logoLink = resolveLogoLink(stringOrUndefined(props.form?.additionalLogoSrc));
    const logoAlt = stringOrUndefined(props.form?.additionalLogoAlt);
    const caption = stringOrUndefined(props.form?.additionalLogoCaption);

    return (
        <>
            {
                logoLink && logoAlt ?
                    <Grid
                        container
                        spacing={10}
                        sx={{
                            justifyContent: 'space-between'
                        }}
                    >
                        <Grid
                            size={{
                                xs: 12,
                                md: 8,
                                lg: 7
                            }}>
                            <Box
                                sx={{maxWidth: '660px'}}
                            >
                                <MarkdownContent
                                    markdown={props.text}
                                    className={"content-without-margin-on-childs"}
                                />
                            </Box>
                        </Grid>
                        <Grid
                            sx={{
                                pr: 6,
                                textAlign: 'center',
                                [theme.breakpoints.down('md')]: {
                                    pr: 0,
                                    textAlign: 'left',
                                    pt: '40px!important',
                                    mb: 1,
                                }
                            }}
                            size={{
                                xs: 12,
                                md: 4,
                                lg: 5
                            }}>
                            <Box component="figure" sx={{m: 0}}>
                                <img
                                    src={logoLink}
                                    alt={logoAlt}
                                    style={{maxWidth: '100%', marginTop: '-10px'}}
                                />
                                {caption && (
                                    <Typography
                                        component="figcaption"
                                        variant="caption"
                                        sx={{color: 'text.secondary', display: 'block', mt: 0.5, overflowWrap: 'anywhere'}}
                                    >
                                        {caption}
                                    </Typography>
                                )}
                            </Box>
                        </Grid>
                    </Grid> :
                    <Grid
                        container
                        spacing={10}
                        sx={{
                            justifyContent: "space-between"
                        }}
                    >
                        <Grid size={12}>
                            <Box
                                sx={{
                                    maxWidth: '660px',
                                }}
                            >
                                <MarkdownContent
                                    markdown={props.text}
                                    className={"content-without-margin-on-childs"}
                                />
                            </Box>
                        </Grid>
                    </Grid>
            }
        </>
    );
}
