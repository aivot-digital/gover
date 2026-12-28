import {useState} from 'react';
import {act, fireEvent, render, screen, waitFor, within} from '@testing-library/react';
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
    options: [{label: 'Hund', value: 'hund'}, {label: 'Vogel', value: 'vogel'}, {label: 'Sonstiges', value: 'sonstiges'}],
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

const size = {
    ...generateElementWithDefaultValues(ElementType.Select),
    id: 'size',
    label: 'Größe',
    dependsOnSelectFieldId: 'breed',
    options: [{label: 'Klein', value: 'klein', group: 'hund'}, {label: 'Unbekannt', value: 'unbekannt', group: 'sonstiges'}],
} as AnyFormElement;

/** The form editor keeps the open edit itself, other hosts leave it to the tree. A saving host shows edits later. */
function renderTree({hostKeepsDraft = false, saving = false} = {}) {
    const onChange = vi.fn<(tree: GroupLayout) => void>();

    function Harness() {
        const [tree, setTree] = useState<GroupLayout>({
            ...generateElementWithDefaultValues(ElementType.GroupLayout),
            id: 'group',
            children: [breed, details, size],
        });
        const [panelDraft, setPanelDraft] = useState<ElementPanelDraft | null>(null);
        return <ElementTree
            value={tree}
            {...(hostKeepsDraft ? {panelDraft, onPanelDraftChange: setPanelDraft} : {})}
            onChange={(updated) => {
                onChange(updated);
                if (!saving) setTree(updated);
            }}
            editable
            displayContext={ElementDisplayContext.CustomerFacing}
            allowElementIdEditing={false}
        />;
    }

    render(<ConfirmProvider><DragAndDropProvider><MemoryRouter><Harness/></MemoryRouter></DragAndDropProvider></ConfirmProvider>);
    return onChange;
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
    groups: (tree?.children[2] as {options?: {group: string}[]}).options?.map(({group}) => group),
});

it.each([
    ['in the form editor', {hostKeepsDraft: true}],
    ['in other editors', {}],
    ['while the host is still saving the edit', {saving: true}],
])('adapts No-Code and group values of other elements to a changed option value %s', async (_, host) => {
    const onChange = renderTree(host);

    await applyOptions('Hund|hund\nVogel|vogel\nSonstiges|sonstige');
    const dialog = await screen.findByRole('dialog', {name: 'Verwendungen der Optionswerte anpassen?'});
    expect(within(dialog).getAllByRole('listitem').map(({textContent}) => textContent)).toEqual([
        'Rasse: „sonstiges“ wird zu „sonstige“',
        'Angabe (No-Code-Ausdrücke)',
        'Größe (Gruppenwerte)',
    ]);
    fireEvent.click(within(dialog).getByRole('button', {name: 'Verwendungen anpassen'}));

    await waitFor(() => expect(appliedState(onChange.mock.lastCall?.[0])).toEqual({
        options: ['hund', 'vogel', 'sonstige'],
        rule: 'sonstige',
        groups: ['hund', 'sonstige'],
    }));
});

it('keeps No-Code and group values when the adjustment is declined', async () => {
    const onChange = renderTree();

    await applyOptions('Hund|hund\nVogel|vogel\nSonstiges|sonstige');
    fireEvent.click(await screen.findByRole('button', {name: 'Nicht anpassen'}));

    await waitFor(() => expect(screen.queryByRole('dialog', {name: 'Verwendungen der Optionswerte anpassen?'})).not.toBeInTheDocument());
    expect(onChange).toHaveBeenCalledTimes(1);
    expect(appliedState(onChange.mock.lastCall?.[0])).toEqual({
        options: ['hund', 'vogel', 'sonstige'],
        rule: 'sonstiges',
        groups: ['hund', 'sonstiges'],
    });
});

it('does not ask when no element uses the changed value', async () => {
    const onChange = renderTree();

    await applyOptions('Hund|hund\nVogel|voegel\nSonstiges|sonstiges');

    await waitFor(() => expect(onChange).toHaveBeenCalledTimes(1));
    expect(screen.queryByText('Verwendungen der Optionswerte anpassen?')).not.toBeInTheDocument();
});
