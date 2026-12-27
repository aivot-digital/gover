import {useState} from 'react';
import {act, fireEvent, render, screen, waitFor, within} from '@testing-library/react';
import {MemoryRouter} from 'react-router-dom';
import {beforeEach, expect, it, vi} from 'vitest';
import {ConditionSetOperator} from '../../data/condition-set-operator';
import {ElementDisplayContext} from '../../data/element-type/element-child-options';
import {ElementType} from '../../data/element-type/element-type';
import {type TextFieldElement} from '../../models/elements/form/input/text-field-element';
import {type GroupLayout} from '../../models/elements/form/layout/group-layout';
import {type NoCodeOperand} from '../../models/functions/no-code-expression';
import {ElementsApiService} from '../../modules/elements/elements-api-service';
import {DragAndDropProvider} from '../../providers/drag-and-drop-provider';
import {generateElementWithDefaultValues} from '../../utils/generate-element-with-default-values';
import {type ElementPanelDraft} from './element-panel-draft';
import {ElementTree} from './element-tree';

const api = vi.hoisted(() => ({get: vi.fn()}));
vi.mock('../../hooks/use-api', () => ({useApi: () => api}));
vi.mock('../../hooks/use-app-dispatch', () => ({useAppDispatch: () => vi.fn()}));
vi.mock('../../providers/confirm-provider', () => ({useConfirm: () => vi.fn()}));
vi.mock('../../modules/process/pages/details/components/process-node-editor/process-node-editor-context', () => ({
    useOptionalProcessNodeEditorContext: () => null,
}));
vi.mock('../../editors', () => ({editors: {}}));
vi.mock('../rich-text-input-component/rich-text-input-component', () => ({RichTextInputComponent: () => <div/>}));
vi.mock('../code-editor/monaco-editor', () => ({MonacoEditor: () => <div/>}));
vi.mock('../../modules/javascript/javascript-api-service', () => ({
    JavascriptApiService: class {
        getTypes() {
            return Promise.resolve('');
        }
    },
}));

beforeEach(() => {
    api.get.mockReset().mockResolvedValue([]);
    vi.spyOn(ElementsApiService.prototype, 'recalculateReferencedIds').mockImplementation(async (element) => element);
    vi.spyOn(ElementsApiService.prototype, 'validateConfiguration').mockResolvedValue({properties: {}, children: {}});
});

const isEqual = (...elementIds: string[]): NoCodeOperand => ({
    type: 'NoCodeExpression',
    operatorIdentifier: 'equals',
    operands: elementIds.map((elementId) => ({type: 'NoCodeReference', elementId})),
});

function field(id: string, overrides: Partial<TextFieldElement> = {}): TextFieldElement {
    return {...generateElementWithDefaultValues(ElementType.Text), id, label: id, ...overrides};
}

function openTab(elementId: string, tab: string) {
    act(() => {
        window.history.replaceState({}, '', `/#${elementId}/${tab}`);
        window.dispatchEvent(new HashChangeEvent('hashchange'));
    });
}

/** The form editor keeps the open edit itself, other hosts leave it to the tree. */
function renderTree(children: TextFieldElement[], hostKeepsDraft = false) {
    const onChange = vi.fn<(tree: GroupLayout) => void>();

    function Harness() {
        const [tree, setTree] = useState<GroupLayout>({
            ...generateElementWithDefaultValues(ElementType.GroupLayout),
            id: 'group',
            children,
        });
        const [panelDraft, setPanelDraft] = useState<ElementPanelDraft | null>(null);
        return <ElementTree
            value={tree}
            {...(hostKeepsDraft ? {panelDraft, onPanelDraftChange: setPanelDraft} : {})}
            onChange={(updated) => {
                onChange(updated);
                setTree(updated);
            }}
            editable
            displayContext={ElementDisplayContext.CustomerFacing}
            allowElementIdEditing={false}
        />;
    }

    render(<DragAndDropProvider><MemoryRouter><Harness/></MemoryRouter></DragAndDropProvider>);
    return (id: string) => onChange.mock.lastCall?.[0].children.find((child) => child.id === id) as TextFieldElement;
}

async function copyFunction(elementId: string, tab: string) {
    openTab(elementId, tab);
    fireEvent.click(await screen.findByRole('button', {name: 'Mehr'}));
    fireEvent.click(await screen.findByRole('menuitem', {name: 'Funktion kopieren'}));
}

async function apply() {
    // The drawer of the previous element is still closing.
    fireEvent.click(await screen.findByRole('button', {name: 'Übernehmen', hidden: true}));
    await waitFor(() => expect(screen.queryByRole('button', {name: 'Übernehmen', hidden: true})).not.toBeInTheDocument());
}

it('pastes a No-Code function with its self-references into the new element and keeps the requirements there', async () => {
    const pasted = renderTree([
        field('other'),
        field('source', {
            validation: {
                type: 'NoCode',
                requirements: 'Anforderung der Quelle',
                noCodeList: [{message: 'Werte sind verschieden', noCode: isEqual('source', 'other')}],
            } as TextFieldElement['validation'],
        }),
        field('target', {validation: {requirements: 'Eigene Anforderung'} as TextFieldElement['validation']}),
    ], true);

    await copyFunction('source', 'validation');
    openTab('target', 'validation');
    fireEvent.click(await screen.findByRole('button', {name: 'Kopierte Funktion aus „source“ einfügen', hidden: true}));
    await apply();

    expect(pasted('target').validation).toEqual({
        type: 'NoCode',
        requirements: 'Eigene Anforderung',
        noCodeList: [{message: 'Werte sind verschieden', noCode: isEqual('target', 'other')}],
    });
    expect(pasted('source').validation?.noCodeList?.[0].noCode).toEqual(isEqual('source', 'other'));
});

it('replaces a legacy rule with a copied Low-Code function, which only fits the same tab', async () => {
    const code = 'ctx.effectiveValues.other === "ja"';
    const pasted = renderTree([
        field('source', {
            visibility: {type: 'Javascript', javascriptCode: {code}} as TextFieldElement['visibility'],
        }),
        field('target', {
            visibility: {
                type: 'ConditionSet',
                conditionSet: {operator: ConditionSetOperator.All, conditions: [], conditionsSets: []},
            } as unknown as TextFieldElement['visibility'],
        }),
    ]);

    await copyFunction('source', 'visibility');
    openTab('target', 'value');
    await screen.findByRole('heading', {name: 'No-/Low-Code-Funktion', hidden: true});
    expect(screen.queryByRole('button', {name: /^Kopierte Funktion/, hidden: true})).not.toBeInTheDocument();

    openTab('target', 'visibility');
    await screen.findByText('No-Code-Regel umstellen');
    fireEvent.click(screen.getByRole('button', {name: 'Mehr', hidden: true}));
    const menu = await screen.findByRole('menu');
    expect(within(menu).queryByRole('menuitem', {name: 'Funktion kopieren'})).not.toBeInTheDocument();
    fireEvent.click(within(menu).getByRole('menuitem', {name: 'Kopierte Funktion einfügen'}));
    fireEvent.click(await screen.findByRole('button', {name: 'Ersetzen'}));
    await apply();

    expect(pasted('target').visibility).toEqual({type: 'Javascript', javascriptCode: {code}});
});
