import React, {type ComponentType, useId, useState} from 'react';
import Box from '@mui/material/Box';
import Button from '@mui/material/Button';
import Dialog from '@mui/material/Dialog';
import DialogContent from '@mui/material/DialogContent';
import FormHelperText from '@mui/material/FormHelperText';
import Grid from '@mui/material/Grid';
import IconButton from '@mui/material/IconButton';
import ListItemIcon from '@mui/material/ListItemIcon';
import ListItemText from '@mui/material/ListItemText';
import Menu from '@mui/material/Menu';
import MenuItem from '@mui/material/MenuItem';
import Tooltip from '@mui/material/Tooltip';
import Typography from '@mui/material/Typography';
import {alpha, type Theme} from '@mui/material/styles';
import ArrowDropDownIcon from '@aivot/mui-material-symbols-400-n25-outlined/ArrowDropDown';
import CheckCircleIcon from '@aivot/mui-material-symbols-400-n25-outlined/CheckCircle';
import EditIcon from '@aivot/mui-material-symbols-400-n25-outlined/Edit';
import ErrorIcon from '@aivot/mui-material-symbols-400-n25-outlined/Error';
import HistoryIcon from '@aivot/mui-material-symbols-400-n25-outlined/History';
import RadioButtonUncheckedIcon from '@aivot/mui-material-symbols-400-n25-outlined/RadioButtonUnchecked';
import ReplyIcon from '@aivot/mui-material-symbols-400-n25-outlined/Reply';
import {resolveDisabled} from '../utils/element-data-utils';
import {ReviewFrameHistory} from './review-frame-history';
import {ReviewNotice} from './review-notice';
import {useReviewChoice} from './review-navigation';
import {type BaseViewProps} from './base-view';
import {
    ReviewFrameIcon,
    type ReviewFrameLayout,
    type ReviewFrameStatus,
    ReviewFrameTone,
} from '../models/elements/form/layout/review-frame-layout';
import {ViewDispatcherComponent} from '../components/view-dispatcher/view-dispatcher.component';
import {DialogTitleWithClose} from '../components/dialog-title-with-close/dialog-title-with-close';
import {MarkdownContent} from '../components/markdown-content/markdown-content';
import {RemovableFileUploadAttachmentsProvider} from '../components/file-upload-field/removable-file-upload-attachments-context';

const icons: Record<ReviewFrameIcon, ComponentType<{fontSize?: 'small' | 'medium'; sx?: object}>> = {
    [ReviewFrameIcon.Pending]: RadioButtonUncheckedIcon,
    [ReviewFrameIcon.Check]: CheckCircleIcon,
    [ReviewFrameIcon.Edit]: EditIcon,
    [ReviewFrameIcon.Request]: ReplyIcon,
    [ReviewFrameIcon.Attention]: ErrorIcon,
};

const fallbackStatus: ReviewFrameStatus = {
    value: null,
    label: 'Keine Auswahl',
    tone: ReviewFrameTone.Neutral,
    icon: ReviewFrameIcon.Pending,
};

function toneColor(theme: Theme, tone: ReviewFrameTone | 'error'): string {
    return tone === ReviewFrameTone.Neutral ? theme.palette.grey[400] : theme.palette[tone].main;
}

/**
 * Frames reviewed elements. The color shows what is left to do; the icon, tooltip and accessible name say the same,
 * so the color is never the only hint.
 */
export function ReviewFrameView(props: BaseViewProps<ReviewFrameLayout, string>) {
    const {
        element,
        value,
        setValue,
        errors,
        isBusy,
    } = props;

    const [menuAnchor, setMenuAnchor] = useState<HTMLElement | null>(null);
    const [isDetailsOpen, setIsDetailsOpen] = useState(false);
    const menuId = useId();
    const errorId = useId();
    const noticeTitleId = useId();
    const noticeTextId = useId();

    const options = element.options ?? [];
    const pending = element.pending ?? fallbackStatus;
    const status = options.find((option) => option.value === value) ?? pending;
    // Without a required choice the participant can take an answer back.
    const menuOptions = element.required === true ? options : [...options, pending];
    const error = errors != null && errors.length > 0 ? errors.join(' ') : undefined;
    const tone = error != null ? 'error' : status.tone;
    const StatusIcon = icons[status.icon] ?? RadioButtonUncheckedIcon;
    const fieldLabel = element.label ?? '';
    const needsChoice = element.required === true && options.length > 0 && !element.disabled && !resolveDisabled(element, props.derivedData);
    const {choiceRef, frameRef} = useReviewChoice(needsChoice, status === pending);
    const hasHistory = (element.history?.length ?? 0) > 0;
    const notice = element.participantComment ?? element.request;
    const describedBy = [notice && noticeTitleId, notice && noticeTextId, error && errorId].filter(Boolean).join(' ');

    const children = element.children ?? [];
    const renderChild = (child: NonNullable<ReviewFrameLayout['children']>[number]) => (
        <ViewDispatcherComponent
            {...props}
            key={child.id}
            element={child}
        />
    );

    return (
        <Box
            ref={frameRef}
            data-review-frame
            tabIndex={needsChoice ? -1 : undefined}
            role={needsChoice ? 'group' : undefined}
            aria-label={needsChoice ? fieldLabel : undefined}
            sx={(theme) => ({
                p: 2,
                outline: '2px solid transparent',
                outlineOffset: 3,
                '&[data-review-highlight], &:focus-visible': {outlineColor: 'primary.main'},
                '@media (prefers-reduced-motion: no-preference)': {
                    transition: 'outline-color 180ms ease, box-shadow 180ms ease',
                    '&[data-review-highlight]': {boxShadow: `0 0 0 6px ${alpha(theme.palette.primary.main, 0.12)}`},
                },
                border: '1px solid',
                borderColor: 'divider',
                // The status color runs along the top, so the frame takes no width from the field.
                borderTop: `4px solid ${toneColor(theme, tone)}`,
                borderRadius: 1,
                backgroundColor: tone === ReviewFrameTone.Neutral ? undefined : alpha(toneColor(theme, tone), 0.04),
            })}
        >
            <Grid
                container
                spacing={2}
            >
                {
                    // The first child is the reviewed element. Instruction and choice follow it, so the field keeps
                    // the full width; further children, such as the comment the choice unlocks, come after them.
                }
                <RemovableFileUploadAttachmentsProvider value="all">
                    {children.slice(0, 1).map(renderChild)}
                </RemovableFileUploadAttachmentsProvider>
                {notice && (
                    <Grid size={12}>
                        <ReviewNotice
                            title={element.participantComment ? 'Rückmeldung der Beteiligten' : undefined}
                            titleId={noticeTitleId}
                            text={notice}
                            textId={noticeTextId}
                            lines={3}
                        />
                    </Grid>
                )}

                <Grid size={12}>
                    <Box
                        sx={{
                            display: 'flex',
                            flexDirection: {xs: 'column', sm: 'row'},
                            alignItems: {xs: 'stretch', sm: 'flex-start'},
                            gap: 1,
                        }}
                    >
                        {
                            element.instruction != null && element.instruction.trim().length > 0 &&
                            <Typography
                                variant="body2"
                                sx={{flex: 1, minWidth: 0, py: 0.5, whiteSpace: 'pre-line', overflowWrap: 'anywhere'}}
                            >
                                {element.instruction}
                            </Typography>
                        }

                        <Box
                            sx={{
                                display: 'flex',
                                alignItems: 'center',
                                gap: 0.5,
                                maxWidth: '100%',
                                ml: 'auto',
                            }}
                        >
                            {
                                (hasHistory || element.details?.trim()) &&
                                <Tooltip title={element.detailsTitle ?? 'Hinweise'}>
                                    <IconButton
                                        size="small"
                                        aria-label={hasHistory ? element.detailsTitle ?? 'Prüfverlauf' : `${element.detailsTitle ?? 'Hinweise'}: ${fieldLabel}`}
                                        aria-haspopup="dialog"
                                        onClick={() => setIsDetailsOpen(true)}
                                    >
                                        <HistoryIcon fontSize="small"/>
                                    </IconButton>
                                </Tooltip>
                            }

                            {
                                // Without options the frame only reports a status, for example of a value that is already settled.
                                options.length === 0 &&
                                <Box sx={{display: 'flex', alignItems: 'center', gap: 0.5, py: 0.5}}>
                                    <StatusIcon
                                        fontSize="small"
                                        sx={{
                                            color: (theme: Theme) => tone === ReviewFrameTone.Neutral ? theme.palette.action.active : toneColor(theme, tone),
                                        }}
                                    />
                                    <Typography variant="body2">
                                        {status.label}
                                    </Typography>
                                </Box>
                            }

                            {
                                options.length > 0 &&
                                <Tooltip title={element.showStatusLabel ? '' : status.label}>
                                    <span>
                                        <Button
                                            size="small"
                                            variant="text"
                                            color="inherit"
                                            disabled={isBusy}
                                            aria-label={`${fieldLabel}: ${status.label}`}
                                            aria-haspopup="menu"
                                            aria-controls={menuAnchor != null ? menuId : undefined}
                                            aria-expanded={menuAnchor != null}
                                            ref={choiceRef}
                                            aria-describedby={describedBy || undefined}
                                            onClick={(event) => setMenuAnchor(event.currentTarget)}
                                            startIcon={
                                                <StatusIcon
                                                    sx={{
                                                        color: (theme: Theme) => tone === ReviewFrameTone.Neutral ? theme.palette.action.active : toneColor(theme, tone),
                                                    }}
                                                />
                                            }
                                            endIcon={<ArrowDropDownIcon/>}
                                            sx={{
                                                minWidth: 0,
                                                overflowWrap: 'anywhere',
                                                textTransform: 'none',
                                                '& .MuiButton-startIcon': element.showStatusLabel === true ? undefined : {mr: 0},
                                            }}
                                        >
                                            {element.showStatusLabel === true ? status.label : null}
                                        </Button>
                                    </span>
                                </Tooltip>
                            }

                            <Menu
                                id={menuId}
                                anchorEl={menuAnchor}
                                open={menuAnchor != null}
                                onClose={() => setMenuAnchor(null)}
                                anchorOrigin={{vertical: 'bottom', horizontal: 'right'}}
                                transformOrigin={{vertical: 'top', horizontal: 'right'}}
                            >
                                {
                                    menuOptions.map((option) => {
                                        const OptionIcon = icons[option.icon] ?? RadioButtonUncheckedIcon;
                                        return (
                                            <MenuItem
                                                key={option.value ?? ''}
                                                selected={option.value === (value ?? null)}
                                                onClick={() => {
                                                    setMenuAnchor(null);
                                                    if (option.value !== (value ?? null)) {
                                                        setValue(option.value);
                                                    }
                                                }}
                                            >
                                                <ListItemIcon>
                                                    <OptionIcon
                                                        fontSize="small"
                                                        sx={{
                                                            color: (theme: Theme) => option.tone === ReviewFrameTone.Neutral ? theme.palette.action.active : toneColor(theme, option.tone),
                                                        }}
                                                    />
                                                </ListItemIcon>
                                                <ListItemText>{option.label}</ListItemText>
                                            </MenuItem>
                                        );
                                    })
                                }
                            </Menu>
                        </Box>
                    </Box>

                    {
                        error != null &&
                        <FormHelperText
                            id={errorId}
                            error
                        >
                            {error}
                        </FormHelperText>
                    }
                </Grid>

                {children.slice(1).map(renderChild)}
            </Grid>

            <Dialog
                open={isDetailsOpen}
                onClose={() => setIsDetailsOpen(false)}
                fullWidth
                maxWidth={hasHistory ? 'md' : 'sm'}
            >
                <DialogTitleWithClose onClose={() => setIsDetailsOpen(false)}>
                    <Box component="span" sx={{overflowWrap: 'anywhere'}}>{element.detailsTitle ?? 'Hinweise'}</Box>
                </DialogTitleWithClose>
                <DialogContent>
                    {hasHistory
                        ? <ReviewFrameHistory entries={element.history!}/>
                        : <MarkdownContent markdown={element.details}/>}
                </DialogContent>
            </Dialog>
        </Box>
    );
}
