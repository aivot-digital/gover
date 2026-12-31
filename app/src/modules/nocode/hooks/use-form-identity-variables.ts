import {useContext, useMemo} from 'react';
import {ElementTreeContext} from '../../../components/element-tree-2/element-tree-context';
import {type InputVariableSuggestion} from '../../../models/input-mode';
import {createIdentityVariables} from '../utils/identity-variables';

/**
 * The identities are the only process data of a form whose Vorgang does not exist yet. Returns undefined outside the
 * editor of such a form and if the form has no identities.
 */
export function useFormIdentityVariables(): InputVariableSuggestion[] | undefined {
    const {beforeProcessStart, processDataMetadata, identityMappingInformation} = useContext(ElementTreeContext) ?? {};
    return useMemo(() => {
        const variables = beforeProcessStart ? createIdentityVariables(processDataMetadata, identityMappingInformation) : [];
        return variables.length > 0 ? variables : undefined;
    }, [beforeProcessStart, processDataMetadata, identityMappingInformation]);
}
