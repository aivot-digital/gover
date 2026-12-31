import {randomUUID} from 'node:crypto';
import {chmodSync, lstatSync, mkdtempSync, realpathSync, rmSync} from 'node:fs';
import {join} from 'node:path';
import {expect, test, type TestInfo} from '@playwright/test';
import {Permission} from '../../src/data/permissions/permission';
import {literal, type AssignmentFixture} from './assignment';
import {requireIsolated} from './isolation';
import {privateRunDirectory} from './isolation-policy';
import {cleanupOwned} from './process';
import {createBucket, localS3} from './storage-s3';
import {webDavServer} from './storage-webdav';

export const storageTags = ['@isolated', '@writes', '@requires-auth', '@external-service'];

const providers = new WeakMap<TestInfo, Map<number, string>>();

export function ownedStorageId(id: number) {
    requireIsolated('@external-service');
    if (!providers.get(test.info())?.has(id)) throw new Error('Expected a storage provider created by this test.');
    return id;
}

// Also check the marker in the SQL statement, so IDs from an unrelated installation cannot match.
export function storageIndexOwner(providerId: number) {
    requireIsolated('@database');
    const id = ownedStorageId(providerId);
    const prefix = providers.get(test.info())?.get(id);
    if (!prefix || !/^e2e-[a-f0-9]{12}$/.test(prefix)) throw new Error('Invalid provider owner.');
    return `(SELECT id FROM storage_providers WHERE id = ${id} AND name LIKE '${prefix} %' AND NOT system_provider)`;
}

/** Created under the disposable backend's allowed storage root, never under a developer's data directory. */
export function localStorageRoot(fixture: AssignmentFixture) {
    const data = () => {
        const run = privateRunDirectory(requireIsolated('@external-service'), process.env);
        const path = join(run, 'data');
        if (!lstatSync(path).isDirectory() || realpathSync(path) !== path) throw new Error('Invalid storage root.');
        return path;
    };
    if (!/^e2e-[a-f0-9]{12}$/.test(fixture.prefix)) throw new Error('Invalid test directory name.');
    const root = mkdtempSync(join(data(), fixture.prefix + '-'));
    const created = lstatSync(root);
    fixture.deferCleanup(async () => {
        if (!root.startsWith(join(data(), fixture.prefix + '-'))) throw new Error('Unexpected storage location.');
        const current = lstatSync(root);
        if (!current.isDirectory() || current.ino !== created.ino || current.dev !== created.dev) {
            throw new Error('Local test storage was replaced.');
        }
        chmodSync(root, 0o700);
        rmSync(root, {recursive: true, force: true});
    });
    return root;
}

export interface Provider {id: number; name: string; status: string; statusMessage: string | null}
export type ProviderType = 'Assets' | 'Attachments' | 'External';

const attachmentsDefault = 'storage.attachments.default_storage_provider';

/** Stores a secret, for example the password of a storage provider, and removes it after the test. */
export async function secret(fixture: AssignmentFixture, value: string) {
    requireIsolated('@external-service');
    await fixture.api.ensurePermissions(Permission.SECRET_CREATE, Permission.SECRET_READ, Permission.SECRET_DELETE);
    const name = `${fixture.prefix} Speicher ${randomUUID().slice(0, 8)}`;
    const entry = await fixture.api.post<{key: string}>('/api/secrets/', {
        name, description: 'Synthetisches Testgeheimnis', value,
    });
    if (!/^[a-f0-9-]{36}$/.test(entry.key)) throw new Error('Invalid storage secret reference.');
    fixture.deferCleanup(async () => {
        requireIsolated('@external-service');
        const path = `/api/secrets/${entry.key}/`;
        const current = await fixture.api.get<{name: string; key: string}>(path);
        if (current.name !== name || current.key !== entry.key) throw new Error('Storage secret ownership changed.');
        await fixture.api.delete(path);
    });
    return entry.key;
}

export async function createProvider(fixture: AssignmentFixture, label: string, type: ProviderType,
                                     definition: 'webdav_storage' | 's3_storage' | 'local_disk_storage', configuration: Record<string, string>,
                                     readOnlyStorage = false) {
    requireIsolated('@external-service');
    await fixture.api.ensurePermissions(Permission.STORAGE_PROVIDER_CREATE, Permission.STORAGE_PROVIDER_READ, Permission.STORAGE_PROVIDER_DELETE);
    const name = `${fixture.prefix} ${label}`;
    const location = definition === 'webdav_storage' ? 'WebDAV' : definition === 's3_storage' ? 'S3' : 'local';
    const provider = await test.step(`Create a ${readOnlyStorage ? 'read-only ' : ''}${location} provider for ${type.toLowerCase()} storage`,
        () => fixture.api.post<Provider>('/api/storage-providers/', {
            id: 0, status: 'SyncPending',
            name, description: 'E2E-Speicheranbieter', type,
            storageProviderDefinitionKey: `de.aivot.core.${definition}`, storageProviderDefinitionVersion: 1,
            readOnlyStorage, maxFileSizeInBytes: 10_000_000, systemProvider: false, testProvider: false, metadataAttributes: [],
            configuration: Object.fromEntries(Object.entries(configuration).map(([key, value]) => [key, literal(value)])),
        }));
    if (!Number.isSafeInteger(provider.id) || provider.id < 1 || provider.name !== name) throw new Error('Unexpected storage provider.');
    const info = test.info();
    const owned = providers.get(info) ?? new Map<number, string>();
    providers.set(info, owned.set(provider.id, fixture.prefix));
    fixture.deferCleanup(async () => {
        await cleanupOwned<Provider>(fixture.api, '/api/storage-providers/', ownedStorageId(provider.id), current => current.name === name);
        owned.delete(provider.id);
    });
    return provider;
}

/** Marks a provider as read-only or writable, as the switch on its page does. */
export async function setReadOnly(fixture: AssignmentFixture, provider: Provider, readOnlyStorage: boolean) {
    await fixture.api.ensurePermissions(Permission.STORAGE_PROVIDER_UPDATE);
    const current = await fixture.api.get<Provider>(`/api/storage-providers/${ownedStorageId(provider.id)}/`);
    if (current.name !== provider.name || current.id !== provider.id) throw new Error('Storage provider ownership changed.');
    await fixture.api.put(`/api/storage-providers/${provider.id}/`, {...current, readOnlyStorage});
}

/**
 * Waits for the first synchronization of a new provider. It creates the index entry of the root folder; creating a
 * folder before that fails with an internal error.
 */
export async function waitUntilSynchronized(fixture: AssignmentFixture, provider: Provider) {
    await expect.poll(async () => (await fixture.api.get<Provider>(`/api/storage-providers/${provider.id}/`)).status, {
        timeout: 60_000, message: `Storage provider ${provider.id} is synchronized`,
    }).toBe('Synced');
}

/** A storage provider on a WebDAV server of the test. */
export async function webDavProvider(fixture: AssignmentFixture, label: string, type: ProviderType, basePath = '/') {
    const server = await webDavServer();
    fixture.deferCleanup(() => server.close());
    const provider = await createProvider(fixture, label, type, 'webdav_storage', {
        base_url: server.origin, base_path: basePath, username: server.username, password_secret: await secret(fixture, server.password),
    });
    return {server, provider};
}

/** A storage provider on a bucket of its own in the local S3 service. Bucket and objects are removed after the test. */
export async function s3Provider(fixture: AssignmentFixture, label: string, type: ProviderType) {
    const bucket = await createBucket(fixture);
    const provider = await createProvider(fixture, label, type, 's3_storage', {
        endpoint: localS3.endpoint, bucket, access_key: localS3.accessKey, secret_key_secret: await secret(fixture, localS3.secretKey),
    });
    return {bucket, provider};
}

/** Makes a provider the default for instance attachments and restores the previous default after the test. */
export async function useForAttachments(fixture: AssignmentFixture, providerId: number) {
    ownedStorageId(providerId);
    await fixture.api.ensurePermissions(Permission.SYSTEM_CONFIG_READ, Permission.SYSTEM_CONFIG_UPDATE);
    const read = async () => (await fixture.api.all<{key: string; value: string}>('/api/system-configs/'))
        .find(config => config.key === attachmentsDefault)?.value;
    const previous = await read();
    if (!previous) throw new Error('The test installation has no default storage for attachments.');
    // Restore the original default before provider cleanup, unless another actor has changed it.
    fixture.deferCleanup(async () => {
        const current = await read();
        if (current === previous) return;
        if (String(current) !== String(ownedStorageId(providerId))) throw new Error('Default storage changed during the test.');
        await fixture.api.put(`/api/system-configs/${attachmentsDefault}/`, {value: String(previous), changeConfirmed: true});
    });
    await test.step('Select this provider as the default for case attachments',
        () => fixture.api.put(`/api/system-configs/${attachmentsDefault}/`, {value: String(providerId), changeConfirmed: true}));
}

function encodePath(path: string) {
    const parts = path.split('/');
    if (parts.some(part => part === '.' || part === '..' || part.includes('\\'))) throw new Error('Invalid test path.');
    return parts.map(encodeURIComponent).join('/');
}

export function sendAsset(fixture: AssignmentFixture, providerId: number, path: string, content: Buffer, type: string, isPrivate = false) {
    const form = new FormData();
    form.set('file', new Blob([new Uint8Array(content)], {type}), path.split('/').at(-1)!);
    form.set('data', new Blob([JSON.stringify({isPrivate, metadata: {}})], {type: 'application/json'}), 'data.json');
    return fixture.api.multipart('POST', `/api/assets/${ownedStorageId(providerId)}/files/${encodePath(path)}`, form);
}

/** Files and media of one storage provider, used as an account with access to "Dateien und Medien" would. */
export function assets(fixture: AssignmentFixture, providerId: number) {
    const base = `/api/assets/${ownedStorageId(providerId)}`;
    return {
        createFolder: (path: string) => fixture.api.post(`${base}/folders/${encodePath(path)}/`, {}),
        deleteFolder: (path: string) => test.step(`Delete the folder “${path}” including its contents`,
            () => fixture.api.response('DELETE', `${base}/folders/${encodePath(path)}/`)),
        /** Names of the entries of a folder as Prosuna lists them; folders end with a slash. */
        async list(path = '') {
            const entries = await fixture.api.get<{pathFromRoot: string; directory: boolean}[]>(`${base}/folders/${path ? `${encodePath(path)}/` : ''}`);
            return entries.map(entry => entry.pathFromRoot).sort();
        },
        async upload(path: string, content: string) {
            const response = await sendAsset(fixture, providerId, path, Buffer.from(content), 'text/plain');
            expect(response.ok(), `Upload ${path} (HTTP ${response.status()})`).toBe(true);
        },
    };
}
