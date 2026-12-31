import {render, screen} from '@testing-library/react';
import {expect, it, vi} from 'vitest';
import {ElementType} from '../../data/element-type/element-type';
import {createDerivedRuntimeElementData} from '../../models/element-data';
import type {FileUploadElement} from '../../models/elements/form/input/file-upload-element';
import {generateElementWithDefaultValues} from '../../utils/generate-element-with-default-values';
import {FileUploadSummary} from './file-upload.summary';

vi.mock('../../hooks/use-app-dispatch', () => ({
    useAppDispatch: () => vi.fn(),
}));

it('shows the size of a file only if it is known', () => {
    render(
        <FileUploadSummary
            model={generateElementWithDefaultValues(ElementType.FileUpload) as FileUploadElement}
            value={[
                {name: 'Anlage-1.pdf', size: 2048, uri: 'process-instance-attachment:first'},
                {name: 'Anlage-2.pdf', size: null, uri: 'process-instance-attachment:second'},
            ]}
            authoredElementValues={{}}
            derivedData={createDerivedRuntimeElementData()}
        />,
    );

    expect(screen.getByText('Anlage-1.pdf (2 KB)')).toBeVisible();
    expect(screen.getByText('Anlage-2.pdf')).toBeVisible();
});
