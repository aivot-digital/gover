import {fireEvent, render, screen} from '@testing-library/react';
import {beforeEach, describe, expect, it, vi} from 'vitest';
import {GenericDetailsPageContext} from '../../../../components/generic-details-page/generic-details-page-context';
import {StorageProviderDetailsPageTest} from './storage-provider-details-page-test';

const testState = vi.hoisted(() => ({
    canTest: true,
    testStorageProvider: vi.fn(),
}));

vi.mock('../../storage-providers-api-service', () => ({
    StorageProvidersApiService: class {
        testStorageProvider = testState.testStorageProvider;
    },
}));

vi.mock('../../../permissions/hooks/use-permissions', () => ({
    useHasSystemPermission: () => testState.canTest,
}));

// The real block highlights its text, which splits it into several elements.
vi.mock('../../../../components/expandable-code-block/expandable-code-block', () => ({
    ExpandableCodeBlock: (props: {value: string; wrapLines?: boolean}) => <pre data-wrap-lines={props.wrapLines === true}>{props.value}</pre>,
}));

const writableCheckLabel = 'Beschreibbarkeit testen (optional)';

function page(readOnlyStorage: boolean) {
    return (
        <GenericDetailsPageContext.Provider
            value={{
                item: {id: 7, name: 'Ablage', readOnlyStorage},
                setItem: vi.fn(),
                setAdditionalData: vi.fn(),
                isBusy: false,
                setIsBusy: vi.fn(),
                refresh: vi.fn(),
                subscribeEvent: () => () => {},
                isEditable: true,
            }}
        >
            <StorageProviderDetailsPageTest />
        </GenericDetailsPageContext.Provider>
    );
}

const startTest = () => fireEvent.click(screen.getByRole('button', {name: 'Speicheranbieter testen'}));

describe('StorageProviderDetailsPageTest', () => {
    beforeEach(() => {
        testState.canTest = true;
        testState.testStorageProvider.mockReset();
        testState.testStorageProvider.mockResolvedValue({success: true});
    });

    it('tests only the connection unless the writability check is selected', async () => {
        render(page(false));

        startTest();

        expect(await screen.findByText('Verbindung erfolgreich getestet')).toBeInTheDocument();
        expect(testState.testStorageProvider).toHaveBeenCalledExactlyOnceWith(7, false);
    });

    it('tests the writability of a writable provider when selected', async () => {
        render(page(false));

        fireEvent.click(screen.getByRole('checkbox', {name: writableCheckLabel}));
        startTest();

        expect(await screen.findByText('Verbindung und Beschreibbarkeit erfolgreich getestet')).toBeInTheDocument();
        expect(testState.testStorageProvider).toHaveBeenCalledExactlyOnceWith(7, true);
    });

    it('does not offer the writability check for a read-only provider', () => {
        render(page(true));

        const checkbox = screen.getByRole('checkbox', {name: writableCheckLabel});
        expect(checkbox).toBeDisabled();
        expect(checkbox).not.toBeChecked();
        expect(checkbox).toHaveAccessibleDescription(
            'Diese Option ist deaktiviert, da der Speicheranbieter als schreibgeschützt (nur lesend) konfiguriert ist.',
        );
    });

    it('drops a selected writability check once the provider is read-only', async () => {
        const view = render(page(false));
        fireEvent.click(screen.getByRole('checkbox', {name: writableCheckLabel}));

        // The provider was set to read-only while the page stayed open.
        view.rerender(page(true));
        expect(screen.getByRole('checkbox', {name: writableCheckLabel})).not.toBeChecked();
        startTest();

        expect(await screen.findByText('Verbindung erfolgreich getestet')).toBeInTheDocument();
        expect(screen.getByText('Die Verbindung zum Speicheranbieter war erfolgreich.')).toBeInTheDocument();
        expect(testState.testStorageProvider).toHaveBeenCalledExactlyOnceWith(7, false);
    });

    it('shows the reason of a failed test', async () => {
        testState.testStorageProvider.mockResolvedValue({success: false, error: 'Dem Access Key fehlt das Recht, Dateien zu löschen.'});
        render(page(false));

        fireEvent.click(screen.getByRole('checkbox', {name: writableCheckLabel}));
        startTest();

        expect(await screen.findByText('Test von Verbindung und Beschreibbarkeit fehlgeschlagen')).toBeInTheDocument();
        // The reason is a sentence that names what to do; it wraps instead of running out of view on one line.
        expect(screen.getByText('Dem Access Key fehlt das Recht, Dateien zu löschen.')).toHaveAttribute('data-wrap-lines', 'true');
    });

    it('shows the reason the server gives for refusing a test', async () => {
        const refusal = 'Der Speicheranbieter „Ablage“ (ID 7) ist schreibgeschützt. Die Beschreibbarkeit kann nicht getestet werden.';
        testState.testStorageProvider.mockRejectedValue({status: 400, message: refusal, details: null, displayableToUser: true});
        render(page(false));

        fireEvent.click(screen.getByRole('checkbox', {name: writableCheckLabel}));
        startTest();

        expect(await screen.findByText(refusal)).toBeInTheDocument();
        expect(screen.queryByText('Beim Testen des Speicheranbieters ist ein Fehler aufgetreten.')).not.toBeInTheDocument();
    });

    it('keeps an error to itself that is not meant for display', async () => {
        testState.testStorageProvider.mockRejectedValue({status: 500, message: 'NullPointerException', details: null, displayableToUser: false});
        render(page(false));

        startTest();

        expect(await screen.findByText('Beim Testen des Speicheranbieters ist ein Fehler aufgetreten.')).toBeInTheDocument();
        expect(screen.queryByText('NullPointerException')).not.toBeInTheDocument();
    });

    it('does not start a test without the permission to update storage providers', () => {
        testState.canTest = false;
        render(page(false));

        expect(screen.getByRole('button', {name: 'Speicheranbieter testen'})).toBeDisabled();
        expect(screen.getByRole('checkbox', {name: writableCheckLabel})).toBeDisabled();
        startTest();
        expect(testState.testStorageProvider).not.toHaveBeenCalled();
    });
});
