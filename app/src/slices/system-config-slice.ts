import {createSlice, PayloadAction} from '@reduxjs/toolkit';
import {type RootState} from '../store.staff';
import {SystemConfigResponseDto as SystemConfig} from '../modules/configs/dtos/system-config-response-dto';


export type SystemConfigMap = Record<string, string>;

const initialState: SystemConfigMap = {};

// The API delivers config values in the type of their definition, for example a boolean for a checkbox. The store
// keeps every value as text, because its readers compare against texts such as 'true'.
function storeSystemConfigValue(state: SystemConfigMap, key: string, value: SystemConfig['value']): void {
    if (value == null) {
        // An unset value must not turn into the text "null", which readers would take for a set value.
        delete state[key];
    } else {
        state[key] = String(value);
    }
}

export const systemConfigSlice = createSlice({
    name: 'systemConfig',
    initialState,
    reducers: {
        setSystemConfigs: (state, action: PayloadAction<SystemConfig[]>) => {
            action.payload.forEach((config) => {
                storeSystemConfigValue(state, config.key, config.value);
            });
        },
        setSystemConfigsFromMap: (state, action: PayloadAction<Record<string, any> | null | undefined>) => {
            if (action.payload == null) {
                return;
            }

            for (const [key, value] of Object.entries(action.payload)) {
                storeSystemConfigValue(state, key, value);
            }
        },
        setSystemConfig: (state, action: PayloadAction<SystemConfig>) => {
            storeSystemConfigValue(state, action.payload.key, action.payload.value);
        },
    },
});

export const {
    setSystemConfigs,
    setSystemConfig,
    setSystemConfigsFromMap,
} = systemConfigSlice.actions;

export const selectSystemConfig = (state: RootState) => state.systemConfig;
export const selectSystemConfigValue = (key: string) => (state: RootState) => state.systemConfig[key];
export const selectBooleanSystemConfigValue = (key: string) => (state: RootState) => state.systemConfig[key] === 'true';

export const systemConfigReducer = systemConfigSlice.reducer;
