import {Box, Typography} from '@mui/material';
import ChatBubble from '@aivot/mui-material-symbols-400-n25-outlined/ChatBubble';

export function ReviewNotice({id, text}: {id?: string; text: string}) {
    return (
        <Box id={id} sx={{display: 'flex', gap: 1, overflowWrap: 'anywhere'}}>
            <ChatBubble sx={{fontSize: 18, mt: 0.25, color: 'text.secondary'}}/>
            <Box sx={{minWidth: 0}}>
                <Typography component="p" variant="subtitle2" sx={{fontWeight: 600}}>Hinweis der Prüfung</Typography>
                <Typography sx={{whiteSpace: 'pre-wrap'}}>{text}</Typography>
            </Box>
        </Box>
    );
}
