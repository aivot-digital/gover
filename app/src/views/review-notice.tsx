import {Box, Typography} from '@mui/material';
import ChatBubble from '@aivot/mui-material-symbols-400-n25-outlined/ChatBubble';
import {ExpandableText} from '../components/expandable-text/expandable-text';

interface ReviewNoticeProps {
    title?: string;
    titleId?: string;
    text: string;
    textId?: string;
    lines: number;
}

export function ReviewNotice({title = 'Hinweis der Prüfung', titleId, text, textId, lines}: ReviewNoticeProps) {
    return (
        <Box sx={{display: 'flex', gap: 1, overflowWrap: 'anywhere'}}>
            <ChatBubble sx={{fontSize: 18, mt: 0.25, color: 'text.secondary'}}/>
            <Box sx={{minWidth: 0}}>
                <Typography id={titleId} component="p" variant="subtitle2" sx={{fontWeight: 600}}>{title}</Typography>
                <ExpandableText key={text} id={textId} text={text} lines={lines}/>
            </Box>
        </Box>
    );
}
