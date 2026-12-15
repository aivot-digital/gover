import {fireEvent, render, screen} from '@testing-library/react';
import {expect, it, vi} from 'vitest';
import {ElementType} from '../../data/element-type/element-type';
import {generateElementWithDefaultValues} from '../../utils/generate-element-with-default-values';
import {DEFAULT_SUBMISSION_CONFIRMATION_TEXT} from '../submitted/default-submission-confirmation-text';
import {SubmitComponentEditor} from './submit.component.editor';

vi.mock('../../app-info', () => ({AppInfo: {mode: 'staff'}}));

it('explains the optional override and previews the default without populating the editor', async () => {
    const onPatch = vi.fn();
    render(
        <SubmitComponentEditor
            element={generateElementWithDefaultValues(ElementType.SubmitStep)}
            onPatch={onPatch}
            editable
            hasSummaryLayoutParent={false}
            scope="application"
        />,
    );

    const editor = await screen.findByRole('textbox', {name: 'Text nach der Übermittlung – optional'});
    expect(editor).toHaveAccessibleDescription(
        'Lassen Sie dieses Feld leer, um den Standardtext auf der Bestätigungsseite zu verwenden. Ein eigener Text ersetzt ihn.',
    );
    const preview = screen.getByText(DEFAULT_SUBMISSION_CONFIRMATION_TEXT);
    expect(preview).not.toBeVisible();
    fireEvent.click(screen.getByText('Standardtext anzeigen'));
    expect(preview).toBeVisible();
    expect(editor).not.toHaveTextContent(DEFAULT_SUBMISSION_CONFIRMATION_TEXT);
    expect(onPatch).not.toHaveBeenCalled();
});
