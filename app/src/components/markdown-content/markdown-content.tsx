import {Box, Typography, type SxProps, type Theme} from '@mui/material';
import {type Components} from 'react-markdown';
import {MarkdownRenderer} from './markdown-renderer';
import {CopyToClipboardButton} from '../copy-to-clipboard-button/copy-to-clipboard-button';

interface MarkdownContentProps {
    markdown?: string | null;
    className?: string;
    sx?: SxProps<Theme>;
    components?: Components;
    revealLinkTargets?: boolean;
    /** Opt-in compact headings below an enclosing title, e.g. level 3 below a dialog's h2. */
    headingBaseLevel?: 2 | 3 | 4;
}

export function MarkdownContent(props: MarkdownContentProps) {
    const {
        markdown,
        className,
        sx,
        components,
        revealLinkTargets,
        headingBaseLevel,
    } = props;
    const headings: Components = {};
    if (headingBaseLevel != null) {
        for (const sourceLevel of [1, 2, 3, 4, 5, 6] as const) {
            const tag = `h${Math.min(6, headingBaseLevel + sourceLevel - 1)}` as 'h2' | 'h3' | 'h4' | 'h5' | 'h6';
            headings[`h${sourceLevel}`] = ({
                                               node: _node,
                                               ...headingProps
                                           }) => <Typography
                {...headingProps} component={tag}
                sx={{
                    fontSize: sourceLevel === 1 ? '1.125rem' : sourceLevel === 2 ? '1rem' : '0.9375rem',
                    fontWeight: 600,
                    lineHeight: 1.5,
                    mt: 2.5,
                    mb: 1,
                }}/>;
        }
    }

    return (
        <Box
            component="div"
            className={className}
            sx={[
                {
                    color: 'inherit',
                    wordBreak: 'break-word',
                    '& > :first-of-type': {
                        mt: 0,
                    },
                    '& > :last-child': {
                        mb: 0,
                    },
                    '& p': {
                        my: 1.5,
                    },
                    '& ul, & ol': {
                        my: 1.5,
                        pl: 3,
                    },
                    '& li + li': {
                        mt: 0.5,
                    },
                    '& a': {
                        color: 'primary.main',
                    },
                    '& code': {
                        fontFamily: 'Monaco, monospace',
                        color: 'text.primary',
                        backgroundColor: 'background.default',
                        overflowWrap: 'anywhere',
                        wordBreak: 'normal',
                        padding: '0.2em 0.4em',
                        borderRadius: '4px',
                    },
                    '& pre': {
                        my: 2,
                        p: 2,
                        overflowX: 'auto',
                        borderRadius: '4px',
                        color: 'text.primary',
                        backgroundColor: 'background.default',
                        whiteSpace: 'pre',
                        wordBreak: 'normal',
                        overflowWrap: 'normal',
                    },
                    '& pre code': {
                        padding: 0,
                        backgroundColor: 'transparent',
                        overflowWrap: 'normal',
                    },
                    '& blockquote': {
                        my: 2,
                        mx: 0,
                        pl: 2,
                        borderLeft: '4px solid',
                        borderColor: 'divider',
                        color: 'text.secondary',
                    },
                    '& table': {
                        width: '100%',
                        borderCollapse: 'collapse',
                        my: 2,
                    },
                    '& th, & td': {
                        border: '1px solid',
                        borderColor: 'divider',
                        p: 1,
                        textAlign: 'left',
                    },
                    '& .task-list-item': {
                        listStyle: 'none',
                        ml: -3,
                    },
                },
                ...(Array.isArray(sx) ? sx : [sx]),
            ]}
        >
            <MarkdownRenderer
                markdown={markdown}
                components={{...headings, pre: CopyableCodeBlock, ...components}}
                revealLinkTargets={revealLinkTargets}
            />
        </Box>
    );
}

const CopyableCodeBlock: NonNullable<Components['pre']> = ({node, children, ...props}) => {
    const code = node?.children[0];
    const content = code?.type === 'element' && code.tagName === 'code' ? code.children[0] : undefined;
    // The Markdown renderer appends a newline to the source value of a nonempty code block.
    const value = content?.type === 'text' ? content.value.replace(/\n$/, '') : '';

    return (
        <Box sx={{
            position: 'relative',
            overflow: 'clip',
            my: 2,
            borderRadius: 1,
            '& > pre': {m: 0, px: 1.5, py: 1, minHeight: 40},
            // Touch devices always show the button, so reserve space above the code.
            '@media (hover: none)': {
                '& > pre': {pt: 5},
            },
            '@media (hover: hover)': {
                '& > [data-code-copy]': {opacity: 0, pointerEvents: 'none'},
                '&:hover > [data-code-copy], &:focus-within > [data-code-copy]': {opacity: 1, pointerEvents: 'auto'},
            },
        }}>
            <pre {...props}>{children}</pre>
            <Box data-code-copy sx={{
                position: 'absolute',
                top: 4,
                right: 4,
                transition: 'opacity 120ms ease-out',
                '@media (prefers-reduced-motion: reduce)': {transition: 'none'},
            }}>
                <CopyToClipboardButton
                    text={value}
                    disabled={value.length === 0}
                    ariaLabel="Codeblock kopieren"
                    errorMessage="Der Inhalt konnte nicht in die Zwischenablage kopiert werden."
                    tooltipProps={{
                        placement: 'top',
                        slotProps: {popper: {popperOptions: {strategy: 'fixed'}}},
                    }}
                    sx={{
                        bgcolor: 'background.paper',
                        boxShadow: 1,
                        '&:hover': {bgcolor: 'background.paper'},
                    }}
                />
            </Box>
        </Box>
    );
};
