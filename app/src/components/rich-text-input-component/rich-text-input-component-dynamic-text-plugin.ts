import {
    addComposerChild$,
    addToMarkdownExtension$,
    realmPlugin,
} from '@mdxeditor/editor';
import type {Nodes, Text} from 'mdast';
import {
    defaultHandlers,
    type Info,
    type Options as ToMarkdownExtension,
    type State,
} from 'mdast-util-to-markdown';
import {DynamicTextLexicalPlugin} from '../dynamic-text/dynamic-text-lexical';
import {scanDynamicText, splitDynamicTextSegments} from '../dynamic-text/dynamic-text-syntax';

function collectRawTextNodes(node: Nodes, rawTextNodes: WeakSet<Text>, insideRawBlock = false): boolean {
    if ('children' in node) {
        for (const child of node.children) {
            insideRawBlock = collectRawTextNodes(child, rawTextNodes, insideRawBlock);
        }
    } else if (node.type === 'text' || node.type === 'inlineCode' || node.type === 'code' || node.type === 'html') {
        if (node.type === 'text' && insideRawBlock) {
            rawTextNodes.add(node);
        }
        insideRawBlock = scanDynamicText(node.value, insideRawBlock).insideRawBlock;
    }
    return insideRawBlock;
}

function serializeDynamicText(value: string, state: State, info: Info, insideRawBlock: boolean): string {
    const segments = splitDynamicTextSegments(value, insideRawBlock);
    if (segments.length === 0) {
        return '';
    }
    if (segments.length === 1 && segments[0].type === 'plain') {
        return state.safe(value, info);
    }

    const tracker = state.createTracker(info);
    const serializedSegments: string[] = [];
    let before = info.before;

    for (let index = 0; index < segments.length; index += 1) {
        const segment = segments[index];
        const after = index + 1 < segments.length
            ? segments[index + 1].value.charAt(0)
            : info.after;
        const serializedSegment = segment.type === 'token'
            ? segment.value
            : state.safe(segment.value, {
                ...tracker.current(),
                after,
                before,
            });

        serializedSegments.push(serializedSegment);
        tracker.move(serializedSegment);
        if (serializedSegment.length > 0) {
            before = serializedSegment.slice(-1);
        }
    }

    return serializedSegments.join('');
}

const rawTextNodesByExport = new WeakMap<State, WeakSet<Text>>();

const dynamicTextToMarkdownExtension: ToMarkdownExtension = {
    handlers: {
        root(node, parent, state, info) {
            // Text handlers may be called out of order for lookahead. Determine their context in document order first.
            const rawTextNodes = new WeakSet<Text>();
            collectRawTextNodes(node, rawTextNodes);
            rawTextNodesByExport.set(state, rawTextNodes);
            return defaultHandlers.root(node, parent, state, info);
        },
        text(node, _parent, state, info) {
            const insideRawBlock = rawTextNodesByExport.get(state)?.has(node) ?? false;
            return serializeDynamicText(node.value, state, info, insideRawBlock);
        },
    },
};

interface DynamicTextPluginParams {
    highlight?: boolean;
}

export const dynamicTextPlugin = realmPlugin<DynamicTextPluginParams>({
    init(realm, params) {
        realm.pub(addToMarkdownExtension$, dynamicTextToMarkdownExtension);
        if (params?.highlight) {
            realm.pub(addComposerChild$, DynamicTextLexicalPlugin);
        }
    },
});
