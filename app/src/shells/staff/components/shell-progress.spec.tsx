import {configureStore} from '@reduxjs/toolkit';
import {act, render, screen} from '@testing-library/react';
import {Provider} from 'react-redux';
import {afterEach, beforeEach, expect, it, vi} from 'vitest';
import {clearLoadingMessage, setLoadingMessage, shellReducer} from '../../../slices/shell-slice';
import {ShellProgress} from './shell-progress';

const loadingMessage = {message: 'Loading', estimatedTime: 1000, blocking: false};

function renderShellProgress() {
    const store = configureStore({reducer: {shell: shellReducer}});
    store.dispatch(setLoadingMessage(loadingMessage));

    const {unmount} = render(<Provider store={store}><ShellProgress /></Provider>);
    return {store, unmount};
}

beforeEach(() => {
    vi.useFakeTimers();
});

afterEach(() => {
    vi.clearAllTimers();
    vi.useRealTimers();
});

it('clears the progress interval and pending buffer reset on unmount', () => {
    const {store, unmount} = renderShellProgress();

    act(() => {
        store.dispatch(clearLoadingMessage());
    });
    expect(screen.queryByRole('progressbar')).not.toBeInTheDocument();
    expect(vi.getTimerCount()).toBe(2);

    unmount();

    expect(vi.getTimerCount()).toBe(0);
});

it('keeps updating progress when a new load begins before the buffer resets', () => {
    const {store} = renderShellProgress();

    act(() => {
        store.dispatch(clearLoadingMessage());
    });
    act(() => {
        vi.advanceTimersByTime(200);
        store.dispatch(setLoadingMessage(loadingMessage));
    });
    act(() => {
        vi.advanceTimersByTime(400);
    });

    expect(screen.getByRole('progressbar')).toHaveAttribute('aria-valuenow', '40');
});
