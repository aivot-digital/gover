import {fireEvent, render, screen, waitFor, within} from '@testing-library/react';
import {useState} from 'react';
import {beforeEach, describe, expect, it, vi} from 'vitest';

const mocks = vi.hoisted(() => ({
    addExtraLib: vi.fn(),
    disposedPaths: [] as string[],
    // The declarations that Monaco currently knows, by path.
    libs: new Map<string, string>(),
    getTypes: vi.fn(),
    editor: {
        getValue: vi.fn(() => ''),
        setValue: vi.fn(),
        onDidBlurEditorText: vi.fn(() => ({dispose: vi.fn()})),
        onDidFocusEditorText: vi.fn((_listener: () => void) => ({dispose: vi.fn()})),
    },
}));

vi.mock('./monaco-editor', async () => {
    const {useEffect} = await import('react');
    const monaco = {
        languages: {},
        typescript: {
            javascriptDefaults: {
                addExtraLib: mocks.addExtraLib,
            },
        },
    };

    return {
        // Like @monaco-editor/react, report the mount once and with the same Monaco instance.
        MonacoEditor: (props: { onMount?: (editor: typeof mocks.editor, monaco: unknown) => void }) => {
            useEffect(() => {
                props.onMount?.(mocks.editor, monaco);
            }, []);

            return <div data-testid="monaco-editor"/>;
        },
    };
});

vi.mock('../../modules/javascript/javascript-api-service', () => ({
    JavascriptApiService: class {
        getTypes() {
            return mocks.getTypes();
        }
    },
}));

let CodeEditor: typeof import('./code-editor').CodeEditor;

describe('CodeEditor', () => {
    beforeEach(async () => {
        vi.clearAllMocks();
        mocks.disposedPaths = [];
        mocks.libs.clear();
        mocks.addExtraLib.mockImplementation((content: string, path: string) => {
            mocks.libs.set(path, content);
            return {
                dispose: () => {
                    mocks.disposedPaths.push(path);
                    mocks.libs.delete(path);
                },
            };
        });
        mocks.getTypes.mockResolvedValue('declare const $: Record<string, unknown>;');
        // The editor caches the function provider declarations for the session.
        vi.resetModules();
        ({CodeEditor} = await import('./code-editor'));
    });

    it('places actions in the provided header without leaving an empty toolbar above the editor', async () => {
        const onLookup = vi.fn();

        function Harness() {
            const [toolbar, setToolbar] = useState<HTMLDivElement | null>(null);
            return <>
                <div ref={setToolbar}
                     role="group"
                     aria-label="Funktionsaktionen"/>
                <CodeEditor value=""
                            onChange={vi.fn()}
                            toolbarContainer={toolbar}
                            actions={[{
                                label: 'Element-ID nachschlagen',
                                onClick: onLookup,
                            }]}/>
            </>;
        }

        render(<Harness/>);
        const action = within(screen.getByRole('group', {name: 'Funktionsaktionen'})).getByRole('button', {name: 'Element-ID nachschlagen'});
        expect(screen.getAllByRole('button', {name: 'Element-ID nachschlagen'})).toHaveLength(1);
        expect(screen.getByRole('group', {name: 'Code-Editor'}).previousElementSibling).toBeNull();
        fireEvent.click(action);
        expect(onLookup).toHaveBeenCalledOnce();
        await waitFor(() => expect(mocks.getTypes).toHaveBeenCalled());
    });

    it('registers JavaScript type hints through the Monaco top-level TypeScript API', async () => {
        render(
            <CodeEditor
                value=""
                onChange={vi.fn()}
                actions={[]}
                typeHints={[{
                    name: 'element',
                    content: 'declare const element: unknown;',
                }]}
            />,
        );

        expect(screen.getByTestId('monaco-editor')).toBeInTheDocument();
        expect(mocks.addExtraLib).toHaveBeenCalledWith(
            'declare const element: unknown;',
            expect.stringMatching(/^@types\/[A-Za-z0-9_-]+\/element\.d\.ts$/),
        );
        await waitFor(() => expect(mocks.addExtraLib).toHaveBeenCalledWith(
            'declare const $: Record<string, unknown>;',
            '@types/global.d.ts',
        ));
    });

    it('removes its own declarations on unmount so they do not reach other editors', () => {
        const {unmount} = render(<CodeEditor value=""
                                             onChange={vi.fn()}
                                             actions={[]}
                                             typeHints={[{name: 'Context', content: 'declare var ctx: unknown;'}]}/>);
        const path = mocks.addExtraLib.mock.calls.find(([content]) => content === 'declare var ctx: unknown;')?.[1];

        unmount();

        expect(mocks.disposedPaths).toEqual([path]);
    });

    it('registers its declarations again only when their content changes', () => {
        const editor = (content: string) => <CodeEditor value=""
                                                        onChange={vi.fn()}
                                                        actions={[]}
                                                        typeHints={[{name: 'Context', content}]}/>;
        const contextCalls = () => mocks.addExtraLib.mock.calls.filter(([, path]) => path !== '@types/global.d.ts');
        const {rerender} = render(editor('declare var ctx: unknown;'));

        rerender(editor('declare var ctx: unknown;'));
        expect(contextCalls()).toHaveLength(1);

        rerender(editor('declare var ctx: string;'));
        expect(contextCalls().map(([content]) => content)).toEqual(['declare var ctx: unknown;', 'declare var ctx: string;']);
        expect(mocks.disposedPaths).toHaveLength(1);
    });

    it('keeps the script context of each editor out of the other editors', () => {
        const contextLibs = () => [...mocks.libs].filter(([path]) => path !== '@types/global.d.ts').map(([, content]) => content);
        const editor = (content: string) => <CodeEditor value=""
                                                        onChange={vi.fn()}
                                                        actions={[]}
                                                        typeHints={[{name: 'ProcessData', content}]}/>;
        const {rerender} = render(<>
            {editor('declare var $: {antrag: string};')}
            {editor('declare var $: {bescheid: string};')}
        </>);
        // The mock reports the mounts in render order, and with them the focus listeners of the two editors.
        const [focusFirst, focusSecond] = mocks.editor.onDidFocusEditorText.mock.calls.map(([listener]) => listener);

        expect(contextLibs()).toEqual(['declare var $: {bescheid: string};']);

        focusFirst();
        expect(contextLibs()).toEqual(['declare var $: {antrag: string};']);

        // A change in an editor that is not active waits until it gains focus.
        rerender(<>
            {editor('declare var $: {antrag: string};')}
            {editor('declare var $: {bescheid: number};')}
        </>);
        expect(contextLibs()).toEqual(['declare var $: {antrag: string};']);

        focusSecond();
        expect(contextLibs()).toEqual(['declare var $: {bescheid: number};']);
    });

    it('loads the function provider declarations once for all editors', async () => {
        render(<>
            <CodeEditor value="" onChange={vi.fn()} actions={[]}/>
            <CodeEditor value="" onChange={vi.fn()} actions={[]}/>
        </>);

        await waitFor(() => expect(mocks.addExtraLib).toHaveBeenCalledWith(expect.any(String), '@types/global.d.ts'));
        expect(mocks.getTypes).toHaveBeenCalledOnce();
    });

    it('keeps the editor available when global type hints cannot be loaded', async () => {
        mocks.getTypes.mockRejectedValue(new Error('unavailable'));

        render(
            <CodeEditor
                value=""
                onChange={vi.fn()}
                actions={[]}
            />,
        );

        await waitFor(() => expect(mocks.getTypes).toHaveBeenCalled());
        expect(screen.getByTestId('monaco-editor')).toBeInTheDocument();
    });
});
