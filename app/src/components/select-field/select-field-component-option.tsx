import {type ReactNode} from 'react';

export type SelectFieldValue = string | number;

export interface SelectFieldComponentOption<T extends SelectFieldValue = string> {
    label: string;
    subLabel?: string;
    icon?: ReactNode;
    /** Shown as a heading in the combobox. Options of the same group must be adjacent. */
    groupLabel?: string;
    value: T;
}
