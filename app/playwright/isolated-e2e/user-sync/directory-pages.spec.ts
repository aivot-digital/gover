import {expect} from '@playwright/test';
import {openStaff, test, type AssignmentFixture} from '../../fixtures/administration';
import {accountListRequests, announce, resetAnnouncements} from '../../fixtures/administration-gates';
import {isolatedQuery} from '../../fixtures/isolation';
import {checkStep} from '../../reporting/scenario';
import {sync} from '../../fixtures/identity-sync';

const syncTags = ['@requires-auth', '@writes', '@isolated', '@external-service', '@identity-admin', '@fault-injection', '@database'];
const pageSize = 1000;

interface Account {email: string; enabled: boolean; deletedInIdp: boolean}

const account = (fixture: AssignmentFixture, id: string) => fixture.api.get<Account>(`/api/users/${id}/`);

function storedActive(prefix: string) {
    if (!/^e2e-[a-f0-9]{12}$/.test(prefix)) throw new Error('Invalid test prefix.');
    return Number(isolatedQuery(`SELECT count(*) FROM users
        WHERE email LIKE '${prefix}-kc%@example.test' AND enabled AND NOT deleted_in_idp`));
}

function directory(fixture: AssignmentFixture) {
    if (!/^e2e-[a-f0-9]{12}$/.test(fixture.prefix)) throw new Error('Invalid test prefix.');
    const known = new Set<string>();
    fixture.deferCleanup(async () => {
        await resetAnnouncements();
        // Omitted accounts lose their original test address on deletion. Check both the generated
        // identity and the expected address or its masked form. Batch IDs to bound the command size.
        const ids = [...known];
        for (let offset = 0; offset < ids.length; offset += 200) {
            const batch = ids.slice(offset, offset + 200).map(id => `'${id}'`).join(',');
            isolatedQuery(`DELETE FROM users WHERE id IN (${batch})
                AND (email LIKE '${fixture.prefix}-kc%@example.test'
                    OR (deleted_in_idp AND NOT enabled AND email = 'e******@example.test'))`);
        }
    });
    return async (count: number, missing: number[] = []) => {
        const description = missing.length ? `Omit account ${missing.join(', ')} from the next synchronization`
            : `Add ${count} test accounts before the existing directory entries and synchronize`;
        return test.step(description, async () => {
            const accounts = await announce(fixture, count, missing);
            for (const {id, email} of accounts) {
                if (!/^[a-f0-9-]{36}$/.test(id) || !email.startsWith(fixture.prefix + '-kc')) {
                    throw new Error('Unexpected directory entry.');
                }
                known.add(id);
            }
            await sync(fixture, undefined, 300_000);
            return accounts;
        });
    };
}

test('Synchronizing 1005 extra accounts keeps existing staff on the second page active', {tag: syncTags}, async ({fixture}) => {
    test.setTimeout(720_000);
    const synchronize = directory(fixture);
    // A real account of the identity provider. The announced accounts are listed in front of it, so it lies on
    // the second page of the account list, like the administrator of this test.
    const colleague = await fixture.account('Kollegin', []);
    const announced = await synchronize(1005);

    const requests = await accountListRequests();
    expect(requests.map(request => request.first), 'Both pages of the account list were requested').toEqual([0, pageSize]);
    expect(requests[0].returned).toBe(pageSize);
    expect(requests[1].returned).toBe(requests[0].total - pageSize);
    expect(storedActive(fixture.prefix)).toBe(1005);
    for (const number of [1, 1000, 1001, 1005]) {
        const stored = await account(fixture, announced[number - 1].id);
        expect(stored, `Account ${number} is active`).toMatchObject({enabled: true, deletedInIdp: false, email: announced[number - 1].email});
    }

    // Accounts beyond the first page must not be mistaken for accounts that left the identity provider.
    expect(await account(fixture, colleague.id)).toMatchObject({enabled: true, deletedInIdp: false, email: colleague.email});
    expect(await account(fixture, fixture.user.id)).toMatchObject({enabled: true, deletedInIdp: false});

    const page = fixture.staff;
    await openStaff(page, '/users');
    const search = page.getByRole('searchbox', {name: 'Mitarbeiter:in suchen'});
    await checkStep(page, 'Search for account 1005 under “Mitarbeiter:in suchen”', search, () => search.fill(announced[1004].lastName));
    const row = page.getByRole('row').filter({hasText: announced[1004].email});
    await expect(row).toBeVisible({timeout: 60_000});
    await expect(row).toContainText('Aktiv');
    await checkStep(page, 'Check that account 1005 is “Aktiv”', row.getByText('Aktiv', {exact: true}));
});

test('Synchronization reads through the final page for 999, 1000 and 2001 accounts', {tag: syncTags}, async ({fixture}) => {
    test.setTimeout(1_320_000);
    const synchronize = directory(fixture);
    await synchronize(1);
    const [sample] = await accountListRequests();
    const real = sample.total - 1;
    expect(real, 'The identity provider has fewer real accounts than one page').toBeLessThan(pageSize - 1);

    for (const [total, pages] of [[999, [0]], [1000, [0, pageSize]], [2001, [0, pageSize, 2 * pageSize]]] as const) {
        await synchronize(total - real);
        const requests = await accountListRequests();
        expect(requests.map(request => request.first), `${total} accounts`).toEqual([...pages]);
        expect(requests.reduce((sum, request) => sum + request.returned, 0), `All ${total} accounts were delivered`).toBe(total);
        expect(storedActive(fixture.prefix), `All announced accounts of ${total} are stored`).toBe(total - real);
    }
    expect(await account(fixture, fixture.user.id)).toMatchObject({enabled: true, deletedInIdp: false});
});

test('Removing one second-page account deactivates only that account', {tag: syncTags}, async ({fixture}) => {
    test.setTimeout(720_000);
    const synchronize = directory(fixture);
    const announced = await synchronize(1005);
    expect(storedActive(fixture.prefix)).toBe(1005);

    // Account 1003 leaves the identity provider. It lay on the second page of the account list.
    await synchronize(1005, [1003]);

    expect(await account(fixture, announced[1002].id)).toMatchObject({enabled: false, deletedInIdp: true});
    expect(storedActive(fixture.prefix), 'All other accounts stay active').toBe(1004);
    for (const number of [1, 1000, 1001, 1002, 1004, 1005]) {
        expect(await account(fixture, announced[number - 1].id), `Account ${number} is active`).toMatchObject({enabled: true, deletedInIdp: false});
    }
    expect(await account(fixture, fixture.user.id)).toMatchObject({enabled: true, deletedInIdp: false});
});
