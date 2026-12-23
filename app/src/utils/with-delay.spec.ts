import {afterEach, beforeEach, expect, it, vi} from 'vitest';
import {withDelay} from './with-delay';

beforeEach(() => {
    vi.useFakeTimers();
    vi.setSystemTime(new Date('2026-01-01T00:00:00.900Z'));
});

afterEach(() => {
    vi.useRealTimers();
});

it('counts elapsed time across a second boundary towards the minimum', async () => {
    const done = vi.fn();
    const response = new Promise<string>(resolve => setTimeout(() => resolve('saved'), 200));
    const result = withDelay(response, 500, {delayOnError: true}).then(done);
    await vi.advanceTimersByTimeAsync(499);
    expect(done).not.toHaveBeenCalled();
    await vi.advanceTimersByTimeAsync(1);
    await result;
    expect(done).toHaveBeenCalledWith('saved');
});

it('waits for the same minimum on task errors and preserves the rejection', async () => {
    const error = new Error('upload failed');
    const failed = vi.fn();
    const result = withDelay(Promise.reject(error), 500, {delayOnError: true}).catch(failed);
    await vi.advanceTimersByTimeAsync(499);
    expect(failed).not.toHaveBeenCalled();
    await vi.advanceTimersByTimeAsync(1);
    await result;
    expect(failed).toHaveBeenCalledWith(error);
});

it('finishes a slow upload immediately and leaves other errors fast by default', async () => {
    const response = new Promise<string>(resolve => setTimeout(() => resolve('saved'), 1200));
    const result = withDelay(response, 500, {delayOnError: true});
    await vi.advanceTimersByTimeAsync(1200);
    await expect(result).resolves.toBe('saved');
    await expect(withDelay(Promise.reject(new Error('failed')))).rejects.toThrow('failed');
});
