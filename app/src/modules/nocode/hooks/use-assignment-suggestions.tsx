import {createContext, type ReactNode, useContext, useEffect, useMemo, useState} from 'react';
import {type DomainAndUserSelectOption, loadDomainAndUserSelectOptions} from '../../../components/domain-user-select-field/domain-user-select-options';
import type {DomainAndUserSelectProcessAccessConstraint} from '../../../models/elements/form/input/domain-user-select-field-element';
import type {NoCodeOperand} from '../../../models/functions/no-code-expression';
import {ASSIGNMENT_SELECTION_OPERATOR, getFixedAssignmentType} from '../utils/assignment-selection';
import type {NoCodeParameterOption} from '../../../models/dtos/no-code-operator-details-dto';

const AssignmentOptions = createContext<DomainAndUserSelectOption[]>([]);

export function AssignmentSuggestionProvider({constraint, children}: {
    constraint?: DomainAndUserSelectProcessAccessConstraint | null;
    children: ReactNode;
}) {
    const [options, setOptions] = useState<DomainAndUserSelectOption[]>([]);
    useEffect(() => {
        setOptions([]);
        if (constraint?.processId == null || constraint.processVersion == null) {
            return;
        }
        let active = true;
        // The editor still accepts IDs and references when the optional suggestions are unavailable.
        loadDomainAndUserSelectOptions(false, constraint)
            .then((items) => {
                if (active) setOptions(items);
            })
            .catch(() => undefined);
        return () => {
            active = false;
        };
    }, [constraint]);

    return <AssignmentOptions.Provider value={options}>{children}</AssignmentOptions.Provider>;
}

export function useAssignmentSuggestions(
    identifier: string | null | undefined,
    typeOperand: NoCodeOperand | null | undefined,
): NoCodeParameterOption[][] | undefined {
    const options = useContext(AssignmentOptions);
    const type = getFixedAssignmentType(typeOperand);
    return useMemo(() => {
        if (identifier !== ASSIGNMENT_SELECTION_OPERATOR) return undefined;
        // An unknown type must not suggest IDs from another type or from the type's own value source.
        if (type == null) return [[], []];
        const ids = options
            .filter((item) => item.value.type === type)
            .map((item) => ({
                value: item.value.id,
                label: item.subLabel ? `${item.label} (${item.subLabel})` : item.label,
            }));
        return [[], ids];
    }, [identifier, options, type]);
}
