import {useState} from 'react';
import Category from '@aivot/mui-material-symbols-400-n25-outlined/Category';
import {getCatalogIcon} from '../../data/step-icons';
import {IconPickerDialog} from '../../dialogs/icon-picker-dialog/icon-picker-dialog';
import {useNormalizedReactId} from '../../hooks/use-normalized-react-id';
import {DialogSelectionField, type DialogSelectionFieldProps} from '../form-field';

interface IconPickerFieldProps extends Pick<DialogSelectionFieldProps,
    'label' | 'hint' | 'error' | 'required' | 'disabled' | 'readOnly' | 'busy'> {
    value?: string | null;
    onChange: (value: string | null) => void;
}

export function IconPickerField({value, onChange, ...field}: IconPickerFieldProps) {
    const [open, setOpen] = useState(false);
    const dialogId = `icon-picker-${useNormalizedReactId()}`;
    const selected = getCatalogIcon(value);
    const Icon = selected?.def ?? Category;
    const canEdit = !field.disabled && !field.readOnly && !field.busy;

    return (
        <>
            <DialogSelectionField
                {...field}
                open={open && canEdit}
                dialogId={dialogId}
                hasValue={Boolean(value)}
                primaryText={selected?.label ?? (value ? 'Symbol nicht verfügbar' : 'Symbol auswählen')}
                leadingVisual={<Icon color="action"/>}
                onOpen={() => setOpen(true)}
                onClear={() => onChange(null)}
            />
            {open && canEdit && (
                <IconPickerDialog
                    open
                    dialogId={dialogId}
                    title="Symbol auswählen"
                    showLabels
                    autoSelect
                    selectedIconId={selected?.id}
                    onSelect={onChange}
                    onClose={() => setOpen(false)}
                />
            )}
        </>
    );
}
