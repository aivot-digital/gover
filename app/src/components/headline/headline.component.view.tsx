import {createContext, useContext} from 'react';
import {type HeadlineElement, HeadlineOrigin} from '../../models/elements/form/content/headline-element';
import {type BaseViewProps} from '../../views/base-view';
import {useViewDispatcherContext} from '../view-dispatcher/view-dispatcher.context';
import {HeadlineComponent} from './headline-component';

export const ReviewHeadingContext = createContext<'area' | 'section' | null>(null);

export function HeadlineComponentView({element}: BaseViewProps<HeadlineElement, void>) {
    const scope = useContext(ReviewHeadingContext);
    const {taskViewMode} = useViewDispatcherContext();
    const staff = taskViewMode === 'staff';
    const small = element.small ?? false;

    // The grid already leaves 16px between elements. Add another 16px before a new review area.
    const presentation = {
        area: {component: staff ? 'h3' : 'h2', fontSize: '1.25rem', fontWeight: 700, mt: 2},
        section: {component: staff ? 'h4' : 'h3', fontSize: small ? '1rem' : '1.125rem', fontWeight: 600, mt: 0},
        subsection: {component: staff ? 'h5' : 'h4', fontSize: small ? '0.9375rem' : '1rem', fontWeight: 600, mt: 0},
    } as const;

    const level = element.origin === HeadlineOrigin.ReviewArea ? 'area'
        : element.origin === HeadlineOrigin.FormSection || scope === 'area' ? 'section' : 'subsection';

    return (
        <HeadlineComponent
            presentation={scope ? presentation[level] : undefined}
            small={small}
            uppercase={element.uppercase ?? false}
            content={element.content ?? ''}
        />
    );
}
