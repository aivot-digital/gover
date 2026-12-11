import {Location} from 'react-router-dom';
import {ApiError} from '../models/api-error';

const APP_URI_QUERY_PARAM = 'app_uri';
const APP_STATE_QUERY_PARAM = 'app_state';
export const EDITOR_DRAFT_RETURN_PARAM = 'editor_draft_return';
export const AUTH_EXPIRATION_LOCAL_STORAGE_KEY = 'auth_expiration';
const CSRF_HEADER_NAME = 'X-CSRF-TOKEN';
// The reverse proxy answers with these while it cannot reach the backend, e.g. during a restart.
const BACKEND_UNREACHABLE_STATUSES = [502, 503, 504];
// The identity provider reports the remaining lifetime in whole seconds, so an unchanged session end can shift slightly.
const UNCHANGED_SESSION_END_TOLERANCE_MS = 2_000;
// Refreshes in quick succession move a renewable session end only slightly, so only a longer gap tells both cases apart.
const MIN_CONCLUSIVE_REFRESH_GAP_MS = 10_000;

interface JWT {
    accessExpires: number;
    refreshExpires: number;
    csrfToken?: string;
    /** When this browser last renewed the session, shared by all tabs through the local storage. */
    refreshedAt?: number;
    /** Whether the session reached its maximum lifespan, so a refresh no longer moves its end. */
    sessionEndReached?: boolean;
}

const STORAGE_KEY_POST_LOGIN_REDIRECT = 'oidc-post-login-redirect';

class _AuthService {
    private activeRefresh: Promise<void> | null = null;

    /**
     * Get the login URL for redirecting the user to the OIDC provider.
     */
    public getLoginUrl(location: Location, draftReturnId?: string): string {
        // Keep the post-login target per tab so multiple expired tabs do not overwrite each other.
        const current = getNormalizedCurrentUrl();
        try {
            sessionStorage.setItem(STORAGE_KEY_POST_LOGIN_REDIRECT, current.pathname + current.search + current.hash);
        } catch {
            // Login also works when browser storage is disabled.
        }

        let appUri = '/staff' + location.pathname;
        if (draftReturnId != null) {
            // The backend redirects to app_uri. The editor may update the hash outside React Router.
            current.searchParams.set(EDITOR_DRAFT_RETURN_PARAM, draftReturnId);
            appUri += current.search + current.hash;
        }

        const query = new URLSearchParams({
            [APP_URI_QUERY_PARAM]: appUri,
            [APP_STATE_QUERY_PARAM]: location.search,
        });
        return `/api/auth/login?${query.toString()}`;
    }

    /**
     * Refresh the stored JWT if it is close to expiration.
     * If the refresh fails, the stored JWT is cleared.
     */
    public async refresh(): Promise<void> {
        if (this.activeRefresh != null) {
            await this.activeRefresh;
            return;
        }

        this.activeRefresh = (async () => {
            const response = await fetch('/api/auth/refresh', {
                credentials: 'same-origin',
            });

            if (!response.ok) {
                // An unreachable backend says nothing about the session, so it is kept for the next refresh.
                if (!BACKEND_UNREACHABLE_STATUSES.includes(response.status)) {
                    this.logout();
                }
                const apiError: ApiError = {
                    details: undefined,
                    displayableToUser: false,
                    message: `Die Sitzung konnte nicht verlängert werden. HTTP-Statuscode: ${response.status}`,
                    status: response.status,
                }
                throw apiError;
            }

            const csrfToken = response.headers.get(CSRF_HEADER_NAME);
            if (csrfToken == null || csrfToken.length === 0) {
                this.logout();
                throw new Error('Authentication refresh did not return a CSRF token');
            }

            const jwt = await response.json() as JWT;
            const storedJwt = localStorage.getItem(AUTH_EXPIRATION_LOCAL_STORAGE_KEY);
            const previousJwt = storedJwt == null ? null : JSON.parse(storedJwt) as JWT;
            const refreshedAt = Date.now();
            const isConclusive = previousJwt?.refreshedAt != null
                && refreshedAt - previousJwt.refreshedAt >= MIN_CONCLUSIVE_REFRESH_GAP_MS;
            localStorage.setItem(AUTH_EXPIRATION_LOCAL_STORAGE_KEY, JSON.stringify({
                ...jwt,
                csrfToken,
                refreshedAt,
                // Keycloak caps the refresh token at the SSO session max lifespan: once it is reached, every refresh
                // returns the same end, while a refresh before that moves the end by the time since the last one.
                // Without a conclusive gap the previous verdict stays, so a renewable session keeps its renewal action.
                sessionEndReached: previousJwt != null && isConclusive
                    ? Math.abs(jwt.refreshExpires - previousJwt.refreshExpires) < UNCHANGED_SESSION_END_TOLERANCE_MS
                    : previousJwt?.sessionEndReached === true,
            }));
        })();

        try {
            await this.activeRefresh;
        } finally {
            this.activeRefresh = null;
        }
    }

    /**
     * Log out the user by clearing the stored JWT.
     */
    public logout(): void {
        localStorage.removeItem(AUTH_EXPIRATION_LOCAL_STORAGE_KEY);
    }

    /** When the session was last renewed in any tab, or null if that is unknown. */
    public getRefreshedAt(): number | null {
        const storedJwt = localStorage.getItem(AUTH_EXPIRATION_LOCAL_STORAGE_KEY);
        if (storedJwt == null) {
            return null;
        }

        return (JSON.parse(storedJwt) as JWT).refreshedAt ?? null;
    }

    /** Whether the session reached its maximum lifespan, so it ends at its expiration timestamp despite any refresh. */
    public isSessionEndReached(): boolean {
        const storedJwt = localStorage.getItem(AUTH_EXPIRATION_LOCAL_STORAGE_KEY);
        if (storedJwt == null) {
            return false;
        }

        return (JSON.parse(storedJwt) as JWT).sessionEndReached === true;
    }

    public getCsrfToken(): string | null {
        const storedJwt = localStorage.getItem(AUTH_EXPIRATION_LOCAL_STORAGE_KEY);
        if (storedJwt == null) {
            return null;
        }

        const jwt = JSON.parse(storedJwt) as JWT;
        return jwt.csrfToken ?? null;
    }

    /**
     * Get the expiration timestamp of the current refresh token.
     * This is in Milliseconds since the Unix epoch.
     * Returns null if no valid refresh token is available.
     */
    public getAccessExpirationTimestamp(): number | null {
        const storedJwt = localStorage.getItem(AUTH_EXPIRATION_LOCAL_STORAGE_KEY);
        if (storedJwt == null) {
            return null;
        }

        const jwt = JSON.parse(storedJwt) as JWT;

        if (this.isTokenExpired(jwt.accessExpires)) {
            return null;
        }

        return jwt.accessExpires;
    }

    /**
     * Get the expiration timestamp of the current refresh token.
     * This is in Milliseconds since the Unix epoch.
     * Returns null if no valid refresh token is available.
     */
    public getExpirationTimestamp(): number | null {
        const storedJwt = localStorage.getItem(AUTH_EXPIRATION_LOCAL_STORAGE_KEY);
        if (storedJwt == null) {
            return null;
        }

        const jwt = JSON.parse(storedJwt) as JWT;

        if (this.isTokenExpired(jwt.refreshExpires)) {
            return null;
        }

        return jwt.refreshExpires;
    }

    /**
     * Check if the user is currently authenticated.
     * A user is considered authenticated if there is a valid refresh token.
     */
    public isAuthenticated(): boolean {
        const exp = this.getExpirationTimestamp();
        return exp != null && exp > Date.now();
    }

    /**
     * Check if the user is currently authenticated.
     * A user is considered authenticated if there is a valid refresh token.
     */
    public isAccessTokenValid(): boolean {
        const exp = this.getAccessExpirationTimestamp();
        return exp != null && exp > Date.now();
    }

    /**
     * Check if a token is expired.
     *
     * @param token The token to check.
     * @private
     */
    private isTokenExpired(token: number): boolean {
        return token <= Date.now();
    }
}

export const AuthService = new _AuthService();



function getNormalizedCurrentUrl(): URL {
    const url = new URL(window.location.href);

    // Remove temporary auth/logout query params before restoring the route after login.
    [
        'code',
        'iss',
        'session_state',
        'logout',
        EDITOR_DRAFT_RETURN_PARAM,
    ].forEach((param) => {
        url.searchParams.delete(param);
    });

    return url;
}
