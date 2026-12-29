import {useState} from 'react';
import {act, fireEvent, render, screen, waitFor, within} from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import {MemoryRouter} from 'react-router-dom';
import {beforeEach, expect, it, vi} from 'vitest';
import {ElementDisplayContext} from '../../data/element-type/element-child-options';
import {ElementType} from '../../data/element-type/element-type';
import {type AnyFormElement} from '../../models/elements/form/any-form-element';
import {type GroupLayout} from '../../models/elements/form/layout/group-layout';
import {ElementsApiService} from '../../modules/elements/elements-api-service';
import {ConfirmProvider} from '../../providers/confirm-provider';
import {DragAndDropProvider} from '../../providers/drag-and-drop-provider';
import {generateElementWithDefaultValues} from '../../utils/generate-element-with-default-values';
import {type ElementPanelDraft} from './element-panel-draft';
import {ElementTree} from './element-tree';

vi.mock('../../hooks/use-api', () => ({useApi: () => ({get: vi.fn().mockResolvedValue([])})}));
vi.mock('../../hooks/use-app-dispatch', () => ({useAppDispatch: () => vi.fn()}));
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

/** The form editor keeps the open edit itself, other hosts leave it to the tree. The preset editor shows edits once they are saved. */
function renderTree({hostKeepsDraft = false, saving = false, parentModalZIndex = undefined as number | undefined} = {}) {
    const onChange = vi.fn<(tree: GroupLayout) => void>();
    let changeTree: (update: (tree: GroupLayout) => GroupLayout) => void = () => {};

    function Harness() {
        const [tree, setTree] = useState<GroupLayout>({
            ...generateElementWithDefaultValues(ElementType.GroupLayout),
            id: 'group',
            children: [breed, details],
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

async function applyOptions(text: string) {
    act(() => {
        window.history.replaceState({}, '', '/#breed/properties');
        window.dispatchEvent(new HashChangeEvent('hashchange'));
    });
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
