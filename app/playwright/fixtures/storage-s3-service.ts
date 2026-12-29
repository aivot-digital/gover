import {execFileSync} from 'node:child_process';
import {randomBytes} from 'node:crypto';
import {request as httpRequest} from 'node:http';
import {resolve} from 'node:path';
import {expect} from '@playwright/test';
import type {AssignmentFixture} from './assignment';
import {requireIsolated} from './isolation';
import {localService} from './local-service';
import {localS3, requireBucket, s3, type S3Credentials} from './storage-s3';

const compose = resolve(__dirname, '../../../development/compose.yml');
const container = (...command: string[]) => ['compose', '-f', compose, 'exec', '-T', 's3-object-storage', ...command];
/** Buckets, accounts and policies of a test; nothing else is ever changed in the local S3 service. */
const owned = /^e2e-[a-f0-9]{16}$/;
const hex = (length: number) => randomBytes(length).toString('hex').slice(0, length);

/** Name of the objects the writable check of Prosuna creates and removes. */
export const testObjectPrefix = 'permissions-check-temp-';

/**
 * Runs commands in the admin shell of the local S3 service. Its HTTP interface for accounts is read-only, so the
 * accounts of a test are managed the way an administrator of the service would do it.
 */
function weedShell(...commands: string[]) {
    requireIsolated('@s3-admin');
    if (process.env.E2E_S3_ADMIN_ENABLED !== '1') throw new Error('Approve disposable local storage administration.');
    try {
        return execFileSync('docker', container('weed', 'shell'), {
            input: `${commands.join('\n')}\n`, encoding: 'utf8', timeout: 60_000, stdio: 'pipe',
        });
    } catch {
        throw new Error('The local storage service could not configure a disposable test account.');
    }
}

/** What a key may do with the objects of a bucket. */
export type S3ObjectRight = 'GetObject' | 'PutObject' | 'DeleteObject';

/** Every key may find and list its bucket; without these rights the client of Prosuna cannot connect at all. */
const connectRights = ['ListBucket', 'GetBucketLocation'];

export interface RestrictedS3Key extends S3Credentials {
    /** Replaces the rights of the key and waits until the S3 service applies them. */
    allow(rights: S3ObjectRight[]): Promise<void>;
}

/**
 * An access key of the local S3 service that can connect to one bucket of the test and only has the given rights
 * on its objects. Account, key and policy are removed after the test.
 */
export async function restrictedS3Key(fixture: AssignmentFixture, bucket: string, rights: S3ObjectRight[]): Promise<RestrictedS3Key> {
    requireBucket(bucket);
    requireIsolated('@s3-admin');
    const name = `e2e-${hex(16)}`;
    if (weedShell('s3.config.show').includes(name)) throw new Error('Temporary storage account already exists.');
    const credentials = {accessKey: `e2e${hex(20)}`, secretKey: hex(40)};
    // Registered before anything exists, so an account that was only partly set up is removed as well.
    fixture.deferCleanup(async () => { requireBucket(bucket); removeAccount(name); });
    weedShell(`s3.user.create -name ${name} -access_key ${credentials.accessKey} -secret_key ${credentials.secretKey}`);

    async function allow(granted: S3ObjectRight[]) {
        requireBucket(bucket);
        requireIsolated('@s3-admin');
        const policy = {Version: '2012-10-17', Statement: [{
            Effect: 'Allow', Action: [...connectRights, ...granted].map(right => `s3:${right}`),
            Resource: [`arn:aws:s3:::${bucket}`, `arn:aws:s3:::${bucket}/*`],
        }]};
        execFileSync('docker', container('sh', '-c', `cat > /tmp/${name}.json`), {input: JSON.stringify(policy), timeout: 30_000});
        weedShell(`s3.policy -put -name=${name} -file=/tmp/${name}.json`, `s3.policy.attach -policy ${name} -user ${name}`);
        await expect.poll(() => effectiveRights(bucket, credentials), {
            timeout: 30_000, message: `The S3 service applies the rights ${granted.join(', ')}`,
        }).toEqual([...granted].sort());
    }

    await allow(rights);
    return {...credentials, allow};
}

/**
 * What a key may actually do with the objects of a bucket, found out by trying it on an object that is removed
 * again. Returns nothing as long as the key cannot connect to the bucket.
 */
async function effectiveRights(bucket: string, credentials: S3Credentials) {
    const probe = `/${bucket}/e2e-rights-probe`;
    const granted: S3ObjectRight[] = [];
    if ((await s3('HEAD', `/${bucket}`, undefined, credentials)).status !== 200) return null;
    if ((await s3('GET', `/${bucket}?location=`, undefined, credentials)).status !== 200) return null;
    if ((await s3('PUT', probe, Buffer.from('probe'), credentials)).status === 200) granted.push('PutObject');
    // The object of the read and delete attempts must exist, whether or not the key itself could create it.
    expect((await s3('PUT', probe, Buffer.from('probe'))).status, 'Prepare the probe object').toBe(200);
    if ((await s3('GET', probe, undefined, credentials)).status === 200) granted.push('GetObject');
    if ((await s3('DELETE', probe, undefined, credentials)).status === 204) granted.push('DeleteObject');
    expect([204, 404], 'Remove the probe object').toContain((await s3('DELETE', probe)).status);
    return granted.sort();
}

function removeAccount(name: string) {
    if (!owned.test(name)) throw new Error('Only accounts created by a test are removed.');
    weedShell(`s3.policy.detach -policy ${name} -user ${name}`, `s3.policy -delete -name=${name}`, `s3.user.delete -name ${name}`);
    execFileSync('docker', container('rm', '-f', `/tmp/${name}.json`), {timeout: 30_000});
    const remaining = weedShell('s3.config.show');
    if (remaining.includes(name)) throw new Error(`The S3 account or policy ${name} could not be removed.`);
}

export interface S3Gate {
    /** The endpoint to configure in a storage provider. Its requests reach the local S3 service through the gate. */
    endpoint: string;
    /** Every request the gate saw, as `METHOD /path [if-none-match] -> answer`. */
    requests: string[];
    /** The service does not know writes that only succeed if the name is free and answers them like S3 does: 501. */
    conditionalWritesUnsupported: boolean;
    /** Somebody else stores this content under the name of a test object right before Prosuna writes it. */
    occupyTestObjectWith: Buffer | null;
    /** The service stores a test object, but its answer never arrives. */
    loseWriteAnswers: boolean;
    /** The service fails to delete objects with an internal error. */
    failDeletions: boolean;
    /** Stops the gate. From then on nothing answers under its endpoint, as if the storage were switched off. */
    close(): Promise<void>;
}

const s3Error = (code: string, message: string, resource: string) =>
    `<?xml version="1.0" encoding="UTF-8"?>\n<Error><Code>${code}</Code><Message>${message}</Message><Resource>${resource}</Resource><RequestId>e2e</RequestId></Error>`;

/**
 * Stands between the backend and the local S3 service. It passes every request on unchanged, signature included,
 * and can let the service behave like one that lacks a feature or fails at a certain point.
 */
export async function s3Gate(fixture: AssignmentFixture, ownedBucket: string): Promise<S3Gate> {
    requireBucket(ownedBucket);
    const upstream = new URL(localS3.endpoint);
    const gate: S3Gate = {
        endpoint: '', requests: [], conditionalWritesUnsupported: false, occupyTestObjectWith: null, loseWriteAnswers: false, failDeletions: false,
        close: async () => undefined,
    };

    const service = await localService((incoming, response) => {
        const chunks: Buffer[] = [];
        incoming.on('data', chunk => chunks.push(chunk));
        incoming.on('end', async () => {
            let path: string;
            try {
                path = decodeURIComponent(new URL(incoming.url ?? '/', upstream).pathname);
            } catch {
                response.writeHead(400).end();
                return;
            }
            const [, bucket, ...key] = path.split('/');
            if (bucket !== ownedBucket || !incoming.url?.startsWith(`/${ownedBucket}`)
                || key.some(part => part === '..' || part === '.') || (incoming.method === 'DELETE' && !key.join('/'))) {
                response.writeHead(403).end();
                return;
            }
            const object = key.join('/');
            const conditional = incoming.headers['if-none-match'] === '*';
            const label = `${incoming.method} ${path}${conditional ? ' [if-none-match]' : ''}`;
            const writesTestObject = incoming.method === 'PUT' && object.startsWith(testObjectPrefix);
            const refuse = (status: number, code: string, message: string) => {
                gate.requests.push(`${label} -> ${status} ${code} (gate)`);
                response.writeHead(status, {'Content-Type': 'application/xml'}).end(s3Error(code, message, path));
            };
            try {
                if (writesTestObject && conditional && gate.conditionalWritesUnsupported) {
                    return refuse(501, 'NotImplemented', 'A header you provided implies functionality that is not implemented');
                }
                if (incoming.method === 'DELETE' && object && gate.failDeletions) {
                    return refuse(500, 'InternalError', 'We encountered an internal error, please try again.');
                }
                if (writesTestObject && gate.occupyTestObjectWith) {
                    expect((await s3('PUT', `/${bucket}/${object}`, gate.occupyTestObjectWith)).status, 'Occupy the name of the test object').toBe(200);
                    gate.requests.push(`occupied /${bucket}/${object}`);
                }

                const forwarded = httpRequest({
                    host: upstream.hostname, port: upstream.port, method: incoming.method, path: incoming.url,
                    // The host header is part of the signature and has to arrive as the backend sent it.
                    headers: incoming.headers,
                }, answer => {
                    const body: Buffer[] = [];
                    answer.on('data', chunk => body.push(chunk));
                    answer.on('end', () => {
                        if (writesTestObject && gate.loseWriteAnswers) {
                            gate.requests.push(`${label} -> ${answer.statusCode}, answer lost`);
                            incoming.socket.destroy();
                            return;
                        }
                        gate.requests.push(`${label} -> ${answer.statusCode}`);
                        response.writeHead(answer.statusCode ?? 502, answer.headers).end(Buffer.concat(body));
                    });
                });
                forwarded.on('error', () => {
                    gate.requests.push(`${label} -> upstream unavailable`);
                    response.writeHead(502).end();
                });
                forwarded.end(Buffer.concat(chunks));
            } catch {
                gate.requests.push(`${label} -> upstream unavailable`);
                response.writeHead(502).end();
            }
        });
    });

    let closed = false;
    gate.endpoint = service.origin;
    gate.close = async () => {
        if (closed) return;
        closed = true;
        await service.close();
    };
    fixture.deferCleanup(() => gate.close());
    return gate;
}
