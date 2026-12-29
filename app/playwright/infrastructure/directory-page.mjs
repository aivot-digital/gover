// The isolated account sync must make the same page requests as a large staff directory.
// Real accounts follow the synthetic rows so the final page includes the operator.
export function directoryPage(synthetic, existing, query) {
    const first = Number(query.get('first') ?? 0);
    const max = Number(query.get('max') ?? 100);
    if (!Number.isSafeInteger(first) || first < 0 || !Number.isSafeInteger(max) || max < 1) {
        throw new Error('Invalid directory page.');
    }
    const rows = synthetic.map(account => {
        if (!/^e2e-[a-f0-9]{12}-kc\d{4}@example\.test$/.test(account.email) ||
            !/^[a-f0-9-]{36}$/.test(account.id)) throw new Error('Unexpected test identity.');
        return {
            ...account, firstName: 'Keycloak', username: account.email.split('@')[0],
            enabled: true, emailVerified: true, requiredActions: [],
        };
    });
    const accounts = rows.concat(existing);
    const page = accounts.slice(first, first + max);
    return {page, counts: {first, max, returned: page.length, total: accounts.length}};
}
