import {IconPickerField} from '../components/icon-picker-field/icon-picker-field';
import type {IconSelectInputElement} from '../models/elements/form/input/icon-select-input-element';
import {hasDerivableAspects} from '../utils/has-derivable-aspects';
import type {BaseViewProps} from './base-view';

export function IconSelectInputView({element, value, setValue, errors, isBusy, isDeriving}: BaseViewProps<IconSelectInputElement, string>) {
    return (
        <IconPickerField
            label={element.label ?? ''}
            hint={element.hint}
            error={errors?.join(' ')}
            required={element.required ?? false}
            disabled={element.disabled || isBusy}
            busy={isDeriving && hasDerivableAspects(element)}
            value={value}
            onChange={setValue}
        />
    );
}
