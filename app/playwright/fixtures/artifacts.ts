import {spawnSync} from 'node:child_process';
import {createHash} from 'node:crypto';
import {expect} from '@playwright/test';

export interface ExportEvent {
    id: number;
    taskId: number | null;
    restartForTaskId: number | null;
    timestamp: string;
    level: string;
    technical: boolean;
    audit: boolean;
    historyRelevant: boolean;
    manual: boolean;
    title: string;
    message: string | null;
    actorId: string | null;
    actor: string | null;
    representedUserId: string | null;
    representedUser: string | null;
}

export interface ExportStep {
    number: number;
    taskId: number;
    previousTaskId: number | null;
    restartForTaskId: number | null;
    incomingPort: string | null;
    processVersion: number;
    nodeId: number;
    dataKey: string;
    name: string;
    status: string;
    started: string;
    finished: string | null;
    summary: string | null;
    events: ExportEvent[];
}

export interface ExportAttachment {
    key: string;
    fileName: string;
    originalFileName: string;
    taskId: number | null;
    setId: number | null;
    setName: string | null;
    setDataKey: string | null;
    path: string | null;
    exclusionCode: 'PREVIOUS_EXPORT' | 'HISTORY_ONLY' | 'NOT_SELECTED' | null;
    exclusionReason: string | null;
}

export interface ExportManifest {
    formatVersion: number;
    scope: 'History' | 'Instance';
    exportedAt: string;
    caseNumber: string;
    attachmentSelection: boolean;
    sha256: Record<string, string>;
}

export interface ExportInstance {
    id: number;
    caseNumber: string;
    process: string;
    processId: number;
    initialVersion: number;
    status: string;
    fileNumbers: string[];
    started: string;
    finished: string | null;
    test: boolean;
    exportedAt: string;
    scope: 'History' | 'Instance';
    excerpt: boolean;
    attachmentSelection: boolean;
}

export interface ExportChanges {
    available: boolean;
    changes: Array<{path: string[]; kind: 'added' | 'removed' | 'changed'; before: unknown; after: unknown}>;
}

export interface ArchivePackage {
    entries: Map<string, Buffer>;
    manifest: ExportManifest;
    instance: ExportInstance;
    history: ExportStep[];
    events: ExportEvent[];
    attachments: ExportAttachment[];
    pdfText: string;
    taskData(step: ExportStep): {
        task: ExportStep;
        processData: Record<string, unknown>;
        nodeData: Record<string, unknown>;
        changes: ExportChanges;
    };
}

const MAX_TOOL_OUTPUT = 256 * 1024 * 1024;

/** Read the rendered PDF text with an installed extractor. */
export function pdfText(bytes: Buffer): string {
    expect(bytes.subarray(0, 5).toString()).toBe('%PDF-');
    let result = spawnSync('pdftotext', ['-layout', '-', '-'], {
        input: bytes, encoding: 'utf8', maxBuffer: MAX_TOOL_OUTPUT,
    });
    if (result.error && (result.error as NodeJS.ErrnoException).code === 'ENOENT') {
        // Ghostscript is available on the local macOS development environment.
        result = spawnSync('gs', ['-q', '-dSAFER', '-dBATCH', '-dNOPAUSE', '-sDEVICE=txtwrite', '-sOutputFile=-', '-'], {
            input: bytes, encoding: 'utf8', maxBuffer: MAX_TOOL_OUTPUT,
        });
    }
    if (result.error && (result.error as NodeJS.ErrnoException).code === 'ENOENT') {
        throw new Error('Install pdftotext (Poppler) or Ghostscript for the process export E2E tests.');
    }
    if (result.error || result.status !== 0) {
        throw new Error('The PDF text extractor could not read the exported document.');
    }
    const normalized = result.stdout.normalize('NFC').replace(/\s+/gu, ' ').trim();
    expect(normalized.length, 'Extracted PDF text').toBeGreaterThan(0);
    return normalized;
}

/** Use the Python standard library to read entries and verify ZIP CRCs without extracting untrusted paths. */
export function readZip(bytes: Buffer): Map<string, Buffer> {
    const script = `
import base64, io, json, sys, zipfile
with zipfile.ZipFile(io.BytesIO(sys.stdin.buffer.read())) as archive:
    entries = archive.infolist()
    if len(set(entry.filename for entry in entries)) != len(entries):
        raise ValueError('Duplicate ZIP entry names')
    print(json.dumps({entry.filename: base64.b64encode(archive.read(entry)).decode('ascii') for entry in entries}))
`;
    const output = spawnSync('python3', ['-c', script], {input: bytes, encoding: 'utf8', maxBuffer: MAX_TOOL_OUTPUT});
    if (output.error || output.status !== 0) throw new Error('Python 3 could not read the ZIP or verify its entries.');
    const entries = new Map(Object.entries(JSON.parse(output.stdout) as Record<string, string>)
        .map(([path, value]) => [path, Buffer.from(value, 'base64')]));
    for (const path of entries.keys()) {
        expect(path.startsWith('/'), `Absolute archive path: ${path}`).toBe(false);
        expect(path).not.toContain('\\');
        expect(path.split('/')).not.toContain('..');
    }
    return entries;
}

function entry(entries: Map<string, Buffer>, path: string): Buffer {
    const bytes = entries.get(path);
    expect(bytes, `Required ZIP entry ${path}`).toBeDefined();
    return bytes!;
}

export function readJson<T = unknown>(entries: Map<string, Buffer>, path: string): T {
    return JSON.parse(entry(entries, path).toString('utf8')) as T;
}

export function assertPackage(bytes: Buffer, scope: 'History' | 'Instance', caseNumber?: string): ArchivePackage {
    const entries = readZip(bytes);
    const manifest = readJson<ExportManifest>(entries, 'manifest.json');
    const instance = readJson<ExportInstance>(entries, 'process-instance.json');
    const history = readJson<ExportStep[]>(entries, 'history.json');
    const events = readJson<ExportEvent[]>(entries, 'events.json');
    const attachments = readJson<ExportAttachment[]>(entries, 'attachments/index.json');
    expect(manifest.formatVersion).toBe(1);
    expect(manifest.scope).toBe(scope);
    expect(instance.scope).toBe(scope);
    expect(instance.excerpt).toBe(false);
    expect(instance.caseNumber).toBe(manifest.caseNumber);
    if (caseNumber != null) expect(instance.caseNumber).toBe(caseNumber);
    expect(instance.exportedAt).toBe(manifest.exportedAt);
    expect(instance.attachmentSelection).toBe(manifest.attachmentSelection);
    expect(Number.isNaN(Date.parse(manifest.exportedAt))).toBe(false);
    // Keep explicit directories for layout checks. Only files participate in the manifest.
    const files = [...entries.keys()].filter(path => !path.endsWith('/'));
    expect(Object.keys(manifest.sha256).sort()).toEqual(files.filter(path => path !== 'manifest.json').sort());
    for (const [path, checksum] of Object.entries(manifest.sha256)) {
        expect(createHash('sha256').update(entry(entries, path)).digest('hex'), `SHA-256 of ${path}`).toBe(checksum);
    }

    const paths = ['README.md', 'README.en.md', 'manifest.json', 'process-instance.json', 'history.json', 'events.json', 'history.pdf', 'attachments/index.json'];
    for (const file of ['README.md', 'README.en.md']) {
        expect(entry(entries, file).toString('utf8')).not.toContain('<!-- package-summary -->');
        expect(entry(entries, file).toString('utf8')).toContain('history.pdf');
    }
    const taskData = (step: ExportStep) => {
        const prefix = `tasks/${String(step.number).padStart(3, '0')}-${step.taskId}/`;
        return {
            task: readJson<ExportStep>(entries, `${prefix}task.json`),
            processData: readJson<Record<string, unknown>>(entries, `${prefix}process-data.json`),
            nodeData: readJson<Record<string, unknown>>(entries, `${prefix}node-data.json`),
            changes: readJson<ExportChanges>(entries, `${prefix}changes.json`),
        };
    };
    const taskIds = new Set(history.map(step => step.taskId));
    expect(taskIds.size).toBe(history.length);
    const eventIds = new Set(events.map(event => event.id));
    expect(eventIds.size).toBe(events.length);
    expect(history.map(step => step.number)).toEqual(history.map((_, index) => index + 1));
    for (const step of history) {
        const prefix = `tasks/${String(step.number).padStart(3, '0')}-${step.taskId}/`;
        paths.push(...['task.json', 'process-data.json', 'node-data.json', 'changes.json'].map(name => prefix + name));
        const data = taskData(step);
        expect(data.task).toEqual(step);
        expect(data.changes.available).toBe(step.previousTaskId == null || taskIds.has(step.previousTaskId));
        if (!data.changes.available) expect(data.changes.changes).toEqual([]);
        expect(step.status).not.toBe('Restarted');
        for (const event of step.events) expect(eventIds.has(event.id)).toBe(true);
    }
    for (const attachment of attachments) {
        if (attachment.path != null) {
            expect(scope).toBe('Instance');
            expect(attachment.path.startsWith(`attachments/files/${attachment.key}/`)).toBe(true);
            expect(attachment.exclusionCode).toBeNull();
            expect(entry(entries, attachment.path)).toBeDefined();
            paths.push(attachment.path);
        } else {
            expect(attachment.exclusionCode).toBeTruthy();
            expect(attachment.exclusionReason).toBeTruthy();
        }
    }
    expect(files.sort()).toEqual(paths.sort());
    const text = pdfText(entry(entries, 'history.pdf'));
    expect(text).toContain(instance.caseNumber);
    expect(text).toContain('Vorgangskennung');
    expect(text).toContain('Exportiert am');
    return {entries, manifest, instance, history, events, attachments, taskData, pdfText: text};
}

/** Check generated data, report text and entry names. Original attachment bytes are intentionally preserved. */
export function assertNoSecrets(artifact: ArchivePackage | Buffer, secrets: string[]): void {
    const targets = Buffer.isBuffer(artifact)
        ? [['PDF text', pdfText(artifact)]]
        : [
            ['PDF text', artifact.pdfText],
            ...[...artifact.entries.keys()].map(path => ['ZIP path', path]),
            ...[...artifact.entries.entries()]
                .filter(([path]) => path.endsWith('.json') && !path.startsWith('attachments/files/'))
                .map(([path, bytes]) => [path, bytes.toString('utf8')]),
        ];
    for (const secret of secrets.filter(value => value.length > 0)) {
        for (const [name, content] of targets) {
            // Text extraction can introduce a space at a PDF line break in a key or URL.
            const found = content.includes(secret) || (name === 'PDF text' && !/\s/u.test(secret) && content.replace(/\s+/gu, '').includes(secret));
            expect(found, `Sensitive value found in ${name}`).toBe(false);
        }
    }
}
