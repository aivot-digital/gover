import {Button} from '@mui/material';
import {useState} from 'react';
import PictureAsPdf from '@aivot/mui-material-symbols-400-n25-outlined/PictureAsPdf';
import {useAppDispatch} from '../../../hooks/use-app-dispatch';
import {showApiErrorSnackbar} from '../../../slices/snackbar-slice';
import {downloadBlobFile} from '../../../utils/download-utils';
import {CustomerTaskViewApiService} from './customer-task-view-api-service';

interface PaymentConfirmationDownloadProps {
    instanceAccessKey: string;
    taskAccessKey: string;
}

export function PaymentConfirmationDownload({instanceAccessKey, taskAccessKey}: PaymentConfirmationDownloadProps) {
    const dispatch = useAppDispatch();
    const [busy, setBusy] = useState(false);

    const download = async () => {
        setBusy(true);
        try {
            const pdf = await new CustomerTaskViewApiService().downloadPaymentConfirmation(instanceAccessKey, taskAccessKey);
            downloadBlobFile('Zahlungsbestätigung.pdf', pdf);
        } catch (error) {
            dispatch(showApiErrorSnackbar(error, 'Die Zahlungsbestätigung konnte nicht heruntergeladen werden.'));
        } finally {
            setBusy(false);
        }
    };

    return (
        <Button startIcon={<PictureAsPdf/>} onClick={download} loading={busy} variant="outlined">
            Zahlungsbestätigung als PDF herunterladen
        </Button>
    );
}
