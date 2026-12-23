import {useId, useState} from 'react';
import {ListItemIcon, ListItemText, Menu, MenuItem} from '@mui/material';
import FilterAlt from '@aivot/mui-material-symbols-400-n25-outlined/FilterAlt';
import CheckBox from '@aivot/mui-material-symbols-400-n25-outlined/CheckBox';
import CheckBoxOutlineBlank from '@aivot/mui-material-symbols-400-n25-outlined/CheckBoxOutlineBlank';
import {IconButton} from '../../../components/icon-button/icon-button';

export function ProcessListFilterMenu({tasks, includeTests, includeLocked, onChange}: {
    tasks: boolean;
    includeTests: boolean;
    includeLocked: boolean;
    onChange: (key: 'includeTests' | 'includeLocked', include: boolean) => void;
}) {
    const id = useId();
    const [anchor, setAnchor] = useState<HTMLElement | null>(null);
    const open = anchor != null;
    const options = [
        {key: 'includeTests', checked: includeTests, label: tasks ? 'Testaufgaben' : 'Testvorgänge'},
        {key: 'includeLocked', checked: includeLocked, label: tasks ? 'Aufgaben gesperrter Vorgänge' : 'Gesperrte Vorgänge'},
    ] as const;
    const hidden = options.filter(option => !option.checked);
    const filtered = hidden.length > 0;
    const tooltip = filtered
        ? `Weitere Filter: ${hidden.map(option => `${option.label} ausgeblendet`).join(' · ')}`
        : 'Weitere Filter';

    return (
        <>
            <IconButton
                buttonProps={{
                    id,
                    'aria-label': tooltip,
                    'aria-haspopup': 'menu',
                    'aria-controls': open ? `${id}-menu` : undefined,
                    'aria-expanded': open,
                    color: filtered ? 'primary' : 'default',
                    onClick: (event) => setAnchor(event.currentTarget),
                }}
                tooltipProps={{title: tooltip}}
                badgeProps={{variant: 'dot', color: 'primary', invisible: !filtered}}
            >
                <FilterAlt />
            </IconButton>
            <Menu
                anchorEl={anchor}
                open={open}
                onClose={() => setAnchor(null)}
                slotProps={{list: {id: `${id}-menu`, 'aria-labelledby': id}}}
            >
                {options.map(({key, checked, label}) => (
                    <MenuItem
                        key={key}
                        role="menuitemcheckbox"
                        aria-checked={checked}
                        onClick={() => {
                            onChange(key, !checked);
                            setAnchor(null);
                        }}
                    >
                        <ListItemIcon>
                            {checked ? <CheckBox fontSize="small" /> : <CheckBoxOutlineBlank fontSize="small" />}
                        </ListItemIcon>
                        <ListItemText>{label} anzeigen</ListItemText>
                    </MenuItem>
                ))}
            </Menu>
        </>
    );
}
