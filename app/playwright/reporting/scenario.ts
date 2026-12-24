import {test, type Locator, type Page} from '@playwright/test';

// Callers opt in only for reviewed, synthetic content. Never capture the surrounding page on failure.
async function evidence(page: Page, region: Locator, title: string) {
    const info = test.info();
    const base = info.project.use.baseURL;
    if (!base || page.isClosed() || region.page() !== page) return;
    const url = new URL(page.url());
    if (url.origin !== new URL(base).origin || /login|auth|realms|account/i.test(url.pathname)) return;
    if (await page.locator('input[type=password], #kc-login').count()) return;
    if (!await region.isVisible()) return;
    const body = await region.screenshot({
        timeout: 2000, animations: 'disabled', caret: 'hide',
        mask: [region.locator('input, textarea, iframe, img, video, canvas, [contenteditable], [data-private], a[href*="token"]')],
    });
    if (page.url() === url.href) await info.attach(`QA · ${title}`, {body, contentType: 'image/png'});
}

export async function checkStep(page: Page, title: string, region: Locator, action?: () => Promise<void>) {
    await test.step(title, async () => {
        // A disappearing control is not a test failure. Never retry the interaction for a screenshot.
        await evidence(page, region, title).catch(() => undefined);
        if (action) await action();
    });
}

export async function press(page: Page | Locator, name: string) {
    const button = page.getByRole('button', {name, exact: true});
    await checkStep(button.page(), `Select “${name}”`, button, () => button.click());
}
