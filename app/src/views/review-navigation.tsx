import {createContext, type PropsWithChildren, useCallback, useContext, useLayoutEffect, useRef, useState} from 'react';
import {Box, Button, Chip, Paper, Typography} from '@mui/material';
import Info from '@aivot/mui-material-symbols-400-n25-outlined/Info';
import ArrowDownward from '@aivot/mui-material-symbols-400-n25-outlined/ArrowDownward';
import {useViewDispatcherContext} from '../components/view-dispatcher/view-dispatcher.context';
import type {ReviewInstructions} from '../models/elements/form/layout/group-layout';
import {ELEMENT_ANCHOR_EVENT, elementAnchorControl, focusElementAnchor} from '../utils/element-anchor';
import {pluralize} from '../utils/humanization-utils';
import {ReviewNotice} from './review-notice';

type RegisterChoice = (button: HTMLButtonElement, frame: HTMLDivElement, pending: boolean) => () => void;

const ReviewNavigationContext = createContext<RegisterChoice | null>(null);

// Count mounted choices, not definitions. A field in a list may be visible and required in just one of its rows.
export function useReviewChoice(required: boolean, pending: boolean) {
    const register = useContext(ReviewNavigationContext);
    const choiceRef = useRef<HTMLButtonElement>(null);
    const frameRef = useRef<HTMLDivElement>(null);
    useLayoutEffect(() => {
        if (required && choiceRef.current && frameRef.current && register) {
            return register(choiceRef.current, frameRef.current, pending);
        }
    }, [required, pending, register]);
    return {choiceRef, frameRef};
}

export function ReviewNavigation({children, instructions}: PropsWithChildren<{instructions: ReviewInstructions}>) {
    const {taskViewMode, readOnly} = useViewDispatcherContext();
    const staff = taskViewMode === 'staff';
    const bar = useRef<HTMLDivElement>(null);
    const fields = useRef<HTMLDivElement>(null);
    const choices = useRef(new Map<HTMLButtonElement, {frame: HTMLDivElement; pending: boolean}>());
    const [highlight, setHighlight] = useState<{frame: HTMLDivElement} | null>(null);
    const last = useRef<HTMLButtonElement | null>(null);
    const [{total, open}, setCounts] = useState({total: 0, open: 0});
    const register = useCallback<RegisterChoice>((button, frame, pending) => {
        const remember = () => { last.current = button; };
        button.addEventListener('focus', remember);
        choices.current.set(button, {frame, pending});
        setCounts(counts => ({total: counts.total + 1, open: counts.open + Number(pending)}));
        return () => {
            button.removeEventListener('focus', remember);
            choices.current.delete(button);
            setCounts(counts => ({total: counts.total - 1, open: counts.open - Number(pending)}));
        };
    }, []);

    useLayoutEffect(() => {
        if (!highlight) return;
        highlight.frame.setAttribute('data-review-highlight', '');
        const timer = window.setTimeout(() => setHighlight(null), 1600);
        return () => {
            window.clearTimeout(timer);
            highlight.frame.removeAttribute('data-review-highlight');
        };
    }, [highlight]);

    const reveal = useCallback((target: HTMLElement, focus: HTMLElement | null, frame: HTMLDivElement | null) => {
        // The sticky bar can wrap on small screens. Leave space for its actual height and the focus outline.
        target.style.scrollMarginTop = `${(bar.current?.offsetHeight ?? 0) + 24}px`;
        target.scrollIntoView?.({block: 'start', inline: 'nearest', behavior: 'instant'});
        // With a tall field, start at its label instead of focusing an off-screen control.
        focusElementAnchor(target, focus && focus.getBoundingClientRect().bottom <= window.innerHeight ? focus : null);
        setHighlight(frame ? {frame} : null);
    }, []);

    useLayoutEffect(() => {
        const section = fields.current;
        if (!section) return;
        const followError = (event: Event) => {
            if (event.defaultPrevented || !(event.target instanceof HTMLElement)) return;
            event.preventDefault();
            const target = event.target;
            const choice = Array.from(choices.current).find(([, {frame}]) => frame.parentElement === target);
            if (choice) {
                const [button, {frame}] = choice;
                last.current = button;
                reveal(frame, button, frame);
                return;
            }
            // An error may belong to a comment well below the top of a tall review frame.
            const frame = target.closest<HTMLDivElement>('[data-review-frame]');
            reveal(target, elementAnchorControl(target), frame);
        };
        section.addEventListener(ELEMENT_ANCHOR_EVENT, followError);
        return () => section.removeEventListener(ELEMENT_ANCHOR_EVENT, followError);
    }, [reveal, taskViewMode]);

    const jump = () => {
        // Rows can move without remounting. Follow the current form order, wrapping at the end.
        const buttons = Array.from(choices.current.keys())
            .sort((a, b) => a.compareDocumentPosition(b) & Node.DOCUMENT_POSITION_FOLLOWING ? -1 : 1);
        const start = last.current ? buttons.indexOf(last.current) + 1 : 0;
        const next = [...buttons.slice(start), ...buttons.slice(0, start)]
            .find(button => choices.current.get(button)?.pending && !button.disabled);
        if (!next) return;
        const frame = choices.current.get(next)?.frame;
        if (!frame) return;
        last.current = next;
        reveal(frame, next, frame);
    };

    if (!taskViewMode) return children;

    return (
        <ReviewNavigationContext.Provider value={readOnly ? null : register}>
            <Box sx={{mb: 2, p: 2, borderRadius: 1, bgcolor: 'action.hover', overflowWrap: 'anywhere'}}>
                <Box sx={{display: 'flex', gap: 1}}>
                    <Info sx={{fontSize: 18, mt: 0.375, color: 'text.secondary'}}/>
                    <Typography sx={{minWidth: 0, maxWidth: '85ch', whiteSpace: 'pre-line'}}>{instructions.text}</Typography>
                </Box>
                {instructions.notice && (
                    <Box sx={{borderTop: 1, borderColor: 'divider', mt: 1.5, pt: 1.5}}>
                        <ReviewNotice text={instructions.notice} lines={5}/>
                    </Box>
                )}
            </Box>
            {total > 0 ? (
                <Paper
                    ref={bar}
                    variant="outlined"
                    sx={{
                        position: 'sticky', top: 8, zIndex: 5, mb: 2, px: 1.5, py: 1,
                        display: 'flex', alignItems: 'center', justifyContent: 'space-between',
                        flexWrap: 'wrap', columnGap: 1, rowGap: 0.5,
                    }}
                >
                    <Box sx={{display: 'flex', alignItems: 'center', flexWrap: 'wrap', gap: 1}}>
                        <Chip size="small" label={`Runde ${instructions.round}`}/>
                        <Typography role="status" variant="body2" sx={{fontSize: {xs: '0.875rem', sm: '1rem'}}}>
                            {total - open} von {total}
                            <Box component="span" sx={{display: {xs: 'none', sm: 'inline'}}}>
                                {' '}{staff
                                    ? pluralize(total, 'Feld bewertet', 'Feldern bewertet')
                                    : pluralize(total, 'Rückmeldung', 'Rückmeldungen')}
                            </Box>
                            {' · '}<Box component="span" sx={{whiteSpace: 'nowrap'}}>{open} offen</Box>
                        </Typography>
                    </Box>
                    <Button size="small" startIcon={<ArrowDownward/>} disabled={open === 0} onClick={jump}>
                        {staff ? 'Nächste offene Bewertung' : 'Nächste offene Rückmeldung'}
                    </Button>
                </Paper>
            ) : <Chip size="small" label={`Runde ${instructions.round}`} sx={{mb: 2}}/>}
            <Box ref={fields}>{children}</Box>
        </ReviewNavigationContext.Provider>
    );
}
