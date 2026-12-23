/** A field can occur once per row, including in nested lists. Keep ordinary field IDs unchanged. */
export function elementAnchorId(elementId: string, rowKeys: (string | number)[] = []): string {
    return rowKeys.length ? `${elementId}-rows-${encodeURIComponent(JSON.stringify(rowKeys))}` : elementId;
}

// A section with sticky navigation can handle the jump itself, including focus and highlighting.
export const ELEMENT_ANCHOR_EVENT = 'prosuna:element-anchor';

export function elementAnchorControl(target: HTMLElement) {
    return target.querySelector<HTMLElement>(
        'input:not([type="hidden"]):enabled, textarea:enabled, select:enabled, [role="combobox"]:not([aria-disabled="true"]), [contenteditable="true"]',
    );
}

export function focusElementAnchor(target: HTMLElement, control: HTMLElement | null) {
    if (control) {
        control.focus({preventScroll: true});
        if (document.activeElement === control) return;
    }
    if (!target.hasAttribute('tabindex')) target.tabIndex = -1;
    target.focus({preventScroll: true});
}

export function followElementAnchor(id: string) {
    const target = document.getElementById(id);
    if (!target || !target.dispatchEvent(new Event(ELEMENT_ANCHOR_EVENT, {bubbles: true, cancelable: true}))) {
        return;
    }
    target.scrollIntoView?.({behavior: 'smooth', block: 'start'});
    focusElementAnchor(target, elementAnchorControl(target));
}
