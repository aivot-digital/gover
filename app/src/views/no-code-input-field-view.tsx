import {ElementType} from '../data/element-type/element-type';
import {getLiteralElementValue, type ReplicatingContainerElementValues} from '../models/element-data';
import {calculationReferencePrefix, NoCodeCalculationReferencesContext} from '../modules/nocode/components/no-code-calculation-references-context';
import {BaseViewProps} from './base-view';
import {
    NoCodeInputFieldElement,
    NoCodeInputFieldElementItem,
    NoCodeInputFieldReturnType
} from '../models/elements/form/input/no-code-input-field-element';
import {NoCodeDataType} from '../data/no-code-data-type';
import {NoCodeInputFieldComponent} from '../components/no-code-input-field/no-code-input-field-component';
import {useMemo} from 'react';
import {hasDerivableAspects} from '../utils/has-derivable-aspects';
import {useViewDispatcherContext} from '../components/view-dispatcher/view-dispatcher.context';

const noCodeReturnTypeMap: Record<NoCodeInputFieldReturnType, NoCodeDataType> = {
    [NoCodeInputFieldReturnType.RUNTIME]: NoCodeDataType.Runtime,
    [NoCodeInputFieldReturnType.BOOLEAN]: NoCodeDataType.Boolean,
    [NoCodeInputFieldReturnType.NUMBER]: NoCodeDataType.Number,
    [NoCodeInputFieldReturnType.DATE]: NoCodeDataType.Date,
    [NoCodeInputFieldReturnType.STRING]: NoCodeDataType.String,
    [NoCodeInputFieldReturnType.DATETIME]: NoCodeDataType.DateTime,
    [NoCodeInputFieldReturnType.TIME]: NoCodeDataType.Time,
};

function mapReturnTypeToNoCodeDataType(returnType: NoCodeInputFieldReturnType | null | undefined): NoCodeDataType {
    return returnType == null
        ? NoCodeDataType.Runtime
        : noCodeReturnTypeMap[returnType] ?? NoCodeDataType.Runtime;
}

export function NoCodeInputFieldView(props: BaseViewProps<NoCodeInputFieldElement, NoCodeInputFieldElementItem>) {
    const {
        element,
        value,
        setValue,
        errors,
        errorDetails,
        isBusy: isGloballyDisabled,
        isDeriving,
    } = props;

    const {
        rootElement,
        rootAuthoredElementValues,
        rowScopes,
    } = useViewDispatcherContext();

    const isDisabled = useMemo(() => {
        return element.disabled || isGloballyDisabled;
    }, [element.disabled, isGloballyDisabled]);

    const isBusy = useMemo(() => {
        return isDeriving && hasDerivableAspects(element);
    }, [isDeriving, element]);

    const desiredReturnType = useMemo(() => {
        return mapReturnTypeToNoCodeDataType(element.returnType ?? NoCodeInputFieldReturnType.BOOLEAN);
    }, [element.returnType]);

    const scope = rowScopes?.at(-1);
    const previousCalculations = useMemo(() => {
        if (rootElement.type !== ElementType.ConfigLayout || rootElement.id !== 'no-code' ||
            element.id !== 'expression' || scope?.containerId !== 'variables' || scope.rowIndex == null) {
            return [];
        }
        const rows = getLiteralElementValue<ReplicatingContainerElementValues>(rootAuthoredElementValues, scope.containerId);
        if (!Array.isArray(rows)) {
            return [];
        }
        return rows.slice(0, scope.rowIndex).flatMap(row => {
            const name = getLiteralElementValue(row?.values ?? {}, 'resultName');
            const resultName = typeof name === 'string' ? name.trim() : '';
            const rowId = typeof row?.id === 'string' ? row.id.trim() : '';
            if (!rowId || !resultName) {
                return [];
            }
            return [{
                element: {...element, id: calculationReferencePrefix + rowId, name: resultName, label: resultName},
                parents: [],
            }];
        });
    }, [element, rootAuthoredElementValues, rootElement, scope?.containerId, scope?.rowIndex]);

    return (
        <NoCodeCalculationReferencesContext.Provider value={previousCalculations}>
            <NoCodeInputFieldComponent
                rootElement={rootElement}
                label={element.label ?? ''}
                hint={element.hint}
                error={errors != null ? errors.join(' ') : undefined}
                errorDetails={errorDetails}
                required={element.required}
                disabled={Boolean(isDisabled)}
                busy={isBusy}
                value={value}
                desiredReturnType={desiredReturnType}
                onChange={setValue}
            />
        </NoCodeCalculationReferencesContext.Provider>
    );
}
