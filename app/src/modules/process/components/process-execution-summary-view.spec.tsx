import {render, screen, within} from '@testing-library/react';
import {describe, expect, it, vi} from 'vitest';
import {ElementType} from '../../../data/element-type/element-type';
import {getElementDescriptionForType, getElementGroupForType} from '../../../dialogs/add-element-dialog/element-dialog-metadata';
import {ElementChildOptions, ElementDisplayContext} from '../../../data/element-type/element-child-options';
import {createDerivedRuntimeElementData} from '../../../models/element-data';
import type {ProcessExecutionSummaryElement} from '../../../models/elements/form/content/process-execution-summary-element';
import {
    type TaskViewMode,
    ViewDispatcherContextProvider,
    ViewDispatcherMode,
} from '../../../components/view-dispatcher/view-dispatcher.context';
import {ProcessExecutionSummaryView} from './process-execution-summary-view';

vi.mock('../../../hooks/use-app-dispatch', () => ({useAppDispatch: () => vi.fn()}));

const historyHref = '/staff/process-instances/99/history?taskId=2';

function renderSummary(taskViewMode: TaskViewMode, values: Partial<ProcessExecutionSummaryElement> = {}) {
    const element: ProcessExecutionSummaryElement = {
        id: 'summary',
        type: ElementType.ProcessExecutionSummary,
        weight: 12,
        name: undefined,
        metadata: undefined,
        override: undefined,
        testProtocolSet: undefined,
        visibility: undefined,
        title: 'E-Mail versenden',
        markdown: 'Die E-Mail wurde versendet.\n\nBetreff der E-Mail\n:   Bitte um Freigabe',
        ...values,
    };
    const derivedData = createDerivedRuntimeElementData();
    return render(
        <ViewDispatcherContextProvider value={{
            mode: ViewDispatcherMode.Viewer,
            taskViewMode,
            rootElement: element,
            allElements: [element],
            rootAuthoredElementValues: {},
            rootDerivedData: derivedData,
        }}>
            <ProcessExecutionSummaryView
                element={element}
                authoredElementValues={{}}
                derivedData={derivedData}
                derivationTriggerIdQueue={[]}
                isBusy={false}
                isDeriving={false}
                suppressErrors={false}
                setValue={vi.fn()}
                onBlur={vi.fn()}
                onAuthoredElementValuesChange={vi.fn()}
                onDerive={async () => derivedData}
                onEvent={async () => {}}
                onResetErrors={vi.fn()}
            />
        </ViewDispatcherContextProvider>,
    );
}

describe('ProcessExecutionSummaryView', () => {
    it('renders staff execution summaries with the same definition lists as process history', () => {
        renderSummary('staff', {historyHref});

        const summary = within(screen.getByRole('region', {name: 'E-Mail versenden'}));
        expect(summary.getByRole('heading', {name: 'E-Mail versenden'})).toBeVisible();
        expect(summary.getByRole('term')).toHaveTextContent('Betreff der E-Mail');
        expect(summary.getByRole('definition')).toHaveTextContent('Bitte um Freigabe');
        const link = summary.getByRole('link', {name: 'Im Vorgangsverlauf ansehen'});
        expect(link).toHaveAttribute('href', historyHref);
        expect(link).toHaveAttribute('target', '_blank');
        expect(summary.queryByRole('complementary', {name: 'Aufgabendetails'})).not.toBeInTheDocument();
    });

    it('shows the summary without a link when history navigation is unavailable', () => {
        renderSummary('staff');

        expect(screen.getByRole('heading', {name: 'E-Mail versenden'})).toBeVisible();
        expect(screen.queryByRole('link')).not.toBeInTheDocument();
    });

    it('limits the display element to the staff task view', () => {
        renderSummary('customer', {historyHref});

        expect(screen.queryByRole('region', {name: 'E-Mail versenden'})).not.toBeInTheDocument();
        expect(getElementGroupForType(ElementType.ProcessExecutionSummary)).toBeNull();
        expect(ElementChildOptions[ElementDisplayContext.StaffFacing][ElementType.GroupLayout])
            .not.toContain(ElementType.ProcessExecutionSummary);
        expect(getElementDescriptionForType(ElementType.ProcessExecutionSummary)).toContain('einer früheren Ausführung');
    });
});
