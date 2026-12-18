import Delete from '@aivot/mui-material-symbols-400-n25-outlined/Delete';
import Functions from '@aivot/mui-material-symbols-400-n25-outlined/Functions';
import {isNoCodeReference, NoCodeOperandError, NoCodeReference} from '../../../models/functions/no-code-expression';
import {SelectFieldComponent} from '../../../components/select-field/select-field-component';
import {NoCodeDataType} from '../../../data/no-code-data-type';
import {generateComponentPath, generateComponentTitle} from '../../../utils/generate-component-title';
import MyLocation from '@aivot/mui-material-symbols-400-n25-outlined/MyLocation';
import DatabaseSearch from '@aivot/mui-material-symbols-400-n25-outlined/DatabaseSearch';
import {ElementWithParents} from '../../../utils/flatten-elements';
import {SelectElementDialog} from '../../../dialogs/select-element-dialog/select-element-dialog';
import {useContext, useMemo, useState} from 'react';
import {SelectFieldComponentOption} from '../../../components/select-field/select-field-component-option';
import {elementMatchesDesiredNoCodeDataType} from '../data/no-code-data-type-map';
import {calculationReferencePrefix, NoCodeCalculationReferencesContext} from './no-code-calculation-references-context';
import Typography from '@mui/material/Typography';

interface NoCodeOperandEditorReferenceProps {
    allElements: ElementWithParents[];
    label: string;
    hint?: string;
    value: NoCodeReference;
    onChange: (value: NoCodeReference | undefined) => void;
    desiredType: NoCodeDataType;
    onAddEnclosingExpression: () => void;
    operandError?: NoCodeOperandError;
}

export function NoCodeOperandEditorReference(props: NoCodeOperandEditorReferenceProps) {
    const {
        allElements,
        label,
        hint,
        value: operand,
        onChange,
        desiredType,
        onAddEnclosingExpression,
        operandError,
    } = props;

    const calculations = useContext(NoCodeCalculationReferencesContext);
    const isCalculation = operand.elementId?.startsWith(calculationReferencePrefix) === true;
    const selectableElements = useMemo(() => {
        return allElements;
        // Remove this for now, because we have no current concept of how to limit this compatability.
        //.filter((e) => elementMatchesDesiredNoCodeDataType(e.element.type, desiredType));
    }, [allElements, desiredType]);

    const allElementOptions: SelectFieldComponentOption[] = useMemo(() => {
        return selectableElements
            .map((e) => ({
                label: generateComponentTitle(e.element),
                subLabel: generateComponentPath(e.parents),
                value: e.element.id,
            }));
    }, [selectableElements]);

    const [showSelectElementDialog, setShowSelectElementDialog] = useState(false);

    if (isCalculation) {
        return <SelectFieldComponent
            required
            label={label}
            hint={hint}
            value={operand.elementId}
            onChange={(elementId) => onChange({...operand, elementId})}
            options={calculations.map(({element}) => ({value: element.id, label: generateComponentTitle(element)}))}
            error={operandError?.error ?? undefined}
            emptyStatePlaceholder="Kein Berechnungsergebnis verfügbar"
            endAction={[
                {color: 'error', tooltip: 'Diesen Verweis löschen', icon: <Delete/>, onClick: () => onChange(undefined)},
                {tooltip: 'Diesen Verweis mit einer Funktion verknüpfen', icon: <Functions/>, onClick: onAddEnclosingExpression},
            ]}
        />;
    }

    return (
        <>
            <SelectFieldComponent
                required
                label={label}
                value={operand.elementId ?? ''}
                onChange={(val) => {
                    onChange({
                        ...operand,
                        elementId: val,
                    });
                }}
                hint={hint}
                options={allElementOptions}
                startIcon={<MyLocation/>}
                endAction={[
                    {
                        color: 'error',
                        tooltip: 'Diesen Verweis auf ein Formularelement löschen',
                        icon: <Delete/>,
                        onClick: () => {
                            onChange(undefined);
                        },
                    },
                    {
                        tooltip: 'Formularelement für diesen Verweis auswählen',
                        icon: <DatabaseSearch/>,
                        onClick: () => {
                            setShowSelectElementDialog(true);
                        },
                    },
                    {
                        tooltip: 'Diesen Verweis mit einer Funktion verknüpfen',
                        icon: <Functions/>,
                        onClick: onAddEnclosingExpression,
                    },
                ]}
                muiPassTroughProps={{
                    margin: 'none',
                }}
                emptyStatePlaceholder="Keine passenden Formularelemente verfügbar"
                error={operandError?.error ?? undefined}
            />

            <SelectElementDialog
                allElements={allElements}
                desiredType={desiredType}
                open={showSelectElementDialog}
                onSelect={(element) => {
                    setShowSelectElementDialog(false);
                    if (isNoCodeReference(operand)) {
                        onChange({
                            ...operand,
                            elementId: element.id,
                        });
                    }
                }}
                onClose={() => setShowSelectElementDialog(false)}
            />
        </>
    );
}
