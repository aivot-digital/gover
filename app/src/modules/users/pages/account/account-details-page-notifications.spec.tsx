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

const otherDefinition = {
    ...definition,
    key: 'notification.task.completed',
    label: 'Aufgabe erledigt',
    description: 'Eine Ihrer Aufgaben wurde erledigt.',
};

/** A save that stays pending until the test settles it. */
function pendingSave() {
    let resolve!: (value: unknown) => void;
    let reject!: (reason: unknown) => void;
    const promise = new Promise((onResolve, onReject) => {
        resolve = onResolve;
        reject = onReject;
    });
    return {promise, resolve, reject};
}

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
        expect(mailSwitch).toBeEnabled();
    });

    it('locks the switches of a setting while it is being saved', async () => {
        testState.listDefinitions.mockResolvedValue([definition, otherDefinition]);
        testState.list.mockResolvedValue({content: [
            {userId: 'user-1', key: definition.key, value: ['mail', 'inapp']},
            {userId: 'user-1', key: otherDefinition.key, value: ['mail', 'inapp']},
        ]});
        const save = pendingSave();
        testState.save.mockReturnValueOnce(save.promise).mockResolvedValue({});
        render(<AccountDetailsPageNotifications/>);

        const [mailSwitch, inAppSwitch, otherMailSwitch, otherInAppSwitch] = await screen.findAllByRole('switch');
        fireEvent.click(mailSwitch);

        expect(mailSwitch).toBeDisabled();
        expect(inAppSwitch).toBeDisabled();
        expect(otherMailSwitch).toBeEnabled();
        expect(otherInAppSwitch).toBeEnabled();

        fireEvent.click(otherMailSwitch);
        expect(testState.save).toHaveBeenLastCalledWith('user-1', otherDefinition.key, ['inapp']);
        await waitFor(() => expect(otherMailSwitch).toBeEnabled());
        expect(mailSwitch).toBeDisabled();

        save.resolve({});
        await waitFor(() => expect(mailSwitch).toBeEnabled());
        expect(inAppSwitch).toBeEnabled();
        expect(mailSwitch).not.toBeChecked();
    });

    it('accepts no further change of a setting until its failing save has ended', async () => {
        testState.list.mockResolvedValue({content: [{userId: 'user-1', key: definition.key, value: ['mail', 'inapp']}]});
        const save = pendingSave();
        testState.save.mockReturnValueOnce(save.promise).mockResolvedValue({});
        render(<AccountDetailsPageNotifications/>);

        const mailSwitch = await screen.findByRole('switch', {name: 'E-Mail'});
        const inAppSwitch = screen.getByRole('switch', {name: 'In-App'});
        fireEvent.click(mailSwitch);
        fireEvent.click(inAppSwitch);

        expect(testState.save).toHaveBeenCalledTimes(1);
        expect(inAppSwitch).toBeChecked();

        save.reject(new Error('offline'));
        await waitFor(() => expect(mailSwitch).toBeChecked());
        expect(inAppSwitch).toBeChecked();
        expect(mailSwitch).toBeEnabled();
        expect(inAppSwitch).toBeEnabled();

        fireEvent.click(inAppSwitch);
        expect(testState.save).toHaveBeenLastCalledWith('user-1', definition.key, ['mail']);
    });

    it('returns the focus to the changed switch once its setting is unlocked', async () => {
        testState.listDefinitions.mockResolvedValue([definition, otherDefinition]);
        testState.list.mockResolvedValue({content: [{userId: 'user-1', key: definition.key, value: ['mail', 'inapp']}]});
        const save = pendingSave();
        testState.save.mockReturnValueOnce(save.promise);
        render(<AccountDetailsPageNotifications/>);

        const [mailSwitch, , otherMailSwitch] = await screen.findAllByRole('switch');
        mailSwitch.focus();
        fireEvent.click(mailSwitch);
        expect(mailSwitch).toBeDisabled();
        // Browsers take the focus from a switch that gets locked. jsdom leaves it there and cannot blur a locked
        // element, so the focus is taken away through another switch.
        otherMailSwitch.focus();
        otherMailSwitch.blur();
        expect(document.body).toHaveFocus();

        save.resolve({});
        await waitFor(() => expect(mailSwitch).toBeEnabled());
        expect(mailSwitch).toHaveFocus();
    });

    it('leaves the focus where it has moved to while the setting was locked', async () => {
        testState.listDefinitions.mockResolvedValue([definition, otherDefinition]);
        testState.list.mockResolvedValue({content: [{userId: 'user-1', key: definition.key, value: ['mail', 'inapp']}]});
        const save = pendingSave();
        testState.save.mockReturnValueOnce(save.promise);
        render(<AccountDetailsPageNotifications/>);

        const [mailSwitch, , otherMailSwitch] = await screen.findAllByRole('switch');
        mailSwitch.focus();
        fireEvent.click(mailSwitch);
        otherMailSwitch.focus();

        save.resolve({});
        await waitFor(() => expect(mailSwitch).toBeEnabled());
        expect(otherMailSwitch).toHaveFocus();
    });
});
