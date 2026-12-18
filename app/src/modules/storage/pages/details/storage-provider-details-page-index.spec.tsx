import {fireEvent, render, screen} from '@testing-library/react';
import {MemoryRouter} from 'react-router-dom';
import {afterEach, beforeEach, describe, expect, it, vi} from 'vitest';
import {StorageProviderDetailsPageIndex} from './storage-provider-details-page-index';

const testState = vi.hoisted(() => {
    const provider = {
        id: 0,
        configuration: {},
        created: '',
        description: 'Internal test storage',
        lastSync: null,
        maxFileSizeInBytes: 10_000_000,
        metadataAttributes: [],
        name: 'Test storage',
        readOnlyStorage: false,
        status: 'SyncPending',
        statusMessage: null,
        storageProviderDefinitionKey: 'de.aivot.test.storage',
        storageProviderDefinitionVersion: 1,
        systemProvider: false,
        testProvider: false,
        type: 'Assets',
        updated: '',
    };

    return {
        provider,
        definition: {
            key: 'de.aivot.test.storage',
            version: 1,
            name: 'Test storage definition',
            abstractDescription: 'Test storage abstract.',
            description: 'Test storage description.',
            documentationUrl: 'https://docs.example.com/storage/test',
            providerConfigLayout: null,
            supportsMetadataAttributes: false,
        },
        definitions: [] as Record<string, any>[],
        defaultStorageProviderId: null as string | null,
        handleInputPatch: vi.fn(),
        registerSyncPreparationHandler: vi.fn(),
    };
});

vi.mock('../../../../components/generic-details-page/generic-details-page-context', () => ({
    useGenericDetailsPageContext: () => ({
        item: testState.provider,
        setItem: vi.fn(),
        additionalData: {definitions: testState.definitions},
        setAdditionalData: vi.fn(),
        isBusy: false,
        setIsBusy: vi.fn(),
        isEditable: true,
        isExistingItem: false,
    }),
}));

vi.mock('../../../../hooks/use-form-manager', () => ({
    useFormManager: () => ({
        currentItem: testState.provider,
        errors: {},
        hasNotChanged: true,
        handleInputBlur: () => vi.fn(),
        handleInputChange: () => vi.fn(),
        handleInputPatch: testState.handleInputPatch,
        validate: vi.fn(() => true),
        reset: vi.fn(),
    }),
}));

vi.mock('../../../../hooks/use-change-blocker-2', () => ({
    useChangeBlocker: () => ({dialog: null}),
}));

vi.mock('../../../../hooks/use-app-dispatch', () => ({
    useAppDispatch: () => vi.fn(),
}));

vi.mock('../../../../hooks/use-app-selector', () => ({
    useAppSelector: () => testState.defaultStorageProviderId,
}));

vi.mock('../../../permissions/hooks/use-permissions', () => ({
    useHasSystemPermission: () => true,
}));

vi.mock('./storage-provider-details-page', () => ({
    useStorageProviderDetailsPageSyncContext: () => ({
        registerSyncPreparationHandler: testState.registerSyncPreparationHandler,
    }),
}));

describe('StorageProviderDetailsPageIndex', () => {
    beforeEach(() => {
        testState.provider.storageProviderDefinitionKey = testState.definition.key;
        testState.provider.storageProviderDefinitionVersion = testState.definition.version;
        testState.provider.configuration = {};
        testState.definitions = [testState.definition];
        testState.defaultStorageProviderId = null;
        testState.provider.readOnlyStorage = false;
        testState.handleInputPatch.mockReset();
    });

    afterEach(() => {
        AppConfig.maxUploadFileSizeInBytes = -1;
    });

    it('names the system-wide upload limit in the hint for the maximum file size', () => {
        AppConfig.maxUploadFileSizeInBytes = 100 * 1024 * 1024;

        render(
            <MemoryRouter>
                <StorageProviderDetailsPageIndex/>
            </MemoryRouter>,
        );

        expect(screen.getByRole('textbox', {name: /^Maximale Dateigröße \(in MB\)/})).toHaveAccessibleDescription(
            'Maximale Dateigröße pro Datei. 0 bedeutet: keine zusätzliche Größenbegrenzung durch diesen Speicheranbieter. Die systemweite Uploadgrenze von 100 MB je Datei gilt weiterhin.',
        );
    });

    it('shows the selected definition documentation', () => {
        render(
            <MemoryRouter>
                <StorageProviderDetailsPageIndex/>
            </MemoryRouter>,
        );

        expect(screen.getByText('Dokumentation öffnen').closest('a')).toHaveAttribute(
            'href',
            'https://docs.example.com/storage/test',
        );
        expect(screen.queryByRole('button', {name: /Auswahllisten neu laden/})).not.toBeInTheDocument();
    });

    it('selects the definition version and clears the configuration with the storage type', () => {
        const latestDefinition = {
            ...testState.definition,
            version: 2,
            name: 'Latest test storage definition',
        };
        testState.provider.storageProviderDefinitionKey = '';
        testState.provider.storageProviderDefinitionVersion = 0;
        testState.provider.configuration = {legacy: 'value'};
        testState.definitions = [testState.definition, latestDefinition];

        render(
            <MemoryRouter>
                <StorageProviderDetailsPageIndex/>
            </MemoryRouter>,
        );

        expect(screen.getByRole('combobox', {name: 'Version'})).toHaveAttribute('aria-disabled', 'true');
        fireEvent.mouseDown(screen.getByRole('combobox', {name: 'Speichertyp'}));
        expect(screen.getAllByRole('option')).toHaveLength(1);
        fireEvent.click(screen.getByRole('option', {name: /Latest test storage definition/}));

        expect(testState.handleInputPatch).toHaveBeenCalledWith({
            storageProviderDefinitionKey: testState.definition.key,
            storageProviderDefinitionVersion: latestDefinition.version,
            configuration: {},
        });
    });

    it('keeps every storage provider version selectable', () => {
        testState.definitions = [
            testState.definition,
            {...testState.definition, version: 2},
        ];

        render(
            <MemoryRouter>
                <StorageProviderDetailsPageIndex/>
            </MemoryRouter>,
        );

        fireEvent.mouseDown(screen.getByRole('combobox', {name: 'Version'}));
        expect(screen.getByRole('option', {name: 'Version 1'})).toBeInTheDocument();
        expect(screen.getByRole('option', {name: 'Version 2'})).toBeInTheDocument();
    });

    it('prevents making a default storage provider read-only', () => {
        testState.defaultStorageProviderId = testState.provider.id.toString();

        render(
            <MemoryRouter>
                <StorageProviderDetailsPageIndex/>
            </MemoryRouter>,
        );

        const readOnlySwitch = screen.getByRole('switch', {name: /schreibgeschützten Speicher/});
        expect(readOnlySwitch).toBeDisabled();
        expect(readOnlySwitch).toHaveAccessibleDescription(/kann nicht schreibgeschützt werden/);
    });

    it('keeps a read-only default storage provider switchable to writable', () => {
        testState.defaultStorageProviderId = testState.provider.id.toString();
        testState.provider.readOnlyStorage = true;

        render(
            <MemoryRouter>
                <StorageProviderDetailsPageIndex/>
            </MemoryRouter>,
        );

        expect(screen.getByRole('switch', {name: /schreibgeschützten Speicher/})).toBeEnabled();
    });
});
