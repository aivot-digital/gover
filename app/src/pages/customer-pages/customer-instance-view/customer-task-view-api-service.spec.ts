import {literalAuthoredValue} from '../../../models/element-data';
import {afterEach, describe, expect, it, vi} from 'vitest';
import {BaseApiService} from '../../../services/base-api-service';
import {
    CustomerTaskViewApiService,
    isRequiredIdentityAuthenticationError,
} from './customer-task-view-api-service';

describe('CustomerTaskViewApiService', () => {
    afterEach(() => {
        vi.restoreAllMocks();
    });

    it('loads customer task views without invoking staff authentication handling', async () => {
        const get = vi
            .spyOn(BaseApiService.prototype, 'get')
            .mockResolvedValue({layout: {}, data: {}, events: []});

        await new CustomerTaskViewApiService().getTaskView('instance', 'task');

        expect(get).toHaveBeenCalledWith('/api/public/processes/instance/tasks/task/', {
            skipAuthCheck: true,
            doNotHandleStatusCodes: true,
        });
    });

    it('downloads the confirmation scoped to the customer task link', async () => {
        const get = vi.spyOn(BaseApiService.prototype, 'getBlob').mockResolvedValue(new Blob());
        await new CustomerTaskViewApiService().downloadPaymentConfirmation('case+a', 'task+a');
        expect(get).toHaveBeenCalledWith('/api/public/processes/case%2Ba/tasks/task%2Ba/payment-confirmation/', {
            skipAuthCheck: true,
            doNotHandleStatusCodes: true,
        });
    });

    it('requests the instance status for the task of the customer link', async () => {
        const get = vi
            .spyOn(BaseApiService.prototype, 'get')
            .mockResolvedValue({tasks: []});

        await new CustomerTaskViewApiService().getInstanceStatus('instance', 'task');

        expect(get).toHaveBeenCalledWith('/api/public/processes/instance/', {
            skipAuthCheck: true,
            query: {
                task: 'task',
            },
        });
    });

    it('requests the instance status without a task key when the link has none', async () => {
        const get = vi
            .spyOn(BaseApiService.prototype, 'get')
            .mockResolvedValue({tasks: []});

        await new CustomerTaskViewApiService().getInstanceStatus('instance');

        expect(get).toHaveBeenCalledWith('/api/public/processes/instance/', {
            skipAuthCheck: true,
            query: {
                task: undefined,
            },
        });
    });

    it('creates a login link with the cleaned origin and existing task query parameters', () => {
        const link = new CustomerTaskViewApiService().createRequiredIdentityAuthenticationStartLink(
            'instance/key',
            'task key',
            'https://prosuna.example.test/process/instance/tasks/task?foo=bar&identity-state=0&error=failed',
        );
        const linkUrl = new URL(link);
        const origin = new URL(linkUrl.searchParams.get('origin') ?? '');

        expect(linkUrl.pathname).toBe('/api/public/processes/instance%2Fkey/tasks/task%20key/identity/start/');
        expect(linkUrl.searchParams.get('foo')).toBe('bar');
        expect(origin.searchParams.get('foo')).toBe('bar');
        expect(origin.searchParams.has('identity-state')).toBe(false);
        expect(origin.searchParams.has('error')).toBe(false);
    });

    it('creates a new-identity provider link for the task and cleans its callback origin', () => {
        const link = new CustomerTaskViewApiService().createNewIdentityProviderStartLink(
            'instance/key',
            'task key',
            'representative/id',
            'provider key',
            'https://prosuna.example.test/process/instance/tasks/task?identity-state=0&foo=bar',
        );
        const linkUrl = new URL(link);
        const origin = new URL(linkUrl.searchParams.get('origin') ?? '');

        expect(linkUrl.pathname).toBe(
            '/api/public/processes/instance%2Fkey/tasks/task%20key/identities/representative%2Fid/providers/provider%20key/start/',
        );
        expect(origin.searchParams.has('identity-state')).toBe(false);
        expect(origin.searchParams.get('foo')).toBe('bar');
    });

    it('confirms a new task email identity through the task-scoped endpoint', async () => {
        const post = vi.spyOn(BaseApiService.prototype, 'post').mockResolvedValue({id: 'representative'});

        await new CustomerTaskViewApiService()
            .createIdentitySelectionApi('instance/key', 'task key')
            .confirmEmailIdentity('representative/id', '123456');

        expect(post).toHaveBeenCalledWith(
            '/api/public/processes/instance%2Fkey/tasks/task%20key/identities/representative%2Fid/email/verify/',
            {code: '123456'},
            {skipAuthCheck: true, doNotHandleStatusCodes: true},
        );
    });

    it('stores and clears a new task email identity through the task-scoped endpoints', async () => {
        const put = vi.spyOn(BaseApiService.prototype, 'put').mockResolvedValue({id: 'representative'});
        const deleteRequest = vi.spyOn(BaseApiService.prototype, 'delete').mockResolvedValue();
        const api = new CustomerTaskViewApiService();

        await api.setNewIdentityEmail('instance/key', 'task key', 'representative/id', 'person@example.test');
        await api.clearNewIdentity('instance/key', 'task key', 'representative/id');

        expect(put).toHaveBeenCalledWith(
            '/api/public/processes/instance%2Fkey/tasks/task%20key/identities/representative%2Fid/email/',
            {emailAddress: 'person@example.test'},
            {skipAuthCheck: true, doNotHandleStatusCodes: true},
        );
        expect(deleteRequest).toHaveBeenCalledWith(
            '/api/public/processes/instance%2Fkey/tasks/task%20key/identities/representative%2Fid/',
            {skipAuthCheck: true, doNotHandleStatusCodes: true},
        );
    });

    it('selects and derives task communication without a client-provided process node id', async () => {
        const put = vi.spyOn(BaseApiService.prototype, 'put').mockResolvedValue({ready: true});
        const post = vi.spyOn(BaseApiService.prototype, 'post').mockResolvedValue({ready: false});
        const api = new CustomerTaskViewApiService();
        const customerData = {field: literalAuthoredValue('value')};
        const skipErrorsForElementIds = ['field'];

        await api.selectNewIdentityCommunication('instance', 'task', 'representative', 12, customerData);
        await api.deriveNewIdentityCommunication(
            'instance',
            'task',
            'representative',
            12,
            customerData,
            skipErrorsForElementIds,
        );

        const options = {skipAuthCheck: true, doNotHandleStatusCodes: true};
        expect(put).toHaveBeenCalledWith(
            '/api/public/processes/instance/tasks/task/identities/representative/communication/',
            {bindingId: 12, customerData},
            options,
        );
        expect(post).toHaveBeenCalledWith(
            '/api/public/processes/instance/tasks/task/identities/representative/communication/derive/',
            {bindingId: 12, customerData, skipErrorsForElementIds},
            options,
        );
    });

    it('recognizes only the structured required-identity authentication error', () => {
        expect(isRequiredIdentityAuthenticationError({
            status: 401,
            message: 'Erneute Anmeldung erforderlich.',
            displayableToUser: true,
            details: {reason: 'required_identity_authentication'},
        })).toBe(true);
        expect(isRequiredIdentityAuthenticationError({
            status: 401,
            message: 'Nicht angemeldet.',
            displayableToUser: true,
            details: null,
        })).toBe(false);
    });
});
