import {type BaseViewProps} from './base-view';
import {ReviewNavigation} from './review-navigation';
import {AssignmentContextGroup} from '../components/assignment-context-field/assignment-context-field-component';
import {AssignmentPurpose, type GroupLayout} from '../models/elements/form/layout/group-layout';
import {assignmentContextGeneralAssigneePreferenceOptions, assignmentContextRepeatExecutionAssigneePreferenceOptions} from '../utils/assignment-context-preference-options';
import React, {useContext, useMemo} from 'react';
import {hasDerivableAspects} from '../utils/has-derivable-aspects';
import Grid from '@mui/material/Grid';
import {ViewDispatcherComponent} from '../components/view-dispatcher/view-dispatcher.component';
import {useViewDispatcherContext} from '../components/view-dispatcher/view-dispatcher.context';
import {ReviewHeadingContext} from '../components/headline/headline.component.view';
import {HeadlineOrigin} from '../models/elements/form/content/headline-element';
import {ElementType} from '../data/element-type/element-type';
import {resolveVisibility} from '../utils/element-data-utils';

export function ContainerView(props: BaseViewProps<GroupLayout, any>) {
    const {
        element,
        isDeriving,
    } = props;

    const children = useMemo(() => {
        if (element.assignmentPurpose == null) {
            return element.children;
        }
        // Keep the explanations from the standalone field, respecting the choices allowed by the node.
        return element.children.map((child) => {
            if (child.type !== ElementType.Select || child.options == null) {
                return child;
            }
            const descriptions = child.options.some((option) => typeof option !== 'string' && option.value === 'previousIterationAssignee')
                ? assignmentContextRepeatExecutionAssigneePreferenceOptions
                : assignmentContextGeneralAssigneePreferenceOptions;
            return {
                ...child,
                options: child.options.map((option) => typeof option === 'string' ? option : {
                    ...option,
                    subLabel: descriptions.find((entry) => entry.value === option.value)?.subLabel,
                }),
            };
        });
    }, [element]);

    const pass = useMemo(() => {
        return isDeriving && hasDerivableAspects(element);
    }, [isDeriving, element]);

    const {taskViewMode, rootElement} = useViewDispatcherContext();
    const parentScope = useContext(ReviewHeadingContext);
    let childScope: typeof parentScope = null;

    const content = (
        <Grid
            container
            spacing={2}
        >
            {
                children.map((child, index) => {
                    // A flat copy can start partway through a group. Its title only affects the following siblings.
                    if (child.type === ElementType.Headline) {
                        if (taskViewMode && element.id === rootElement.id && child.origin === HeadlineOrigin.ReviewArea) {
                            childScope = 'area';
                        } else if (parentScope === 'area' && child.origin === HeadlineOrigin.FormSection) {
                            childScope = resolveVisibility(child, props.derivedData) ? 'section' : 'area';
                        }
                    }
                    const field = (
                        <ViewDispatcherComponent
                            {...props}
                            key={index}
                            element={child}
                            isDeriving={props.isDeriving || pass}
                        />
                    );
                    return childScope
                        ? <ReviewHeadingContext.Provider key={index} value={childScope}>{field}</ReviewHeadingContext.Provider>
                        : field;
                })
            }
        </Grid>
    );

    if (element.reviewInstructions) {
        return <ReviewNavigation instructions={element.reviewInstructions}>{content}</ReviewNavigation>;
    }

    if (element.assignmentPurpose == null) {
        return content;
    }

    return (
        <AssignmentContextGroup
            title={element.name ?? undefined}
            description={element.text}
            disableAssignmentContextRepeatExecutionAssigneePreferenceOptions={
                element.assignmentPurpose === AssignmentPurpose.ProcessInstance ||
                element.assignmentPurpose === AssignmentPurpose.ProcessInstanceAssignmentTask
            }
        >
            {content}
        </AssignmentContextGroup>
    );
}
