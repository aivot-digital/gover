import {fireEvent, render, screen, waitFor} from '@testing-library/react';
import {beforeEach, describe, expect, it, vi} from 'vitest';
import {AccountDetailsPageNotifications} from './account-details-page-notifications';

const testState = vi.hoisted(() => ({
    api: {},
    dispatch: vi.fn(),
    user: {id: 'user-1'},
    listDefinitions: vi.fn(),
    list: vi.fn(),
    save: vi.fn(),
}));

vi.mock('../../../../hooks/use-api', () => ({
    useApi: () => testState.api,
}));
vi.mock('../../../../hooks/use-app-dispatch', () => ({
    useAppDispatch: () => testState.dispatch,
}));
vi.mock('../../../../hooks/use-app-selector', () => ({
    useAppSelector: () => testState.user,
}));
vi.mock('../../../../services/user-configs-api-service', () => ({
    UserConfigsApiService: class {
        listDefinitions = testState.listDefinitions;
        list = testState.list;
        save = testState.save;
    },
}));

const definition = {
    key: 'notification.task.assigned',
    label: 'Neue Aufgabe',
    description: 'Eine Aufgabe wurde Ihnen zugewiesen.',
    category: 'Benachrichtigungen',
    subCategory: 'Aufgaben',
    options: [{label: 'E-Mail', value: 'mail'}, {label: 'In-App', value: 'inapp'}],
};

describe('AccountDetailsPageNotifications', () => {
    beforeEach(() => {
        testState.dispatch.mockReset();
        testState.listDefinitions.mockReset().mockResolvedValue([definition]);
        testState.list.mockReset();
        testState.save.mockReset();
    });

    it('saves only the enabled channel after an empty selection', async () => {
        testState.list.mockResolvedValue({content: [{userId: 'user-1', key: definition.key, value: null}]});
        testState.save.mockResolvedValue({});
        render(<AccountDetailsPageNotifications/>);

        const mailSwitch = await screen.findByRole('switch', {name: 'E-Mail'});
        expect(mailSwitch).not.toBeChecked();
        fireEvent.click(mailSwitch);

        expect(testState.save).toHaveBeenCalledWith('user-1', definition.key, ['mail']);
        expect(mailSwitch).toBeChecked();
    });

    it('drops stored values that are no offered channel', async () => {
        testState.list.mockResolvedValue({content: [{userId: 'user-1', key: definition.key, value: ['null', 'mail']}]});
        testState.save.mockResolvedValue({});
        render(<AccountDetailsPageNotifications/>);

        fireEvent.click(await screen.findByRole('switch', {name: 'In-App'}));

        expect(testState.save).toHaveBeenCalledWith('user-1', definition.key, ['mail', 'inapp']);
    });

    it('shows the stored state again when saving fails', async () => {
        testState.list.mockResolvedValue({content: [{userId: 'user-1', key: definition.key, value: ['mail']}]});
        testState.save.mockRejectedValue(new Error('offline'));
        render(<AccountDetailsPageNotifications/>);

        const mailSwitch = await screen.findByRole('switch', {name: 'E-Mail'});
        expect(mailSwitch).toBeChecked();
        fireEvent.click(mailSwitch);
        expect(mailSwitch).not.toBeChecked();

        await waitFor(() => expect(mailSwitch).toBeChecked());
        expect(testState.dispatch.mock.calls.at(-1)?.[0].payload).toMatchObject({
            message: 'Fehler beim Speichern der Benachrichtigungseinstellung: "Neue Aufgabe".',
            severity: 'error',
        });
    });
});
