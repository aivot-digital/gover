import {act, render, screen} from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import {afterEach, describe, expect, it, vi} from 'vitest';
import {ElementType} from '../../data/element-type/element-type';
import {createDerivedRuntimeElementData} from '../../models/element-data';
import {generateElementWithDefaultValues} from '../../utils/generate-element-with-default-values';
import {RichtextComponentEditor} from './richtext.component.editor';
import {RichtextComponentView} from './richtext.component.view';

vi.mock('../rich-text-input-component/rich-text-input-component', () => ({
    RichTextInputComponent: () => null,
}));

function renderText(collapseLongText?: boolean | null) {
    render(
        <RichtextComponentView
            element={{
                ...generateElementWithDefaultValues(ElementType.RichText),
                content: 'Erster **Absatz**\n\n[Weitere Informationen](https://example.org)',
                collapseLongText,
            }}
            authoredElementValues={{}}
            derivedData={createDerivedRuntimeElementData()}
            setValue={vi.fn()}
            onBlur={vi.fn()}
            onAuthoredElementValuesChange={vi.fn()}
            onDerive={vi.fn()}
            onEvent={vi.fn()}
            onResetErrors={vi.fn()}
            isBusy={false}
            isDeriving={false}
            suppressErrors={false}
            derivationTriggerIdQueue={[]}
        />,
    );
}

function mockHeights(scrollHeight: number, clientHeight: number) {
    vi.spyOn(HTMLElement.prototype, 'scrollHeight', 'get').mockReturnValue(scrollHeight);
    vi.spyOn(HTMLElement.prototype, 'clientHeight', 'get').mockReturnValue(clientHeight);
}

afterEach(() => vi.unstubAllGlobals());

describe('RichtextComponentEditor', () => {
    it('saves the optional shortening setting when selected', async () => {
        const onPatch = vi.fn();
        render(
            <RichtextComponentEditor
                element={generateElementWithDefaultValues(ElementType.RichText)}
                onPatch={onPatch}
                editable
                hasSummaryLayoutParent={false}
                scope="application"
            />,
        );

        const checkbox = screen.getByRole('checkbox', {name: 'Langen Text kürzen', checked: false});
        expect(checkbox).toHaveAccessibleDescription(/Höhe von fünf Textzeilen/);
        await userEvent.click(checkbox);

        expect(onPatch).toHaveBeenCalledWith({collapseLongText: true});
    });
});

describe('RichtextComponentView', () => {
    it.each([undefined, null, false])('shows the full text if shortening is %s', (setting) => {
        mockHeights(200, 100);
        renderText(setting);

        expect(screen.getByRole('link', {name: 'Weitere Informationen'})).toBeVisible();
        expect(screen.queryByRole('button', {name: 'Mehr anzeigen'})).not.toBeInTheDocument();
    });

    it('expands and collapses the formatted text without submitting the form', async () => {
        mockHeights(200, 100);
        renderText(true);
        const user = userEvent.setup();

        const toggle = screen.getByRole('button', {name: 'Mehr anzeigen', expanded: false});
        const content = document.getElementById(toggle.getAttribute('aria-controls')!);
        expect(toggle).toHaveAttribute('type', 'button');
        expect(content).toContainElement(screen.getByText('Absatz', {selector: 'strong'}));

        await user.click(toggle);

        expect(screen.getByRole('button', {name: 'Weniger anzeigen', expanded: true})).toHaveFocus();
        expect(content).toContainElement(screen.getByRole('link', {name: 'Weitere Informationen'}));

        await user.click(toggle);

        expect(screen.getByRole('button', {name: 'Mehr anzeigen', expanded: false})).toHaveFocus();
    });

    it('shows the toggle only when the text exceeds the preview after resizing', () => {
        let measure: () => void = () => undefined;
        vi.stubGlobal('ResizeObserver', class {
            constructor(callback: () => void) {
                measure = callback;
            }

            observe() {}
            disconnect() {}
        });
        mockHeights(100, 100);
        renderText(true);

        expect(screen.queryByRole('button', {name: 'Mehr anzeigen'})).not.toBeInTheDocument();

        mockHeights(120, 100);
        act(measure);

        expect(screen.getByRole('button', {name: 'Mehr anzeigen', expanded: false})).toBeVisible();
    });

    it('expands when a link below the preview receives keyboard focus', async () => {
        mockHeights(200, 100);
        renderText(true);
        const link = screen.getByRole('link', {name: 'Weitere Informationen'});
        vi.spyOn(link, 'getBoundingClientRect').mockReturnValue(new DOMRect(0, 120, 100, 20));

        await userEvent.tab();

        expect(link).toHaveFocus();
        expect(screen.getByRole('button', {name: 'Weniger anzeigen', expanded: true})).toBeVisible();
    });
});
