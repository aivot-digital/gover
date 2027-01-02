import {AlertComponent} from '../../../components/alert/alert-component';

export function PaymentReconciliationNotice() {
    return (
        <AlertComponent
            color="warning"
            title="Bitte bezahlen Sie nicht erneut"
            text={'Eine frühere Zahlung wurde bereits bestätigt. Inzwischen wurde für diesen Vorgang jedoch eine neue Zahlung angefordert. '
                + 'Bitte wenden Sie sich an die zuständige Stelle, damit sie die frühere Zahlung zuordnen kann.'}
        />
    );
}
