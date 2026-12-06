import {act, render, screen, waitFor, within} from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import {afterEach, describe, expect, it, vi} from 'vitest';
import {ContainerEditor} from './container-editor';
import {ElementTreeContextProvider} from '../components/element-tree-2/element-tree-context';
import {ElementDisplayContext} from '../data/element-type/element-child-options';
import {ElementType} from '../data/element-type/element-type';
import {type GroupLayout} from '../models/elements/form/layout/group-layout';
import {type MarketplaceDetailModule} from '../models/entities/marketplace-detail-module';
import {type MarketplaceLinkSource} from '../modules/elements/marketplace-modules-api-service';
import {BaseApiService} from '../services/base-api-service';
import {generateElementWithDefaultValues} from '../utils/generate-element-with-default-values';

const nodeSource: MarketplaceLinkSource = {nodeId: 31, fieldId: 'formLayout', updated: '2026-01-01'};
const presetSource: MarketplaceLinkSource = {presetKey: 'example-preset', version: 2, updated: '2026-01-01'};

afterEach(() => {
    vi.restoreAllMocks();
});

describe('ContainerEditor', () => {
    it('displays details and the installed version for a saved form group', async () => {
        const get = vi.spyOn(BaseApiService.prototype, 'get').mockResolvedValue(moduleDetails('stored-module'));
        render(editor(linkedGroup('stored-module'), nodeSource));

        expect(await screen.findByText('Title for stored-module')).toBeVisible();
        expect(screen.getByText('Verbaute Marktplatz-Version')).toBeVisible();
        expect(screen.getByText('1.0')).toBeVisible();
        expect(get).toHaveBeenCalledWith(
            '/api/process-nodes/31/marketplace-module/',
            expect.objectContaining({query: {fieldId: 'formLayout', elementId: 'linked-group', moduleId: 'stored-module'}}),
        );
    });

    it('uses the saved data model for read-only access to linked metadata', async () => {
        const get = vi.spyOn(BaseApiService.prototype, 'get').mockResolvedValue(moduleDetails('stored-module'));
        render(editor(linkedGroup('stored-module'), {schemaKey: 'example_schema', updated: '2026-01-01'}, vi.fn(), false));

        expect(await screen.findByText('Title for stored-module')).toBeVisible();
        expect(screen.queryByRole('button', {name: 'Verknüpfung auflösen'})).not.toBeInTheDocument();
        expect(get).toHaveBeenCalledWith(
            '/api/data-objects/example_schema/marketplace-module/',
            expect.objectContaining({query: {elementId: 'linked-group', moduleId: 'stored-module'}}),
        );
    });

    it('allows an existing link to be removed during an upstream failure and keeps its fields', async () => {
        const get = vi.spyOn(BaseApiService.prototype, 'get').mockRejectedValue(new Error('Upstream unavailable'));
        const onPatch = vi.fn();
        const user = userEvent.setup();
        const group = linkedGroup('stored-module');

        render(editor(group, presetSource, onPatch));
        await waitFor(() => expect(get).toHaveBeenCalledWith(
            '/api/presets/example-preset/versions/2/marketplace-module/',
            expect.objectContaining({query: {elementId: 'linked-group', moduleId: 'stored-module'}}),
        ));
        expect(screen.getByRole('checkbox', {name: 'Pflichtangabe'})).toBeEnabled();

        await user.click(screen.getByRole('button', {name: 'Verknüpfung auflösen'}));
        const dialog = await screen.findByRole('dialog', {name: 'Verknüpfung auflösen'});
        await user.click(within(dialog).getByRole('button', {name: 'Verknüpfung auflösen'}));
        expect(onPatch).toHaveBeenCalledExactlyOnceWith({marketplaceLink: null});
    });

    it('discards a stale metadata result when the selected link changes', async () => {
        let resolveOld!: (value: MarketplaceDetailModule) => void;
        const oldResult = new Promise<MarketplaceDetailModule>((resolve) => {
            resolveOld = resolve;
        });
        const get = vi.spyOn(BaseApiService.prototype, 'get')
            .mockReturnValueOnce(oldResult)
            .mockResolvedValueOnce(moduleDetails('other-module'));

        const {rerender} = render(editor(linkedGroup('stored-module'), nodeSource));
        rerender(editor(linkedGroup('other-module'), nodeSource));
        expect(await screen.findByText('Title for other-module')).toBeVisible();
        expect(get.mock.calls[0]?.[1]?.abort?.aborted).toBe(true);

        await act(async () => resolveOld(moduleDetails('stored-module')));

        expect(screen.queryByText('Title for stored-module')).not.toBeInTheDocument();
    });

    it('renders local groups without requesting metadata', () => {
        const get = vi.spyOn(BaseApiService.prototype, 'get');
        const group = linkedGroup('stored-module');
        render(editor({...group, marketplaceLink: null}, nodeSource));

        expect(screen.queryByRole('button', {name: 'Verknüpfung auflösen'})).not.toBeInTheDocument();
        expect(get).not.toHaveBeenCalled();
    });
});

function editor(
    element: GroupLayout,
    marketplaceLinkSource: MarketplaceLinkSource,
    onPatch = vi.fn(),
    editable = true,
) {
    return (
        <ElementTreeContextProvider value={{
            root: element,
            marketplaceLinkSource,
            editable,
            allElements: [],
            allowElementIdEditing: false,
            displayContext: ElementDisplayContext.CustomerFacing,
            scrollToElement: () => undefined,
            canDropElement: () => false,
            moveElement: () => undefined,
            expandCommand: {type: null, version: 0},
            initiallyExpandedSectionIds: new Set(),
        }}>
            <ContainerEditor
                element={element}
                onPatch={onPatch}
                editable={editable}
                hasSummaryLayoutParent={false}
                scope="application"
            />
        </ElementTreeContextProvider>
    );
}

function linkedGroup(moduleId: string): GroupLayout {
    return {
        ...generateElementWithDefaultValues(ElementType.GroupLayout),
        id: 'linked-group',
        children: [generateElementWithDefaultValues(ElementType.Text)],
        marketplaceLink: {marketplaceId: moduleId, marketplaceVersion: '1.0'},
    };
}

function moduleDetails(id: string): MarketplaceDetailModule {
    return {
        id,
        organization: 'example',
        organization_id: 'example-org',
        title: 'Title for ' + id,
        is_public: false,
        current_version: '2.0',
        versions: ['2.0'],
        description_short: null,
        description: null,
        datenfeld_id: null,
        recent_changes: null,
    };
}
