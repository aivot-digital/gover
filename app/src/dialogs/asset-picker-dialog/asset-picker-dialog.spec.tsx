import {act, fireEvent, render, screen, waitFor} from '@testing-library/react';
import {beforeEach, describe, expect, it, vi} from 'vitest';
import {AssetPickerDialog} from './asset-picker-dialog';
import {AssetVisibility} from '../../modules/assets/models/asset-visibility';
import {StorageProviderType} from '../../modules/storage/enums/storage-provider-type';
import {type StorageIndexItem} from '../../modules/storage/entities/storage-index-item-entity';
import {type SelectedFileReport} from '../../modules/storage/components/asset-explorer';
import {Permission} from '../../data/permissions/permission';

const {
    dispatchSpy,
    assetExplorerSpy,
    confirmSpy,
    listStorageProvidersSpy,
    retrieveAssetSpy,
    retrieveAssetByKeySpy,
    updateAssetSpy,
    refreshPermissionSetSpy,
    deniedPermissions,
} = vi.hoisted(() => ({
    dispatchSpy: vi.fn(),
    assetExplorerSpy: vi.fn(),
    confirmSpy: vi.fn(),
    listStorageProvidersSpy: vi.fn(),
    /** What the server answers when it is asked for the file under a path. */
    retrieveAssetSpy: vi.fn(),
    /** What the server answers when it is asked for the file that has a key. */
    retrieveAssetByKeySpy: vi.fn(),
    updateAssetSpy: vi.fn(),
    refreshPermissionSetSpy: vi.fn(),
    /** The permissions the account does not have. Without an entry it has all of them. */
    deniedPermissions: new Set<string>(),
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
    useHasSystemPermission: (permission: string) => !deniedPermissions.has(permission),
    useRefreshPermissionSet: () => refreshPermissionSetSpy,
}));
vi.mock('../../modules/assets/assets-api-service', () => ({
    AssetsApiService: class {
        listStorageProviders = listStorageProvidersSpy;
        retrieveInStorageProvider = retrieveAssetSpy;
        retrieveAssetByKey = retrieveAssetByKeySpy;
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
    const changedSinceListedMessage = 'Die ausgewählte Datei wurde geändert, seit die Einträge geladen wurden. '
        + 'Die Einträge werden neu geladen. Prüfen Sie die Datei und wählen Sie sie erneut aus.';
    const notFound = {status: 404, message: 'Nicht gefunden.', details: null, displayableToUser: true};
    const refused = {status: 403, message: 'Keine Berechtigung.', details: null, displayableToUser: true};
    /** What a request ends with whose address the server rejects, as for a path with a semicolon in it. */
    const rejectedAddress = {status: 400, message: 'Bad Request', details: null, displayableToUser: false};
    /** The dialog reads a file with the signal of its selection, so that the read can be cancelled and ends in time. */
    const withSignal = {abort: expect.any(AbortSignal)};
    /** The publication is not sent any more once the selection it belongs to was discarded. */
    const unlessDiscarded = {abortBeforeSend: expect.any(AbortSignal)};
    /** What the picker is told when its host found out that the storage no longer has the selected file. */
    const reportMissing = vi.fn();
    /** What the picker is told when the server refused its host to read the selected file. */
    const reportAccessRefused = vi.fn();
    const report: SelectedFileReport = {missing: reportMissing, accessRefused: reportAccessRefused};

    beforeEach(() => {
        vi.clearAllMocks();
        deniedPermissions.clear();
        confirmSpy.mockResolvedValue(true);
        refreshPermissionSetSpy.mockResolvedValue(undefined);
        // The file of a row that states a key is asked for by that key. A test with such a row says what the
        // server answers; left out, the request fails, so that the test does not pass by another way.
        retrieveAssetByKeySpy.mockReset();
        retrieveAssetByKeySpy.mockRejectedValue(new Error('The test does not say what the server answers for the key.'));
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
         * row states the key of the file, so the picker reads the file by that key: before it asks, and once more
         * after the answer. `afterTheQuestion` is what the server gives then.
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
                onFileSelect: (item: StorageIndexItem, report: SelectedFileReport) => Promise<void>;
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
            }, report));

            return explorerProps;
        }

        const reloadToken = () => (assetExplorerSpy.mock.calls.at(-1)?.[0] as {reloadToken: number}).reloadToken;

        /**
         * Lets the server state the private file before the question and answer the read after it the given way.
         * Both reads ask for the file by the key its row states.
         */
        function afterTheQuestion(answer: () => Promise<unknown>) {
            retrieveAssetByKeySpy.mockResolvedValueOnce(privateAsset).mockImplementation(answer);
        }

        it('keeps private files available and publishes the confirmed file', async () => {
            const onSelectAsset = vi.fn();
            retrieveAssetByKeySpy.mockResolvedValue(privateAsset);
            updateAssetSpy.mockResolvedValue(publishedAsset);

            const explorerProps = await selectPrivateFile(onSelectAsset);

            expect(screen.getByText('Öffentlicher Zugriff erforderlich')).toBeInTheDocument();
            expect(explorerProps.filterVisibility).toBe(AssetVisibility.All);
            expect(confirmSpy).toHaveBeenCalledWith(expect.objectContaining({
                title: 'Datei öffentlich schalten?',
                confirmButtonText: 'Öffentlich schalten und auswählen',
            }));
            // The file is read before the question and once more after the answer, both times by its key: it
            // still lies under the path of its row, so the server is not asked for the file under that path.
            expect(retrieveAssetByKeySpy).toHaveBeenCalledTimes(2);
            expect(retrieveAssetByKeySpy).toHaveBeenCalledWith(privateAsset.key, withSignal);
            expect(retrieveAssetSpy).not.toHaveBeenCalled();
            // The server only publishes the file in the state the confirmation was given for.
            expect(updateAssetSpy).toHaveBeenCalledWith(
                privateAsset.storagePathFromRoot,
                publishedAsset,
                7,
                undefined,
                {basedOnUpdated: privateAsset.updated, ...unlessDiscarded},
            );
            expect(onSelectAsset).toHaveBeenCalledWith(
                publishedAsset.key,
                publishedAsset.storagePathFromRoot,
                publishedAsset.storageProviderId,
            );
        });

        it('does not ask about a private file another one took the place of since its list was loaded', async () => {
            const onSelectAsset = vi.fn();
            // The row still states the file that was checked. That file was deleted, so no file has its key any
            // more, and another private file lies under its name by now.
            retrieveAssetByKeySpy.mockRejectedValue(notFound);
            retrieveAssetSpy.mockResolvedValue({...privateAsset, key: 'other-asset-key', updated: '2026-09-11T09:30:00Z'});

            const explorerProps = await selectPrivateFile(onSelectAsset);

            // The question would name the file by its name and path, which are the same as before. The person
            // would confirm the publication of a file the list never showed.
            expect(confirmSpy).not.toHaveBeenCalled();
            expect(updateAssetSpy).not.toHaveBeenCalled();
            expect(onSelectAsset).not.toHaveBeenCalled();
            expect(dispatchSpy).toHaveBeenCalledWith(expect.objectContaining({
                payload: expect.objectContaining({message: changedSinceListedMessage}),
            }));
            // The table loads its entries again, so that the file can be checked and selected as it is now.
            expect(reloadToken()).not.toBe(explorerProps.reloadToken);
        });

        it('does not ask about a private file whose content has changed since its list was loaded', async () => {
            const onSelectAsset = vi.fn();
            retrieveAssetByKeySpy.mockResolvedValue({...privateAsset, updated: '2026-09-11T09:30:00Z'});

            const explorerProps = await selectPrivateFile(onSelectAsset);

            expect(confirmSpy).not.toHaveBeenCalled();
            expect(updateAssetSpy).not.toHaveBeenCalled();
            expect(onSelectAsset).not.toHaveBeenCalled();
            expect(dispatchSpy).toHaveBeenCalledWith(expect.objectContaining({
                payload: expect.objectContaining({message: changedSinceListedMessage}),
            }));
            expect(reloadToken()).not.toBe(explorerProps.reloadToken);
        });

        it('does not publish another file that took the place of the confirmed one', async () => {
            const onSelectAsset = vi.fn();
            // While the question was open, the file was deleted and another one stored under its name.
            afterTheQuestion(() => Promise.reject(notFound));
            retrieveAssetSpy.mockResolvedValue({...privateAsset, key: 'other-asset-key', updated: '2026-09-11T09:30:00Z'});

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
            retrieveAssetByKeySpy.mockResolvedValue(privateAsset);
            updateAssetSpy.mockRejectedValue({status: 409, message: 'Konflikt', details: {reason: 'lock_version_conflict'}, displayableToUser: true});

            const explorerProps = await selectPrivateFile(onSelectAsset);

            expect(updateAssetSpy).toHaveBeenCalledOnce();
            expect(onSelectAsset).not.toHaveBeenCalled();
            expect(dispatchSpy).toHaveBeenCalledWith(expect.objectContaining({
                payload: expect.objectContaining({message: changedFileMessage}),
            }));
            expect(reloadToken()).not.toBe(explorerProps.reloadToken);
        });

        it('tells the picker once the server refuses to read the confirmed file', async () => {
            const onSelectAsset = vi.fn();
            afterTheQuestion(() => Promise.reject(refused));

            await selectPrivateFile(onSelectAsset);

            expect(confirmSpy).toHaveBeenCalledOnce();
            expect(updateAssetSpy).not.toHaveBeenCalled();
            expect(onSelectAsset).not.toHaveBeenCalled();
            // The entries loaded before may not be seen any more. The picker shows its notice in their place.
            expect(reportAccessRefused).toHaveBeenCalledOnce();
            expect(reportMissing).not.toHaveBeenCalled();
            // The rights known in the browser are outdated, so they are loaded again.
            expect(refreshPermissionSetSpy).toHaveBeenCalledOnce();
        });

        it('leaves the notice to the picker, which stays in its place also while the dialog closes', async () => {
            const props = {
                title: 'Logo auswählen',
                mimeType: 'image',
                visibility: AssetVisibility.Public,
                onSelectAsset: vi.fn(),
                onCancel: vi.fn(),
            };
            const view = render(<AssetPickerDialog {...props} show/>);
            const picker = await screen.findByTestId('asset-explorer');
            const {onFileSelect} = assetExplorerSpy.mock.lastCall![0] as {
                onFileSelect: (item: object, report: SelectedFileReport) => Promise<void>;
            };
            afterTheQuestion(() => Promise.reject(refused));

            await act(async () => onFileSelect({
                storageProviderId: 7,
                pathFromRoot: privateAsset.storagePathFromRoot,
                directory: false,
                updated: privateAsset.updated,
                assetKey: privateAsset.key,
            }, report));

            // The picker keeps what the person set at its table. A picker put in its place would start without it.
            expect(reportAccessRefused).toHaveBeenCalledOnce();
            expect(screen.getByTestId('asset-explorer')).toBe(picker);
            expect(screen.queryByRole('alert')).not.toBeInTheDocument();

            view.rerender(<AssetPickerDialog {...props} show={false}/>);

            // No other picker is started while the dialog closes: it would ask the server once more.
            const pickerWhileClosing = screen.queryByTestId('asset-explorer');
            expect(pickerWhileClosing === null || pickerWhileClosing === picker).toBe(true);
        });

        it('keeps the entries when the server only refuses the publication', async () => {
            const onSelectAsset = vi.fn();
            retrieveAssetByKeySpy.mockResolvedValue(privateAsset);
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
            // While the question was open, the file was deleted: neither its key nor its path leads to a file.
            afterTheQuestion(() => Promise.reject(notFound));
            retrieveAssetSpy.mockRejectedValue(notFound);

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
            // After a synchronization the storage no longer has the file. The file has lost its key, and the server
            // answers for its path with an entry that is marked as missing.
            afterTheQuestion(() => Promise.reject(notFound));
            retrieveAssetSpy.mockResolvedValue({...privateAsset, key: '', missing: true});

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

        it('loads the entries again when the confirmed file lies elsewhere and its path gives no answer', async () => {
            const onSelectAsset = vi.fn();
            // While the question was open, the file was renamed. Which file lies under its former path cannot be
            // learned: the server rejects the address of that request.
            afterTheQuestion(() => Promise.resolve({...privateAsset, storagePathFromRoot: '/branding/logo-alt.png'}));
            retrieveAssetSpy.mockRejectedValue(rejectedAddress);

            const explorerProps = await selectPrivateFile(onSelectAsset);

            expect(confirmSpy).toHaveBeenCalledOnce();
            expect(updateAssetSpy).not.toHaveBeenCalled();
            expect(onSelectAsset).not.toHaveBeenCalled();
            expect(dispatchSpy).toHaveBeenCalledExactlyOnceWith(expect.objectContaining({
                payload: expect.objectContaining({message: changedSinceListedMessage}),
            }));
            expect(reloadToken()).not.toBe(explorerProps.reloadToken);
        });

        it('loads the entries again when the confirmed file is gone in the last moment', async () => {
            const onSelectAsset = vi.fn();
            retrieveAssetByKeySpy.mockResolvedValue(privateAsset);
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
        /** The file the list stated, as the server states it once it was renamed: with its key, under another path. */
        const listedFileRenamed = {
            ...fileThereNow,
            key: listed.assetKey,
            storagePathFromRoot: '/branding/logo-alt.png',
            filename: 'logo-alt.png',
        };

        /**
         * Opens the dialog and selects a file as its row in the table shows it. Without further details the row
         * does not state the key the selection needs, so the file is asked for by its path.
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
                onFileSelect: (item: StorageIndexItem, report: SelectedFileReport) => Promise<void>;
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
            }, report));

            return explorerProps;
        }

        it('takes over the file that lies under the path now, not the one its row states', async () => {
            const onSelectAsset = vi.fn();
            // The list is older than the file: the file it states was renamed, and another one was stored under
            // the same name since.
            retrieveAssetByKeySpy.mockResolvedValue(listedFileRenamed);
            retrieveAssetSpy.mockResolvedValue(fileThereNow);

            await selectFile(onSelectAsset, listed);

            // The key of the row leads to the renamed file, so the server is asked which file lies under the path.
            expect(retrieveAssetByKeySpy).toHaveBeenCalledExactlyOnceWith('key-of-the-listed-file', withSignal);
            expect(retrieveAssetSpy).toHaveBeenCalledExactlyOnceWith('/branding/logo.png', 7, withSignal);
            expect(onSelectAsset).toHaveBeenCalledExactlyOnceWith('key-of-the-file-there-now', '/branding/logo.png', 7);
        });

        describe('asking for the file by the key its row states', () => {
            /** A file whose name the address of a request cannot carry: the server rejects a semicolon there. */
            const codeList = {
                ...fileThereNow,
                key: 'key-of-the-code-list',
                storagePathFromRoot: '/listen/Gemeinden; Stand 2026.csv',
                filename: 'Gemeinden; Stand 2026.csv',
                contentType: 'text/csv',
            };
            const codeListRow = {
                pathFromRoot: codeList.storagePathFromRoot,
                filename: codeList.filename,
                mimeType: codeList.contentType,
                updated: codeList.updated,
                assetKey: codeList.key,
                assetIsPrivate: false,
            };

            it('takes over a file without asking for it by a path the server would reject', async () => {
                const onSelectAsset = vi.fn();
                retrieveAssetByKeySpy.mockResolvedValue(codeList);
                // Asked for by its path, the file would never be found: the server rejects the request for the
                // semicolon in its address, and the selection would end with that failure on every attempt.
                retrieveAssetSpy.mockRejectedValue(rejectedAddress);

                const explorerProps = await selectFile(onSelectAsset, codeListRow);

                expect(retrieveAssetByKeySpy).toHaveBeenCalledExactlyOnceWith('key-of-the-code-list', withSignal);
                expect(retrieveAssetSpy).not.toHaveBeenCalled();
                expect(onSelectAsset).toHaveBeenCalledExactlyOnceWith('key-of-the-code-list', '/listen/Gemeinden; Stand 2026.csv', 7);
                expect(dispatchSpy).not.toHaveBeenCalled();
                expect(reloadToken()).toBe(explorerProps.reloadToken);
            });

            it('takes the file of the key for the file under the path only at the storage provider of the row', async () => {
                const onSelectAsset = vi.fn();
                // The key leads to a file under the same path at another storage provider.
                retrieveAssetByKeySpy.mockResolvedValue({...fileThereNow, key: listed.assetKey, storageProviderId: 8});
                retrieveAssetSpy.mockResolvedValue(fileThereNow);

                await selectFile(onSelectAsset, listed);

                expect(retrieveAssetSpy).toHaveBeenCalledExactlyOnceWith('/branding/logo.png', 7, withSignal);
                expect(onSelectAsset).toHaveBeenCalledExactlyOnceWith('key-of-the-file-there-now', '/branding/logo.png', 7);
            });

            it('asks which file lies under the path when no file has the key any more', async () => {
                const onSelectAsset = vi.fn();
                // The file of the row was deleted, and another one was stored under its name.
                retrieveAssetByKeySpy.mockRejectedValue(notFound);
                retrieveAssetSpy.mockResolvedValue(fileThereNow);

                await selectFile(onSelectAsset, listed);

                expect(retrieveAssetSpy).toHaveBeenCalledExactlyOnceWith('/branding/logo.png', 7, withSignal);
                expect(onSelectAsset).toHaveBeenCalledExactlyOnceWith('key-of-the-file-there-now', '/branding/logo.png', 7);
                // That no file has the key says nothing about the path yet: nothing is reported for it.
                expect(dispatchSpy).not.toHaveBeenCalled();
                expect(reportMissing).not.toHaveBeenCalled();
            });

            it('reports a file as gone that neither its key nor its path leads to', async () => {
                const onSelectAsset = vi.fn();
                retrieveAssetByKeySpy.mockRejectedValue(notFound);
                retrieveAssetSpy.mockRejectedValue(notFound);

                const explorerProps = await selectFile(onSelectAsset, listed);

                expect(onSelectAsset).not.toHaveBeenCalled();
                expect(dispatchSpy).toHaveBeenCalledExactlyOnceWith(expect.objectContaining({
                    payload: expect.objectContaining({message: goneFileMessage}),
                }));
                expect(reportMissing).toHaveBeenCalledOnce();
                expect(reloadToken()).not.toBe(explorerProps.reloadToken);
            });

            it('locks a file its key still leads to once the storage no longer has it', async () => {
                // The entry of the file is marked as missing, and the file has kept its key so far.
                retrieveAssetByKeySpy.mockResolvedValue({...fileThereNow, key: listed.assetKey, missing: true});

                const explorerProps = await selectFile(vi.fn(), listed);

                expect(retrieveAssetSpy).not.toHaveBeenCalled();
                expect(dispatchSpy).toHaveBeenCalledExactlyOnceWith(expect.objectContaining({
                    payload: expect.objectContaining({message: missingFileMessage}),
                }));
                expect(reportMissing).toHaveBeenCalledOnce();
                expect(reloadToken()).not.toBe(explorerProps.reloadToken);
            });

            it('tells the picker once the server refuses to read the file by its key', async () => {
                const onSelectAsset = vi.fn();
                retrieveAssetByKeySpy.mockRejectedValue(refused);

                await selectFile(onSelectAsset, listed);

                expect(onSelectAsset).not.toHaveBeenCalled();
                // Who may not read the file by its key may not read it by its path either: it is not asked for again.
                expect(retrieveAssetSpy).not.toHaveBeenCalled();
                expect(reportAccessRefused).toHaveBeenCalledOnce();
                expect(reportMissing).not.toHaveBeenCalled();
                expect(refreshPermissionSetSpy).toHaveBeenCalledOnce();
            });

            it('asks for a file by its path when its row states no key', async () => {
                const onSelectAsset = vi.fn();
                retrieveAssetSpy.mockResolvedValue(fileThereNow);

                await selectFile(onSelectAsset);

                expect(retrieveAssetByKeySpy).not.toHaveBeenCalled();
                expect(retrieveAssetSpy).toHaveBeenCalledExactlyOnceWith('/branding/logo.png', 7, withSignal);
                expect(onSelectAsset).toHaveBeenCalledExactlyOnceWith('key-of-the-file-there-now', '/branding/logo.png', 7);
            });

            describe('when the file of the row lies elsewhere by now and its path gives no answer', () => {
                const renamedCodeList = {
                    ...codeList,
                    storagePathFromRoot: '/listen/Gemeinden; Stand 2027.csv',
                    filename: 'Gemeinden; Stand 2027.csv',
                };

                it('loads the entries again when the server rejects the address of the path', async () => {
                    const onSelectAsset = vi.fn();
                    // The file was renamed since its list was loaded, so the server has to be asked which file lies
                    // under the path of the row. It rejects the address of that request for the semicolon.
                    retrieveAssetByKeySpy.mockResolvedValue(renamedCodeList);
                    retrieveAssetSpy.mockRejectedValue(rejectedAddress);

                    const explorerProps = await selectFile(onSelectAsset, codeListRow);

                    expect(onSelectAsset).not.toHaveBeenCalled();
                    // Before, the failure was all the person saw, and every further click on the row ended the
                    // same way. The row is known to be outdated: the entries loaded again state the key the file
                    // has now, and by that key the file is found whatever it is called.
                    expect(dispatchSpy).toHaveBeenCalledExactlyOnceWith(expect.objectContaining({
                        payload: expect.objectContaining({message: changedSinceListedMessage}),
                    }));
                    expect(reloadToken()).not.toBe(explorerProps.reloadToken);
                    // Nothing says that the storage no longer has a file under the path.
                    expect(reportMissing).not.toHaveBeenCalled();
                });

                it('loads the entries again as well when no file has the key any more', async () => {
                    retrieveAssetByKeySpy.mockRejectedValue(notFound);
                    retrieveAssetSpy.mockRejectedValue(rejectedAddress);

                    const explorerProps = await selectFile(vi.fn(), codeListRow);

                    expect(dispatchSpy).toHaveBeenCalledExactlyOnceWith(expect.objectContaining({
                        payload: expect.objectContaining({message: changedSinceListedMessage}),
                    }));
                    expect(reloadToken()).not.toBe(explorerProps.reloadToken);
                });

                it('loads the entries again when the file under the path cannot be loaded for another reason', async () => {
                    retrieveAssetByKeySpy.mockResolvedValue(listedFileRenamed);
                    retrieveAssetSpy.mockRejectedValue({status: 503, message: 'Nicht erreichbar.', details: null, displayableToUser: true});

                    const explorerProps = await selectFile(vi.fn(), listed);

                    expect(dispatchSpy).toHaveBeenCalledExactlyOnceWith(expect.objectContaining({
                        payload: expect.objectContaining({message: changedSinceListedMessage}),
                    }));
                    expect(reloadToken()).not.toBe(explorerProps.reloadToken);
                });

                it('loads the entries again when the server answers for the path with another file', async () => {
                    const onSelectAsset = vi.fn();
                    retrieveAssetByKeySpy.mockRejectedValue(notFound);
                    // The path lost on its way what tells the file apart from another one.
                    retrieveAssetSpy.mockResolvedValue({...fileThereNow, storagePathFromRoot: '/branding/anderes-logo.png'});

                    const explorerProps = await selectFile(onSelectAsset, listed);

                    expect(onSelectAsset).not.toHaveBeenCalled();
                    expect(dispatchSpy).toHaveBeenCalledExactlyOnceWith(expect.objectContaining({
                        payload: expect.objectContaining({message: changedSinceListedMessage}),
                    }));
                    expect(reportMissing).not.toHaveBeenCalled();
                    expect(reloadToken()).not.toBe(explorerProps.reloadToken);
                });

                it('leaves it to the picker when the server refuses to read the file under the path', async () => {
                    retrieveAssetByKeySpy.mockResolvedValue(listedFileRenamed);
                    retrieveAssetSpy.mockRejectedValue(refused);

                    const explorerProps = await selectFile(vi.fn(), listed);

                    // The picker shows its notice in the place of the entries, so there is nothing to load again.
                    expect(reportAccessRefused).toHaveBeenCalledOnce();
                    expect(dispatchSpy).not.toHaveBeenCalledWith(expect.objectContaining({
                        payload: expect.objectContaining({message: changedSinceListedMessage}),
                    }));
                    expect(reloadToken()).toBe(explorerProps.reloadToken);
                });
            });
        });

        /** The row of the file that lies there now, as its list stated it while the file was still public. */
        const listedAsPublic = {assetKey: fileThereNow.key, assetIsPrivate: false, updated: fileThereNow.updated};

        it('asks before it publishes a file that has become private since its list was loaded', async () => {
            const onSelectAsset = vi.fn();
            const privateByNow = {...fileThereNow, isPrivate: true};
            retrieveAssetByKeySpy.mockResolvedValue(privateByNow);
            updateAssetSpy.mockResolvedValue(fileThereNow);

            await selectFile(onSelectAsset, listedAsPublic, AssetVisibility.Public);

            // Taken over as listed, the private file would end up where only public ones may be used. It is the
            // file the list showed, so the question about it names what the person has seen.
            expect(confirmSpy).toHaveBeenCalledExactlyOnceWith(expect.objectContaining({title: 'Datei öffentlich schalten?'}));
            expect(updateAssetSpy).toHaveBeenCalledExactlyOnceWith(
                '/branding/logo.png',
                {...privateByNow, isPrivate: false},
                7,
                undefined,
                {basedOnUpdated: privateByNow.updated, ...unlessDiscarded},
            );
            expect(onSelectAsset).toHaveBeenCalledExactlyOnceWith('key-of-the-file-there-now', '/branding/logo.png', 7);
        });

        it('does not ask to publish a private file that took the place of a public one', async () => {
            const onSelectAsset = vi.fn();
            // The public file of the row was renamed, and a private one lies under its name by now.
            retrieveAssetByKeySpy.mockResolvedValue(listedFileRenamed);
            retrieveAssetSpy.mockResolvedValue({...fileThereNow, isPrivate: true});

            const explorerProps = await selectFile(onSelectAsset, listed, AssetVisibility.Public);

            // The person clicked a public file. The question would ask them to publish one they have not seen.
            expect(confirmSpy).not.toHaveBeenCalled();
            expect(updateAssetSpy).not.toHaveBeenCalled();
            expect(onSelectAsset).not.toHaveBeenCalled();
            expect(dispatchSpy).toHaveBeenCalledWith(expect.objectContaining({
                payload: expect.objectContaining({message: changedSinceListedMessage}),
            }));
            expect(reloadToken()).not.toBe(explorerProps.reloadToken);
        });

        it('takes over nothing when the person does not want the file to be published', async () => {
            const onSelectAsset = vi.fn();
            retrieveAssetByKeySpy.mockResolvedValue({...fileThereNow, isPrivate: true});
            confirmSpy.mockResolvedValue(false);

            await selectFile(onSelectAsset, listedAsPublic, AssetVisibility.Public);

            expect(confirmSpy).toHaveBeenCalledOnce();
            expect(updateAssetSpy).not.toHaveBeenCalled();
            expect(onSelectAsset).not.toHaveBeenCalled();
        });

        describe('when the row turns out to state the file otherwise than the server does', () => {
            const privateByNow = {...fileThereNow, isPrivate: true};

            it('loads the entries again when the person does not want the file to be published', async () => {
                retrieveAssetByKeySpy.mockResolvedValue(privateByNow);
                confirmSpy.mockResolvedValue(false);

                const explorerProps = await selectFile(vi.fn(), listedAsPublic, AssetVisibility.Public);

                // The dialog stays open. Its table would go on stating the file as public, which the click has
                // found out to be outdated.
                expect(confirmSpy).toHaveBeenCalledOnce();
                expect(reloadToken()).not.toBe(explorerProps.reloadToken);
            });

            it('loads the entries again when the account may not publish the file', async () => {
                deniedPermissions.add(Permission.ASSET_UPDATE);
                retrieveAssetByKeySpy.mockResolvedValue(privateByNow);

                const explorerProps = await selectFile(vi.fn(), listedAsPublic, AssetVisibility.Public);

                expect(confirmSpy).not.toHaveBeenCalled();
                expect(dispatchSpy).toHaveBeenCalledWith(expect.objectContaining({
                    payload: expect.objectContaining({message: expect.stringContaining('weil sie dafür veröffentlicht werden müsste')}),
                }));
                expect(reloadToken()).not.toBe(explorerProps.reloadToken);
            });

            it('loads the entries again when a file that is public by now may not be used where only private ones are', async () => {
                const onSelectAsset = vi.fn();
                retrieveAssetByKeySpy.mockResolvedValue(fileThereNow);

                const explorerProps = await selectFile(
                    onSelectAsset,
                    {...listedAsPublic, assetIsPrivate: true},
                    AssetVisibility.Private,
                );

                expect(onSelectAsset).not.toHaveBeenCalled();
                expect(reloadToken()).not.toBe(explorerProps.reloadToken);
            });

            it('does not load the entries again when the file is taken over', async () => {
                const onSelectAsset = vi.fn();
                retrieveAssetByKeySpy.mockResolvedValue(listedFileRenamed);
                retrieveAssetSpy.mockResolvedValue(fileThereNow);

                const explorerProps = await selectFile(onSelectAsset, listed);

                // The dialog closes with the selection. A table that loads again then would ask the server for
                // entries nobody looks at.
                expect(onSelectAsset).toHaveBeenCalledOnce();
                expect(reloadToken()).toBe(explorerProps.reloadToken);
            });

            it('does not load the entries again when the row states the file as the server does', async () => {
                retrieveAssetByKeySpy.mockResolvedValue(privateByNow);
                confirmSpy.mockResolvedValue(false);

                const explorerProps = await selectFile(vi.fn(), {...listedAsPublic, assetIsPrivate: true}, AssetVisibility.Public);

                expect(confirmSpy).toHaveBeenCalledOnce();
                expect(reloadToken()).toBe(explorerProps.reloadToken);
            });
        });

        describe('when a request cannot name the file that was clicked', () => {
            const blankMessage = 'Der Name der Datei endet mit einem Leerzeichen. Prosuna kann auf eine solche Datei nicht '
                + 'zugreifen. Benennen Sie die Datei direkt im Speicher um.';
            const otherFileMessage = 'Die ausgewählte Datei kann nicht verwendet werden, weil Prosuna unter ihrem Pfad eine andere '
                + 'Datei abgerufen hat. Prüfen Sie den Namen der Datei direkt im Speicher.';

            it('does not ask the server for a file whose name ends with a blank', async () => {
                const onSelectAsset = vi.fn();
                // The storage holds "logo.png" and a file with a blank behind that name. A request drops the blank,
                // so the server would answer with the other file.
                retrieveAssetSpy.mockResolvedValue(fileThereNow);

                await selectFile(onSelectAsset, {...listed, pathFromRoot: '/branding/logo.png ', filename: 'logo.png '});

                expect(retrieveAssetSpy).not.toHaveBeenCalled();
                expect(retrieveAssetByKeySpy).not.toHaveBeenCalled();
                expect(onSelectAsset).not.toHaveBeenCalled();
                expect(dispatchSpy).toHaveBeenCalledExactlyOnceWith(expect.objectContaining({
                    payload: expect.objectContaining({message: blankMessage}),
                }));
                expect(screen.queryByText('Datei wird geprüft…')).not.toBeInTheDocument();
            });

            it('takes over nothing when the server answers with another file than the one that was clicked', async () => {
                const onSelectAsset = vi.fn();
                // The row states no key, so the file is asked for by its path.
                retrieveAssetSpy.mockResolvedValue({...fileThereNow, storagePathFromRoot: '/branding/anderes-logo.png'});

                const explorerProps = await selectFile(onSelectAsset);

                expect(onSelectAsset).not.toHaveBeenCalled();
                expect(dispatchSpy).toHaveBeenCalledExactlyOnceWith(expect.objectContaining({
                    payload: expect.objectContaining({message: otherFileMessage}),
                }));
                // The answer says nothing about the file that was clicked, so its row stays as it is.
                expect(reportMissing).not.toHaveBeenCalled();
                expect(reloadToken()).toBe(explorerProps.reloadToken);
            });

            it('does not take the other file for a missing one either', async () => {
                retrieveAssetSpy.mockResolvedValue({...fileThereNow, storagePathFromRoot: '/branding/anderes-logo.png', key: '', missing: true});

                await selectFile(vi.fn());

                expect(reportMissing).not.toHaveBeenCalled();
                expect(dispatchSpy).toHaveBeenCalledExactlyOnceWith(expect.objectContaining({
                    payload: expect.objectContaining({message: otherFileMessage}),
                }));
            });
        });

        it('takes over nothing when the file cannot be loaded, although its row states all the selection needs', async () => {
            const onSelectAsset = vi.fn();
            retrieveAssetByKeySpy.mockRejectedValue({status: 503, message: 'Nicht erreichbar.', details: null, displayableToUser: true});

            const explorerProps = await selectFile(onSelectAsset, listed);

            expect(onSelectAsset).not.toHaveBeenCalled();
            expect(dispatchSpy).toHaveBeenCalledExactlyOnceWith(expect.objectContaining({
                payload: expect.objectContaining({message: 'Nicht erreichbar.'}),
            }));
            // The failure says nothing about where the file lies: the server is not asked for the file under the
            // path in its place, and the table keeps its entries.
            expect(retrieveAssetSpy).not.toHaveBeenCalled();
            expect(reloadToken()).toBe(explorerProps.reloadToken);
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

        it('tells the picker once the server refuses to read the file', async () => {
            const onSelectAsset = vi.fn();
            retrieveAssetSpy.mockRejectedValue(refused);

            await selectFile(onSelectAsset);

            expect(onSelectAsset).not.toHaveBeenCalled();
            expect(reportAccessRefused).toHaveBeenCalledOnce();
            expect(reportMissing).not.toHaveBeenCalled();
            expect(refreshPermissionSetSpy).toHaveBeenCalledOnce();
        });

        it('does not tell the picker to withdraw its content when the file cannot be loaded for another reason', async () => {
            retrieveAssetSpy.mockRejectedValue({status: 503, message: 'Nicht erreichbar.', details: null, displayableToUser: true});

            await selectFile();

            expect(reportAccessRefused).not.toHaveBeenCalled();
            expect(refreshPermissionSetSpy).not.toHaveBeenCalled();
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

    describe('when the picker withdraws its content while a file is being selected', () => {
        const publishedMessage = 'Die Datei wurde veröffentlicht und ausgewählt.';
        const notSelectedMessage = 'Die Datei wurde veröffentlicht, aber nicht ausgewählt.';
        const asset = {
            key: 'asset-key',
            storageProviderId: 7,
            storagePathFromRoot: '/branding/logo.png',
            updated: '2026-09-11T08:00:00Z',
            isPrivate: false,
        };
        /** The row of the file, as its list states it: in the state the server gives for the file as well. */
        const row = {storageProviderId: 7, pathFromRoot: '/branding/logo.png', directory: false, updated: asset.updated};
        interface ExplorerProps {
            onFileSelect: (item: object, report: SelectedFileReport) => Promise<void>;
            onContentWithdrawn: (withdrawal: string) => void;
        }

        /** Opens the dialog, for public files if stated, and returns what it hands to the picker. */
        async function openDialog(onSelectAsset: () => void, visibility?: AssetVisibility) {
            const onCancel = vi.fn();
            render(
                <AssetPickerDialog
                    title="Datei auswählen"
                    show
                    visibility={visibility}
                    onSelectAsset={onSelectAsset}
                    onCancel={onCancel}
                />,
            );
            await screen.findByText('Lokale Dokumente & Medien');
            return {explorer: assetExplorerSpy.mock.lastCall![0] as ExplorerProps, onCancel};
        }

        it('takes over nothing of a file that was still being loaded', async () => {
            const onSelectAsset = vi.fn();
            const loaded = Promise.withResolvers<unknown>();
            retrieveAssetSpy.mockReturnValue(loaded.promise);
            const {explorer} = await openDialog(onSelectAsset);
            let selection!: Promise<void>;
            act(() => {
                selection = explorer.onFileSelect(row, report);
            });

            // The server refused another request of the picker meanwhile, so the picker shows its notice.
            act(() => explorer.onContentWithdrawn('access-refused'));
            await act(async () => {
                loaded.resolve(asset);
                await selection;
            });

            // The answer for the file comes too late: it was asked for from entries that may not be seen any more.
            expect(onSelectAsset).not.toHaveBeenCalled();
            expect(dispatchSpy).not.toHaveBeenCalled();
        });

        it('cancels the loading of the file', async () => {
            retrieveAssetSpy.mockReturnValue(new Promise(() => undefined));
            const {explorer} = await openDialog(vi.fn());
            act(() => {
                void explorer.onFileSelect(row, report);
            });
            const {abort} = retrieveAssetSpy.mock.lastCall![2] as {abort: AbortSignal};
            expect(abort.aborted).toBe(false);

            act(() => explorer.onContentWithdrawn('access-refused'));

            // The answer would not be taken over, so the server does not have to give it.
            expect(abort.aborted).toBe(true);
        });

        it('cancels the loading of a file that is asked for by its key', async () => {
            retrieveAssetByKeySpy.mockReturnValue(new Promise(() => undefined));
            const {explorer} = await openDialog(vi.fn());
            act(() => {
                void explorer.onFileSelect({...row, assetKey: asset.key}, report);
            });
            const {abort} = retrieveAssetByKeySpy.mock.lastCall![1] as {abort: AbortSignal};
            expect(abort.aborted).toBe(false);

            act(() => explorer.onContentWithdrawn('access-refused'));

            expect(abort.aborted).toBe(true);
        });

        it('does not go on to ask for the file under the path of a discarded selection', async () => {
            const onSelectAsset = vi.fn();
            const answered = Promise.withResolvers<unknown>();
            retrieveAssetByKeySpy.mockReturnValue(answered.promise);
            retrieveAssetSpy.mockResolvedValue(asset);
            const {explorer} = await openDialog(onSelectAsset);
            let selection!: Promise<void>;
            act(() => {
                selection = explorer.onFileSelect({...row, assetKey: 'key-of-a-deleted-file'}, report);
            });

            act(() => explorer.onContentWithdrawn('access-refused'));
            // The answer arrives after that: no file has the key any more.
            await act(async () => {
                answered.reject(notFound);
                await selection;
            });

            // Without the selection the picker would ask which file lies under the path next, from entries that
            // may not be seen any more.
            expect(retrieveAssetSpy).not.toHaveBeenCalled();
            expect(onSelectAsset).not.toHaveBeenCalled();
            expect(dispatchSpy).not.toHaveBeenCalled();
        });

        it('ends the check at once, so that the dialog can be closed', async () => {
            retrieveAssetSpy.mockReturnValue(new Promise(() => undefined));
            const {explorer, onCancel} = await openDialog(vi.fn());
            act(() => {
                void explorer.onFileSelect(row, report);
            });
            expect(screen.getByText('Datei wird geprüft…')).toBeVisible();
            fireEvent.click(screen.getByRole('button', {name: 'Schließen'}));
            expect(onCancel).not.toHaveBeenCalled();

            act(() => explorer.onContentWithdrawn('access-refused'));

            expect(screen.queryByText('Datei wird geprüft…')).not.toBeInTheDocument();
            fireEvent.click(screen.getByRole('button', {name: 'Schließen'}));
            expect(onCancel).toHaveBeenCalledOnce();
        });

        it('reports no failure of a file that was still being loaded', async () => {
            const onSelectAsset = vi.fn();
            const loaded = Promise.withResolvers<unknown>();
            retrieveAssetSpy.mockReturnValue(loaded.promise);
            const {explorer} = await openDialog(onSelectAsset);
            let selection!: Promise<void>;
            act(() => {
                selection = explorer.onFileSelect(row, report);
            });

            act(() => explorer.onContentWithdrawn('access-refused'));
            await act(async () => {
                loaded.reject(notFound);
                await selection;
            });

            // That the file is gone says nothing about a table that is no longer shown.
            expect(dispatchSpy).not.toHaveBeenCalled();
            expect(reportMissing).not.toHaveBeenCalled();
        });

        it('withdraws a question that was still open', async () => {
            retrieveAssetSpy.mockResolvedValue({...asset, isPrivate: true});
            confirmSpy.mockReturnValue(new Promise(() => undefined));
            const {explorer} = await openDialog(vi.fn(), AssetVisibility.Public);
            await act(async () => {
                void explorer.onFileSelect(row, report);
            });
            const {abort} = confirmSpy.mock.lastCall![0] as {abort: AbortSignal};
            expect(abort.aborted).toBe(false);

            act(() => explorer.onContentWithdrawn('access-refused'));

            // Left open, the question could still be confirmed, although its answer publishes nothing any more.
            expect(abort.aborted).toBe(true);
        });

        it('does not publish a file whose question was still open', async () => {
            const onSelectAsset = vi.fn();
            const answered = Promise.withResolvers<boolean>();
            retrieveAssetSpy.mockResolvedValue({...asset, isPrivate: true});
            confirmSpy.mockReturnValue(answered.promise);
            const {explorer} = await openDialog(onSelectAsset, AssetVisibility.Public);
            let selection!: Promise<void>;
            await act(async () => {
                selection = explorer.onFileSelect(row, report);
            });
            expect(confirmSpy).toHaveBeenCalledOnce();

            act(() => explorer.onContentWithdrawn('access-refused'));
            await act(async () => {
                answered.resolve(true);
                await selection;
            });

            expect(retrieveAssetSpy).toHaveBeenCalledOnce();
            expect(updateAssetSpy).not.toHaveBeenCalled();
            expect(onSelectAsset).not.toHaveBeenCalled();
        });

        it('does not send a publication that was still waiting to be sent', async () => {
            const onSelectAsset = vi.fn();
            retrieveAssetSpy.mockResolvedValue({...asset, isPrivate: true});
            // The request waits before it is sent, for example for the renewal of the session. Cancelled during
            // that time, it ends with the reason it was cancelled for, and nothing reaches the server.
            updateAssetSpy.mockImplementation((_path, _asset, _providerId, _file, options: {abortBeforeSend?: AbortSignal}) => {
                return new Promise((_resolve, reject) => {
                    options.abortBeforeSend?.addEventListener('abort', () => reject(options.abortBeforeSend?.reason));
                });
            });
            const {explorer} = await openDialog(onSelectAsset, AssetVisibility.Public);
            let selection!: Promise<void>;
            await act(async () => {
                selection = explorer.onFileSelect(row, report);
            });
            expect(updateAssetSpy).toHaveBeenCalledExactlyOnceWith(
                '/branding/logo.png',
                expect.objectContaining({isPrivate: false}),
                7,
                undefined,
                expect.objectContaining(unlessDiscarded),
            );

            await act(async () => {
                explorer.onContentWithdrawn('access-refused');
                await selection;
            });

            // Nothing was published, so there is nothing to report: neither a publication nor a failure.
            expect(onSelectAsset).not.toHaveBeenCalled();
            expect(dispatchSpy).not.toHaveBeenCalled();
        });

        it('says that a file was published whose publication was already on its way, and takes over nothing', async () => {
            const onSelectAsset = vi.fn();
            const published = Promise.withResolvers<unknown>();
            retrieveAssetSpy.mockResolvedValue({...asset, isPrivate: true});
            updateAssetSpy.mockReturnValue(published.promise);
            const {explorer} = await openDialog(onSelectAsset, AssetVisibility.Public);
            let selection!: Promise<void>;
            await act(async () => {
                selection = explorer.onFileSelect(row, report);
            });
            expect(updateAssetSpy).toHaveBeenCalledOnce();

            act(() => explorer.onContentWithdrawn('access-refused'));
            await act(async () => {
                published.resolve(asset);
                await selection;
            });

            // The server has published the file by then, which cannot be taken back. The person has to learn it.
            expect(onSelectAsset).not.toHaveBeenCalled();
            expect(dispatchSpy).toHaveBeenCalledWith(expect.objectContaining({
                payload: expect.objectContaining({message: notSelectedMessage}),
            }));
            expect(dispatchSpy).not.toHaveBeenCalledWith(expect.objectContaining({
                payload: expect.objectContaining({message: publishedMessage}),
            }));
        });

        it('takes over nothing either once the account may no longer read the files', async () => {
            const onSelectAsset = vi.fn();
            const loaded = Promise.withResolvers<unknown>();
            retrieveAssetSpy.mockReturnValue(loaded.promise);
            const props = {title: 'Datei auswählen', show: true, onSelectAsset, onCancel: vi.fn()};
            const view = render(<AssetPickerDialog {...props}/>);
            await screen.findByText('Lokale Dokumente & Medien');
            const explorer = assetExplorerSpy.mock.lastCall![0] as ExplorerProps;
            let selection!: Promise<void>;
            act(() => {
                selection = explorer.onFileSelect(row, report);
            });

            // The rights of the account change while the file is being checked. The dialog takes the picker away
            // itself then, without a refusal of the server that the picker would report.
            deniedPermissions.add(Permission.ASSET_READ);
            view.rerender(<AssetPickerDialog {...props}/>);
            expect(await screen.findByText(/Sie haben keine Berechtigung zum Anzeigen von Dateien und Medien/)).toBeVisible();
            expect(screen.queryByTestId('asset-explorer')).not.toBeInTheDocument();
            await act(async () => {
                loaded.resolve(asset);
                await selection;
            });

            expect(onSelectAsset).not.toHaveBeenCalled();
        });

        it('takes over a file that is selected afterwards, whatever is still answered for the discarded one', async () => {
            const onSelectAsset = vi.fn();
            const loadedLate = Promise.withResolvers<unknown>();
            retrieveAssetSpy.mockReturnValueOnce(loadedLate.promise);
            const {explorer} = await openDialog(onSelectAsset);
            let discarded!: Promise<void>;
            act(() => {
                discarded = explorer.onFileSelect(row, report);
            });
            act(() => explorer.onContentWithdrawn('access-refused'));

            // The picker was started anew, and another file is selected in it. Its check takes a moment.
            const loaded = Promise.withResolvers<unknown>();
            retrieveAssetSpy.mockReturnValueOnce(loaded.promise);
            let selection!: Promise<void>;
            act(() => {
                selection = explorer.onFileSelect({...row, pathFromRoot: '/branding/neu.png'}, report);
            });
            await act(async () => {
                loadedLate.resolve(asset);
                await discarded;
            });

            // The end of the discarded selection does not end the check of the one in progress.
            expect(screen.getByText('Datei wird geprüft…')).toBeVisible();
            expect(onSelectAsset).not.toHaveBeenCalled();

            await act(async () => {
                loaded.resolve({...asset, key: 'new-asset-key', storagePathFromRoot: '/branding/neu.png'});
                await selection;
            });

            expect(onSelectAsset).toHaveBeenCalledExactlyOnceWith('new-asset-key', '/branding/neu.png', 7);
        });
    });

    describe('when the dialog is gone while a file is being selected', () => {
        const notSelectedMessage = 'Die Datei wurde veröffentlicht, aber nicht ausgewählt.';
        const privateAsset = {
            key: 'asset-key',
            storageProviderId: 7,
            storagePathFromRoot: '/branding/logo.png',
            updated: '2026-09-11T08:00:00Z',
            isPrivate: true,
        };
        const row = {storageProviderId: 7, pathFromRoot: '/branding/logo.png', directory: false, updated: privateAsset.updated};
        interface ExplorerProps {
            onFileSelect: (item: object, report: SelectedFileReport) => Promise<void>;
        }

        /** Opens the dialog for public files, as an image field of a form does. */
        async function openDialog(onSelectAsset: () => void) {
            const props = {title: 'Logo auswählen', visibility: AssetVisibility.Public, onSelectAsset, onCancel: vi.fn()};
            const view = render(<AssetPickerDialog {...props} show/>);
            await screen.findByText('Lokale Dokumente & Medien');
            return {
                explorer: assetExplorerSpy.mock.lastCall![0] as ExplorerProps,
                /** The person goes back in the browser, so the page with the form and its dialog is gone. */
                leavePage: () => view.unmount(),
                /** The form closes the dialog on its own. */
                closeDialog: () => view.rerender(<AssetPickerDialog {...props} show={false}/>),
            };
        }

        it('withdraws the question about a publication when the page is left', async () => {
            const onSelectAsset = vi.fn();
            const answered = Promise.withResolvers<boolean>();
            retrieveAssetSpy.mockResolvedValue(privateAsset);
            confirmSpy.mockReturnValue(answered.promise);
            const {explorer, leavePage} = await openDialog(onSelectAsset);
            let selection!: Promise<void>;
            await act(async () => {
                selection = explorer.onFileSelect(row, report);
            });
            const {abort} = confirmSpy.mock.lastCall![0] as {abort: AbortSignal};
            expect(abort.aborted).toBe(false);

            leavePage();

            // The application shows the question, not the form: it would stay open on the page the person arrives
            // at, and its answer would publish the file for a field that is gone.
            expect(abort.aborted).toBe(true);
            await act(async () => {
                answered.resolve(true);
                await selection;
            });
            expect(updateAssetSpy).not.toHaveBeenCalled();
            expect(onSelectAsset).not.toHaveBeenCalled();
        });

        it('cancels the check of a file when the page is left, so that no question comes up afterwards', async () => {
            const onSelectAsset = vi.fn();
            const loaded = Promise.withResolvers<unknown>();
            retrieveAssetSpy.mockReturnValue(loaded.promise);
            const {explorer, leavePage} = await openDialog(onSelectAsset);
            let selection!: Promise<void>;
            act(() => {
                selection = explorer.onFileSelect(row, report);
            });
            const {abort} = retrieveAssetSpy.mock.lastCall![2] as {abort: AbortSignal};

            leavePage();

            expect(abort.aborted).toBe(true);
            await act(async () => {
                loaded.resolve(privateAsset);
                await selection;
            });
            expect(confirmSpy).not.toHaveBeenCalled();
            expect(onSelectAsset).not.toHaveBeenCalled();
        });

        it('says that a file was published whose publication was on its way when the page was left', async () => {
            const onSelectAsset = vi.fn();
            const published = Promise.withResolvers<unknown>();
            retrieveAssetSpy.mockResolvedValue(privateAsset);
            updateAssetSpy.mockReturnValue(published.promise);
            const {explorer, leavePage} = await openDialog(onSelectAsset);
            let selection!: Promise<void>;
            await act(async () => {
                selection = explorer.onFileSelect(row, report);
            });
            expect(updateAssetSpy).toHaveBeenCalledOnce();

            leavePage();
            await act(async () => {
                published.resolve({...privateAsset, isPrivate: false});
                await selection;
            });

            // The field the file was meant for is gone. That the file is public now has to be said all the same.
            expect(onSelectAsset).not.toHaveBeenCalled();
            expect(dispatchSpy).toHaveBeenCalledWith(expect.objectContaining({
                payload: expect.objectContaining({message: notSelectedMessage}),
            }));
            expect(dispatchSpy).not.toHaveBeenCalledWith(expect.objectContaining({
                payload: expect.objectContaining({message: 'Die Datei wurde veröffentlicht und ausgewählt.'}),
            }));
        });

        it('withdraws the question as well when the form closes the dialog', async () => {
            retrieveAssetSpy.mockResolvedValue(privateAsset);
            confirmSpy.mockReturnValue(new Promise(() => undefined));
            const {explorer, closeDialog} = await openDialog(vi.fn());
            await act(async () => {
                void explorer.onFileSelect(row, report);
            });
            const {abort} = confirmSpy.mock.lastCall![0] as {abort: AbortSignal};

            closeDialog();

            expect(abort.aborted).toBe(true);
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
        expect(retrieveAssetByKeySpy).not.toHaveBeenCalled();
        retrieveAssetByKeySpy.mockResolvedValue({key: 'asset-key', storageProviderId: 7, storagePathFromRoot: '/file.pdf', isPrivate: false});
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
