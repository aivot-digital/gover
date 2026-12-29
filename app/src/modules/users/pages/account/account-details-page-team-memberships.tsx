import React, {useMemo} from 'react';
import {type GridColDef} from '@mui/x-data-grid';
import Box from '@mui/material/Box';
import Typography from '@mui/material/Typography';
import EditOutlined from '@aivot/mui-material-symbols-400-n25-outlined/Edit';
import Visibility from '@aivot/mui-material-symbols-400-n25-outlined/Visibility';
import {EmptyDataListPlaceholder} from '../../../../components/empty-data-list-placeholder/empty-data-list-placeholder';
import {GenericList} from '../../../../components/generic-list/generic-list';
import {CellLink} from '../../../../components/cell-link/cell-link';
import {useAppSelector} from '../../../../hooks/use-app-selector';
import {selectPermissions, selectUser} from '../../../../slices/user-slice';
import {Permission} from '../../../../data/permissions/permission';
import {UserRoleChips} from '../../../user-roles/components/user-role-chips';
import {type VTeamMembershipWithDetailsEntity} from '../../../teams/entities/v-team-membership-with-details-entity';
import {VTeamMembershipWithDetailsApiService} from '../../../teams/services/v-team-membership-with-details-api-service';
import {type PermissionSet} from '../../../permissions/models/permission-set';
import {
    formatMissingPermissionTooltip,
    hasSystemPermission,
    hasTeamPermission,
} from '../../../permissions/utils/permission-utils';

export function AccountDetailsPageTeamMemberships() {
    const user = useAppSelector(selectUser);
    const permissions = useAppSelector(selectPermissions);
    const canReadDomainRoles = hasSystemPermission(permissions, Permission.DOMAIN_ROLE_READ);
    const columns = useMemo(() => buildColumns(permissions, canReadDomainRoles), [canReadDomainRoles, permissions]);

    return (
        <Box sx={{pt: 2}}>
            <Typography
                variant="h5"
                sx={{mb: 1}}
            >
                Mitgliedschaften in Teams
            </Typography>

            <Typography sx={{mb: 3, maxWidth: 900}}>
                Eine Übersicht der Teams, in denen Sie Mitglied sind, und der dazugehörigen Rollen.
                Wenn Sie einem weiteren Team angehören sollen, bitten Sie Ihre Administration, Sie zu
                diesem Team hinzuzufügen.
            </Typography>

            <GenericList<VTeamMembershipWithDetailsEntity>
                disableFullWidthToggle={true}
                sx={{
                    mx: '-16px',
                    mb: '-16px',
                }}
                columnDefinitions={columns}
                fetch={(options) => {
                    return new VTeamMembershipWithDetailsApiService()
                        .list(options.page, options.size, options.sort, options.order, {
                            userId: user?.id,
                            name: options.search,
                        });
                }}
                getRowIdentifier={(item) => item.membershipId.toString()}
                searchLabel="Team suchen"
                searchPlaceholder="Name des Teams eingeben…"
                defaultSortField="teamName"
                rowMenuItems={[]}
                noDataPlaceholder={
                    // The list only contains memberships the account may read, so an empty list does not prove
                    // that there are none.
                    <EmptyDataListPlaceholder
                        title="Keine Teams im Zugriff"
                        description="Es wurden keine Mitgliedschaften in Teams gefunden, auf die Sie Zugriff haben. Möglicherweise sind Sie noch keinem Team zugeordnet oder Ihnen fehlt die Berechtigung, diese Mitgliedschaften einzusehen."
                    />
                }
                loadingPlaceholder="Lade Teams…"
                noSearchResultsPlaceholder="Keine Teams gefunden"
                rowActions={(item) => {
                    const canUpdateTeam = hasTeamPermission(permissions, item.teamId, Permission.TEAM_UPDATE);

                    return [{
                        icon: canUpdateTeam ? <EditOutlined/> : <Visibility/>,
                        to: `/teams/${item.teamId}`,
                        tooltip: canUpdateTeam ? 'Team bearbeiten' : 'Team anzeigen',
                        disabled: !hasTeamPermission(permissions, item.teamId, Permission.TEAM_READ),
                        disabledTooltip: formatMissingPermissionTooltip(Permission.TEAM_READ),
                    }];
                }}
                preSearchElements={[]}
            />
        </Box>
    );
}

function buildColumns(
    permissions: PermissionSet | undefined,
    canReadDomainRoles: boolean,
): Array<GridColDef<VTeamMembershipWithDetailsEntity>> {
    return [
        {
            field: 'teamName',
            headerName: 'Team',
            flex: 1,
            renderCell: (params) => {
                const teamName = String(params.row.teamName);

                if (!hasTeamPermission(permissions, params.row.teamId, Permission.TEAM_READ)) {
                    return teamName;
                }

                return (
                    <CellLink
                        to={`/teams/${params.row.teamId}`}
                        title="Team anzeigen"
                    >
                        {teamName}
                    </CellLink>
                );
            },
        },
        {
            field: 'domainRoles',
            headerName: 'Rollen',
            flex: 1,
            sortable: false,
            // The backend omits the role details without this permission; say so instead of showing no roles.
            renderCell: (params) => canReadDomainRoles ? (
                <UserRoleChips roles={params.row.domainRoles.map(item => ({
                    id: item.id!,
                    name: item.name ?? '',
                }))}/>
            ) : (
                <UserRoleChips
                    roles={[{
                        id: 'domain-role-read-missing',
                        name: 'Keine Berechtigung zur Einsicht',
                    }]}
                    maxVisibleChips={1}
                />
            ),
        },
    ];
}
