// Must stay the first import, see init-sentry.ts.
import './init-sentry';
import * as Sentry from '@sentry/react';

import './index.scss';
import {createRoot} from 'react-dom/client';
import {CustomerShellRouter} from './shells/customer/customer-shell-router';


const rootElement = document.getElementById('root')!;
const root = createRoot(rootElement, {
    // Errors caught by error boundaries, including React Router's errorElement, never reach the global handlers.
    onCaughtError: Sentry.reactErrorHandler((error, errorInfo) => {
        console.error(error, errorInfo.componentStack);
    }),
});
root.render(<CustomerShellRouter />);
