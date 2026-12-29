import {expect} from '@playwright/test';
import {lstatSync, readFileSync, renameSync, unlinkSync, writeFileSync} from 'node:fs';
import {resolve} from 'node:path';
import type {AssignmentFixture, TestAccount} from './assignment';
import {identityAccount} from './assignment-identity';
import {requireIsolated} from './isolation';
import {syncDirectory} from './isolation-policy';

export async function sync(fixture: AssignmentFixture, snapshot?: {operation: 'capture' | 'replay'; account: TestAccount}, timeout = 60_000) {
    const directory = syncDirectory(requireIsolated('@database'), process.env);
    let command = 'sync';
    if (snapshot) {
        requireIsolated('@fault-injection');
        const {operation, account} = snapshot;
        // The provider helper also verifies that the current test owns this exact identity.
        expect(account.email.startsWith(`${fixture.prefix}-`)).toBe(true);
        expect(await identityAccount(account, 'read')).toBe(operation === 'capture');
        command = `${operation} ${account.id} ${account.email}`;
    }

    const request = resolve(directory, 'sync.request');
    const pending = resolve(directory, 'sync.pending');
    const result = resolve(directory, 'sync.result');
    if (lstatSync(request, {throwIfNoEntry: false})) throw new Error('Another synchronization is pending.');
    if (lstatSync(result, {throwIfNoEntry: false})) {
        if (!lstatSync(result).isFile()) throw new Error('Unverified synchronization result.');
        unlinkSync(result);
    }
    // The launcher polls for this file. Publish only complete commands.
    writeFileSync(pending, command, {flag: 'wx'});
    renameSync(pending, request);
    await expect
        .poll(() => (lstatSync(result, {throwIfNoEntry: false})?.isFile() ? readFileSync(result, 'utf8') : ''), {
            timeout,
            message: 'The account synchronization must finish',
        })
        .toMatch(/^(ok|error)$/);
    expect(readFileSync(result, 'utf8'), 'The account synchronization must succeed').toBe('ok');
}
