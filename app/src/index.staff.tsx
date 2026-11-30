// Must stay the first import, see init-sentry.ts.
import './init-sentry';
import reportWebVitals from './reportWebVitals';
import * as Sentry from '@sentry/react';

import './index.scss';
import 'simplebar-react/dist/simplebar.min.css';
import 'allotment/dist/style.css';
import {createRoot} from 'react-dom/client';
import {StaffShellRouter} from './shells/staff/staff-shell-router';

const rootElement = document.getElementById('root')!;
const root = createRoot(rootElement, {
    // Errors caught by error boundaries, including React Router's errorElement, never reach the global handlers.
    onCaughtError: Sentry.reactErrorHandler((error, errorInfo) => {
        console.error(error, errorInfo.componentStack);
    }),
});
root.render(
        <StaffShellRouter/>
);

// If you want to start measuring performance in your root, pass a function
// to log results (for example: reportWebVitals(console.log))
// or send to an analytics endpoint. Learn more: https://bit.ly/CRA-vitals
reportWebVitals(/*console.log*/);
