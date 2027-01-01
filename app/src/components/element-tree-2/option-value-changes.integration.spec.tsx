import {type PropsWithChildren, useState} from 'react';
import {act, fireEvent, render, screen, waitFor, within} from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import {MemoryRouter, Route, Routes} from 'react-router-dom';
import {beforeEach, expect, it, vi} from 'vitest';
import {ElementDisplayContext} from '../../data/element-type/element-child-options';
import {ElementType} from '../../data/element-type/element-type';
import {type AnyFormElement} from '../../models/elements/form/any-form-element';
import {createDerivedRuntimeElementData} from '../../models/element-data';
import {type GroupLayout} from '../../models/elements/form/layout/group-layout';
import {type Preset} from '../../models/entities/preset';
import {type PresetVersion} from '../../models/entities/preset-version';
import {ElementsApiService} from '../../modules/elements/elements-api-service';
import {FormStatus} from '../../modules/forms/enums/form-status';
import {PresetVersionApiService} from '../../modules/presets/preset-version-api-service';
import {PresetsApiService} from '../../modules/presets/presets-api-service';
import {SearchItemService} from '../../modules/search/search-item-service';
import {PresetEditPage} from '../../pages/staff-pages/preset-pages/preset-edit-page';
import {ConfirmProvider} from '../../providers/confirm-provider';
import {DragAndDropProvider} from '../../providers/drag-and-drop-provider';
import {generateElementWithDefaultValues} from '../../utils/generate-element-with-default-values';
import {UiDefinitionInputFieldComponent} from '../ui-definition-input-field/ui-definition-input-field-component';
import {type ElementPanelDraft} from './element-panel-draft';
import {ElementTree} from './element-tree';

vi.mock('../../hooks/use-api', () => ({useApi: () => ({get: vi.fn().mockResolvedValue([])})}));
vi.mock('../../hooks/use-app-dispatch', () => ({useAppDispatch: () => vi.fn()}));
vi.mock('../../hooks/use-app-selector', () => ({useAppSelector: () => false}));
vi.mock('allotment', () => {
    const Container = ({children}: PropsWithChildren) => <div>{children}</div>;
    return {Allotment: Object.assign(Container, {Pane: Container})};
});
vi.mock('../../modules/permissions/hooks/use-permissions', async (importOriginal) => ({
    ...await importOriginal<typeof import('../../modules/permissions/hooks/use-permissions')>(),
    useHasSystemPermission: () => true,
    useRequireSystemPermission: () => undefined,
}));
vi.mock('../../dialogs/preset-dialogs/versions-preset-dialog/versions-preset-dialog', () => ({VersionsPresetDialog: () => null}));
vi.mock('../../modules/process/pages/details/components/process-node-editor/process-node-editor-context', () => ({
    useOptionalProcessNodeEditorContext: () => null,
}));
vi.mock('../rich-text-input-component/rich-text-input-component', () => ({RichTextInputComponent: () => <div/>}));
vi.mock('../code-editor/monaco-editor', () => ({MonacoEditor: () => <div/>}));

beforeEach(() => {
    vi.spyOn(ElementsApiService.prototype, 'recalculateReferencedIds').mockImplementation(async (element) => element);
    vi.spyOn(ElementsApiService.prototype, 'validateConfiguration').mockResolvedValue({properties: {}, children: {}});
});

const breed = {
    ...generateElementWithDefaultValues(ElementType.Select),
    id: 'breed',
    label: 'Rasse',
    destinationKey: 'breed',
    options: [{label: 'Hund', value: 'hund'}, {label: 'Sonstiges', value: 'sonstiges'}],
} as AnyFormElement;
const details = {
    ...generateElementWithDefaultValues(ElementType.Text),
    id: 'details',
    label: 'Angabe',
    visibility: {
        type: 'NoCode',
        noCode: {
            type: 'NoCodeExpression',
            operatorIdentifier: 'equals',
            operands: [{type: 'NoCodeReference', elementId: 'breed'}, {type: 'NoCodeStaticValue', value: 'sonstiges'}],
        },
    },
} as AnyFormElement;
const hint = {...generateElementWithDefaultValues(ElementType.Text), id: 'hint', label: 'Hinweis'} as AnyFormElement;

/** The form editor keeps the open edit itself, other hosts leave it to the tree. The preset editor shows edits once they are saved. */
function renderTree({hostKeepsDraft = false, saving = false, parentModalZIndex = undefined as number | undefined} = {}) {
    const onChange = vi.fn<(tree: GroupLayout) => void>();
    let changeTree: (update: (tree: GroupLayout) => GroupLayout) => void = () => {};

    function Harness() {
        const [tree, setTree] = useState<GroupLayout>({
            ...generateElementWithDefaultValues(ElementType.GroupLayout),
            id: 'group',
            children: [breed, details, hint],
        });
        const [panelDraft, setPanelDraft] = useState<ElementPanelDraft | null>(null);
        changeTree = setTree;
        return <ElementTree
            value={tree}
            {...(hostKeepsDraft ? {panelDraft, onPanelDraftChange: setPanelDraft} : {})}
            onChange={(updated) => {
                onChange(updated);
                if (!saving) setTree(updated);
            }}
            editable
            parentModalZIndex={parentModalZIndex}
            displayContext={ElementDisplayContext.CustomerFacing}
            allowElementIdEditing={false}
        />;
    }

    render(<ConfirmProvider><DragAndDropProvider><MemoryRouter><Harness/></MemoryRouter></DragAndDropProvider></ConfirmProvider>);
    return {onChange, changeTree: (update: (tree: GroupLayout) => GroupLayout) => act(() => changeTree(update))};
}

function openTab(elementId: string, tab: string) {
    act(() => {
        window.history.replaceState({}, '', `/#${elementId}/${tab}`);
        window.dispatchEvent(new HashChangeEvent('hashchange'));
    });
}

async function applyOptions(text: string) {
    openTab('breed', 'properties');
    fireEvent.click(await screen.findByRole('button', {name: 'Optionen: Einträge als Text bearbeiten'}));
    const input = screen.getByRole('textbox', {name: /^Einträge/});
    fireEvent.change(input, {target: {value: text}});
    fireEvent.blur(input);
    fireEvent.click(screen.getByRole('button', {name: 'Übernehmen'}));
}

const appliedState = (tree: GroupLayout | undefined) => ({
    options: (tree?.children[0] as {options?: {value: string}[]}).options?.map(({value}) => value),
    rule: (tree?.children[1].visibility?.noCode as {operands: {value?: string}[]}).operands[1].value,
});

const findDialog = () => screen.findByRole('dialog', {name: 'No-Code-Ausdrücke anpassen?'});

async function copyVisibility() {
    openTab('details', 'visibility');
    fireEvent.click(await screen.findByRole('button', {name: 'Mehr'}));
    fireEvent.click(await screen.findByRole('menuitem', {name: 'Funktion kopieren'}));
}

const waitForClosedEditor = () => waitFor(() => expect(screen.queryByRole('tab', {hidden: true})).not.toBeInTheDocument(), {timeout: 5_000});

async function closeEditor() {
    fireEvent.click(screen.getByRole('button', {name: 'Abbrechen'}));
    await waitForClosedEditor();
}

/** Whether the function copied from "Angabe" can be pasted into "Hinweis". */
async function isCopyAvailable() {
    openTab('hint', 'visibility');
    await screen.findByRole('heading', {name: 'No-/Low-Code-Funktion'});
    const available = screen.queryByRole('button', {name: 'Kopierte Funktion aus „Angabe“ einfügen'}) != null;
    await closeEditor();
    return available;
}

it.each([
    ['the form editor', {hostKeepsDraft: true}],
    ['editors that keep changes locally', {}],
    ['editors that save every change immediately', {saving: true}],
])('applies a changed option value and the adapted No-Code as one change in %s', async (_, host) => {
    const {onChange} = renderTree(host);

    await applyOptions('Hund|hund\nSonstiges|sonstige');
    const dialog = await findDialog();
    expect(within(dialog).getAllByRole('listitem').map(({textContent}) => textContent)).toEqual([
        'Rasse: „sonstiges“ wird zu „sonstige“',
        'Angabe',
    ]);
    expect(onChange).not.toHaveBeenCalled();
    fireEvent.click(within(dialog).getByRole('button', {name: 'Ausdrücke anpassen'}));

    await waitFor(() => expect(onChange).toHaveBeenCalledTimes(1));
    expect(appliedState(onChange.mock.lastCall?.[0])).toEqual({options: ['hund', 'sonstige'], rule: 'sonstige'});
});

it.each([['the form editor', {hostKeepsDraft: true}], ['other editors', {}], ['editors that are still saving', {saving: true}]])('applies the edit once when it is confirmed twice with the keyboard in %s', async (_, host) => {
    const {onChange} = renderTree(host);

    await applyOptions('Hund|hund\nSonstiges|sonstige');
    const user = userEvent.setup();
    within(await findDialog()).getByRole('button', {name: 'Ausdrücke anpassen'}).focus();
    await user.keyboard('{Enter}{Enter}');
    await waitFor(() => expect(onChange).toHaveBeenCalled());
    // The drawer is still closing.
    screen.queryByRole('button', {name: 'Übernehmen', hidden: true})?.focus();
    await user.keyboard('{Enter}');
    await waitFor(() => expect(screen.queryByRole('button', {name: 'Übernehmen', hidden: true})).not.toBeInTheDocument());

    expect(onChange).toHaveBeenCalledTimes(1);
    expect(screen.queryByRole('dialog', {name: 'No-Code-Ausdrücke anpassen?'})).not.toBeInTheDocument();
});

it.each([['the form editor', {hostKeepsDraft: true}], ['other editors', {}]])('keeps changes the tree received while the question was open in %s', async (_, host) => {
    const {onChange, changeTree} = renderTree(host);

    await applyOptions('Hund|hund\nSonstiges|sonstige');
    const dialog = await findDialog();
    changeTree((tree) => ({...tree, children: tree.children.map((child) => child.id === 'details' ? {...child, label: 'Hinweis'} as AnyFormElement : child)}));
    fireEvent.click(within(dialog).getByRole('button', {name: 'Ausdrücke anpassen'}));

    await waitFor(() => expect(onChange).toHaveBeenCalledTimes(1));
    expect(onChange.mock.lastCall?.[0].children[1]).toMatchObject({label: 'Hinweis'});
    expect(appliedState(onChange.mock.lastCall?.[0])).toEqual({options: ['hund', 'sonstige'], rule: 'sonstige'});
});

it('asks above the open editor when the tree is part of a dialog', async () => {
    renderTree({parentModalZIndex: 1300});

    await applyOptions('Hund|hund\nSonstiges|sonstige');
    const zIndex = (element: Element | null) => Number(getComputedStyle(element!).zIndex);
    const editor = screen.getByRole('button', {name: 'Übernehmen', hidden: true}).closest('.MuiDrawer-root');

    expect(zIndex((await findDialog()).closest('.MuiDialog-root'))).toBeGreaterThan(zIndex(editor));
});

it('keeps the No-Code when the edit is applied without the adjustment', async () => {
    const {onChange} = renderTree();

    await applyOptions('Hund|hund\nSonstiges|sonstige');
    fireEvent.click(within(await findDialog()).getByRole('button', {name: 'Ohne Anpassung übernehmen'}));

    await waitFor(() => expect(onChange).toHaveBeenCalledTimes(1));
    expect(screen.queryByRole('dialog', {name: 'No-Code-Ausdrücke anpassen?'})).not.toBeInTheDocument();
    expect(appliedState(onChange.mock.lastCall?.[0])).toEqual({options: ['hund', 'sonstige'], rule: 'sonstiges'});
});

it.each([
    ['with the new value after adapting the No-Code in the form editor', 'Ausdrücke anpassen', 'sonstige', {hostKeepsDraft: true}],
    ['with the new value after adapting the No-Code in other editors', 'Ausdrücke anpassen', 'sonstige', {}],
    ['unchanged after applying the edit without the adjustment', 'Ohne Anpassung übernehmen', 'sonstiges', {}],
])('pastes a function that was copied before the value changed %s', async (_, answer, expected, host) => {
    const {onChange} = renderTree(host);
    await copyVisibility();
    await closeEditor();
    await applyOptions('Hund|hund\nSonstiges|sonstige');
    fireEvent.click(within(await findDialog()).getByRole('button', {name: answer}));
    await waitForClosedEditor();

    openTab('hint', 'visibility');
    fireEvent.click(await screen.findByRole('button', {name: 'Kopierte Funktion aus „Angabe“ einfügen', hidden: true}));
    fireEvent.click(screen.getByRole('button', {name: 'Übernehmen', hidden: true}));

    await waitFor(() => expect(onChange).toHaveBeenCalledTimes(2));
    expect(onChange.mock.lastCall?.[0].children[2].visibility?.noCode).toMatchObject({operands: [{elementId: 'breed'}, {value: expected}]});
}, 20_000);

it.each([
    ['the form editor', {hostKeepsDraft: true}],
    ['editors that keep changes locally', {}],
    ['editors that save every change immediately', {saving: true}],
])('returns to the edit without applying it when the question is closed in %s', async (_, host) => {
    const {onChange} = renderTree(host);
    const dismissals: ((dialog: HTMLElement) => void)[] = [
        (dialog) => fireEvent.click(within(dialog).getByRole('button', {name: 'Abbrechen'})),
        (dialog) => fireEvent.click(within(dialog).getByRole('button', {name: 'Schließen'})),
        (dialog) => fireEvent.keyDown(dialog, {key: 'Escape'}),
    ];

    await applyOptions('Hund|hund\nSonstiges|sonstige');
    for (const dismiss of dismissals) {
        dismiss(await findDialog());
        await waitFor(() => expect(screen.queryByRole('dialog', {name: 'No-Code-Ausdrücke anpassen?'})).not.toBeInTheDocument());
        expect(onChange).not.toHaveBeenCalled();
        // The edit is still open and can be applied again.
        fireEvent.click(await screen.findByRole('button', {name: 'Übernehmen'}));
    }
    fireEvent.click(within(await findDialog()).getByRole('button', {name: 'Ausdrücke anpassen'}));

    await waitFor(() => expect(onChange).toHaveBeenCalledTimes(1));
    expect(appliedState(onChange.mock.lastCall?.[0])).toEqual({options: ['hund', 'sonstige'], rule: 'sonstige'});
});

it('does not ask when no expression uses the changed value', async () => {
    const {onChange} = renderTree();

    await applyOptions('Hund|hunde\nSonstiges|sonstiges');

    await waitFor(() => expect(onChange).toHaveBeenCalledTimes(1));
    expect(screen.queryByText('No-Code-Ausdrücke anpassen?')).not.toBeInTheDocument();
});

it('no longer offers a copied function after undoing, redoing or discarding changes of a UI definition', async () => {
    render(<ConfirmProvider><DragAndDropProvider><MemoryRouter>
        <UiDefinitionInputFieldComponent
            label="Eingabemaske"
            value={{...generateElementWithDefaultValues(ElementType.GroupLayout), id: 'group', children: [breed, details, hint]} as GroupLayout}
            onChange={vi.fn()}
            displayContext={ElementDisplayContext.CustomerFacing}
        />
    </MemoryRouter></DragAndDropProvider></ConfirmProvider>);
    fireEvent.click(screen.getByRole('button', {name: 'Bearbeiten'}));

    await copyVisibility();
    await closeEditor();
    await applyOptions('Hund|hund\nSonstiges|sonstige');
    fireEvent.click(within(await findDialog()).getByRole('button', {name: 'Ausdrücke anpassen'}));
    await waitForClosedEditor();
    expect(await isCopyAvailable()).toBe(true);
    fireEvent.click(screen.getByRole('button', {name: 'Änderung rückgängig machen'}));
    expect(await isCopyAvailable()).toBe(false);

    await copyVisibility();
    await closeEditor();
    expect(await isCopyAvailable()).toBe(true);
    fireEvent.click(screen.getByRole('button', {name: 'Änderung wiederherstellen'}));
    expect(await isCopyAvailable()).toBe(false);

    await copyVisibility();
    await closeEditor();
    fireEvent.click(screen.getByRole('button', {name: 'Abbrechen'}));
    fireEvent.click(await screen.findByRole('button', {name: 'Änderungen verwerfen'}));
    // Reopens the dialog while it is still closing.
    fireEvent.click(screen.getByRole('button', {name: 'Bearbeiten', hidden: true}));
    expect(await isCopyAvailable()).toBe(false);
}, 30_000);

it('no longer offers a copied function if the preset editor could not save the changed option value', async () => {
    const rootElement = {...generateElementWithDefaultValues(ElementType.GroupLayout), id: 'group', children: [breed, details, hint]} as GroupLayout;
    vi.spyOn(PresetsApiService.prototype, 'retrieve').mockResolvedValue({key: 'pets', title: 'Haustiere', draftedVersion: 1} as Preset);
    vi.spyOn(PresetsApiService.prototype, 'determinePresetState').mockResolvedValue({elementData: createDerivedRuntimeElementData(), logItems: []});
    vi.spyOn(SearchItemService.prototype, 'recordRecentSearchItem').mockResolvedValue(undefined);
    vi.spyOn(PresetVersionApiService.prototype, 'retrieve').mockResolvedValue({presetKey: 'pets', version: 1, status: FormStatus.Drafted, rootElement} as PresetVersion);
    const update = vi.spyOn(PresetVersionApiService.prototype, 'update').mockRejectedValue({status: 500, message: 'Fehler'});
    vi.spyOn(console, 'error').mockImplementation(() => {});
    render(<ConfirmProvider><DragAndDropProvider><MemoryRouter initialEntries={['/presets/pets/1']}>
        <Routes><Route path="/presets/:key/:version" element={<PresetEditPage/>}/></Routes>
    </MemoryRouter></DragAndDropProvider></ConfirmProvider>);
    await screen.findByText('Struktur');

    await copyVisibility();
    await closeEditor();
    expect(await isCopyAvailable()).toBe(true);
    await applyOptions('Hund|hund\nSonstiges|sonstige');
    fireEvent.click(within(await findDialog()).getByRole('button', {name: 'Ausdrücke anpassen'}));
    await waitFor(() => expect(update).toHaveBeenCalledTimes(1));
    await waitForClosedEditor();
    expect(await isCopyAvailable()).toBe(false);
}, 20_000);
