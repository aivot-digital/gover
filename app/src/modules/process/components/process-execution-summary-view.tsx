import type {BaseViewProps} from '../../../views/base-view';
import type {ProcessExecutionSummaryElement} from '../../../models/elements/form/content/process-execution-summary-element';
import {useViewDispatcherContext} from '../../../components/view-dispatcher/view-dispatcher.context';
import {ProcessExecutionSummaryCard} from './process-execution-summary-card';

export function ProcessExecutionSummaryView({element}: BaseViewProps<ProcessExecutionSummaryElement, void>) {
    const {taskViewMode} = useViewDispatcherContext();
    if (taskViewMode !== 'staff') {
        return null;
    }

    return (
        <ProcessExecutionSummaryCard title={element.title} markdown={element.markdown}
                                     historyHref={element.historyHref}/>
    );
}
