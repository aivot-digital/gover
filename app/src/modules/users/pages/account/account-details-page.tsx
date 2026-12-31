import {PageWrapper} from '../../../../components/page-wrapper/page-wrapper';
import {Typography} from '@mui/material';
import {GenericDetailsPage} from '../../../../components/generic-details-page/generic-details-page';
import AccountCircleOutlinedIcon from '@aivot/mui-material-symbols-400-n25-outlined/AccountCircle';

export function AccountDetailsPage() {
    return (
        <PageWrapper
            title="Konto verwalten"
            fullWidth
            background
        >
            <GenericDetailsPage<undefined, number, undefined>
                header={{
                    icon: <AccountCircleOutlinedIcon />,
                    title: 'Konto verwalten',
                    helpDialog: {
                        title: 'Hilfe zur Kontoverwaltung',
                        tooltip: 'Hilfe anzeigen',
                        content: (
                            <>
                                <Typography>
                                    Hier sehen Sie Ihre Kontoinformationen, Mitgliedschaften und Rollen und passen Ihre
                                    Benachrichtigungen an. Ihre Zugangsdaten verwalten Sie über den verlinkten Identitätsanbieter.
                                </Typography>
                                <Typography sx={{ mt: 2 }}>
                                    Wenn Sie Fragen zur Kontoverwaltung haben, wenden Sie sich bitte an Ihre Administration.
                                </Typography>
                            </>
                        ),
                    },
                }}
                tabs={[
                    {
                        path: '/account',
                        label: 'Kontoinformationen',
                    },
                    {
                        path: '/account/memberships-and-roles',
                        label: 'Organisationseinheiten und Rollen',
                    },
                    {
                        path: '/account/team-memberships-and-roles',
                        label: 'Teams und Rollen',
                    },
                    {
                        path: '/account/deputies',
                        label: 'Stellvertretung',
                    },
                    {
                        path: '/account/notifications',
                        label: 'Benachrichtigungen',
                    },
                ]}
                initializeItem={() => {return undefined}}
                fetchData={async () => {return undefined}}
                getTabTitle={() => { return "Konto verwalten" }}
            />
        </PageWrapper>
    );
}
