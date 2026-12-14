import {render, screen, waitFor} from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import {type ReactNode} from 'react';
import {afterEach, describe, expect, it, vi} from 'vitest';
import {AssetsApiService} from '../../modules/assets/assets-api-service';
import {type VStorageIndexItemWithAssetEntity} from '../../modules/storage/entities/storage-index-item-entity';
import {HtmlTemplateInputComponent} from './html-template-input-component';

vi.mock('../../modules/assets/components/asset-selector', () => ({
    AssetSelector: ({value, error, disabled, isBusy, externalAction, onChange}: {
        value: string | null;
        error?: string;
        disabled?: boolean;
        isBusy?: boolean;
        externalAction?: ReactNode;
        onChange: (value: string | null) => void;
    }) => (
        <>
            {error != null && <span role="alert">{error}</span>}
            <button disabled={disabled || isBusy} onClick={() => onChange('template-b')}>Vorlage B auswählen</button>
            <button disabled={disabled || isBusy || value == null} onClick={() => onChange(null)}>Auswahl leeren</button>
            {externalAction}
        </>
    ),
}));

function mockPendingLoad() {
    return vi.spyOn(AssetsApiService.prototype, 'retrieveByKey').mockImplementation((_key, options) => (
        new Promise((_resolve, reject) => {
            options?.abort?.addEventListener('abort', () => reject(new DOMException('Aborted', 'AbortError')));
        })
    ));
}

function mockTemplates(templates: Record<string, string>) {
    vi.spyOn(AssetsApiService.prototype, 'retrieveByKey').mockImplementation(async (key) => ({
        pathFromRoot: `/${key}`,
        filename: key,
        storageProviderId: 1,
    } as VStorageIndexItemWithAssetEntity));
    return vi.spyOn(AssetsApiService.prototype, 'downloadContentInStorageProvider')
        .mockImplementation(async (path) => ({text: async () => templates[path.slice(1)]} as Blob));
}

describe('HtmlTemplateInputComponent', () => {
    afterEach(() => {
        vi.restoreAllMocks();
    });

    it('aborts the earlier load when the selected template changes', () => {
        const retrieveByKey = mockPendingLoad();
        const onChange = vi.fn();
        const {rerender, unmount} = render(
            <HtmlTemplateInputComponent label="Vorlage" value={{assetKey: 'template-a', slots: {}}} onChange={onChange}/>,
        );
        const firstSignal = retrieveByKey.mock.calls[0][1]?.abort;

        rerender(<HtmlTemplateInputComponent label="Vorlage" value={{assetKey: 'template-b', slots: {}}} onChange={onChange}/>);
        const secondSignal = retrieveByKey.mock.calls[1][1]?.abort;

        expect(firstSignal?.aborted).toBe(true);
        expect(secondSignal?.aborted).toBe(false);
        expect(screen.getByRole('button', {name: 'Vorlage B auswählen'})).toBeDisabled();
        expect(screen.queryByRole('alert')).not.toBeInTheDocument();

        unmount();
        expect(secondSignal?.aborted).toBe(true);
    });

    it('ends the loading state when the template is removed while loading', () => {
        mockPendingLoad();
        const onChange = vi.fn();
        const {rerender} = render(
            <HtmlTemplateInputComponent label="Vorlage" value={{assetKey: 'template-a', slots: {}}} onChange={onChange}/>,
        );

        rerender(<HtmlTemplateInputComponent label="Vorlage" value={null} onChange={onChange}/>);

        expect(screen.getByRole('button', {name: 'Vorlage B auswählen'})).toBeEnabled();
        expect(screen.queryByRole('alert')).not.toBeInTheDocument();
    });

    it('offers to retry a failed content download', async () => {
        const download = mockTemplates({'template-a': '<p>Vorlage</p>'});
        download.mockRejectedValueOnce(new Error('Network'));
        const user = userEvent.setup();
        render(<HtmlTemplateInputComponent label="Vorlage" value={{assetKey: 'template-a', slots: {}}} onChange={vi.fn()}/>);

        expect(await screen.findByRole('alert')).toHaveTextContent('Die HTML-Dokumentvorlage konnte nicht geladen werden.');
        await user.click(screen.getByRole('button', {name: 'Erneut versuchen'}));
        expect(await screen.findByRole('button', {name: 'Inhalte anpassen'})).toBeEnabled();
        expect(screen.queryByRole('alert')).not.toBeInTheDocument();
    });

    it('preserves matching overrides and saved test data without prompting when no overrides are lost', async () => {
        mockTemplates({
            'template-a': '<p data-slot="betreff" data-slot-type="text">Alt</p>',
            'template-b': '<p data-slot="betreff" data-slot-type="text">Neu</p>',
        });
        const onChange = vi.fn();
        const user = userEvent.setup();
        const previewTestData = {
            version: 1 as const,
            sourceValues: {processData: {json: '{"person":{"name":"Lina"}}'}},
        };
        render(<HtmlTemplateInputComponent
            label="Vorlage"
            value={{assetKey: 'template-a', slots: {betreff: 'Hallo {{ $.person.name }}'}, previewTestData}}
            onChange={onChange}
        />);

        const select = screen.getByRole('button', {name: 'Vorlage B auswählen'});
        await waitFor(() => expect(select).toBeEnabled());
        await user.click(select);

        expect(onChange).toHaveBeenCalledWith({assetKey: 'template-b', slots: {betreff: 'Hallo {{ $.person.name }}'}, previewTestData});
        expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    });

    it('lists overrides that would be lost and commits only after confirmation', async () => {
        mockTemplates({
            'template-a': '<p data-slot="betreff" data-slot-type="text"></p>'
                + '<p data-slot="adresse" data-slot-type="text" data-slot-label="Anschrift"></p>'
                + '<img data-slot="logo" data-slot-type="image">',
            'template-b': '<p data-slot="betreff" data-slot-type="text"></p>'
                + '<p data-slot="logo" data-slot-type="text"></p>',
        });
        const onChange = vi.fn();
        const user = userEvent.setup();
        render(<HtmlTemplateInputComponent
            label="Vorlage"
            value={{assetKey: 'template-a', slots: {betreff: 'Text', adresse: 'Adresse', logo: 'Bild'}}}
            onChange={onChange}
        />);

        const select = screen.getByRole('button', {name: 'Vorlage B auswählen'});
        await waitFor(() => expect(select).toBeEnabled());
        await user.click(select);

        expect(await screen.findByRole('heading', {name: 'Dokumentvorlage wechseln?'})).toBeVisible();
        expect(screen.getByText('Anschrift')).toBeVisible();
        expect(screen.getByText('logo')).toBeVisible();
        expect(onChange).not.toHaveBeenCalled();

        await user.click(screen.getByRole('button', {name: 'Abbrechen'}));
        expect(onChange).not.toHaveBeenCalled();

        await user.click(select);
        await user.click(await screen.findByRole('button', {name: 'Vorlage wechseln'}));
        expect(onChange).toHaveBeenCalledExactlyOnceWith({assetKey: 'template-b', slots: {betreff: 'Text'}});
    });

    it('warns before removing a template with saved preview test data', async () => {
        mockTemplates({'template-a': '<p>{{ $.name }}</p>'});
        const onChange = vi.fn();
        const user = userEvent.setup();
        render(<HtmlTemplateInputComponent
            label="Vorlage"
            value={{
                assetKey: 'template-a',
                slots: {},
                previewTestData: {version: 1, sourceValues: {processData: {json: '{"name":"Lina"}'}}},
            }}
            onChange={onChange}
        />);

        const remove = screen.getByRole('button', {name: 'Auswahl leeren'});
        await waitFor(() => expect(remove).toBeEnabled());
        await user.click(remove);
        expect(await screen.findByRole('alert')).toHaveTextContent('Beim Entfernen der Vorlage gehen die gespeicherten Testdaten verloren.');
        expect(onChange).not.toHaveBeenCalled();

        await user.click(screen.getByRole('button', {name: 'Abbrechen'}));
        expect(onChange).not.toHaveBeenCalled();
        await user.click(remove);
        await user.click(await screen.findByRole('button', {name: 'Vorlage entfernen'}));
        expect(onChange).toHaveBeenCalledExactlyOnceWith({assetKey: null, slots: {}});
    });

    it('keeps the active template when the replacement cannot be loaded', async () => {
        const download = mockTemplates({
            'template-a': '<p data-slot="betreff" data-slot-type="text"></p>',
            'template-b': '<p>Neue Vorlage</p>',
        });
        const onChange = vi.fn();
        const user = userEvent.setup();
        render(<HtmlTemplateInputComponent
            label="Vorlage"
            value={{assetKey: 'template-a', slots: {betreff: 'Text'}}}
            onChange={onChange}
        />);

        const select = screen.getByRole('button', {name: 'Vorlage B auswählen'});
        await waitFor(() => expect(select).toBeEnabled());
        download.mockRejectedValueOnce(new Error('Network'));
        await user.click(select);

        expect(await screen.findByRole('alert')).toHaveTextContent('Die HTML-Dokumentvorlage konnte nicht geladen werden.');
        expect(screen.getByRole('button', {name: 'Inhalte anpassen'})).toBeEnabled();
        expect(onChange).not.toHaveBeenCalled();
    });
});
