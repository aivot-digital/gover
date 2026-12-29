import {render, screen, within} from '@testing-library/react';
import {describe, expect, it, vi} from 'vitest';
import {ElementType} from '../../data/element-type/element-type';
import {createDerivedRuntimeElementData} from '../../models/element-data';
import {type FormLayoutElement} from '../../models/elements/form-layout-element';
import {AssetsApiService} from '../../modules/assets/assets-api-service';
import {generateElementWithDefaultValues} from '../../utils/generate-element-with-default-values';
import {GeneralInformationComponentView} from '../general-information/general-information.component.view';
import {SubmitComponentView} from '../submit/submit.component.view';
import {ViewDispatcherContextProvider, ViewDispatcherMode} from '../view-dispatcher/view-dispatcher.context';

vi.mock('../../hooks/use-app-dispatch', () => ({useAppDispatch: () => vi.fn()}));
vi.mock('../altcha/altcha-widget', () => ({AltchaWidget: () => null}));

function renderSection(type: ElementType.IntroductionStep | ElementType.SubmitStep, text: string, settings: Partial<FormLayoutElement> = {}) {
    const element = type === ElementType.IntroductionStep
        ? {...generateElementWithDefaultValues(type), teaserText: text}
        : {...generateElementWithDefaultValues(type), textPreSubmit: text};
    const rootElement: FormLayoutElement = {
        ...generateElementWithDefaultValues(ElementType.FormLayout),
        children: [element],
        additionalLogoSrc: 'logo-key',
        additionalLogoAlt: 'Förderverein',
        additionalLogoCaption: '© Beispiel',
        ...settings,
    };
    const props = {
        isBusy: false, isDeriving: false, setValue: vi.fn(), onBlur: vi.fn(),
        authoredElementValues: {}, onAuthoredElementValuesChange: vi.fn(), derivedData: createDerivedRuntimeElementData(),
        onDerive: vi.fn(), onEvent: vi.fn(), onResetErrors: vi.fn(), suppressErrors: false, derivationTriggerIdQueue: [],
    };
    return render(
        <ViewDispatcherContextProvider value={{
            mode: ViewDispatcherMode.Viewer,
            rootElement,
            allElements: [rootElement, element],
            rootAuthoredElementValues: {},
            rootDerivedData: props.derivedData,
        }}>
            {element.type === ElementType.IntroductionStep
                ? <GeneralInformationComponentView {...props} element={element}/>
                : <SubmitComponentView {...props} element={element}/>}
        </ViewDispatcherContextProvider>,
    );
}

describe.each([ElementType.IntroductionStep, ElementType.SubmitStep] as const)('additional logo in section %i', (type) => {
    it('shows the form logo and its visible credit together with the section text', () => {
        renderSection(type, 'Hinweis');
        expect(screen.getByText('Hinweis')).toBeVisible();
        const figure = within(screen.getByRole('figure'));
        expect(figure.getByRole('img', {name: 'Förderverein'})).toHaveAttribute('src', AssetsApiService.useAssetLink('logo-key'));
        expect(figure.getByText('© Beispiel', {selector: 'figcaption'})).toBeVisible();
    });

    it.each([
        [' ', {}],
        ['Hinweis', {additionalLogoSrc: null}],
        ['Hinweis', {additionalLogoAlt: '  '}],
    ] as const)('hides both logo and credit if text, source or alternative text is missing (%s, %j)', (text, settings) => {
        renderSection(type, text, settings);
        expect(screen.queryByRole('img', {name: 'Förderverein'})).not.toBeInTheDocument();
        expect(screen.queryByRole('figure')).not.toBeInTheDocument();
        expect(screen.queryByText('© Beispiel')).not.toBeInTheDocument();
        if (text.trim()) expect(screen.getByText(text)).toBeVisible();
    });

    it('keeps the logo visible without an optional caption', () => {
        renderSection(type, 'Hinweis', {additionalLogoCaption: '  '});
        expect(screen.getByRole('img', {name: 'Förderverein'})).toBeVisible();
        expect(screen.getByRole('figure').querySelector('figcaption')).toBeNull();
    });
});
