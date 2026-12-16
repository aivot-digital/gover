import {Box, Button} from '@mui/material';
import {type FocusEvent, type ReactElement, useLayoutEffect, useRef, useState} from 'react';
import {RichtextElement} from '../../models/elements/form/content/richtext-element';
import {BaseViewProps} from '../../views/base-view';
import {useNormalizedReactId} from '../../hooks/use-normalized-react-id';
import {RichtextComponent} from './richtext.component';

export function RichtextComponentView({element}: BaseViewProps<RichtextElement, void>) {
    const text = (
        <RichtextComponent
            content={element.content}
            className={'richtext-component-content content-without-margin-on-childs'}
            sx={{
                typography: 'body2',
            }}
        />
    );

    return element.collapseLongText === true ? <CollapsibleRichText>{text}</CollapsibleRichText> : text;
}

function CollapsibleRichText({children}: {children: ReactElement}) {
    const contentId = `rich-text-${useNormalizedReactId()}`;
    const contentRef = useRef<HTMLDivElement>(null);
    const [expanded, setExpanded] = useState(false);
    const [overflows, setOverflows] = useState(false);

    useLayoutEffect(() => {
        const content = contentRef.current;
        if (content == null || expanded) {
            return;
        }

        const measureOverflow = () => setOverflows(content.scrollHeight > content.clientHeight);
        measureOverflow();
        if (typeof ResizeObserver === 'undefined') {
            return;
        }

        const observer = new ResizeObserver(measureOverflow);
        observer.observe(content);
        // Changes to the rendered Markdown can affect its height while the clipped preview stays the same size.
        const markdown = content.firstElementChild;
        if (markdown != null) {
            observer.observe(markdown);
        }
        return () => observer.disconnect();
    }, [expanded]);

    const handleFocus = (event: FocusEvent<HTMLDivElement>) => {
        // Reveal a clipped link or code block control when it receives keyboard focus.
        if (overflows && !expanded && event.target.getBoundingClientRect().bottom > event.currentTarget.getBoundingClientRect().bottom) {
            setExpanded(true);
        }
    };

    return (
        <Box>
            <Box
                id={contentId}
                ref={contentRef}
                onFocus={handleFocus}
                sx={{
                    display: 'flow-root',
                    typography: 'body2',
                    maxHeight: expanded ? undefined : '5lh',
                    overflow: expanded ? undefined : 'clip',
                    maskImage: overflows && !expanded ? 'linear-gradient(to bottom, black 80%, transparent)' : undefined,
                }}
            >
                {children}
            </Box>
            {overflows && (
                <Box sx={{display: 'flex', alignItems: 'center', gap: 0.5, mt: 1}}>
                    {!expanded && <Box component="span" aria-hidden="true">…</Box>}
                    <Button
                        type="button"
                        size="small"
                        aria-controls={contentId}
                        aria-expanded={expanded}
                        onClick={() => setExpanded((current) => !current)}
                    >
                        {expanded ? 'Weniger anzeigen' : 'Mehr anzeigen'}
                    </Button>
                </Box>
            )}
        </Box>
    );
}
