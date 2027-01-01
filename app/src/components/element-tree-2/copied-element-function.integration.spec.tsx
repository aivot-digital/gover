import {useState} from 'react';
import {act, fireEvent, render, screen, waitFor, within} from '@testing-library/react';
import {MemoryRouter} from 'react-router-dom';
import {beforeEach, expect, it, vi} from 'vitest';
import {ConditionSetOperator} from '../../data/condition-set-operator';
import {ElementDisplayContext} from '../../data/element-type/element-child-options';
import {ElementType} from '../../data/element-type/element-type';
import {type AnyFormElement} from '../../models/elements/form/any-form-element';
import {type TextFieldElement} from '../../models/elements/form/input/text-field-element';
import {type GroupLayout} from '../../models/elements/form/layout/group-layout';
import {type NoCodeOperand} from '../../models/functions/no-code-expression';
import {ElementsApiService} from '../../modules/elements/elements-api-service';
import {DragAndDropProvider} from '../../providers/drag-and-drop-provider';
import {flattenElements} from '../../utils/flatten-elements';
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

const isVisible = (elementId: string): NoCodeOperand => ({
    type: 'NoCodeExpression',
    operatorIdentifier: 'is-visible',
    operands: [{type: 'NoCodeStaticValue', value: elementId}],
});

function field(id: string, overrides: Partial<TextFieldElement> = {}): TextFieldElement {
    return {...generateElementWithDefaultValues(ElementType.Text), id, label: id, ...overrides};
}

function list(id: string, ...children: TextFieldElement[]): AnyFormElement {
    return {...generateElementWithDefaultValues(ElementType.ReplicatingContainer), id, label: id, children} as AnyFormElement;
}

const visibleIf = (...elementIds: string[]) => ({visibility: {type: 'NoCode', noCode: isEqual(...elementIds)} as TextFieldElement['visibility']});

function openTab(elementId: string, tab: string) {
    act(() => {
        window.history.replaceState({}, '', `/#${elementId}/${tab}`);
        window.dispatchEvent(new HashChangeEvent('hashchange'));
    });
}

/** The form editor keeps the open edit itself, other hosts leave it to the tree. */
function renderTree(children: AnyFormElement[], hostKeepsDraft = false) {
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
    return (id: string) => onChange.mock.lastCall && flattenElements(onChange.mock.lastCall[0]).find((child) => child.id === id) as TextFieldElement;
}

async function copyFunction(elementId: string, tab: string) {
    openTab(elementId, tab);
    fireEvent.click(await screen.findByRole('button', {name: 'Mehr'}));
    fireEvent.click(await screen.findByRole('menuitem', {name: 'Funktion kopieren'}));
}

/** Replaces the visibility rule of the target with the one of the source. The drawer of the source is still closing at first. */
async function replaceVisibility() {
    await copyFunction('source', 'visibility');
    openTab('target', 'visibility');
    fireEvent.click(await screen.findByRole('button', {name: 'Mehr', hidden: true}));
    fireEvent.click(await screen.findByRole('menuitem', {name: 'Kopierte Funktion einfügen'}));
    fireEvent.click(await screen.findByRole('button', {name: 'Ersetzen'}));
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

    expect(pasted('target')?.validation).toEqual({
        type: 'NoCode',
        requirements: 'Eigene Anforderung',
        noCodeList: [{message: 'Werte sind verschieden', noCode: isEqual('target', 'other')}],
    });
    expect(pasted('source')?.validation?.noCodeList?.[0].noCode).toEqual(isEqual('source', 'other'));
});

it('checks the visibility of the new element after pasting a function that checked its own element', async () => {
    const value = (elementId: string) => ({type: 'NoCode', noCode: isVisible(elementId)} as TextFieldElement['value']);
    const pasted = renderTree([field('source', {value: value('source')}), field('target')], true);

    await copyFunction('source', 'value');
    openTab('target', 'value');
    fireEvent.click(await screen.findByRole('button', {name: 'Kopierte Funktion aus „source“ einfügen', hidden: true}));
    await apply();

    expect(pasted('target')?.value?.noCode).toEqual(isVisible('target'));
    expect(pasted('source')?.value?.noCode).toEqual(isVisible('source'));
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

    expect(pasted('target')?.visibility).toEqual({type: 'Javascript', javascriptCode: {code}});
});

const unavailableError = /^Der No-Code-Ausdruck verwendet Formularelemente, die für dieses Element nicht verfügbar sind/;

it.each<[string, AnyFormElement[]]>([
    ['from the rows of a list to a field outside', [list('rows', field('flag'), field('source', visibleIf('flag', 'source'))), field('target')]],
    ['from outside into the rows of a list', [field('flag'), field('source', visibleIf('flag', 'source')), list('rows', field('target'))]],
    ['between the rows of two lists', [list('rows', field('flag'), field('source', visibleIf('flag', 'source'))), list('otherRows', field('target'))]],
    ['with an element that no longer exists', [field('source', visibleIf('flag', 'source')), field('target')]],
])('does not apply a No-Code function pasted %s until its references are available', async (_, children) => {
    const pasted = renderTree(children, true);

    await copyFunction('source', 'visibility');
    openTab('target', 'visibility');
    fireEvent.click(await screen.findByRole('button', {name: 'Kopierte Funktion aus „source“ einfügen', hidden: true}));
    fireEvent.click(await screen.findByRole('button', {name: 'Übernehmen', hidden: true}));

    expect(await screen.findByText(unavailableError)).toBeInTheDocument();
    expect(screen.getByText('Das ausgewählte Formularelement ist nicht verfügbar.')).toBeInTheDocument();
    expect(pasted('target')).toBeUndefined();
});

it('applies a No-Code function pasted within the rows of the same list', async () => {
    const pasted = renderTree([list('rows', field('flag'), field('source', visibleIf('flag', 'source')), field('target'))]);

    await copyFunction('source', 'visibility');
    openTab('target', 'visibility');
    fireEvent.click(await screen.findByRole('button', {name: 'Kopierte Funktion aus „source“ einfügen', hidden: true}));
    await apply();

    expect(pasted('target')?.visibility?.noCode).toEqual(isEqual('flag', 'target'));
});

it('still applies other edits of an element whose rule already used an unavailable element', async () => {
    const pasted = renderTree([field('target', visibleIf('deleted', 'target'))]);

    openTab('target', 'properties');
    fireEvent.change(await screen.findByRole('textbox', {name: /^Titel/}), {target: {value: 'Neuer Titel'}});
    await apply();

    expect(pasted('target')).toMatchObject({label: 'Neuer Titel', ...visibleIf('deleted', 'target')});
});

it.each([['form editor', true], ['element tree', false]])('checks a rule pasted over one that already used the same unavailable element when the %s keeps the edit', async (_, hostKeepsDraft) => {
    const pasted = renderTree([
        list('rows', field('flag'), field('source', visibleIf('flag', 'source'))),
        field('other'),
        field('target', visibleIf('flag', 'other')),
    ], hostKeepsDraft);

    await replaceVisibility();
    // Later edits of the element do not make the pasted references its own.
    openTab('target', 'properties');
    fireEvent.change(await screen.findByRole('textbox', {name: /^Titel/, hidden: true}), {target: {value: 'Neuer Titel'}});
    fireEvent.click(screen.getByRole('button', {name: 'Übernehmen', hidden: true}));

    expect(await screen.findByText(unavailableError)).toBeInTheDocument();
    expect(pasted('target')).toBeUndefined();
});

it('still applies other edits after pasting the rule the element already had', async () => {
    const pasted = renderTree([field('source', visibleIf('deleted')), field('target', visibleIf('deleted'))]);

    await replaceVisibility();
    openTab('target', 'properties');
    fireEvent.change(await screen.findByRole('textbox', {name: /^Titel/, hidden: true}), {target: {value: 'Neuer Titel'}});
    await apply();

    expect(pasted('target')).toMatchObject({label: 'Neuer Titel', ...visibleIf('deleted')});
});
