import {expect, request, type Locator, type Page} from '@playwright/test';
import {randomUUID} from 'node:crypto';
import {Permission} from '../../src/data/permissions/permission';
import {type CommunicationProvider, type CommunicationProviderBinding} from '../../src/modules/communication/models';
import {checkStep} from '../reporting/scenario';
import {environment} from './environment';
import {literal, type InterventionFixture, type InterventionRun, type Model, type Node} from './intervention';
import {openDecisionDialog, type ActionLabel as Action} from './staff-intervention';

export {participantAccounts} from '../pages/identity';

export const uniqueEmail = () => `intervention-${randomUUID()}@example.test`;
export const identity = (id = 'participant', title = 'Beteiligte Person') => ({id, title, allowsMail: true, isOptional: false, options: []});
export const messageConfig = {
    execution_type: literal('automatic'),
    automatic_subject: literal('Bitte Angaben übermitteln'),
    automatic_content: literal('Bitte bearbeiten Sie die angeforderte Aufgabe.'),
};

export function insertBeforeStaff(model: Model, node: Node, outgoingPort: string) {
    const staff = model.nodes.find(node => node.dataKey === 'pruefung')!;
    const incoming = model.edges.find(edge => edge.toNodeId === staff.id)!;
    model.nodes.push(node);
    incoming.toNodeId = node.id;
    model.edges.push({...incoming, id: Math.max(...model.edges.map(edge => edge.id)) + 1, fromNodeId: node.id, toNodeId: staff.id, viaPort: outgoingPort});
}

export function nodeId(model: Model) {
    return Math.max(...model.nodes.map(node => node.id)) + 1;
}

export function requestLayout(dataKey: string, attachments = false) {
    const children: Record<string, unknown>[] = [
        {type: 15, id: 'ergaenzung', label: 'Ergänzende Angabe', destinationKey: 'ergaenzung', required: true, weight: 12},
    ];
    if (attachments) children.push({type: 22, id: 'nachweis', label: 'Nachweis der beteiligten Person', destinationKey: 'nachweis',
        extensions: ['pdf'], isMultifile: true, minFiles: 0, maxFiles: 3, submittedFileName: 'Nachweis', weight: 12});
    return {type: 3, id: `${dataKey}-fields`, name: 'Angeforderte Angaben', weight: 12, children};
}

export function formRequest(model: Model, dataKey = 'nachforderung', identityId = 'participant', override: Record<string, unknown> = {}) {
    const id = nodeId(model);
    const node: Node = {
        id, processId: 0, processVersion: 1, processNodeDefinitionKey: 'de.aivot.core.form_request', processNodeDefinitionVersion: 1,
        dataKey, name: 'Angaben anfordern', deadlines: {}, outputMappings: {}, savedWithErrors: false,
        configuration: {
            recipientMode: literal('existing'), recipientIdentityId: literal(identityId),
            uiDefinition: literal(requestLayout(dataKey)),
            ...messageConfig, ...Object.fromEntries(Object.entries(override).map(([key, value]) => [key, literal(value)])),
        },
    };
    insertBeforeStaff(model, node, 'submitted');
}

export async function customerLink(run: InterventionRun, dataKey: string) {
    const task = await run.waitForTask(dataKey, ['AwaitingCustomer', 'AwaitingPayment', 'Completed']);
    const instance = await run.instance();
    return `/process/${instance.accessKey}/tasks/${task.accessKey}`;
}

export async function mailLink(run: InterventionRun, dataKey: string, recipient: string) {
    const path = await customerLink(run, dataKey);
    const baseURL = process.env.E2E_MAILPIT_URL;
    if (!baseURL) throw new Error('Set E2E_MAILPIT_URL to the test mailbox before using mail links.');
    const mailpit = await request.newContext({baseURL, maxRedirects: 0, storageState: {cookies: [], origins: []}});

    try {
        await expect.poll(async () => {
            const search = await mailpit.get(`/api/v1/search?query=${encodeURIComponent(`to:${recipient}`)}`);
            expect(search.ok()).toBe(true);
            const result = await search.json() as {messages: {ID: string; To: {Address: string}[]}[]};
            for (const candidate of result.messages ?? []) {
                if (!candidate.To.some(to => to.Address === recipient)) continue;
                const response = await mailpit.get(`/api/v1/message/${candidate.ID}`);
                expect(response.ok()).toBe(true);
                const {Text, HTML} = await response.json() as {Text: string; HTML: string};
                const links = [...(`${Text}\n${HTML}`).matchAll(/https?:\/\/[^\s"'<>]+\/process\/[^\s"'<>]+\/tasks\/[^\s"'<>]+/g)];
                const located = links.find(match => new URL(match[0]).pathname === path);
                if (located) {
                    const url = new URL(located[0]);
                    expect(url.origin === environment.baseURL && !url.username && !url.password,
                        'The email must point to the approved Prosuna origin').toBe(true);
                    return true;
                }
            }
            return false;
        }, {timeout: 30_000}).toBe(true);
        return new URL(path, environment.baseURL).href;
    } finally {await mailpit.dispose();}
}

export async function openIntervention(run: InterventionRun, action: Action, note: string) {
    const dialog = await openDecisionDialog(run, action);
    await dialog.getByRole('textbox', {name: 'Vermerk'}).fill(note);
    return dialog;
}

export async function sendIntervention(run: InterventionRun, dialog: Locator, action: Action, status = 200) {
    const button = dialog.getByRole('button', {name: action, exact: true});
    await checkStep(run.staff, `Confirm the decision with “${action}”`, button);
    const submitted = run.staff.waitForResponse(response => response.request().method() === 'POST' &&
        new URL(response.url()).pathname === `/api/process-instances/${run.instanceId}/interventions/`);
    await button.click();
    const response = await submitted;
    expect(response.status(), 'Intervention API response').toBe(status);
    if (status === 200) await expect(dialog).toBeHidden();
    return response;
}

export async function intervene(run: InterventionRun, action: Action, note = 'E2E Testvermerk') {
    return sendIntervention(run, await openIntervention(run, action, note), action);
}

export async function expectBlocked(page: Page, ended = false) {
    const notice = page.getByText(ended ? 'Der Vorgang wurde manuell beendet' : 'Der Vorgang ist vorübergehend gesperrt', {exact: true});
    await expect(notice).toBeVisible();
    await checkStep(page, ended ? 'The participant sees that the case ended' : 'The participant sees that the case is locked', notice);
    await expect(page.getByText(ended ? 'Vorgang manuell beendet' : 'Vorgang gesperrt', {exact: true})).toBeVisible();
    await expect(page.getByText(/Bei Fragen wenden Sie sich bitte an die zuständige Stelle/)).toBeVisible();
    await expect(page.getByRole('button', {name: 'Angaben übermitteln', exact: true})).toHaveCount(0);
}

export function taskApi(url: string) {return `/api/public/processes/${new URL(url, environment.baseURL).pathname.split('/process/')[1]}/`;}

export async function verifyBlockedMutations(page: Page, api: string) {
    const responses = await Promise.all([
        page.request.get(api),
        page.request.post(`${api}derive/`, {data: {ergaenzung: literal('Veraltete Änderung')}}),
        page.request.put(`${api}?event=submit`, {multipart: {inputs: JSON.stringify({ergaenzung: literal('Veraltete Änderung')})}}),
    ]);
    for (const response of responses) {
        expect(response.status()).toBe(409);
        expect(await response.json()).toMatchObject({details: {reason: 'instance_blocked'}});
    }
}

export function gate() {
    let release!: () => void;
    const wait = new Promise<void>(resolve => {release = resolve;});
    return {wait, release};
}

/** A test-owned communication binding for the dedicated local OIDC provider. */
export async function createOidcMailBinding(fixture: InterventionFixture, providerKey: string) {
    const {api} = await fixture.login();
    await api.ensurePermissions(Permission.IDENTITY_PROVIDER_READ, Permission.COMMUNICATION_PROVIDER_CREATE,
        Permission.COMMUNICATION_PROVIDER_READ, Permission.COMMUNICATION_PROVIDER_UPDATE, Permission.COMMUNICATION_PROVIDER_DELETE);
    const definitions = await api.get<{key: string; version: number}[]>('/api/communication-providers/definitions/');
    const definition = definitions.find(definition => definition.key === 'de.aivot.core.mail_communication_provider');
    expect(definition).toBeTruthy();
    const provider = await api.get<{isTestProvider: boolean; attributes: {keyInData: string}[]}>(`/api/identity-providers/${providerKey}/`);
    expect(provider.isTestProvider).toBe(true);
    const emailAttribute = provider.attributes.find(attribute => attribute.keyInData === 'email');
    expect(emailAttribute).toBeTruthy();
    const name = `E2E Zustellweg ${randomUUID().slice(0, 8)}`;
    const communication = await api.post<{id: number}>('/api/communication-providers/', {
        communicationProviderDefinitionKey: definition!.key, communicationProviderDefinitionVersion: definition!.version,
        name, description: 'Synthetische E2E-Kommunikation', configuration: {senderMode: literal('default')},
        isEnabled: true, isTestProvider: true,
    });
    fixture.deferCleanup(async () => {
        const path = `/api/communication-providers/${communication.id}/`;
        const current = await api.get<CommunicationProvider>(path);
        expect(current.id === communication.id && current.name === name && current.isTestProvider,
            'Cannot remove an unrelated communication provider').toBe(true);
        await api.put(path, {...current, isEnabled: false});
        await api.delete(path);
    });
    const binding = await api.post<{id: number}>('/api/communication-providers/bindings/', {
        identityProviderKey: providerKey, communicationProviderId: communication.id, name,
        description: 'Test-Zustellung per E-Mail', configuration: {emailAttribute: literal(emailAttribute!.keyInData)}, isEnabled: true,
    });
    fixture.deferCleanup(async () => {
        const bindings = await api.get<CommunicationProviderBinding[]>(`/api/communication-providers/bindings/?identityProviderKey=${providerKey}`);
        const current = bindings.find(item => item.id === binding.id);
        expect(current?.name === name && current.communicationProviderId === communication.id && current.identityProviderKey === providerKey,
            'Cannot remove an unrelated communication binding').toBe(true);
        await api.delete(`/api/communication-providers/bindings/${binding.id}/`);
    });
    return name;
}

export async function chooseMailBinding(page: Page, name: string, email: string) {
    const radio = page.getByRole('radio', {name: new RegExp(name)});
    await expect(radio).toBeVisible();
    if (!await radio.isChecked()) await radio.check();
    const address = page.getByRole('textbox', {name: /E-Mail-Adresse/});
    await expect.poll(async () => (await address.inputValue()) === email, {message: 'Use the dedicated provider identity'}).toBe(true);
    await page.getByRole('button', {name: 'Fortfahren', exact: true}).click();
}
