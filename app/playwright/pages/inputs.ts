import {expect, test, type Locator, type Page} from '@playwright/test';

type Scope = Page | Locator;

export function escaped(text: string): string {
    return text.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
}

export function textInput(scope: Scope, label: string): Locator {
    return scope.getByRole('textbox', {name: new RegExp(`^${escaped(label)}(?: – optional)?$`)});
}

export async function fillText(scope: Scope, label: string, value: string): Promise<void> {
    const input = textInput(scope, label);
    await expect(input).toBeEditable();
    await test.step(`Edit “${label}” and leave the field`, async () => {
        await input.fill(value);
        await input.blur();
    });
}
