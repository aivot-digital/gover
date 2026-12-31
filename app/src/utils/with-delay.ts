export async function delayPromise<T>(promise: Promise<T>, delay = 500, options?: {delayOnError?: boolean}): Promise<T> {
    const start = performance.now();
    const waitForMinimum = async () => {
        const remaining = delay - (performance.now() - start);
        if (remaining > 0) {
            await new Promise<void>(resolve => setTimeout(resolve, Math.ceil(remaining)));
        }
    };

    if (options?.delayOnError) {
        return promise.finally(waitForMinimum);
    }

    const result = await promise;
    await waitForMinimum();
    return result;
}

export const withDelay = delayPromise;
