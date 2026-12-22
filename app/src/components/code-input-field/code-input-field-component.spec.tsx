import {fireEvent, render, screen} from '@testing-library/react';
import {describe, expect, it, vi} from 'vitest';
import {CodeInputFieldComponent} from './code-input-field-component';

vi.mock('../code-editor/code-editor', () => ({
    CodeEditor: (props: {
        id?: string;
        ariaLabel?: string;
        ariaLabelledBy?: string;
        ariaDescribedBy?: string;
        value?: string | null;
        disabled?: boolean;
        readOnly?: boolean;
        busy?: boolean;
        height?: string;
        onChange: (value: string) => void;
        onBlur?: (value: string) => void;
    }) => (
        <textarea
            id={props.id}
            aria-label={props.ariaLabelledBy == null ? props.ariaLabel : undefined}
            aria-labelledby={props.ariaLabelledBy}
            aria-describedby={props.ariaDescribedBy}
            value={props.value ?? ''}
            data-disabled={props.disabled || undefined}
            data-read-only={props.readOnly || undefined}
            data-busy={props.busy || undefined}
            data-height={props.height}
            readOnly={props.readOnly}
            onChange={(event) => props.onChange(event.currentTarget.value)}
            onBlur={(event) => props.onBlur?.(event.currentTarget.value)}
        />
    ),
}));

describe('CodeInputFieldComponent', () => {
    it.each([
        [false, null],
        [true, '  \n'],
    ] as const)('uses the whitespace policy %s for editing and saving', (preserveWhitespace, expected) => {
        const onChange = vi.fn();
        const onBlur = vi.fn();
        render(<CodeInputFieldComponent
            label="Text"
            value=" "
            onChange={onChange}
            onBlur={onBlur}
            preserveWhitespace={preserveWhitespace}
        />);
        const editor = screen.getByRole('textbox', {name: /Text/});

        fireEvent.change(editor, {target: {value: '  \n'}});
        fireEvent.blur(editor, {target: {value: '  \n'}});

        expect(onChange).toHaveBeenLastCalledWith(expected);
        expect(onBlur).toHaveBeenLastCalledWith(expected);
    });

    it('keeps the field label, helper and expand action accessible', () => {
        render(
            <CodeInputFieldComponent
                label="Validierungslogik"
                value="return true;"
                onChange={vi.fn()}
                hint="Die Funktion muss einen Wahrheitswert zurückgeben."
                labelAction={<button type="button">Eingabemodus</button>}
            />,
        );

        const label = screen.getByTitle('Validierungslogik');
        const editor = document.getElementById(label.getAttribute('for')!);
        const expand = screen.getByLabelText('Validierungslogik: In großem Editor öffnen');

        expect(editor).toHaveAccessibleName('Validierungslogik – optional');
        expect(editor).toHaveAccessibleDescription('Die Funktion muss einen Wahrheitswert zurückgeben.');
        expect(editor).toHaveValue('return true;');
        expect(editor).toHaveAttribute('data-height', '240px');
        expect(expand).toHaveAttribute('aria-haspopup', 'dialog');
        expect(expand).toHaveAttribute('aria-expanded', 'false');
        expect(expand).not.toHaveAttribute('aria-controls');
        expect(screen.getByRole('button', {name: 'Eingabemodus'})).toBeInTheDocument();

        fireEvent.click(expand);

        expect(document.querySelector('[role="dialog"]')).toBeInTheDocument();
        expect(expand).toHaveAttribute('aria-expanded', 'true');
        expect(expand).toHaveAttribute('aria-controls');
        expect(document.querySelector('textarea[aria-label="Validierungslogik im großen Editor"]'))
            .toHaveAccessibleDescription('Die Funktion muss einen Wahrheitswert zurückgeben.');
    });

    it('keeps an explicitly configured editor height', () => {
        render(
            <CodeInputFieldComponent
                label="Validierungslogik"
                value="return true;"
                onChange={vi.fn()}
                height="360px"
            />,
        );

        expect(document.querySelector('textarea')).toHaveAttribute('data-height', '360px');
    });

    it('opens the large read-only view when editing is disabled', () => {
        render(
            <CodeInputFieldComponent
                label="Validierungslogik"
                value="return true;"
                onChange={vi.fn()}
                disabled
            />,
        );

        const expand = screen.getByLabelText('Validierungslogik: In großer Ansicht öffnen');
        expect(expand).toBeEnabled();

        fireEvent.click(expand);

        expect(document.querySelector('[role="dialog"]')).toBeInTheDocument();
        const dialogEditor = document.querySelector('textarea[aria-label="Validierungslogik im großen Editor"]');
        expect(dialogEditor).toHaveAttribute('data-disabled', 'true');
        expect(dialogEditor).toHaveAttribute('data-read-only', 'true');
    });
});
