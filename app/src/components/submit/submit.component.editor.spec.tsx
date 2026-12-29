import {render, screen} from '@testing-library/react';
import {expect, it, vi} from 'vitest';
import {ElementType} from '../../data/element-type/element-type';
import {generateElementWithDefaultValues} from '../../utils/generate-element-with-default-values';
import {SubmitComponentEditor} from './submit.component.editor';

vi.mock('../../app-info', () => ({AppInfo: {mode: 'staff'}}));

it('only offers the text shown before submission', async () => {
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

    expect(await screen.findByRole('textbox', {name: /Text vor der Übermittlung/})).toBeVisible();
    expect(screen.queryByRole('textbox', {name: /Text nach der Übermittlung/})).not.toBeInTheDocument();
    expect(screen.queryByText('Standardtext anzeigen')).not.toBeInTheDocument();
    expect(onPatch).not.toHaveBeenCalled();
});
