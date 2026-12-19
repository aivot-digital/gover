import {InputAdornment, TextField} from '@mui/material';
import {ChangeEvent, useMemo, useRef, useState} from 'react';
import {formatNumStringToGermanNum, formatNumToGermanNum} from '../../utils/format-german-numbers';
import {type NumberFieldComponentProps} from './number-field-component-props';
import {parseGermanNumber} from '../../utils/parse-german-numbers';
import {isStringNullOrEmpty} from '../../utils/string-utils';
import {FormField, type FormFieldControlContext, getNativeInputAriaProps} from '../form-field';
import {formFieldInputRootSx} from '../../theming/form-field-tokens';

const AbsoluteMaxValue = Math.pow(2, 31);
const AbsoluteMinValue = -AbsoluteMaxValue;

function validateValue(inputValue: string | undefined, value: number | null | undefined, minValue: number | undefined, maxValue: number | undefined, decimalPlaces: number | undefined) {
    const isEmpty = isStringNullOrEmpty(inputValue);
    const hasNoValue = value == null;

    if (isEmpty && hasNoValue) {
        return undefined;
    }

    const parsedValue = inputValue == null ? (value ?? NaN) : parseGermanNumber(inputValue);
    const tooLow = !isNaN(parsedValue) && parsedValue < (minValue ?? AbsoluteMinValue);
    const tooHigh = !isNaN(parsedValue) && parsedValue > (maxValue ?? AbsoluteMaxValue);
    return !isEmpty && isNaN(parsedValue)
        ? 'Bitte geben Sie eine gültige Zahl ein.'
        : tooLow
            ? `Der Wert muss mindestens ${formatNumToGermanNum(minValue ?? AbsoluteMinValue, decimalPlaces)} betragen.`
            : tooHigh
                ? `Der Wert darf maximal ${formatNumToGermanNum(maxValue ?? AbsoluteMaxValue, decimalPlaces)} betragen.`
                : undefined;
}

export function NumberFieldComponent({
                                         label,
                                         placeholder,
                                         decimalPlaces = 0,
                                         hint,
                                         error,
                                         suffix,
                                         required,
                                         disabled,
                                         readOnly,
                                         busy,
                                         value, // This is the original value which is passed to the component from the parent.
                                         onChange,
                                         onBlur,
                                         minValue,
                                         maxValue,
                                         bufferInputUntilBlur,
                                         debounce,
                                         controlSx,
                                         sx,
                                         margin = 'normal',
                                         size = 'small',
                                         id,
                                         ariaLabel,
                                         ariaDescribedBy,
                                         externalAction,
                                         labelAction,
                                         showOptionalIndicator,
                                     }: NumberFieldComponentProps) {
    // The currently inputted value in the text field. If this is not set, the original value is used.
    const [inputValue, setInputValue] = useState<string>();

    // The timeout reference for the debounce functionality.
    const debounceTimeoutRef = useRef<NodeJS.Timeout>(undefined);

    // The german string representation of the original value.
    const formattedOriginalValue = useMemo(() => {
        if (value != null) {
            if(typeof value as unknown === 'string'){
                return formatNumStringToGermanNum(value, decimalPlaces);
            } else {
                return formatNumToGermanNum(value, decimalPlaces);
            }
        }
        return '';
    }, [value, decimalPlaces]);

    // Handle user input. Check the pattern of the input.
    // This starts the debounce timeout if it is set or triggers the change otherwise.
    const handleChange = (event: ChangeEvent<HTMLInputElement>) => {
        const newValue = event.target.value;

        const allowedPattern = /^-?[0-9.,]*$/;
        if (!allowedPattern.test(newValue)) {
            return; // block invalid input
        }

        setInputValue(newValue);

        if (bufferInputUntilBlur) {
            return;
        }

        // Browser autofill also changes inputs without focus. No blur would commit their pending value before submitting.
        if (debounce && event.target === document.activeElement) {
            if (debounceTimeoutRef.current) {
                clearTimeout(debounceTimeoutRef.current);
            }
            debounceTimeoutRef.current = setTimeout(() => {
                triggerChange(newValue);
            }, debounce);
        } else {
            triggerChange(newValue);
        }
    };

    // Trigger the onChange event with the parsed value.
    const triggerChange = (val: string, formatAfter = false) => {
        const parsed = parseGermanNumber(val);
        if (!isNaN(parsed)) {
            const fixed = parseFloat(parsed.toFixed(decimalPlaces));
            onChange(fixed);

            if (formatAfter) {
                setInputValue(undefined);
            }
        } else {
            onChange(null);
            if (formatAfter) {
                setInputValue(undefined);
            }
        }
    };

    // Handle blur event (format value and trigger onChange)
    const handleBlur = () => {
        if (debounceTimeoutRef.current) {
            clearTimeout(debounceTimeoutRef.current);
        }

        if (inputValue == null) {
            return;
        }

        triggerChange(inputValue, true);

        if (onBlur) {
            const parsed = parseGermanNumber(inputValue);
            const finalValue = !isNaN(parsed) ? parseFloat(parsed.toFixed(decimalPlaces)) : null;
            onBlur(finalValue);
        }
    };

    // TODO: refactor into utility function
    const internalError = validateValue(inputValue, value, minValue, maxValue, decimalPlaces);
    const helperError = error ?? internalError;

    return (
        <FormField
            id={id}
            label={label}
            ariaLabel={ariaLabel}
            ariaDescribedBy={ariaDescribedBy}
            externalAction={externalAction}
            labelAction={labelAction}
            hint={hint}
            error={helperError}
            required={required}
            disabled={disabled}
            readOnly={readOnly}
            busy={busy}
            margin={margin}
            showOptionalIndicator={showOptionalIndicator}
            sx={sx}
        >
            {(fieldContext: FormFieldControlContext) => (
                <TextField
                    id={fieldContext.controlId}
                    label={undefined}
                    placeholder={placeholder}
                    variant="outlined"
                    margin="none"
                    fullWidth
                    required={required}
                    error={fieldContext.invalid}
                    helperText={undefined}
                    value={inputValue ?? formattedOriginalValue}
                    onChange={handleChange}
                    onBlur={handleBlur}
                    disabled={disabled ?? false}
                    size={size}
                    slotProps={{
                        input: {
                            endAdornment: suffix ? <InputAdornment position="end">{suffix}</InputAdornment> : undefined,
                            sx: [
                                formFieldInputRootSx,
                                ...(Array.isArray(controlSx) ? controlSx : [controlSx]),
                            ],
                            readOnly: readOnly || busy,
                        },
                        htmlInput: {
                            ...getNativeInputAriaProps(fieldContext),
                            style: {textAlign: 'right'},
                            inputMode: 'decimal',
                        },
                    }}
                />
            )}
        </FormField>
    );
}
