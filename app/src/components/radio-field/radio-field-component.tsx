import {
    FormControlLabel,
    FormHelperText,
    Radio,
    RadioGroup,
    type SxProps,
    type Theme,
    ToggleButton,
    ToggleButtonGroup,
} from '@mui/material';
import {formFieldHelperTextSx} from '../../theming/form-field-tokens';
import {isStringNullOrEmpty} from '../../utils/string-utils';
import {type SelectFieldComponentOption} from '../select-field/select-field-component-option';
import {
    FormFieldGroup,
    type FormFieldGroupContext,
    type FormFieldGroupLayoutProps,
} from '../form-field';

export interface RadioFieldComponentProps extends FormFieldGroupLayoutProps {
    label: string;
    value?: string | undefined | null;
    onChange: (val: string | null) => void;
    options: SelectFieldComponentOption[] | undefined | null;
    error?: string | undefined | null;
    hint?: string | undefined | null;
    readOnly?: boolean;
    disabled?: boolean | undefined | null;
    busy?: boolean | undefined | null;
    required?: boolean | undefined | null;
    displayInline?: boolean | undefined | null;
    toggleButtons?: boolean | undefined | null;
    controlSx?: SxProps<Theme>;
}

export function RadioFieldComponent(props: RadioFieldComponentProps) {
    const {
        id,
        ariaDescribedBy,
        label,
        externalAction,
        labelAction,
        value,
        onChange,
        options = [],
        error,
        hint,
        disabled = false,
        readOnly = false,
        busy = false,
        required = false,
        displayInline = false,
        toggleButtons = false,
        margin = 'normal',
        sx,
        controlSx,
        showOptionalIndicator,
    } = props;
    const isInteractionDisabled = Boolean(disabled || busy || readOnly);
    const controlSxArray = Array.isArray(controlSx) ? controlSx : [controlSx];

    return (
        <FormFieldGroup
            id={id}
            label={label}
            ariaDescribedBy={ariaDescribedBy}
            externalAction={externalAction}
            labelAction={labelAction}
            hint={hint}
            error={error}
            disabled={Boolean(disabled)}
            readOnly={readOnly}
            busy={Boolean(busy)}
            required={Boolean(required)}
            margin={margin}
            showOptionalIndicator={showOptionalIndicator}
            sx={sx}
        >
            {(fieldContext: FormFieldGroupContext) => toggleButtons ? (
                <ToggleButtonGroup
                    role="presentation"
                    exclusive
                    value={value ?? null}
                    onChange={(_, newValue: string | null) => {
                        if (!isInteractionDisabled) {
                            onChange(isStringNullOrEmpty(newValue) ? null : newValue);
                        }
                    }}
                    fullWidth={!displayInline}
                    sx={[
                        {
                            alignSelf: displayInline ? 'flex-start' : undefined,
                            '& .MuiToggleButton-root': {
                                textTransform: 'none',
                            },
                        },
                        ...controlSxArray,
                    ]}
                >
                    {(options ?? []).map((option) => (
                        <ToggleButton
                            key={option.value}
                            value={option.value}
                            disabled={isInteractionDisabled}
                            size="small"
                        >
                            {option.label}
                        </ToggleButton>
                    ))}
                </ToggleButtonGroup>
            ) : (
                <RadioGroup
                    role="presentation"
                    name={`${fieldContext.groupId}-options`}
                    value={value ?? ''}
                    onChange={(event) => {
                        if (isInteractionDisabled) {
                            return;
                        }

                        if (isStringNullOrEmpty(event.target.value)) {
                            onChange(null);
                        } else {
                            onChange(event.target.value ?? '');
                        }
                    }}
                    row={Boolean(displayInline)}
                    sx={controlSxArray}
                >
                    {!required && (
                        <FormControlLabel
                            value=""
                            control={<Radio/>}
                            label="Keine Auswahl"
                            disabled={isInteractionDisabled}
                            sx={{
                                fontStyle: 'italic',
                                mr: displayInline ? 3 : undefined,
                            }}
                        />
                    )}

                    {(options ?? []).map((option, index) => {
                        const hasSubLabel = !isStringNullOrEmpty(option.subLabel);
                        const optionId = `${fieldContext.groupId}-option-${index}`;
                        const labelId = `${optionId}-label`;
                        const descriptionId = `${optionId}-description`;

                        return (
                            <FormControlLabel
                                key={option.value}
                                value={option.value}
                                control={(
                                    <Radio
                                        slotProps={hasSubLabel ? {
                                            input: {'aria-labelledby': labelId, 'aria-describedby': descriptionId},
                                        } : undefined}
                                    />
                                )}
                                label={hasSubLabel ? (
                                    <>
                                        <span id={labelId}>{option.label}</span>
                                        <FormHelperText
                                            component="span"
                                            id={descriptionId}
                                            disabled={isInteractionDisabled}
                                            sx={{...formFieldHelperTextSx, display: 'block', mt: 0.25}}
                                        >
                                            {option.subLabel}
                                        </FormHelperText>
                                    </>
                                ) : option.label}
                                disabled={isInteractionDisabled}
                                sx={{
                                    ...(displayInline ? {mr: 3} : {}),
                                    ...(hasSubLabel ? {alignItems: 'flex-start', minWidth: 0} : {}),
                                    '& .MuiFormControlLabel-label': {
                                        ...(hasSubLabel ? {py: 1, minWidth: 0} : {}),
                                        wordBreak: 'break-word',
                                        whiteSpace: 'normal',
                                    },
                                }}
                            />
                        );
                    })}
                </RadioGroup>
            )}
        </FormFieldGroup>
    );
}
