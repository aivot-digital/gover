import {
    alpha,
    Box,
    Button,
    CircularProgress,
    Divider,
    List,
    ListItemButton,
    Typography,
    useTheme,
} from '@mui/material';
import {Link} from 'react-router-dom';
import TaskAlt from '@aivot/mui-material-symbols-400-n25-outlined/TaskAlt';
import Task from '@aivot/mui-material-symbols-400-n25-outlined/Task';
import CheckCircle from '@aivot/mui-material-symbols-400-n25-outlined/CheckCircle';
import ArrowForward from '@aivot/mui-material-symbols-400-n25-outlined/ArrowForward';
import {type DashboardTaskSummary} from '../models/dashboard-overview';
import {formatInstantInApplicationTimeZone} from '../../../utils/temporal-utils';
import {pluralize} from '../../../utils/humanization-utils';
import {DashboardPanel} from './dashboard-panel';
import Balancer from 'react-wrap-balancer';
import {Chip} from '../../../components/chip/chip';

interface DashboardTasksPanelProps {
    summary?: DashboardTaskSummary;
    error?: boolean;
    previewOnly?: boolean;
}

export function DashboardTasksPanel({summary, error = false, previewOnly = false}: DashboardTasksPanelProps) {
    const theme = useTheme();

    return (
        <DashboardPanel sx={{width: '100%', height: '100%', display: 'flex', flexDirection: 'column', overflow: 'hidden'}}>
            <Box sx={{px: 2.5, pt: 2.5, pb: 2, display: 'flex', alignItems: 'center', gap: 1.5}}>
                <Box sx={{width: 40, height: 40, display: 'grid', placeItems: 'center', borderRadius: '50%', bgcolor: alpha(theme.palette.primary.main, 0.1), color: 'primary.main'}}>
                    <TaskAlt/>
                </Box>
                <Box sx={{minWidth: 0}}>
                    <Typography variant="h6" component="h2">Meine Aufgaben</Typography>
                    <Typography variant="body2" sx={{
                        color: "text.secondary"
                    }}>
                        <Balancer>Aufgaben, die Ihnen zugewiesen sind oder die Sie aktuell in Vertretung übernehmen</Balancer>
                    </Typography>
                </Box>
                {summary != null && summary.total > 0 && (
                    <Box sx={{ml: 'auto', flexShrink: 0, display: 'flex', flexWrap: 'wrap', justifyContent: 'flex-end', gap: 1}}>
                        {summary.overdue > 0 && (
                            <Chip
                                label={`${summary.overdue} ${pluralize(summary.overdue, 'Frist', 'Fristen')} überschritten`}
                                size="small"
                                mode="soft"
                                color="error"
                            />
                        )}
                        <Chip
                            label={`${summary.total} offen`}
                            size="small"
                            mode="soft"
                        />
                    </Box>
                )}
            </Box>
            <Divider/>
            {summary == null && !error && <Box sx={{flex: 1, minHeight: 132, display: 'grid', placeItems: 'center'}}><CircularProgress size={28}/></Box>}
            {error && (
                <Box sx={{flex: 1, minHeight: 132, display: 'grid', placeItems: 'center', px: 3, textAlign: 'center'}}>
                    <Box><Typography sx={{
                        fontWeight: 600
                    }}>Aufgaben konnten nicht geladen werden</Typography><Typography variant="body2" sx={{
                        color: "text.secondary"
                    }}><Balancer>Die Aufgabenliste ist weiterhin über die Navigation erreichbar.</Balancer></Typography></Box>
                </Box>
            )}
            {summary != null && summary.items.length === 0 && (
                <Box
                    sx={{
                        flex: 1,
                        minHeight: 180,
                        display: 'flex',
                        flexDirection: 'column',
                        alignItems: 'center',
                        justifyContent: 'center',
                        px: {xs: 2.5, sm: 3.5},
                        py: 3,
                        textAlign: 'center',
                    }}
                >
                    <Box sx={{width: 52, height: 52, display: 'grid', placeItems: 'center', borderRadius: '50%', bgcolor: alpha(theme.palette.success.main, 0.12), color: 'success.main'}}>
                        <CheckCircle sx={{fontSize: 29}}/>
                    </Box>
                    <Typography
                        sx={{
                            fontWeight: 650,
                            mt: 1.5
                        }}>Alles erledigt</Typography>
                    <Typography
                        variant="body2"
                        sx={{
                            color: "text.secondary",
                            mt: 0.25
                        }}>
                        <Balancer>Aktuell sind Ihnen keine Aufgaben zur Bearbeitung zugewiesen.</Balancer>
                    </Typography>
                </Box>
            )}
            {summary != null && summary.items.length > 0 && (
                <List disablePadding sx={{flex: 1}}>
                    {summary.items.map((task, index) => {
                        const deadline = task.deadline == null ? null : formatInstantInApplicationTimeZone(task.deadline, 'dd.MM.yyyy');
                        const isOverdue = task.deadline != null && Date.parse(task.deadline) < Date.now();
                        return (
                            <Box key={task.id}>
                                {index > 0 && <Divider component="li"/>}
                                <ListItemButton
                                    component={previewOnly ? 'div' : Link}
                                    to={previewOnly ? undefined : `/tasks/${task.processInstanceId}/${task.id}`}
                                    role={previewOnly ? 'listitem' : undefined}
                                    tabIndex={previewOnly ? -1 : undefined}
                                    disableRipple={previewOnly}
                                    sx={{px: 2.5, py: 1.75, gap: 1.5}}
                                >
                                    <Task sx={{color: 'text.secondary', flexShrink: 0}}/>
                                    <Box sx={{flex: 1, minWidth: 0}}>
                                        <Typography noWrap sx={{
                                            fontWeight: 600
                                        }}>{task.taskName}</Typography>
                                        <Typography
                                            variant="caption"
                                            noWrap
                                            sx={{
                                                color: "text.secondary",
                                                display: 'block',
                                                lineHeight: 1.4
                                            }}>
                                            {task.processTitle} · {task.caseNumber}
                                        </Typography>
                                    </Box>
                                    {deadline != null && (
                                        <Chip
                                            label={isOverdue ? `Überfällig · ${deadline}` : `Frist · ${deadline}`}
                                            size="small"
                                            mode="soft"
                                            color={isOverdue ? 'error' : 'default'}
                                            sx={{
                                                flexShrink: 0,
                                                ...(!isOverdue && {bgcolor: 'transparent'}),
                                            }}
                                        />
                                    )}
                                </ListItemButton>
                            </Box>
                        );
                    })}
                </List>
            )}
            <Divider/>
            <Box sx={{px: 2.5, py: 1.25}}>
                <Button component={Link} to="/tasks" endIcon={<ArrowForward/>}>
                    Alle Aufgaben ansehen
                </Button>
            </Box>
        </DashboardPanel>
    );
}
