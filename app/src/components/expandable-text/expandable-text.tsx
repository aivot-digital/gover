import {useLayoutEffect, useRef, useState} from 'react';
import {Button, Typography} from '@mui/material';
import {useNormalizedReactId} from '../../hooks/use-normalized-react-id';

interface ExpandableTextProps {
    id?: string;
    text: string;
    lines: number;
}

export function ExpandableText({id, text, lines}: ExpandableTextProps) {
    const generatedId = useNormalizedReactId();
    const textId = id ?? `expandable-text-${generatedId}`;
    const note = useRef<HTMLParagraphElement>(null);
    const [expanded, setExpanded] = useState(false);
    const [overflows, setOverflows] = useState(false);

    useLayoutEffect(() => {
        const element = note.current;
        if (element == null || expanded) return;

        const measure = () => setOverflows(element.scrollHeight > element.clientHeight);
        measure();
        if (typeof ResizeObserver === 'undefined') return;

        const observer = new ResizeObserver(measure);
        observer.observe(element);
        return () => observer.disconnect();
    }, [expanded, text, lines]);

    return (
        <>
            <Typography
                ref={note}
                id={textId}
                sx={{
                    whiteSpace: 'pre-wrap',
                    overflowWrap: 'anywhere',
                    ...(!expanded && {
                        display: '-webkit-box',
                        WebkitBoxOrient: 'vertical',
                        WebkitLineClamp: lines,
                        overflow: 'hidden',
                    }),
                }}
            >
                {text}
            </Typography>
            {overflows && (
                <Button
                    type="button"
                    size="small"
                    aria-controls={textId}
                    aria-expanded={expanded}
                    onClick={() => setExpanded(current => !current)}
                >
                    {expanded ? 'Weniger anzeigen' : 'Mehr anzeigen'}
                </Button>
            )}
        </>
    );
}
