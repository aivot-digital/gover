import {expect} from '@playwright/test';
import {expectAccount, openDeletion} from '../../fixtures/account-deletion';
import {assignment, literal, assignmentTest as test, type Model} from '../../fixtures/assignment';
import {formRequest, identity, uniqueEmail} from '../../fixtures/participant';
import {paymentModel, paymentProvider, tlsReady} from '../../fixtures/payment';
import template from '../../models/intervention-process.json';

for (const status of ['AwaitingPayment', 'AwaitingCustomer'] as const) {
    test(
        `A pending ${status === 'AwaitingPayment' ? 'payment' : 'participant response'} blocks deletion of the assignee`,
        {tag: ['@requires-auth', '@writes', '@external-service', '@mailpit', '@isolated']},
        async ({fixture}) => {
            if (status === 'AwaitingPayment') test.skip(!tlsReady(), 'Configure the local test payment service.');
            const account = await fixture.account('Zuständig');
            const definition = structuredClone(template) as unknown as Model;
            for (const node of definition.nodes.filter((node) => node.processNodeDefinitionKey === 'de.aivot.core.manual_action')) {
                Object.assign(node.configuration, assignment(literal([{type: 'user', id: fixture.user.id}])));
            }
            if (status === 'AwaitingPayment') {
                paymentModel(definition, 'later', await paymentProvider(fixture));
            } else {
                definition.nodes.find((node) => node.dataKey === 'eingang')!.configuration.identities = literal([identity()]);
                formRequest(definition);
            }
            const process = await fixture.create(definition);
            const key = status === 'AwaitingPayment' ? 'zahlung' : 'nachforderung';
            const run = await process.startForm({identityEmail: uniqueEmail(), waitFor: {dataKey: key, status}});
            const task = await run.waitForTask(key, status);
            const assigned = await run.api.put<{assignedUserId: string}>(`/api/process-instance-tasks/${task.id}/reassign/`, {
                assignedUserId: account.id,
            });
            expect(assigned.assignedUserId).toBe(account.id);
            expect((await run.instance()).assignedUserId).toBeNull();
            await openDeletion(fixture.staff, account);
            const dialog = fixture.staff.getByRole('dialog', {name: 'Löschen nicht möglich'});
            const label = status === 'AwaitingPayment' ? 'Wartet auf Zahlungsbestätigung' : 'Wartet auf Rückmeldung';
            const name = `Aufgabe #${task.id} in Vorgang #${run.instanceId} (${label})`;
            await expect(dialog.getByRole('link', {name, exact: true})).toBeVisible();
            const response = await fixture.api.response('DELETE', `/api/users/${account.id}/`);
            expect(response.status(), 'Deletion must be refused while a reply is pending').toBe(409);
            await expectAccount(fixture, account, 'active');
        },
    );
}
