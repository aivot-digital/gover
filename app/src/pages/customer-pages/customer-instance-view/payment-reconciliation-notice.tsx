import {AlertComponent} from '../../../components/alert/alert-component';

export function PaymentReconciliationNotice() {
    return (
        <AlertComponent
            color="warning"
            title="Bitte bezahlen Sie nicht erneut"
            text={'Ihre Zahlung wurde bestätigt. Inzwischen wurde für diesen Vorgang jedoch eine neue Zahlung angefordert. '
                + 'Bitte wenden Sie sich an die zuständige Stelle, damit sie Ihre Zahlung zuordnen kann.'}
        />
    );
}
