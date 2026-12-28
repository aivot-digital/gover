import {useEffect, useRef} from 'react';
import {subscribeStaffEvents} from '../staff-event-source';
import {AuthService} from '../../../services/auth-service';
import {isUserActive, onUserActivity} from '../user-activity';

// A burst of events, e.g. while a worker runs an instance, leads to at most one reload per interval.
const THROTTLE_INTERVAL = 1_000;

const RECHECK_INTERVAL = 60_000;

export interface UseStaffEventOptions {
    type: string;
    /** The ID of the resource. Without it, events for every resource of the type are handled. */
    scope?: string | number | null;
    enabled?: boolean;
    /** Reloads the view. It also runs after a lost connection is restored, because events may have been missed. */
    onEvent: () => void;
}

/** Runs onEvent when the backend reports a matching event, under the conditions of {@link guardReloads}. */
export function useStaffEvent({type, scope, enabled = true, onEvent}: UseStaffEventOptions): void {
    const onEventRef = useRef(onEvent);
    const normalizedScope = scope == null ? null : String(scope);

    useEffect(() => {
        onEventRef.current = onEvent;
    }, [onEvent]);

    useEffect(() => {
        if (!enabled) {
            return;
        }

        return guardReloads((schedule) => subscribeStaffEvents((event) => {
            if (event == null || (event.type === type && (normalizedScope == null || event.scope === normalizedScope))) {
                schedule();
            }
        }), () => onEventRef.current());
    }, [enabled, type, normalizedScope]);
}

/**
 * Reloads a view regularly, because an event can get lost without a lost connection, e.g. if another backend stops
 * before it passes the event on. Enable this only while the view shows a state that ends without the user, and under
 * the same conditions as a reload after an event.
 */
export function useStaffRecheck({enabled, onRecheck}: {enabled: boolean; onRecheck: () => void}): void {
    const onRecheckRef = useRef(onRecheck);

    useEffect(() => {
        onRecheckRef.current = onRecheck;
    }, [onRecheck]);

    useEffect(() => {
        if (!enabled) {
            return;
        }

        return guardReloads((schedule) => {
            const interval = window.setInterval(schedule, RECHECK_INTERVAL);
            return () => window.clearInterval(interval);
        }, () => onRecheckRef.current());
    }, [enabled]);
}

/**
 * A reload waits while the tab is hidden, and while it would renew the session of a user who has been inactive, because
 * a reload with an expired access token refreshes it.
 *
 * @param subscribe passes on a function that requests a reload, and returns how to stop requesting it
 */
function guardReloads(subscribe: (schedule: () => void) => () => void, reload: () => void): () => void {
    let timeout: number | undefined;
    let deferred = false;

    const canReload = () => document.visibilityState !== 'hidden'
        && AuthService.isAuthenticated()
        && (AuthService.isAccessTokenValid() || isUserActive());

    const schedule = () => {
        if (!canReload()) {
            deferred = true;
            return;
        }
        timeout ??= window.setTimeout(() => {
            timeout = undefined;
            // The tab may have been hidden or the token may have expired during the interval.
            if (!canReload()) {
                deferred = true;
                return;
            }
            reload();
        }, THROTTLE_INTERVAL);
    };

    const resume = () => {
        if (deferred && canReload()) {
            deferred = false;
            schedule();
        }
    };

    const unsubscribe = subscribe(schedule);
    const stopWaitingForUser = onUserActivity(resume);
    document.addEventListener('visibilitychange', resume);

    return () => {
        unsubscribe();
        stopWaitingForUser();
        window.clearTimeout(timeout);
        document.removeEventListener('visibilitychange', resume);
    };
}
