import {randomUUID} from 'node:crypto';
import {existsSync, readFileSync, renameSync, unlinkSync, writeFileSync} from 'node:fs';
import {join} from 'node:path';
import type {AssignmentFixture} from './assignment';
import {requireIsolated} from './isolation';
import {privateRunDirectory} from './isolation-policy';

function gateDirectory(kind: 'smtp' | 'directory') {
    requireIsolated('@external-service');
    const directory = privateRunDirectory(requireIsolated('@fault-injection'), process.env);
    if (!existsSync(join(directory, kind + '.ready'))) throw new Error('Start the matching disposable test area before using its gate.');
    return directory;
}

export function breakMailDelivery() {
    const file = join(gateDirectory('smtp'), 'smtp-fault');
    writeFileSync(file, 'refuse', {flag: 'wx', mode: 0o600});
    return () => unlinkSync(file);
}

export interface AnnouncedAccount {id: string; email: string; lastName: string}
export interface AccountListRequest {first: number; max: number; returned: number; total: number}

// Only synthetic rows and page counts pass through the runner's private files. Each test
// keeps its own identifiers when a later synchronization omits an individual account.
const identifiers = new WeakMap<AssignmentFixture, string[]>();

export async function announce(fixture: AssignmentFixture, count: number, missing: number[] = []): Promise<AnnouncedAccount[]> {
    const directory = gateDirectory('directory');
    const {prefix} = fixture;
    if (!/^e2e-[a-f0-9]{12}$/.test(prefix) || !Number.isSafeInteger(count) || count < 1 || count > 2_001) {
        throw new Error('Unexpected account list for this test.');
    }
    const ids = identifiers.get(fixture) ?? [];
    while (ids.length < count) ids.push(randomUUID());
    identifiers.set(fixture, ids);
    const accounts = ids.slice(0, count).flatMap((id, index) => {
        if (missing.includes(index + 1)) return [];
        const number = String(index + 1).padStart(4, '0');
        return [{id, email: `${prefix}-kc${number}@example.test`, lastName: `${prefix} ${number}`}];
    });
    const pending = join(directory, 'directory.pending');
    writeFileSync(pending, JSON.stringify(accounts), {flag: 'wx', mode: 0o600});
    writeFileSync(join(directory, 'pages.jsonl'), '', {mode: 0o600});
    renameSync(pending, join(directory, 'directory.json'));
    return accounts;
}

export async function accountListRequests(): Promise<AccountListRequest[]> {
    const lines = readFileSync(join(gateDirectory('directory'), 'pages.jsonl'), 'utf8');
    return lines.trim().split('\n').filter(Boolean).map(line => JSON.parse(line));
}

export async function resetAnnouncements() {
    const file = join(gateDirectory('directory'), 'directory.json');
    if (existsSync(file)) unlinkSync(file);
}
