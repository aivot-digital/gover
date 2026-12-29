import {assignment, AssignmentRun, literal, assignmentTest as test, type Model} from '../../fixtures/assignment';
import {formRequest, identity, uniqueEmail} from '../../fixtures/participant';
import {paymentModel, paymentProvider, tlsReady} from '../../fixtures/payment';
import template from '../../models/intervention-process.json';
import {assignOnlyTask, checkAssignment, handOverBeforeDeletion} from './task-handover';

for (const status of ['AwaitingPayment', 'AwaitingCustomer'] as const) {
    test(
        `A pending ${status === 'AwaitingPayment' ? 'payment' : 'participant response'} blocks deletion of the assignee`,
        {tag: ['@requires-auth', '@writes', '@external-service', '@identity-admin', '@mailpit', '@isolated']},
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
            const submission = await process.startForm({identityEmail: uniqueEmail(), waitFor: {dataKey: key, status}});
            const run = new AssignmentRun(process, submission.instanceId);
            const task = await run.waitForTask(key, status);
            await assignOnlyTask(run, task.id, account);
            const assigned = await checkAssignment(run, task.id, status, account.id);
            const label = status === 'AwaitingPayment' ? 'Wartet auf Zahlungsbestätigung' : 'Wartet auf Rückmeldung';
            await handOverBeforeDeletion(run, account, assigned, label);
        },
    );
}
