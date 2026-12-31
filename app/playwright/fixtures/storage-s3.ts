import {createHash, createHmac, randomUUID} from 'node:crypto';
import {expect, test, type TestInfo} from '@playwright/test';
import type {AssignmentFixture} from './assignment';
import {requireIsolated} from './isolation';

export interface S3Credentials {accessKey: string; secretKey: string}

export const localS3 = {
    endpoint: 'http://localhost:9000',
    get accessKey() {return setting('E2E_S3_ACCESS_KEY');},
    get secretKey() {return setting('E2E_S3_SECRET_KEY');},
};

function setting(key: string) {
    requireIsolated('@s3');
    requireIsolated('@external-service');
    const value = process.env[key];
    if (!value) throw new Error(`Configure ${key} for disposable local storage.`);
    return value;
}

// A prefix alone does not establish ownership. Only the creating test may write or clean up.
const buckets = new WeakMap<TestInfo, Set<string>>();

export function requireBucket(bucket: string) {
    requireIsolated('@s3');
    if (!buckets.get(test.info())?.has(bucket)) throw new Error('Expected a bucket created by this test.');
}

export async function createBucket(fixture: AssignmentFixture) {
    requireIsolated('@s3');
    const info = test.info();
    const bucket = `${fixture.prefix}-${randomUUID().slice(0, 8)}`;
    if (!/^e2e-[a-f0-9]{12}-[a-f0-9]{8}$/.test(bucket)) throw new Error('Invalid test bucket name.');
    const path = `/${bucket}`;
    expect((await request('HEAD', path)).status, 'Reserve a new bucket name').toBe(404);
    expect((await request('PUT', path)).status, 'Create the test bucket').toBe(200);
    const owned = buckets.get(info) ?? new Set<string>();
    buckets.set(info, owned.add(bucket));
    fixture.deferCleanup(async () => {
        requireBucket(bucket);
        for (const key of await s3Keys(bucket)) {
            const response = await s3('DELETE', `${path}/${key}`);
            expect([204, 404], 'Remove this test object').toContain(response.status);
        }
        expect([200, 204, 404], 'Remove this test bucket').toContain((await s3('DELETE', path)).status);
        owned.delete(bucket);
    });
    return bucket;
}

type Method = 'GET' | 'PUT' | 'DELETE' | 'HEAD';

export async function s3(method: Method, path: string, body?: Buffer, credentials?: S3Credentials) {
    const bucket = path.split(/[/?]/)[1];
    // The missing-bucket scenario checks that a connection test did not create its sibling.
    const missing = method === 'GET' && path === `/${bucket}?list-type=2` && bucket.endsWith('-fehlt');
    requireBucket(missing ? bucket.slice(0, -6) : bucket);
    return request(method, path, body, credentials);
}

const sha256 = (value: string | Buffer) => createHash('sha256').update(value).digest('hex');
const hmac = (key: string | Buffer, value: string) => createHmac('sha256', key).update(value).digest();

/** Path-style AWS Signature V4 for the local development service. */
async function request(method: Method, path: string, body: Buffer = Buffer.alloc(0), credentials: S3Credentials = localS3) {
    const url = new URL(path, localS3.endpoint);
    if (url.origin !== localS3.endpoint || url.pathname !== path.split('?')[0] || !/^\/e2e-[a-f0-9]{12}-[a-f0-9]{8}(?:-fehlt)?(?:\/[a-zA-Z0-9._/-]*)?$/.test(url.pathname)) {
        throw new Error('Unexpected S3 test path.');
    }
    const amzDate = new Date().toISOString().replace(/[-:]|\.\d{3}/g, '');
    const date = amzDate.slice(0, 8);
    const payloadHash = sha256(body);
    const headers: Record<string, string> = {host: url.host, 'x-amz-content-sha256': payloadHash, 'x-amz-date': amzDate};
    const signedHeaders = Object.keys(headers).sort().join(';');
    const canonicalRequest = [
        method, url.pathname.split('/').map(encodeURIComponent).join('/'), url.searchParams.toString(),
        ...Object.keys(headers).sort().map(key => `${key}:${headers[key]}`), '', signedHeaders, payloadHash,
    ].join('\n');
    const scope = `${date}/us-east-1/s3/aws4_request`;
    const stringToSign = ['AWS4-HMAC-SHA256', amzDate, scope, sha256(canonicalRequest)].join('\n');
    const signingKey = ['us-east-1', 's3', 'aws4_request'].reduce<Buffer>((key, part) => hmac(key, part), hmac(`AWS4${credentials.secretKey}`, date));
    const signature = createHmac('sha256', signingKey).update(stringToSign).digest('hex');
    return fetch(url, {
        method, redirect: 'error', signal: AbortSignal.timeout(30_000),
        body: method === 'PUT' ? new Uint8Array(body) : undefined,
        headers: {
            ...headers,
            Authorization: `AWS4-HMAC-SHA256 Credential=${credentials.accessKey}/${scope}, SignedHeaders=${signedHeaders}, Signature=${signature}`,
        },
    });
}

/** Keys of all objects in a bucket of the local S3 service. The service returns at most 1,000 keys per request. */
export async function s3Keys(bucket: string) {
    const keys: string[] = [];
    for (;;) {
        const after = keys.length ? `&start-after=${encodeURIComponent(keys.at(-1)!)}` : '';
        const response = await s3('GET', `/${bucket}?list-type=2${after}`);
        expect(response.status, `List bucket ${bucket}`).toBe(200);
        const page = [...(await response.text()).matchAll(/<Key>([^<]+)<\/Key>/g)].map(match => match[1]);
        if (page.length && page[0] === keys.at(-1)) throw new Error('S3 pagination did not advance.');
        keys.push(...page);
        if (page.length < 1000) return keys.sort();
    }
}
