import {afterEach, describe, expect, it, vi} from 'vitest';
import {copyToClipboardText} from './copy-to-clipboard';

describe('copyToClipboardText', () => {
    afterEach(() => {
        vi.unstubAllGlobals();
    });

    it.each([true, false, new Error('Copy failed')])('cleans up and restores focus when the fallback returns %s', async (result) => {
        const button = document.createElement('button');
        document.body.appendChild(button);
        button.focus();
        const execCommand = vi.fn(() => {
            if (result instanceof Error) throw result;
            return result;
        });
        const original = Object.getOwnPropertyDescriptor(document, 'execCommand');
        Object.defineProperty(document, 'execCommand', {value: execCommand, configurable: true});
        vi.stubGlobal('navigator', {});

        try {
            expect(await copyToClipboardText('Linie 1\nLinie 2')).toBe(result === true);
            expect(execCommand).toHaveBeenCalledExactlyOnceWith('copy');
            expect(document.querySelector('textarea')).toBeNull();
            expect(document.activeElement).toBe(button);
        } finally {
            button.remove();
            if (original == null) Reflect.deleteProperty(document, 'execCommand');
            else Object.defineProperty(document, 'execCommand', original);
        }
    });
});
