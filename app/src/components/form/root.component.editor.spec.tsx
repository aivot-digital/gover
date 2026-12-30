import {fireEvent, render, screen, within} from '@testing-library/react';
import {expect, it, vi} from 'vitest';
import {ElementType} from '../../data/element-type/element-type';
import {generateElementWithDefaultValues} from '../../utils/generate-element-with-default-values';
import {normalizeElementDefinition} from '../../utils/normalize-element-definition';
import {DEFAULT_SUBMISSION_CONFIRMATION_TEXT} from '../submitted/default-submission-confirmation-text';
import {RootComponentEditor} from './root.component.editor';

const dispatch = vi.hoisted(() => vi.fn());
vi.mock('../../hooks/use-app-dispatch', () => ({useAppDispatch: () => dispatch}));
vi.mock('../../modules/departments/services/v-department-shadowed-api-service', () => ({
    VDepartmentShadowedApiService: class {
        async listAllOrdered() {
            return {content: []};
        }
    },
}));
vi.mock('../../modules/departments/components/department-select-field', () => ({DepartmentSelectField: () => null}));
const retrieveByKey = vi.hoisted(() => vi.fn());
vi.mock('../../modules/assets/assets-api-service', () => ({
    AssetsApiService: class {
        retrieveByKey = retrieveByKey;
        async retrieveStorageProvider() {
            return {name: 'Bilder'};
        }
    },
}));
vi.mock('../../dialogs/select-asset-dialog/select-asset-dialog', () => ({
    SelectAssetDialog: ({show, title, onSelect}: {show: boolean; title: string; onSelect: (key: string) => void}) =>
        show ? <button onClick={() => onSelect('new-logo')}>{title}</button> : null,
}));

vi.mock('../../app-info', () => ({AppInfo: {mode: 'staff'}}));

function renderEditor(form = generateElementWithDefaultValues(ElementType.FormLayout)) {
    const onPatch = vi.fn();
    render(
        <RootComponentEditor
            element={form}
            onPatch={onPatch}
            editable
            hasSummaryLayoutParent={false}
            scope="application"
        />,
    );
    return onPatch;
}

it('shows the departments after the directory setting and introduces the logo before the confirmation page', () => {
    renderEditor();

    const directory = screen.getByRole('checkbox', {name: /Im öffentlichen Formularverzeichnis anzeigen/});
    const departments = screen.getByRole('heading', {name: 'Organisationseinheiten im Formular', level: 5});
    const logo = screen.getByRole('heading', {name: 'Ergänzendes Logo', level: 5});
    const confirmation = screen.getByRole('heading', {name: 'Bestätigungsseite', level: 5});
    expect(directory).toAppearBefore(departments);
    expect(departments).toAppearBefore(logo);
    expect(logo).toAppearBefore(confirmation);

    const section = within(logo.closest('section')!);
    const introduction = section.getByText(/Kurzbeschreibung und beim Text vor der Übermittlung/);
    expect(introduction).toHaveTextContent('den jeweiligen Abschnitt hinzufügen und den Text hinterlegen');
    expect(introduction).toHaveTextContent('Auf der Bestätigungsseite erscheint es nur bei einem eigenen Text.');
    const picker = section.getByRole('button', {name: 'Bilddatei – optional Kein Logo ausgewählt'});
    expect(introduction).toAppearBefore(picker);
    expect(section.getByRole('button', {name: 'Bilddatei: Auswahl entfernen'})).toBeDisabled();
});

it('allows the toolbars of both half-width editors to wrap when space is limited', async () => {
    renderEditor();
    const toolbars = await screen.findAllByRole('toolbar');
    expect(toolbars).toHaveLength(2);
    for (const toolbar of toolbars) {
        expect(toolbar).toHaveStyle({flexWrap: 'wrap', height: 'auto'});
    }
});

it('explains the optional override and previews the default without populating the editor', async () => {
    const onPatch = renderEditor();

    const confirmation = within(screen.getByRole('heading', {name: 'Bestätigungsseite', level: 5}).closest('section')!);
    expect(confirmation.queryByRole('button', {name: /Bilddatei/})).not.toBeInTheDocument();
    const editor = await confirmation.findByRole('textbox', {name: 'Text nach der Übermittlung – optional'});
    expect(editor).toHaveAccessibleDescription(
        'Lassen Sie dieses Feld leer, um den Standardtext auf der Bestätigungsseite zu verwenden. Ein eigener Text ersetzt ihn.',
    );
    const preview = confirmation.getByText(DEFAULT_SUBMISSION_CONFIRMATION_TEXT);
    expect(preview).not.toBeVisible();
    fireEvent.click(confirmation.getByText('Standardtext anzeigen'));
    expect(preview).toBeVisible();
    expect(editor).not.toHaveTextContent(DEFAULT_SUBMISSION_CONFIRMATION_TEXT);
    expect(onPatch).not.toHaveBeenCalled();
});

it('edits the public logo, alternative text and visible credit on the form', async () => {
    retrieveByKey.mockResolvedValue({storageProviderId: 3, filename: 'Logo.svg', pathFromRoot: '/Logo.svg'});
    const form = generateElementWithDefaultValues(ElementType.FormLayout);
    form.additionalLogoSrc = '/api/public/assets/old-logo/';
    const onPatch = renderEditor(form);

    const logo = within(screen.getByRole('heading', {name: 'Ergänzendes Logo', level: 5}).closest('section')!);
    const selector = await logo.findByRole('button', {name: 'Bilddatei – optional Logo.svg'});
    expect(retrieveByKey).toHaveBeenCalledWith('old-logo');
    fireEvent.click(selector);
    fireEvent.click(logo.getByRole('button', {name: 'Ergänzendes Logo auswählen'}));
    expect(onPatch).toHaveBeenCalledWith({additionalLogoSrc: 'new-logo'});
    const alt = logo.getByRole('textbox', {name: /Alternativtext für das ergänzende Logo/});
    expect(alt).toHaveAttribute('aria-invalid', 'true');
    fireEvent.change(alt, {target: {value: 'Förderverein'}});
    expect(onPatch).toHaveBeenCalledWith({additionalLogoAlt: 'Förderverein'});
    const caption = logo.getByRole('textbox', {name: /Bildbeschreibung für das ergänzende Logo/});
    expect(caption).toHaveAccessibleDescription(/Urheberangaben/);
    fireEvent.change(caption, {target: {value: '© Verein'}});
    expect(onPatch).toHaveBeenCalledWith({additionalLogoCaption: '© Verein'});
});

it.each([
    ['/logo.svg', '/logo.svg'],
    ['https://example.org/logo.svg?v=2', 'https://example.org/logo.svg'],
    ['/api/public/assets/3/files/logo.svg', '/api/public/assets/3/files/logo.svg'],
    ['data:image/svg+xml;base64,PHN2Zy8+', 'Logo hinterlegt'],
])('can clear a migrated logo without a file key after removing the introduction (%s)', (source, label) => {
    const intro = {...generateElementWithDefaultValues(ElementType.IntroductionStep),
        initiativeLogoLink: source, initiativeName: 'Förderverein'};
    const form = normalizeElementDefinition({...generateElementWithDefaultValues(ElementType.FormLayout), children: [intro]});
    const onPatch = renderEditor({...form, children: []});

    expect(screen.getByRole('button', {name: 'Bilddatei – optional ' + label})).toBeInTheDocument();
    expect(retrieveByKey).not.toHaveBeenCalled();
    fireEvent.click(screen.getByRole('button', {name: 'Bilddatei: Auswahl entfernen'}));
    expect(onPatch).toHaveBeenCalledExactlyOnceWith({additionalLogoSrc: null});
});
