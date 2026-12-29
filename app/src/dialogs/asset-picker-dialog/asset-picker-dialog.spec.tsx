import {act, fireEvent, render, screen, waitFor, within} from '@testing-library/react';
import {beforeEach, describe, expect, it, vi} from 'vitest';
import {AssetPickerDialog} from './asset-picker-dialog';
import {AssetVisibility} from '../../modules/assets/models/asset-visibility';
import {StorageProviderType} from '../../modules/storage/enums/storage-provider-type';
import {type StorageIndexItem} from '../../modules/storage/entities/storage-index-item-entity';

const {
    dispatchSpy,
    assetExplorerSpy,
    confirmSpy,
    listStorageProvidersSpy,
    retrieveAssetSpy,
    updateAssetSpy,
    refreshPermissionSetSpy,
} = vi.hoisted(() => ({
    dispatchSpy: vi.fn(),
    assetExplorerSpy: vi.fn(),
    confirmSpy: vi.fn(),
    listStorageProvidersSpy: vi.fn(),
    retrieveAssetSpy: vi.fn(),
    updateAssetSpy: vi.fn(),
    refreshPermissionSetSpy: vi.fn(),
}));

vi.mock('../../hooks/use-api', () => {
    const api = {};
    return {useApi: () => api};
});
vi.mock('../../hooks/use-app-dispatch', () => ({useAppDispatch: () => dispatchSpy}));
vi.mock('../../providers/confirm-provider', () => {
    return {useConfirm: () => confirmSpy};
});
vi.mock('../../modules/permissions/hooks/use-permissions', () => ({
    useHasSystemPermission: () => true,
    useRefreshPermissionSet: () => refreshPermissionSetSpy,
}));
vi.mock('../../modules/assets/assets-api-service', () => ({
    AssetsApiService: class {
        listStorageProviders = listStorageProvidersSpy;
        retrieveInStorageProvider = retrieveAssetSpy;
        updateInStorageProvider = updateAssetSpy;
    },
}));
vi.mock('../../modules/storage/components/asset-explorer', () => ({
    AssetExplorer: (props: unknown) => {
        assetExplorerSpy(props);
        return <div data-testid="asset-explorer"/>;
    },
}));

describe('AssetPickerDialog', () => {
    const goneFileMessage = 'Die ausgewählte Datei ist nicht mehr vorhanden. Die Einträge werden neu geladen.';
    const missingFileMessage = 'Die ausgewählte Datei fehlt im Speicher und kann nicht ausgewählt werden.';
    const notFound = {status: 404, message: 'Nicht gefunden.', details: null, displayableToUser: true};
    const refused = {status: 403, message: 'Keine Berechtigung.', details: null, displayableToUser: true};
    const refusal = 'Der Server hat den Zugriff auf diesen Speicheranbieter abgelehnt. Seine Inhalte werden deshalb nicht mehr angezeigt.';
    /** What the picker is told when its host found out that the storage no longer has the selected file. */
    const reportMissing = vi.fn();

    beforeEach(() => {
        vi.clearAllMocks();
        confirmSpy.mockResolvedValue(true);
        refreshPermissionSetSpy.mockResolvedValue(undefined);
        listStorageProvidersSpy.mockResolvedValue([
            {
                id: 7,
                name: 'Lokale Dokumente & Medien',
                readOnlyStorage: false,
                maxFileSizeInBytes: 10_000_000,
                metadataAttributes: [],
            },
        ]);
    });

    it('renders provider and selection criteria with the shared field layout', async () => {
        render(
            <AssetPickerDialog
                title="PDF-Vorlage auswählen"
                show
                mimeType="application/pdf"
                onSelectAsset={vi.fn()}
                onCancel={vi.fn()}
            />,
        );

        await screen.findByText('Lokale Dokumente & Medien');
        const providerLabel = screen.getByTitle('Speicheranbieter');
        const providerSelect = document.getElementById(providerLabel.getAttribute('for')!)!;
        const criteriaLabel = screen.getByTitle('Auswahlkriterien');
        const criteria = document.getElementById(criteriaLabel.getAttribute('for')!)!;

        expect(providerSelect).toHaveTextContent('Lokale Dokumente & Medien');
        expect(providerSelect).toHaveAttribute('role', 'combobox');
        expect(providerSelect).toHaveAttribute('aria-labelledby', providerLabel.id);
        expect(criteria).toHaveTextContent('Dateityp: PDF-Dokument');
        expect(criteria).toHaveAttribute('role', 'group');
        expect(criteria).toHaveAttribute('aria-labelledby', criteriaLabel.id);
        expect(getComputedStyle(criteria).minHeight).toBe('44px');
        expect(document.querySelector('.MuiInputLabel-root')).not.toBeInTheDocument();
        expect(screen.getByTestId('asset-explorer')).toBeInTheDocument();
    });

    it('limits credential selection to private assets', async () => {
        render(
            <AssetPickerDialog
                title="Privaten Schlüssel auswählen"
                show
                mimeType="application/x-pem-file"
                visibility={AssetVisibility.Private}
                onSelectAsset={vi.fn()}
                onCancel={vi.fn()}
            />,
        );

        await screen.findByText('Lokale Dokumente & Medien');

        expect(screen.getByText('Nur private Dateien')).toBeInTheDocument();
        expect(screen.getByText(/Dateityp:/)).toBeInTheDocument();
        expect(assetExplorerSpy).toHaveBeenLastCalledWith(expect.objectContaining({
            filterMimeTypes: ['application/x-pem-file'],
            filterVisibility: AssetVisibility.Private,
        }));
    });

    describe('publishing a private file for a public selection', () => {
        const privateAsset = {
            key: 'asset-key',
            storageProviderId: 7,
            storagePathFromRoot: '/branding/logo.png',
            filename: 'logo.png',
            created: '2026-09-11T08:00:00Z',
            updated: '2026-09-11T08:00:00Z',
            uploaderId: 'user-id',
            contentType: 'image/png',
            isPrivate: true,
            metadata: {},
        };
        const publishedAsset = {
            ...privateAsset,
            isPrivate: false,
        };
        const changedFileMessage = 'Die Datei wurde seit Ihrer Auswahl geändert und wurde nicht veröffentlicht. '
            + 'Prüfen Sie die Datei und wählen Sie sie erneut aus.';

        /**
         * Opens the dialog for public images and selects the private file as its row in the table shows it. The
         * picker reads the file before it asks, and once more after the answer: `afterTheQuestion` is what the
         * server gives then.
         */
        async function selectPrivateFile(onSelectAsset = vi.fn()) {
            render(
                <AssetPickerDialog
                    title="Logo auswählen"
                    show
                    mimeType="image"
                    visibility={AssetVisibility.Public}
                    onSelectAsset={onSelectAsset}
                    onCancel={vi.fn()}
                />,
            );
            await screen.findByText('Lokale Dokumente & Medien');
            const explorerProps = assetExplorerSpy.mock.calls.at(-1)?.[0] as {
                filterVisibility: AssetVisibility;
                reloadToken: number;
                onFileSelect: (item: StorageIndexItem, reportMissing: () => void) => Promise<void>;
            };

            await act(async () => explorerProps.onFileSelect({
                storageProviderId: 7,
                storageProviderType: StorageProviderType.Assets,
                pathFromRoot: privateAsset.storagePathFromRoot,
                directory: false,
                filename: privateAsset.filename,
                mimeType: privateAsset.contentType,
                sizeInBytes: 1024,
                missing: false,
                metadata: {},
                created: privateAsset.created,
                updated: privateAsset.updated,
                assetKey: privateAsset.key,
                assetUploaderId: privateAsset.uploaderId,
                assetIsPrivate: true,
            }, reportMissing));

            return explorerProps;
        }

        const reloadToken = () => (assetExplorerSpy.mock.calls.at(-1)?.[0] as {reloadToken: number}).reloadToken;

        /** Lets the server state the private file before the question and answer the read after it the given way. */
        function afterTheQuestion(answer: () => Promise<unknown>) {
            retrieveAssetSpy.mockResolvedValueOnce(privateAsset).mockImplementation(answer);
        }

        it('keeps private files available and publishes the confirmed file', async () => {
            const onSelectAsset = vi.fn();
            retrieveAssetSpy.mockResolvedValue(privateAsset);
            updateAssetSpy.mockResolvedValue(publishedAsset);

            const explorerProps = await selectPrivateFile(onSelectAsset);

            expect(screen.getByText('Öffentlicher Zugriff erforderlich')).toBeInTheDocument();
            expect(explorerProps.filterVisibility).toBe(AssetVisibility.All);
            expect(confirmSpy).toHaveBeenCalledWith(expect.objectContaining({
                title: 'Datei öffentlich schalten?',
                confirmButtonText: 'Öffentlich schalten und auswählen',
            }));
            // The file is read before the question and once more after the answer.
            expect(retrieveAssetSpy).toHaveBeenCalledTimes(2);
            expect(retrieveAssetSpy).toHaveBeenCalledWith(privateAsset.storagePathFromRoot, 7);
            // The server only publishes the file in the state the confirmation was given for.
            expect(updateAssetSpy).toHaveBeenCalledWith(
                privateAsset.storagePathFromRoot,
                publishedAsset,
                7,
                undefined,
                {basedOnUpdated: privateAsset.updated},
            );
            expect(onSelectAsset).toHaveBeenCalledWith(
                publishedAsset.key,
                publishedAsset.storagePathFromRoot,
                publishedAsset.storageProviderId,
            );
        });

        it('does not publish another file that took the place of the confirmed one', async () => {
            const onSelectAsset = vi.fn();
            // While the question was open, the file was deleted and another one stored under its name.
            afterTheQuestion(() => Promise.resolve({...privateAsset, key: 'other-asset-key', updated: '2026-09-11T09:30:00Z'}));

            const explorerProps = await selectPrivateFile(onSelectAsset);

            expect(confirmSpy).toHaveBeenCalledOnce();
            expect(updateAssetSpy).not.toHaveBeenCalled();
            expect(onSelectAsset).not.toHaveBeenCalled();
            expect(dispatchSpy).toHaveBeenCalledWith(expect.objectContaining({
                payload: expect.objectContaining({message: changedFileMessage}),
            }));
            // The table loads its entries again, so that it shows the file that lies there now.
            expect(reloadToken()).not.toBe(explorerProps.reloadToken);
        });

        it('does not publish the confirmed file once its content has changed', async () => {
            const onSelectAsset = vi.fn();
            afterTheQuestion(() => Promise.resolve({...privateAsset, updated: '2026-09-11T09:30:00Z'}));

            await selectPrivateFile(onSelectAsset);

            expect(updateAssetSpy).not.toHaveBeenCalled();
            expect(onSelectAsset).not.toHaveBeenCalled();
            expect(dispatchSpy).toHaveBeenCalledWith(expect.objectContaining({
                payload: expect.objectContaining({message: changedFileMessage}),
            }));
        });

        it('reports a file the server refuses to publish because it changed in the last moment', async () => {
            const onSelectAsset = vi.fn();
            retrieveAssetSpy.mockResolvedValue(privateAsset);
            updateAssetSpy.mockRejectedValue({status: 409, message: 'Konflikt', details: {reason: 'lock_version_conflict'}, displayableToUser: true});

            const explorerProps = await selectPrivateFile(onSelectAsset);

            expect(updateAssetSpy).toHaveBeenCalledOnce();
            expect(onSelectAsset).not.toHaveBeenCalled();
            expect(dispatchSpy).toHaveBeenCalledWith(expect.objectContaining({
                payload: expect.objectContaining({message: changedFileMessage}),
            }));
            expect(reloadToken()).not.toBe(explorerProps.reloadToken);
        });

        it('shows nothing loaded before once the server refuses to read the confirmed file', async () => {
            const onSelectAsset = vi.fn();
            afterTheQuestion(() => Promise.reject(refused));

            await selectPrivateFile(onSelectAsset);

            expect(confirmSpy).toHaveBeenCalledOnce();
            expect(updateAssetSpy).not.toHaveBeenCalled();
            expect(onSelectAsset).not.toHaveBeenCalled();
            // The entries loaded before may not be seen any more. Left in place, another file of them could still
            // be selected: a public one is taken over without another request.
            expect(screen.getByRole('alert')).toHaveTextContent(refusal);
            expect(screen.queryByTestId('asset-explorer')).not.toBeInTheDocument();
            // The rights known in the browser are outdated, so they are loaded again.
            expect(refreshPermissionSetSpy).toHaveBeenCalledOnce();
        });

        it('starts the picker anew on request after the server refused to read a file', async () => {
            afterTheQuestion(() => Promise.reject(refused));
            await selectPrivateFile();

            fireEvent.click(within(screen.getByRole('alert')).getByRole('button', {name: 'Erneut versuchen'}));

            expect(await screen.findByTestId('asset-explorer')).toBeInTheDocument();
            expect(screen.queryByRole('alert')).not.toBeInTheDocument();
        });

        it('keeps the entries when the server only refuses the publication', async () => {
            const onSelectAsset = vi.fn();
            retrieveAssetSpy.mockResolvedValue(privateAsset);
            updateAssetSpy.mockRejectedValue(refused);

            await selectPrivateFile(onSelectAsset);

            // Who may not publish a file can still be allowed to read the files.
            expect(onSelectAsset).not.toHaveBeenCalled();
            expect(screen.getByTestId('asset-explorer')).toBeInTheDocument();
            expect(screen.queryByRole('alert')).not.toBeInTheDocument();
            expect(refreshPermissionSetSpy).toHaveBeenCalledOnce();
        });

        it('loads the entries again when the confirmed file is gone', async () => {
            const onSelectAsset = vi.fn();
            // While the question was open, the file was deleted.
            afterTheQuestion(() => Promise.reject(notFound));

            const explorerProps = await selectPrivateFile(onSelectAsset);

            expect(confirmSpy).toHaveBeenCalledOnce();
            expect(updateAssetSpy).not.toHaveBeenCalled();
            expect(onSelectAsset).not.toHaveBeenCalled();
            expect(dispatchSpy).toHaveBeenCalledWith(expect.objectContaining({
                payload: expect.objectContaining({message: goneFileMessage}),
            }));
            // The table still shows the row of the file. It is locked at once, whether or not the entries can be
            // loaded again, and the entries are loaded again so that the row is gone.
            expect(reportMissing).toHaveBeenCalledOnce();
            expect(reloadToken()).not.toBe(explorerProps.reloadToken);
        });

        it('locks the file and loads the entries again when the storage no longer has the confirmed file', async () => {
            const onSelectAsset = vi.fn();
            // After a synchronization the server answers with the entry of a file the storage no longer has: it is
            // marked as missing and has lost its key.
            afterTheQuestion(() => Promise.resolve({...privateAsset, key: '', missing: true}));

            const explorerProps = await selectPrivateFile(onSelectAsset);

            expect(confirmSpy).toHaveBeenCalledOnce();
            expect(updateAssetSpy).not.toHaveBeenCalled();
            expect(onSelectAsset).not.toHaveBeenCalled();
            expect(dispatchSpy).toHaveBeenCalledWith(expect.objectContaining({
                payload: expect.objectContaining({message: missingFileMessage}),
            }));
            // The file is not registered incompletely; it is gone.
            expect(dispatchSpy).not.toHaveBeenCalledWith(expect.objectContaining({
                payload: expect.objectContaining({message: expect.stringContaining('nicht vollständig registriert')}),
            }));
            expect(reportMissing).toHaveBeenCalledOnce();
            expect(reloadToken()).not.toBe(explorerProps.reloadToken);
        });

        it('loads the entries again when the confirmed file is gone in the last moment', async () => {
            const onSelectAsset = vi.fn();
            retrieveAssetSpy.mockResolvedValue(privateAsset);
            updateAssetSpy.mockRejectedValue(notFound);

            const explorerProps = await selectPrivateFile(onSelectAsset);

            expect(updateAssetSpy).toHaveBeenCalledOnce();
            expect(onSelectAsset).not.toHaveBeenCalled();
            expect(dispatchSpy).toHaveBeenCalledWith(expect.objectContaining({
                payload: expect.objectContaining({message: goneFileMessage}),
            }));
            expect(reportMissing).toHaveBeenCalledOnce();
            expect(reloadToken()).not.toBe(explorerProps.reloadToken);
        });
    });

    describe('loading the selected file before it is taken over', () => {
        const reloadToken = () => (assetExplorerSpy.mock.calls.at(-1)?.[0] as {reloadToken: number}).reloadToken;
        /** The file as the list of its folder stated it: public, with the key it had then. */
        const listed = {assetKey: 'key-of-the-listed-file', assetIsPrivate: false};
        const fileThereNow = {
            key: 'key-of-the-file-there-now',
            storageProviderId: 7,
            storagePathFromRoot: '/branding/logo.png',
            filename: 'logo.png',
            created: '2026-09-12T08:00:00Z',
            updated: '2026-09-12T08:00:00Z',
            uploaderId: 'user-id',
            contentType: 'image/png',
            isPrivate: false,
            metadata: {},
        };

        /**
         * Opens the dialog and selects a file as its row in the table shows it. Without further details the row
         * does not state the key the selection needs.
         */
        async function selectFile(onSelectAsset = vi.fn(), row: Partial<StorageIndexItem> = {}, visibility?: AssetVisibility) {
            render(
                <AssetPickerDialog
                    title="Datei auswählen"
                    show
                    visibility={visibility}
                    onSelectAsset={onSelectAsset}
                    onCancel={vi.fn()}
                />,
            );
            await screen.findByText('Lokale Dokumente & Medien');
            const explorerProps = assetExplorerSpy.mock.calls.at(-1)?.[0] as {
                reloadToken: number;
                onFileSelect: (item: StorageIndexItem, reportMissing: () => void) => Promise<void>;
            };

            await act(async () => explorerProps.onFileSelect({
                storageProviderId: 7,
                storageProviderType: StorageProviderType.Assets,
                pathFromRoot: '/branding/logo.png',
                directory: false,
                filename: 'logo.png',
                mimeType: 'image/png',
                sizeInBytes: 1024,
                missing: false,
                metadata: {},
                created: '2026-09-11T08:00:00Z',
                updated: '2026-09-11T08:00:00Z',
                ...row,
            }, reportMissing));

            return explorerProps;
        }

        it('takes over the file that lies under the path now, not the one its row states', async () => {
            const onSelectAsset = vi.fn();
            // The list is older than the file: another one was stored under the same name since.
            retrieveAssetSpy.mockResolvedValue(fileThereNow);

            await selectFile(onSelectAsset, listed);

            expect(retrieveAssetSpy).toHaveBeenCalledExactlyOnceWith('/branding/logo.png', 7);
            expect(onSelectAsset).toHaveBeenCalledExactlyOnceWith('key-of-the-file-there-now', '/branding/logo.png', 7);
        });

        it('asks before it publishes a file that is private by now although its row states it as public', async () => {
            const onSelectAsset = vi.fn();
            const privateByNow = {...fileThereNow, isPrivate: true};
            retrieveAssetSpy.mockResolvedValue(privateByNow);
            updateAssetSpy.mockResolvedValue(fileThereNow);

            await selectFile(onSelectAsset, listed, AssetVisibility.Public);

            // Taken over as listed, the private file would end up where only public ones may be used.
            expect(confirmSpy).toHaveBeenCalledExactlyOnceWith(expect.objectContaining({title: 'Datei öffentlich schalten?'}));
            expect(updateAssetSpy).toHaveBeenCalledExactlyOnceWith(
                '/branding/logo.png',
                {...privateByNow, isPrivate: false},
                7,
                undefined,
                {basedOnUpdated: privateByNow.updated},
            );
            expect(onSelectAsset).toHaveBeenCalledExactlyOnceWith('key-of-the-file-there-now', '/branding/logo.png', 7);
        });

        it('takes over nothing when the person does not want the file to be published', async () => {
            const onSelectAsset = vi.fn();
            retrieveAssetSpy.mockResolvedValue({...fileThereNow, isPrivate: true});
            confirmSpy.mockResolvedValue(false);

            await selectFile(onSelectAsset, listed, AssetVisibility.Public);

            expect(updateAssetSpy).not.toHaveBeenCalled();
            expect(onSelectAsset).not.toHaveBeenCalled();
        });

        it('takes over nothing when the file cannot be loaded, although its row states all the selection needs', async () => {
            const onSelectAsset = vi.fn();
            retrieveAssetSpy.mockRejectedValue({status: 503, message: 'Nicht erreichbar.', details: null, displayableToUser: true});

            await selectFile(onSelectAsset, listed);

            expect(onSelectAsset).not.toHaveBeenCalled();
            expect(dispatchSpy).toHaveBeenCalledWith(expect.objectContaining({
                payload: expect.objectContaining({message: 'Nicht erreichbar.'}),
            }));
        });

        it('loads the entries again when the file is gone', async () => {
            const onSelectAsset = vi.fn();
            // The table showed the file, but the storage no longer has it.
            retrieveAssetSpy.mockRejectedValue(notFound);

            const explorerProps = await selectFile(onSelectAsset);

            expect(onSelectAsset).not.toHaveBeenCalled();
            expect(dispatchSpy).toHaveBeenCalledWith(expect.objectContaining({
                payload: expect.objectContaining({message: goneFileMessage}),
            }));
            expect(reportMissing).toHaveBeenCalledOnce();
            expect(reloadToken()).not.toBe(explorerProps.reloadToken);
        });

        it('locks the file and loads the entries again when the storage no longer has it', async () => {
            const onSelectAsset = vi.fn();
            retrieveAssetSpy.mockResolvedValue({
                key: '',
                storageProviderId: 7,
                storagePathFromRoot: '/branding/logo.png',
                filename: 'logo.png',
                created: '2026-09-11T08:00:00Z',
                updated: '2026-09-11T08:00:00Z',
                uploaderId: '',
                isPrivate: true,
                missing: true,
            });

            const explorerProps = await selectFile(onSelectAsset);

            expect(onSelectAsset).not.toHaveBeenCalled();
            expect(dispatchSpy).toHaveBeenCalledWith(expect.objectContaining({
                payload: expect.objectContaining({message: missingFileMessage}),
            }));
            expect(reportMissing).toHaveBeenCalledOnce();
            expect(reloadToken()).not.toBe(explorerProps.reloadToken);
        });

        it('shows nothing loaded before once the server refuses to read the file', async () => {
            const onSelectAsset = vi.fn();
            retrieveAssetSpy.mockRejectedValue(refused);

            await selectFile(onSelectAsset);

            expect(onSelectAsset).not.toHaveBeenCalled();
            expect(screen.getByRole('alert')).toHaveTextContent(refusal);
            expect(screen.queryByTestId('asset-explorer')).not.toBeInTheDocument();
            expect(reportMissing).not.toHaveBeenCalled();
            expect(refreshPermissionSetSpy).toHaveBeenCalledOnce();
        });

        it('keeps the entries when the file cannot be loaded for another reason', async () => {
            const onSelectAsset = vi.fn();
            retrieveAssetSpy.mockRejectedValue({status: 503, message: 'Nicht erreichbar.', details: null, displayableToUser: true});

            const explorerProps = await selectFile(onSelectAsset);

            expect(onSelectAsset).not.toHaveBeenCalled();
            expect(dispatchSpy).not.toHaveBeenCalledWith(expect.objectContaining({
                payload: expect.objectContaining({message: goneFileMessage}),
            }));
            // Nothing says that the file is gone, so the table keeps its entries as they are.
            expect(reportMissing).not.toHaveBeenCalled();
            expect(reloadToken()).toBe(explorerProps.reloadToken);
        });
    });

    it('reloads providers and remounts the asset explorer whenever it is reopened', async () => {
        const props = {
            title: 'Zertifikat auswählen',
            mimeType: 'application/x-pkcs12',
            onSelectAsset: vi.fn(),
            onCancel: vi.fn(),
        };
        const {rerender} = render(<AssetPickerDialog {...props} show/>);

        await waitFor(() => expect(listStorageProvidersSpy).toHaveBeenCalledOnce());
        await screen.findByTestId('asset-explorer');
        const explorerRenderCount = assetExplorerSpy.mock.calls.length;

        rerender(<AssetPickerDialog {...props} show={false}/>);
        rerender(<AssetPickerDialog {...props} show/>);

        await waitFor(() => expect(listStorageProvidersSpy).toHaveBeenCalledTimes(2));
        await waitFor(() => expect(assetExplorerSpy.mock.calls.length).toBeGreaterThan(explorerRenderCount));
    });

    it('fixes the provider and rejects selections from another provider', async () => {
        listStorageProvidersSpy.mockResolvedValue([
            {id: 3, name: 'Andere Dateien'}, {id: 7, name: 'Vorlagen'},
        ]);
        const onSelectAsset = vi.fn();
        render(<AssetPickerDialog title="Datei auswählen" show storageProviderId={7}
                                  onSelectAsset={onSelectAsset} onCancel={vi.fn()}/>);
        await screen.findByText('Vorlagen');
        const providerSelect = screen.getByRole('combobox', {name: /Speicheranbieter/});
        expect(providerSelect).toHaveTextContent('Vorlagen');
        expect(providerSelect).toHaveAttribute('aria-disabled', 'true');
        expect(assetExplorerSpy).toHaveBeenLastCalledWith(expect.objectContaining({providerId: 7}));
        const {onFileSelect} = assetExplorerSpy.mock.lastCall![0];
        const item = {storageProviderId: 3, assetKey: 'asset-key', pathFromRoot: '/file.pdf', directory: false};
        await act(() => onFileSelect(item));
        expect(onSelectAsset).not.toHaveBeenCalled();
        expect(retrieveAssetSpy).not.toHaveBeenCalled();
        retrieveAssetSpy.mockResolvedValue({key: 'asset-key', storageProviderId: 7, storagePathFromRoot: '/file.pdf', isPrivate: false});
        await act(() => onFileSelect({...item, storageProviderId: 7}));
        expect(onSelectAsset).toHaveBeenCalledWith('asset-key', '/file.pdf', 7);
    });

    it('keeps the provider selectable without a restriction', async () => {
        listStorageProvidersSpy.mockResolvedValue([{id: 3, name: 'Dateien'}, {id: 7, name: 'Vorlagen'}]);
        render(<AssetPickerDialog title="Datei auswählen" show
                                  onSelectAsset={vi.fn()} onCancel={vi.fn()}/>);
        await screen.findByText('Dateien');
        fireEvent.mouseDown(screen.getByRole('combobox', {name: /Speicheranbieter/}));
        fireEvent.click(await screen.findByRole('option', {name: 'Vorlagen'}));
        expect(assetExplorerSpy).toHaveBeenLastCalledWith(expect.objectContaining({providerId: 7}));
    });

    it('does not fall back to another provider when the configured provider is missing', async () => {
        render(<AssetPickerDialog title="Datei auswählen" show storageProviderId={99}
                                  onSelectAsset={vi.fn()} onCancel={vi.fn()}/>);
        expect(await screen.findByText('Der festgelegte Speicheranbieter ist nicht verfügbar.')).toBeVisible();
        expect(screen.queryByTestId('asset-explorer')).not.toBeInTheDocument();
    });

    it('updates the restriction while open and rejects an in-flight selection from the old provider', async () => {
        listStorageProvidersSpy.mockResolvedValue([{id: 7, name: 'Vorlagen'}, {id: 8, name: 'Logos'}]);
        let resolveAsset!: (asset: unknown) => void;
        retrieveAssetSpy.mockReturnValue(new Promise(resolve => { resolveAsset = resolve; }));
        const onSelectAsset = vi.fn();
        const props = {title: 'Datei auswählen', show: true, onSelectAsset, onCancel: vi.fn()};
        const {rerender} = render(<AssetPickerDialog {...props} storageProviderId={7}/>);
        await screen.findByText('Vorlagen');
        const {onFileSelect} = assetExplorerSpy.mock.lastCall![0];
        let pending!: Promise<void>;
        act(() => { pending = onFileSelect({storageProviderId: 7, pathFromRoot: '/file.pdf', directory: false}); });
        rerender(<AssetPickerDialog {...props} storageProviderId={8}/>);
        await screen.findByText('Logos');
        await act(async () => {
            resolveAsset({key: 'asset-key', storageProviderId: 7, storagePathFromRoot: '/file.pdf'});
            await pending;
        });
        expect(onSelectAsset).not.toHaveBeenCalled();
        expect(assetExplorerSpy).toHaveBeenLastCalledWith(expect.objectContaining({providerId: 8}));
    });

    it('does not report successful selection when the provider changes during publication', async () => {
        listStorageProvidersSpy.mockResolvedValue([{id: 7, name: 'Vorlagen'}, {id: 8, name: 'Logos'}]);
        const asset = {key: 'asset-key', storageProviderId: 7, storagePathFromRoot: '/file.pdf', isPrivate: true};
        retrieveAssetSpy.mockResolvedValue(asset);
        let resolvePublication!: (asset: unknown) => void;
        updateAssetSpy.mockReturnValue(new Promise(resolve => { resolvePublication = resolve; }));
        const onSelectAsset = vi.fn();
        const props = {title: 'Datei auswählen', show: true, visibility: AssetVisibility.Public, onSelectAsset, onCancel: vi.fn()};
        const {rerender} = render(<AssetPickerDialog {...props} storageProviderId={7}/>);
        await screen.findByText('Vorlagen');
        const {onFileSelect} = assetExplorerSpy.mock.lastCall![0];
        let pending!: Promise<void>;
        await act(async () => {
            pending = onFileSelect({storageProviderId: 7, pathFromRoot: '/file.pdf', directory: false});
        });
        expect(updateAssetSpy).toHaveBeenCalledOnce();
        rerender(<AssetPickerDialog {...props} storageProviderId={8}/>);
        await screen.findByText('Logos');
        await act(async () => {
            resolvePublication({...asset, isPrivate: false});
            await pending;
        });
        expect(onSelectAsset).not.toHaveBeenCalled();
        expect(dispatchSpy).not.toHaveBeenCalledWith(expect.objectContaining({
            payload: expect.objectContaining({message: 'Die Datei wurde veröffentlicht und ausgewählt.'}),
        }));
    });
});
