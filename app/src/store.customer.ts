import {configureStore} from '@reduxjs/toolkit';
import {appReducer} from './slices/app-slice';
import {setSystemConfigsFromMap, systemConfigReducer} from './slices/system-config-slice';
import {stepperReducer} from './slices/stepper-slice';
import {identityReducer} from './slices/identity-slice';
import {shellReducer} from './slices/shell-slice';
import {authReducer} from './slices/auth-slice';
import {adminSettingsReducer} from './slices/admin-settings-slice';

export const store = configureStore({
    reducer: {
        auth: authReducer,
        adminSettings: adminSettingsReducer,
        identity: identityReducer,
        app: appReducer,
        systemConfig: systemConfigReducer,
        stepper: stepperReducer,
        shell: shellReducer,
    },
    preloadedState: {
        // The public system configs are delivered with the app config. The listing page, the form footer and the
        // legal dialogs read them from the store, so they have to be available from the first render.
        systemConfig: systemConfigReducer(undefined, setSystemConfigsFromMap(AppConfig.systemConfigs)),
    },
});
