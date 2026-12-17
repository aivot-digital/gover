import {useEffect, useEffectEvent, useRef, useState} from 'react';
import {AuthService} from '../../../services/auth-service';
import {useStaffEvent} from '../../staff-events/hooks/use-staff-event';
import {isUserActive} from '../../staff-events/user-activity';
import {PROCESS_TASK_EXECUTION_STAFF_EVENT_TYPE} from '../data/process-instance-staff-event-type';
import {type RunningExecution} from '../models/process-instance-history-tasks';
import {ProcessInstanceTaskApiService} from '../services/process-instance-task-api-service';

export function useRunningExecutionUpdates({instanceId, enabled, running, unavailable, onRefresh, onStepChange}: {
    instanceId: number;
    enabled: boolean;
    running?: RunningExecution[];
    unavailable: boolean;
    onRefresh: () => void;
    onStepChange: (current: RunningExecution[]) => void;
}) {
    const [checkFailed, setCheckFailed] = useState(false);
    const checkNow = useRef<() => void>(null);
    useStaffEvent({
        type: PROCESS_TASK_EXECUTION_STAFF_EVENT_TYPE,
        scope: instanceId,
        enabled,
        onEvent: () => {
            if (checkNow.current) checkNow.current();
            else onRefresh();
        },
    });

    // A step change needs no new task events, model definitions or pagination.
    const apply = useEffectEvent((current: RunningExecution[]) => {
        if (unavailable || !running || current.length !== running.length || current.some((entry, i) => entry.taskId !== running[i].taskId)) {
            onRefresh();
            return;
        }
        setCheckFailed(false);
        if (current.some((entry, i) => entry.step !== running[i].step)) {
            onStepChange(current);
        }
    });

    useEffect(() => {
        setCheckFailed(false);
        if (!enabled || (!running?.length && !unavailable)) return;
        let active = true;
        let checking = false;
        let pending = false;
        const check = async () => {
            if (document.visibilityState === 'hidden' || !AuthService.isAuthenticated()
                || (!AuthService.isAccessTokenValid() && !isUserActive())) return;
            if (checking) {
                pending = true;
                return;
            }
            checking = true;
            try {
                const current = await new ProcessInstanceTaskApiService().getRunningExecutions(instanceId);
                if (active && !pending) apply(current);
            } catch {
                if (active && !pending) setCheckFailed(true);
            } finally {
                checking = false;
                // A step change or rollback may have arrived after the server read the previous snapshot.
                if (active && pending) {
                    pending = false;
                    void check();
                }
            }
        };
        // A worker can disappear without sending a final event. Recheck live rows and unavailable snapshots.
        checkNow.current = check;
        const timer = window.setInterval(() => { if (!checking) void check(); }, 15_000);
        document.addEventListener('visibilitychange', check);
        return () => {
            active = false;
            checkNow.current = null;
            window.clearInterval(timer);
            document.removeEventListener('visibilitychange', check);
        };
    }, [enabled, instanceId, running, unavailable]);

    return enabled && (checkFailed || unavailable);
}
