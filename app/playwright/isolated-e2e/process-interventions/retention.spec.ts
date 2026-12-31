import {expect} from '@playwright/test';
import {DateTime} from 'luxon';
import {execFile} from 'node:child_process';
import {existsSync, realpathSync} from 'node:fs';
import {dirname, resolve, sep} from 'node:path';
import {promisify} from 'node:util';
import {Permission} from '../../../src/data/permissions/permission';
import {test, type Instance, type InterventionFixture, type InterventionRun, type Model} from '../../fixtures/intervention';
import {ownedInstance} from '../../fixtures/intervention-db';
import {applicationZone} from '../../fixtures/intervention-deadlines';
import {isolatedQuery as sql, verifiedBackendControl} from '../../fixtures/isolation';
import {type ExportOptions} from '../../fixtures/process';
import {evidenceFile, expectResponse, interveneUi, openIntervention} from '../../fixtures/staff-intervention';
import {checkStep} from '../../reporting/scenario';

const instancePath = (run: InterventionRun) => `/api/process-instances/${run.instanceId}/`;
const processPath = (run: InterventionRun) => `/api/processes/${run.processId}/`;

function makeRetentionDue(run: InterventionRun) {
    const changed = sql(`UPDATE process_instances SET keep_until=CURRENT_TIMESTAMP - interval '1 minute'
        WHERE ${ownedInstance(run)} AND status=4 AND keep_until IS NOT NULL RETURNING id`);
    expect(changed).toBe(String(run.instanceId));
}

function legacyWithoutRetention(run: InterventionRun) {
    const changed = sql(`UPDATE process_versions SET retention_time_value=NULL, retention_time_unit=NULL
        WHERE process_id=${run.processId} AND process_version=1
        AND EXISTS (SELECT 1 FROM process_instances WHERE ${ownedInstance(run)} AND status=1)
        RETURNING process_id`);
    expect(changed).toBe(String(run.processId));
}

function retainForDays(days: number) {
    return (model: Model) => {
        model.version.retentionTimeValue = days;
        model.version.retentionTimeUnit = 'Days';
    };
}

async function verifyRegularInstance(run: InterventionRun) {
    const process = await run.api.get<{id: number; slug: string}>(processPath(run));
    expect(process.id === run.processId && process.slug === run.slug, 'Expected a dedicated test process').toBe(true);
    expect(await run.api.all(`/api/process-test-claims/?processId=${run.processId}`)).toHaveLength(0);
    const instances = await run.api.all<Instance>(`/api/process-instances/?processId=${run.processId}`);
    expect(instances.map(instance => [instance.id, instance.createdForTestClaimId])).toEqual([[run.instanceId, null]]);
}

async function regular(fixture: InterventionFixture, options: ExportOptions = {}) {
    const run = await fixture.create({...options, regular: true});
    await run.api.ensurePermissions(Permission.PROCESS_INSTANCE_DELETE, Permission.PROCESS_DEFINITION_DELETE);
    // The test owns a published definition and its sole regular instance. Release its retention hold at teardown.
    fixture.deferCleanup(async () => {
        const instances = await run.api.all<Instance>(`/api/process-instances/?processId=${run.processId}`);
        if (instances.length === 0) return;
        expect(instances).toHaveLength(1);
        const instance = instances[0];
        expect(instance.id).toBe(run.instanceId);
        if (instance.status === 'Locked') await interveneUi(run, 'InstanceUnlocked', 'Testbereinigung');
        if (instance.status === 'Aborted' && instance.keepUntil && Date.parse(instance.keepUntil) > Date.now()) makeRetentionDue(run);
    });
    await run.start();
    return run;
}

for (const newVersion of [false, true]) {
    test(`retains the original case records ${newVersion ? 'after a new version is published' : 'for the configured period'}`, {tag: ['@requires-auth', '@writes', '@isolated', '@database']}, async ({interventionFixture}) => {
        const run = await regular(interventionFixture, {model: retainForDays(3)});
        if (newVersion) {
            const draft = await run.api.post<Record<string, unknown>>(`/api/processes/${run.processId}/new-version/1/`, {});
            expect(draft.processVersion).toBe(2);
            await run.api.put(`/api/process-versions/${run.processId}/2/`, {...draft, retentionTimeValue: 15});
            await run.api.put(`/api/process-versions/${run.processId}/2/publish/`, {});
        }
        const dialog = await openIntervention(run, 'InstanceTerminated');
        await expect(dialog.getByText(/für 3 Tage aufbewahrt/)).toBeVisible();
        await dialog.getByRole('button', {name: 'Abbrechen'}).click();
        const file = evidenceFile('Beendigungsnachweis.pdf', 'Aufbewahrung');
        await interveneUi(run, 'InstanceTerminated', 'Aufbewahrung prüfen', run.staff, [file]);
        const instance = await run.instance();
        expect(instance.createdForTestClaimId).toBeNull();
        expect(instance.initialProcessVersion).toBe(1);
        const expected = DateTime.fromISO(instance.finished!, {zone: await applicationZone(run.staff)}).plus({days: 3}).toMillis();
        expect(Date.parse(instance.keepUntil!)).toBe(expected);
        const row = run.staff.getByRole('row', {name: /^Aufbewahrung bis/});
        await expect(row).toBeVisible();
        await checkStep(run.staff, 'Verify the three-day retention period of the original version', row);
        await verifyRegularInstance(run);
        await expectResponse(await run.api.response('DELETE', instancePath(run)), 409);
        await expectResponse(await run.api.response('DELETE', processPath(run)), 409);
        const stored = (await run.attachments()).find(item => item.originalFileName === file.name);
        expect(stored).toBeDefined();
        expect((await run.attachmentBytes(stored!.key)).equals(file.buffer)).toBe(true);
    });
}

test('allows deletion of a terminated legacy case without a retention period', {tag: ['@requires-auth', '@writes', '@isolated', '@database']}, async ({interventionFixture}) => {
    const run = await regular(interventionFixture, {uploads: false});
    legacyWithoutRetention(run);
    const dialog = await openIntervention(run, 'InstanceTerminated');
    await expect(dialog.getByText(/nach der Beendigung nicht automatisch gelöscht/)).toBeVisible();
    await dialog.getByRole('button', {name: 'Abbrechen'}).click();
    await interveneUi(run, 'InstanceTerminated', 'Ohne Aufbewahrungsfrist');
    expect((await run.instance()).keepUntil).toBeNull();
    await verifyRegularInstance(run);
    expect((await run.api.response('DELETE', instancePath(run))).ok()).toBe(true);
    await expectResponse(await run.api.response('GET', instancePath(run)), 404);
});

test('cleans up only expired cases and their files when the isolated backend starts', {tag: ['@requires-auth', '@writes', '@isolated', '@database', '@restart']}, async ({interventionFixture}) => {
    const restart = verifiedBackendControl();
    const storageRoot = process.env.PROSUNA_E2E_ATTACHMENT_STORAGE_ROOT;
    const directory = resolve(dirname(restart), 'data/attachments');
    if (!storageRoot || realpathSync(storageRoot) !== directory) throw new Error('Expected the private test attachment directory.');
    const options = {model: retainForDays(2)};
    const due = await regular(interventionFixture, options);
    await due.api.ensurePermissions(Permission.AUDIT_LOG_READ);
    const kept = await regular(interventionFixture, options);
    const indefinite = await regular(interventionFixture);
    legacyWithoutRetention(indefinite);
    const pdf = evidenceFile('Aufbewahrungsnachweis.pdf', 'LOSCHUNG');
    for (const run of [due, kept, indefinite]) {
        await interveneUi(run, 'InstanceTerminated', 'Automatische Aufbewahrung', run.staff, [pdf]);
    }
    const files = await due.attachments();
    expect(files.length).toBeGreaterThan(0);
    const storageFiles = files.map(file => {
        const path = resolve(directory, file.storagePathFromRoot.replace(/^\/+/, ''));
        expect(path.startsWith(`${directory}${sep}`) && realpathSync(path) === path).toBe(true);
        return path;
    });
    for (const path of storageFiles) expect(existsSync(path)).toBe(true);
    makeRetentionDue(due);
    for (const run of [due, kept, indefinite]) await verifyRegularInstance(run);
    await test.step('Restart the disposable test installation and check that the expired case is gone', async () => {
        await promisify(execFile)(verifiedBackendControl(), ['restart'], {timeout: 180_000});
        await expect.poll(async () => (await due.api.response('GET', instancePath(due))).status(), {timeout: 90_000}).toBe(404);
    });
    const dueAudit = await due.api.all<{entityRef: string; triggerType: string; message: string}>(`/api/audit-logs/?entityRef=${due.instanceId}`);
    expect(dueAudit.some(event => event.triggerType === 'Delete' && event.message.includes('nach Ablauf der Aufbewahrungsfrist'))).toBe(true);
    for (const file of files) expect((await due.api.response('GET', `/api/process-instance-attachments/${file.key}/file/?download=true`)).ok()).toBe(false);
    for (const path of storageFiles) expect(existsSync(path)).toBe(false);
    expect((await kept.instance()).status).toBe('Aborted');
    expect((await indefinite.instance()).status).toBe('Aborted');
    for (const control of [kept, indefinite]) {
        const preserved = (await control.attachments()).find(file => file.originalFileName === pdf.name);
        expect(preserved).toBeDefined();
        expect((await control.attachmentBytes(preserved!.key)).equals(pdf.buffer)).toBe(true);
    }
});
