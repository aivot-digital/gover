import {beforeEach, describe, expect, it, vi, type Mock} from 'vitest';
import React from 'react';
import {fireEvent, render, screen} from '@testing-library/react';
import {ProcessAttachmentDisplayView} from './process-attachment-display-view';
import {ElementType} from '../data/element-type/element-type';
import {createDerivedRuntimeElementData} from '../models/element-data';
import {ProcessTaskViewAttachmentProvider} from '../modules/process/pages/details/process-task-view-attachment-context';
import type {BaseViewProps} from './base-view';
import type {ProcessAttachmentDisplayElement} from '../models/elements/form/content/process-attachment-display-element';
import type {ProcessInstanceAttachmentEntity} from '../modules/process/entities/process-instance-attachment-entity';
import type {ProcessInstanceAttachmentSetEntity} from '../modules/process/entities/process-instance-attachment-set-entity';
import {useOptionalProcessNodeEditorContext} from '../modules/process/pages/details/components/process-node-editor/process-node-editor-context';

const taskActions = vi.hoisted(() => ({
    viewAttachment: vi.fn(),
    downloadAttachment: vi.fn(),
}));

vi.mock('../modules/process/hooks/use-process-attachment-actions', () => ({
    useProcessAttachmentActions: () => taskActions,
}));

vi.mock('../modules/process/pages/details/components/process-node-editor/process-node-editor-context', () => ({
    useOptionalProcessNodeEditorContext: vi.fn(() => null),
}));

describe('ProcessAttachmentDisplayView', () => {
    beforeEach(() => {
        vi.mocked(useOptionalProcessNodeEditorContext).mockReturnValue(null);
    });

    it('shows only the task-provided files and uses their keys for the actions', () => {
        const selected = {key: 'stored-key', fileName: 'Vertrag.pdf'};
        renderWithAttachmentContext(
            <ProcessAttachmentDisplayView {...createBaseProps({
                attachmentSetKey: 'case_documents',
                taskAttachments: [selected],
            })}/>,
            {
                attachmentSets: [createAttachmentSet(1, 'case_documents')],
                attachments: [createAttachment('later-key', 'Spätere Anlage.pdf', 1)],
            },
        );

        expect(screen.getByText('Vertrag.pdf')).toBeVisible();
        expect(screen.queryByText('Spätere Anlage.pdf')).not.toBeInTheDocument();
        fireEvent.click(screen.getByRole('button', {name: 'Vertrag.pdf in neuem Tab ansehen'}));
        fireEvent.click(screen.getByRole('button', {name: 'Vertrag.pdf herunterladen'}));
        expect(taskActions.viewAttachment).toHaveBeenCalledWith(selected);
        expect(taskActions.downloadAttachment).toHaveBeenCalledWith(selected);
    });

    it('uses the current attachment set title in the preview instead of its technical key', () => {
        const editorContext = {
            incomingMetadata: {
                forwardedAttachmentSets: [{dataKey: 'n7w4vd', label: 'Formularzusammenfassung'}],
            },
        } as NonNullable<ReturnType<typeof useOptionalProcessNodeEditorContext>>;
        vi.mocked(useOptionalProcessNodeEditorContext).mockReturnValue(editorContext);
        const props = createBaseProps({attachmentSetKey: 'n7w4vd', label: '  '});
        const {rerender} = render(<ProcessAttachmentDisplayView {...props}/>);
        expect(screen.getByText('Formularzusammenfassung', {exact: true})).toBeVisible();
        expect(screen.getByText('Anlagensatz-Schlüssel: n7w4vd')).toBeVisible();
        expect(screen.queryByText(/Hochgeladen als/)).not.toBeInTheDocument();

        editorContext.incomingMetadata!.forwardedAttachmentSets[0].label = 'Aktualisierte Zusammenfassung';
        rerender(<ProcessAttachmentDisplayView {...props}/>);
        expect(screen.getByText('Aktualisierte Zusammenfassung', {exact: true})).toBeVisible();

        rerender(<ProcessAttachmentDisplayView {...createBaseProps({attachmentSetKey: 'n7w4vd', label: 'Eigene Beschriftung'})}/>);
        expect(screen.getAllByText('Eigene Beschriftung', {exact: true}).length).toBeGreaterThan(0);
        expect(screen.queryByText('Aktualisierte Zusammenfassung', {exact: true})).not.toBeInTheDocument();
    });

    it('uses a neutral preview when metadata is unavailable', () => {
        render(<ProcessAttachmentDisplayView {...createBaseProps({attachmentSetKey: 'n7w4vd'})}/>);
        expect(screen.getByText('Vorschau des Anlagensatzes', {exact: true})).toBeVisible();
        expect(screen.getByText('Anlagensatz-Schlüssel: n7w4vd')).toBeVisible();
        expect(screen.queryByText(/Hochgeladen als/)).not.toBeInTheDocument();
    });

    it('should render a configuration prompt in the editor', () => {
        render(
            <ProcessAttachmentDisplayView
                {...createBaseProps()}
            />,
        );

        expect(screen.getByText('Konfigurieren Sie einen Anlagensatz-Schlüssel, um Vorgangsanlagen anzuzeigen.')).toBeInTheDocument();
    });

    it('should render an editor placeholder without task attachment context', () => {
        render(
            <ProcessAttachmentDisplayView
                {...createBaseProps({
                    attachmentSetKey: 'case_documents',
                    label: 'Fallunterlagen',
                    hint: 'Bitte prüfen Sie den Anhang sorgfältig.',
                })}
            />,
        );

        expect(screen.getAllByText('Fallunterlagen').length).toBeGreaterThan(0);
        expect(screen.getByText('Bitte prüfen Sie den Anhang sorgfältig.')).toBeInTheDocument();
        expect(screen.getByText('Dies ist eine Vorschau. Anlagen können im Modellierungsmodus nicht angesehen oder heruntergeladen werden.')).toBeInTheDocument();
        expect(screen.queryByRole('button')).not.toBeInTheDocument();
    });

    it('should render attachments from all matching attachment sets', () => {
        renderWithAttachmentContext(
            <ProcessAttachmentDisplayView
                {...createBaseProps({
                    attachmentSetKey: 'case_documents',
                })}
            />,
            {
                attachmentSets: [
                    createAttachmentSet(1, 'case_documents'),
                    createAttachmentSet(2, 'other_documents'),
                    createAttachmentSet(3, 'case_documents'),
                ],
                attachments: [
                    {...createAttachment('1', 'evidence.pdf', 1), sizeInBytes: 245 * 1024},
                    createAttachment('2', 'other.pdf', 2),
                    createAttachment('3', 'invoice.pdf', 3),
                ],
            },
        );

        expect(screen.getByText('evidence.pdf')).toBeInTheDocument();
        expect(screen.getByText(/^245 KB · Hochgeladen als /)).toBeInTheDocument();
        expect(screen.getByText('invoice.pdf')).toBeInTheDocument();
        expect(screen.queryByText('other.pdf')).not.toBeInTheDocument();
    });

    it('should trigger the provided download handler for matching attachments', () => {
        const downloadAttachment = vi.fn().mockResolvedValue(undefined);

        renderWithAttachmentContext(
            <ProcessAttachmentDisplayView
                {...createBaseProps({
                    attachmentSetKey: 'case_documents',
                })}
            />,
            {
                downloadAttachment,
                attachmentSets: [createAttachmentSet(1, 'case_documents')],
                attachments: [createAttachment('1', 'evidence.pdf', 1)],
            },
        );

        fireEvent.click(screen.getByRole('button', {name: 'evidence.pdf herunterladen'}));

        expect(downloadAttachment).toHaveBeenCalledWith(expect.objectContaining({
            key: '1',
            fileName: 'evidence.pdf',
        }));
    });

    it('should trigger the provided view handler as the primary action', () => {
        const viewAttachment = vi.fn().mockResolvedValue(undefined);
        const downloadAttachment = vi.fn().mockResolvedValue(undefined);

        renderWithAttachmentContext(
            <ProcessAttachmentDisplayView
                {...createBaseProps({
                    attachmentSetKey: 'case_documents',
                })}
            />,
            {
                viewAttachment,
                downloadAttachment,
                attachmentSets: [createAttachmentSet(1, 'case_documents')],
                attachments: [createAttachment('1', 'evidence.pdf', 1)],
            },
        );

        fireEvent.click(screen.getByRole('button', {name: 'evidence.pdf ansehen'}));

        expect(viewAttachment).toHaveBeenCalledWith(expect.objectContaining({
            key: '1',
            fileName: 'evidence.pdf',
        }));
        expect(downloadAttachment).not.toHaveBeenCalled();

        fireEvent.click(screen.getByRole('button', {name: 'evidence.pdf in neuem Tab ansehen'}));

        expect(viewAttachment).toHaveBeenCalledTimes(2);
        expect(downloadAttachment).not.toHaveBeenCalled();
    });

    it('should render an explicit empty state when no attachment set matches', () => {
        renderWithAttachmentContext(
            <ProcessAttachmentDisplayView
                {...createBaseProps({
                    attachmentSetKey: 'case_documents',
                })}
            />,
            {
                attachmentSets: [createAttachmentSet(2, 'other_documents')],
                attachments: [createAttachment('1', 'other.pdf', 2)],
            },
        );

        expect(screen.getByText('Für den konfigurierten Anlagensatz-Schlüssel wurde kein Anlagensatz gefunden.')).toBeInTheDocument();
    });

    it('should render an explicit empty state when the attachment set has no attachments', () => {
        renderWithAttachmentContext(
            <ProcessAttachmentDisplayView
                {...createBaseProps({
                    attachmentSetKey: 'case_documents',
                })}
            />,
            {
                attachmentSets: [createAttachmentSet(1, 'case_documents')],
                attachments: [],
            },
        );

        expect(screen.getByText('Der konfigurierte Anlagensatz enthält keine Anlagen.')).toBeInTheDocument();
    });
});

function renderWithAttachmentContext(
    children: React.ReactElement,
    overrides?: Partial<{
        attachments: ProcessInstanceAttachmentEntity[];
        attachmentSets: ProcessInstanceAttachmentSetEntity[];
        isLoadingAttachments: boolean;
        viewAttachment: Mock;
        downloadAttachment: Mock;
    }>,
) {
    return render(
        <ProcessTaskViewAttachmentProvider
            value={{
                attachments: overrides?.attachments ?? [],
                attachmentSets: overrides?.attachmentSets ?? [],
                isLoadingAttachments: overrides?.isLoadingAttachments ?? false,
                viewAttachment: overrides?.viewAttachment ?? vi.fn(),
                downloadAttachment: overrides?.downloadAttachment ?? vi.fn(),
            }}
        >
            {children}
        </ProcessTaskViewAttachmentProvider>,
    );
}

function createBaseProps(
    overrides?: Partial<ProcessAttachmentDisplayElement>,
): BaseViewProps<ProcessAttachmentDisplayElement, void> {
    return {
        element: {
            id: 'pa_test',
            type: ElementType.ProcessAttachmentDisplay,
            weight: 12,
            attachmentSetKey: undefined,
            label: undefined,
            hint: undefined,
            metadata: undefined,
            name: undefined,
            override: undefined,
            testProtocolSet: undefined,
            visibility: undefined,
            ...overrides,
        },
        isBusy: false,
        isDeriving: false,
        value: undefined,
        setValue: vi.fn(),
        onBlur: vi.fn(),
        errors: undefined,
        errorDetails: undefined,
        authoredElementValues: {},
        onAuthoredElementValuesChange: vi.fn(),
        onElementBlur: vi.fn(),
        derivedData: createDerivedRuntimeElementData(),
        onDerive: vi.fn(),
        onEvent: vi.fn(),
        onResetErrors: vi.fn(),
        suppressErrors: false,
        derivationTriggerIdQueue: [],
    };
}

function createAttachment(key: string, fileName: string, attachmentSetId: number): ProcessInstanceAttachmentEntity {
    return {
        key,
        fileName,
        attachmentSetId,
        originalFileName: fileName,
        processInstanceId: 42,
        processInstanceTaskId: null,
        storageProviderId: 7,
        storagePathFromRoot: '/proc-1/test/attachments/' + key,
        uploadedByUserId: 'user-1',
    };
}

function createAttachmentSet(id: number, dataKey: string): ProcessInstanceAttachmentSetEntity {
    return {
        id,
        dataKey,
        name: dataKey,
        processInstanceId: 42,
        processInstanceTaskId: null,
    };
}
