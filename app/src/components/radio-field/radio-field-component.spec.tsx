import {fireEvent, render, screen} from '@testing-library/react';
import {describe, expect, it, vi} from 'vitest';
import {RadioFieldComponent} from './radio-field-component';

describe('RadioFieldComponent', () => {
    it.each([false, true])('blocks changes in read-only mode with toggleButtons=%s', (toggleButtons) => {
        const onChange = vi.fn();
        render(<RadioFieldComponent label="Kontaktweg" value="email" onChange={onChange}
            options={[{value: 'email', label: 'E-Mail'}, {value: 'post', label: 'Post'}]}
            readOnly toggleButtons={toggleButtons}/>);
        fireEvent.click(screen.getByRole(toggleButtons ? 'button' : 'radio', {name: 'Post'}));
        expect(onChange).not.toHaveBeenCalled();
    });

    it('exposes one labelled and described fieldset without a redundant radio group', () => {
        const onChange = vi.fn();

        render(
            <RadioFieldComponent
                label="Kontaktweg"
                value="email"
                onChange={onChange}
                options={[
                    {value: 'email', label: 'E-Mail'},
                    {value: 'post', label: 'Post'},
                ]}
                hint="Wählen Sie den bevorzugten Kontaktweg."
                margin="none"
            />,
        );

        const group = screen.getByRole('group', {name: 'Kontaktweg – optional'});
        expect(group).toHaveAccessibleDescription('Wählen Sie den bevorzugten Kontaktweg.');
        expect(screen.queryByRole('radiogroup')).not.toBeInTheDocument();
        expect(screen.getByRole('radio', {name: 'E-Mail'})).toBeChecked();

        fireEvent.click(screen.getByRole('radio', {name: 'Post'}));
        expect(onChange).toHaveBeenCalledWith('post');
    });

    it.each([false, true])('associates clickable descriptions with their own radio, displayInline=%s', (displayInline) => {
        const onChange = vi.fn();
        render(
            <RadioFieldComponent
                label="Kontaktweg"
                hint="Wählen Sie den bevorzugten Kontaktweg."
                value="email"
                onChange={onChange}
                options={[
                    {value: 'email', label: 'E-Mail', subLabel: 'Sie erhalten eine E-Mail.'},
                    {value: 'post', label: 'Post', subLabel: 'Sie erhalten einen Brief.'},
                    {value: 'phone', label: 'Telefon', subLabel: '   '},
                ]}
                displayInline={displayInline}
            />,
        );

        expect(screen.getByRole('group')).toHaveAccessibleDescription('Wählen Sie den bevorzugten Kontaktweg.');
        expect(screen.getByRole('radio', {name: 'E-Mail'})).toHaveAccessibleDescription('Sie erhalten eine E-Mail.');
        expect(screen.getByRole('radio', {name: 'Post'})).toHaveAccessibleDescription('Sie erhalten einen Brief.');
        expect(screen.getByRole('radio', {name: 'Telefon'})).not.toHaveAttribute('aria-describedby');
        expect(screen.getByRole('radio', {name: 'Keine Auswahl'})).not.toHaveAttribute('aria-describedby');

        fireEvent.click(screen.getByText('Sie erhalten einen Brief.'));
        expect(onChange).toHaveBeenCalledExactlyOnceWith('post');
    });

    it('keeps descriptions inactive when the field is read-only', () => {
        const onChange = vi.fn();
        render(
            <RadioFieldComponent
                label="Kontaktweg"
                onChange={onChange}
                options={[{value: 'post', label: 'Post', subLabel: 'Sie erhalten einen Brief.'}]}
                readOnly
            />,
        );

        fireEvent.click(screen.getByText('Sie erhalten einen Brief.'));
        expect(onChange).not.toHaveBeenCalled();
    });

    it('blocks changes and exposes the busy group state', () => {
        const onChange = vi.fn();

        render(
            <RadioFieldComponent
                label="Freigabe"
                value="open"
                onChange={onChange}
                options={[
                    {value: 'open', label: 'Offen'},
                    {value: 'approved', label: 'Freigegeben'},
                ]}
                required
                busy
            />,
        );

        const group = screen.getByRole('group', {name: 'Freigabe'});
        expect(group).toHaveAttribute('aria-busy', 'true');
        expect(group).toHaveAttribute('aria-disabled', 'true');
        expect(screen.getByRole('radio', {name: 'Freigegeben'})).toBeDisabled();

        fireEvent.click(screen.getByRole('radio', {name: 'Freigegeben'}));
        expect(onChange).not.toHaveBeenCalled();
    });
});
