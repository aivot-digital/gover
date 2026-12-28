// Pages register here while they hold unsaved changes. Actions that leave the application outside the router,
// such as signing out, never reach the change blocker of a page and ask this registry instead.
const sources = new Set<symbol>();

/** Returns the function that removes the registration again. */
export function registerUnsavedChanges(): () => void {
    const source = Symbol('unsaved-changes');
    sources.add(source);
    return () => {
        sources.delete(source);
    };
}

export function hasUnsavedChanges(): boolean {
    return sources.size > 0;
}
