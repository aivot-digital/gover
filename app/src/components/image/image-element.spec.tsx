import {fireEvent, render, screen} from '@testing-library/react';
import {afterEach, beforeEach, describe, expect, it, vi} from 'vitest';
import {ElementType} from '../../data/element-type/element-type';
import {createDerivedRuntimeElementData} from '../../models/element-data';
import {AssetVisibility} from '../../modules/assets/models/asset-visibility';
import {AssetsApiService} from '../../modules/assets/assets-api-service';
import {generateElementWithDefaultValues} from '../../utils/generate-element-with-default-values';
import {ViewDispatcherContextProvider, ViewDispatcherMode} from '../view-dispatcher/view-dispatcher.context';
import {ImageEditor} from './image-editor';
import {ImageView} from './image-view';

const {assetKey, dispatch, dialog, canReadAssets} = vi.hoisted(() => ({
    assetKey: '07fa75a1-e1ef-4f94-9f75-7681b899866c',
    dispatch: vi.fn(),
    dialog: vi.fn(),
    canReadAssets: vi.fn(),
}));
const assetPath = `/api/public/assets/${assetKey}/`;
const assetUrl = `http://localhost${assetPath}`;

vi.mock('../../hooks/use-app-dispatch', () => ({
    useAppDispatch: () => dispatch,
}));

vi.mock('../../modules/permissions/hooks/use-permissions', () => ({
    useHasSystemPermission: () => canReadAssets(),
}));

vi.mock('../../dialogs/select-asset-dialog/select-asset-dialog', () => ({
    SelectAssetDialog: (props: {show: boolean; onSelect: (key: string) => void}) => {
        dialog(props);
        return props.show && <button onClick={() => props.onSelect(assetKey)}>Testbild übernehmen</button>;
    },
}));

describe('ImageEditor', () => {
    beforeEach(() => {
        canReadAssets.mockReturnValue(true);
        dispatch.mockClear();
    });

    afterEach(() => {
        vi.restoreAllMocks();
    });

    it('replaces a stored remote image through the public image picker', () => {
        const element = {
            ...generateElementWithDefaultValues(ElementType.Image),
            src: 'https://media.example/image.png',
        };
        const onPatch = vi.fn();
        render(<ImageEditor element={element} onPatch={onPatch} editable
            hasSummaryLayoutParent={false} scope="application"/>);

        const picker = screen.getByRole('button', {name: /^Bilddatei.*Kein Bild ausgewählt/});
        expect(picker).toHaveAccessibleDescription(/Wählen Sie eine öffentliche Bilddatei/);
        expect(screen.queryByRole('textbox', {name: /URL/})).not.toBeInTheDocument();
        expect(onPatch).not.toHaveBeenCalled();

        fireEvent.click(picker);
        expect(dialog).toHaveBeenLastCalledWith(expect.objectContaining({
            mimetype: 'image',
            visibility: AssetVisibility.Public,
        }));
        fireEvent.click(screen.getByRole('button', {name: 'Testbild übernehmen'}));
        expect(onPatch).toHaveBeenCalledWith({src: assetPath});
    });

    it.each([true, false])('keeps the public preview without metadata access (editable=%s)', editable => {
        canReadAssets.mockReturnValue(false);
        const retrieveByKey = vi.spyOn(AssetsApiService.prototype, 'retrieveByKey');
        const element = {...generateElementWithDefaultValues(ElementType.Image), src: assetPath};
        render(<ImageEditor element={element} onPatch={vi.fn()} editable={editable}
            hasSummaryLayoutParent={false} scope="application"/>);

        const picker = screen.getByRole('button', {name: /^Bilddatei.*Bild ausgewählt/});
        expect(picker).toBeDisabled();
        if (editable) {
            expect(picker).toHaveAccessibleDescription(/Berechtigung „Dateien und Medien anzeigen“/);
        }
        expect(screen.getByAltText('')).toHaveAttribute('src', assetUrl);
        expect(retrieveByKey).not.toHaveBeenCalled();
        expect(dispatch).not.toHaveBeenCalled();
    });

    it('keeps the preview when a metadata request is denied', async () => {
        vi.spyOn(AssetsApiService.prototype, 'retrieveByKey').mockRejectedValue({
            status: 403,
            message: 'Forbidden',
            displayableToUser: false,
        });
        const element = {...generateElementWithDefaultValues(ElementType.Image), src: assetPath};
        render(<ImageEditor element={element} onPatch={vi.fn()} editable
            hasSummaryLayoutParent={false} scope="application"/>);

        expect(await screen.findByText('Metadaten nicht verfügbar')).toBeInTheDocument();
        expect(screen.getByAltText('')).toHaveAttribute('src', assetUrl);
        expect(dispatch).not.toHaveBeenCalled();
    });
});

function renderImage(src: string | null | undefined, mode = ViewDispatcherMode.Viewer) {
    const element = {...generateElementWithDefaultValues(ElementType.Image), src, alt: 'Testbild', caption: 'Bildbeschreibung'};
    const derivedData = createDerivedRuntimeElementData();
    return render(
        <ViewDispatcherContextProvider value={{
            mode,
            rootElement: element,
            allElements: [element],
            rootAuthoredElementValues: {},
            rootDerivedData: derivedData,
        }}>
            <ImageView element={element} setValue={vi.fn()} onBlur={vi.fn()}
                isBusy={false} isDeriving={false} authoredElementValues={{}} onAuthoredElementValuesChange={vi.fn()}
                derivedData={derivedData} onDerive={vi.fn()} onEvent={vi.fn()}
                onResetErrors={vi.fn()} suppressErrors={false} derivationTriggerIdQueue={[]}/>
        </ViewDispatcherContextProvider>,
    );
}

describe('ImageView', () => {
    afterEach(() => {
        vi.unstubAllEnvs();
    });

    it.each([assetPath, assetUrl])('renders the selected asset from %s', src => {
        renderImage(src);
        expect(screen.getByRole('img', {name: 'Testbild'})).toHaveAttribute('src', assetUrl);
        expect(screen.getByText('Bildbeschreibung')).toBeInTheDocument();
    });

    it.each([
        ['Test bild.png', 'Test%20bild.png'],
        ['Logo%20{neu}\u00a0<1>.png', 'Logo%20%7Bneu%7D%C2%A0%3C1%3E.png'],
    ])('keeps a legacy link copied from an asset’s details (%s)', (filename, encodedFilename) => {
        renderImage('/api/public/assets/1/files/' + filename);
        expect(screen.getByRole('img', {name: 'Testbild'})).toHaveAttribute(
            'src', 'http://localhost/api/public/assets/1/files/' + encodedFilename,
        );
    });

    it.each(['https://media.example/image.png', `https://media.example${assetPath}`, undefined])(
        'omits an image with an unsupported or missing source (%s)', src => {
            renderImage(src);
            expect(screen.queryByRole('img')).not.toBeInTheDocument();
        },
    );

    it.each([
        {baseUrl: '/', src: undefined, expectedPrefix: '/'},
        {baseUrl: '/staff', src: undefined, expectedPrefix: '/staff/'},
        {baseUrl: '/staff/', src: 'https://media.example/image.png', expectedPrefix: '/staff/'},
    ])(
        'shows the bundled example in the editor with the base URL $baseUrl', ({baseUrl, src, expectedPrefix}) => {
            vi.stubEnv('BASE_URL', baseUrl);
            renderImage(src, ViewDispatcherMode.Editor);
            const image = screen.getByAltText('');
            expect(image).toHaveAttribute('src', `${expectedPrefix}assets/images/prosuna-beispiel-grafik.jpg`);
            expect(screen.getByText('Beispielgrafik')).toBeInTheDocument();
            expect(screen.queryByText('Bildbeschreibung')).not.toBeInTheDocument();
        },
    );

    it('replaces the example with the configured image in the editor', () => {
        renderImage(assetPath, ViewDispatcherMode.Editor);
        expect(screen.getByRole('img', {name: 'Testbild'})).toHaveAttribute('src', assetUrl);
        expect(screen.queryByText('Beispielgrafik')).not.toBeInTheDocument();
    });

    it('keeps the inline PNG used by the payment preset', () => {
        const qrCode = 'data:image/png;base64,iVBORw0KGgo=';
        renderImage(qrCode);
        expect(screen.getByRole('img', {name: 'Testbild'})).toHaveAttribute('src', qrCode);
    });
});
