import {useMemo} from 'react';
import {BaseViewProps} from './base-view';
import {
    DomainAndUserSelectItem,
    DomainUserSelectFieldElement,
} from '../models/elements/form/input/domain-user-select-field-element';
import {AssignmentSelectionField} from '../components/assignment-context-field/assignment-context-field-component';
import {DomainUserSelectFieldComponent} from '../components/domain-user-select-field/domain-user-select-field-component';
import {hasDerivableAspects} from '../utils/has-derivable-aspects';

export function DomainUserSelectFieldView(props: BaseViewProps<DomainUserSelectFieldElement, DomainAndUserSelectItem[]>) {
    const {
        element,
        setValue,
        value,
        errors,
        isBusy: isGloballyDisabled,
        isDeriving,
    } = props;

    const isDisabled = useMemo(() => {
        return element.disabled || isGloballyDisabled;
    }, [element.disabled, isGloballyDisabled]);

    const isBusy = useMemo(() => {
        return isDeriving && hasDerivableAspects(element);
    }, [isDeriving, element]);

    const inputModeFieldProps = props.inputModeLiteralContext?.fieldProps;
    const Field = inputModeFieldProps != null && element.processAccessConstraint != null
        ? AssignmentSelectionField : DomainUserSelectFieldComponent;

    return (
        <Field
            label={element.label ?? ''}
            value={value}
            onChange={setValue}
            placeholder={element.placeholder ?? undefined}
            hint={element.hint ?? undefined}
            error={errors != null ? errors.join(' ') : undefined}
            required={element.required ?? undefined}
            disabled={isDisabled}
            busy={isBusy}
            {...inputModeFieldProps}
            allowedTypes={element.allowedTypes ?? undefined}
            processAccessConstraint={element.processAccessConstraint ?? undefined}
        />
    );
}
