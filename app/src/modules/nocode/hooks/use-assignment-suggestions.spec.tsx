import {renderHook, waitFor} from '@testing-library/react';
import {type ReactNode} from 'react';
import {describe, expect, it, vi} from 'vitest';
import {loadDomainAndUserSelectOptions} from '../../../components/domain-user-select-field/domain-user-select-options';
import type {NoCodeOperand} from '../../../models/functions/no-code-expression';
import {AssignmentSuggestionProvider, useAssignmentSuggestions} from './use-assignment-suggestions';

vi.mock('../../../components/domain-user-select-field/domain-user-select-options', () => ({
    loadDomainAndUserSelectOptions: vi.fn(),
}));

describe('assignment suggestions', () => {
    it('uses the field scope once and only offers the requested type', async () => {
        const constraint = {processId: 7, processVersion: 2, requiredPermissions: ['process_instance.edit_task']};
        vi.mocked(loadDomainAndUserSelectOptions).mockResolvedValue([
            {key: 'user:abc', value: {type: 'user', id: 'abc'}, label: 'Ada', group: 'Mitarbeitende'},
            {key: 'orgUnit:3', value: {type: 'orgUnit', id: '3'}, label: 'Bauamt', group: 'Organisationseinheiten'},
            {key: 'team:3', value: {type: 'team', id: '3'}, label: 'Poststelle', group: 'Teams'},
        ]);
        const {result, rerender} = renderHook(({type}: {type: NoCodeOperand | null}) => ({
            suggestions: useAssignmentSuggestions('assignment-selection', type),
            unrelated: useAssignmentSuggestions('list-concat', type),
        }), {
            initialProps: {type: {type: 'NoCodeStaticValue', value: 'team'} as NoCodeOperand | null},
            wrapper: ({children}: {children: ReactNode}) =>
                <AssignmentSuggestionProvider constraint={constraint}>{children}</AssignmentSuggestionProvider>,
        });

        await waitFor(() => expect(result.current.suggestions).toEqual([[], [{value: '3', label: 'Poststelle'}]]));
        expect(result.current.unrelated).toBeUndefined();
        rerender({type: {type: 'NoCodeStaticValue', value: 'user'}});
        expect(result.current.suggestions).toEqual([[], [{value: 'abc', label: 'Ada'}]]);
        rerender({type: {type: 'NoCodeStaticValue', value: 'orgUnit'}});
        expect(result.current.suggestions).toEqual([[], [{value: '3', label: 'Bauamt'}]]);
        rerender({type: {type: 'NoCodeProcessDataReference', path: 'targetType'}});
        expect(result.current.suggestions).toEqual([[], []]);
        rerender({type: null});
        expect(result.current.suggestions).toEqual([[], []]);
        expect(loadDomainAndUserSelectOptions).toHaveBeenCalledExactlyOnceWith(false, constraint);
    });

    it('never loads an unrestricted directory outside an assignment field', () => {
        vi.mocked(loadDomainAndUserSelectOptions).mockClear();
        renderHook(() => useAssignmentSuggestions('assignment-selection', {type: 'NoCodeStaticValue', value: 'user'}), {
            wrapper: ({children}: {children: ReactNode}) => <AssignmentSuggestionProvider>{children}</AssignmentSuggestionProvider>,
        });
        expect(loadDomainAndUserSelectOptions).not.toHaveBeenCalled();
    });
});
