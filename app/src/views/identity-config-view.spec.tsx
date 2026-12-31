import {act, fireEvent, render, screen, waitFor, within} from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import type {ReactNode} from 'react';
import {beforeEach, describe, expect, it, vi} from 'vitest';
import {ElementType} from '../data/element-type/element-type';
import {createDerivedRuntimeElementData} from '../models/element-data';
import type {IdentityConfigElement, IdentityConfigElementSlot} from '../models/elements/form/input/identity-config-element';
import {InputVariableSource} from '../models/input-mode';
import {ConfirmProvider} from '../providers/confirm-provider';
import {generateElementWithDefaultValues} from '../utils/generate-element-with-default-values';
import {
    ViewDispatcherContextProvider,
    ViewDispatcherMode,
} from '../components/view-dispatcher/view-dispatcher.context';
import {IdentityConfigView} from './identity-config-view';
import {IdentityProviderType} from '../modules/identity/enums/identity-provider-type';
import type {IdentityProviderListDTO} from '../modules/identity/models/identity-provider-list-dto';

// The variable picker's copy action uses the app dispatch; these view tests render without a Redux store.
vi.mock('../hooks/use-app-dispatch', () => ({useAppDispatch: () => vi.fn()}));

const mocks = vi.hoisted(() => ({
    providers: [] as IdentityProviderListDTO[],
    listAll: vi.fn<() => Promise<{content: IdentityProviderListDTO[]}>>(),
}));

vi.mock('../modules/identity/identity-providers-api-service', () => ({
    IdentityProvidersApiService: class {
        listAll() {
            return mocks.listAll();
        }
    },
}));

describe('IdentityConfigView', () => {
    beforeEach(() => {
        mocks.providers = [];
        mocks.listAll.mockReset().mockImplementation(() => Promise.resolve({content: mocks.providers}));
    });

    describe('empty provider selection', () => {
        const emptyNotice = 'Derzeit sind keine Identitätsanbieter aktiv. Daher stehen keine Anbieter zur Auswahl.';
        const provider: IdentityProviderListDTO = {
            key: 'service-account',
            metadataIdentifier: 'service-account',
            type: IdentityProviderType.Custom,
            name: 'Servicekonto',
            description: '',
            iconAssetKey: null,
            attributes: [],
            isEnabled: false,
            isTestProvider: false,
        };

        async function openProviderSelection(overrides: Partial<IdentityConfigElementSlot> = {}) {
            const user = userEvent.setup();
            const setValue = vi.fn();

            render(
                <TestViewDispatcherProvider>
                    <ConfirmProvider>
                        <IdentityConfigView
                            element={{
                                type: ElementType.IdentityConfigElement,
                                id: 'identity-config',
                                label: 'Benötigte Identitäten',
                            } as IdentityConfigElement}
                            value={[{
                                id: 'applicant',
                                title: 'Antragstellende Person',
                                description: null,
                                allowsMail: false,
                                isOptional: false,
                                options: [],
                                ...overrides,
                            }]}
                            setValue={setValue}
                            onBlur={vi.fn()}
                            errors={null}
                            isBusy={false}
                            isDeriving={false}
                            authoredElementValues={{}}
                            onAuthoredElementValuesChange={vi.fn()}
                            derivedData={createDerivedRuntimeElementData()}
                            onDerive={async () => createDerivedRuntimeElementData()}
                            onEvent={async () => undefined}
                            onResetErrors={vi.fn()}
                            suppressErrors={false}
                            derivationTriggerIdQueue={[]}
                        />
                    </ConfirmProvider>
                </TestViewDispatcherProvider>,
            );

            await user.click(screen.getByText('Antragstellende Person').closest('button')!);
            expect(screen.getByText('Aktive Identitätsanbieter')).toBeVisible();
            return {user, setValue};
        }

        it.each([
            {name: 'no providers exist', providers: [], allowsMail: false},
            {name: 'only unselected disabled providers exist', providers: [provider], allowsMail: false},
            {name: 'email is allowed without providers', providers: [], allowsMail: true},
        ])('explains the empty selection when $name', async ({providers, allowsMail}) => {
            mocks.providers = providers;
            await openProviderSelection({allowsMail});

            expect(await screen.findByRole('alert')).toHaveTextContent(emptyNotice);
            expect(screen.queryByRole('switch', {name: 'Servicekonto'})).not.toBeInTheDocument();
            expect(screen.getByRole('switch', {name: 'E-Mail-Adresse zulassen'})).toHaveProperty('checked', allowsMail);
        });

        it('always requires the confirmation while allowed email addresses are set', async () => {
            const {user, setValue} = await openProviderSelection({allowsMail: true, isOptional: true});
            const confirmation = screen.getByRole('switch', {name: 'E-Mail-Adresse bestätigen lassen'});
            expect(confirmation).not.toBeChecked();
            expect(confirmation).toBeEnabled();

            await user.type(screen.getByRole('combobox', {name: /Erlaubte E-Mail-Adressen/}), '*@beispiel.de{Enter}');

            expect(confirmation).toBeChecked();
            expect(confirmation).toBeDisabled();
            expect(screen.getByText(/Diese Identität ist optional/)).toBeVisible();
            await user.click(screen.getByRole('button', {name: 'Übernehmen'}));
            expect(setValue).toHaveBeenCalledWith([expect.objectContaining({allowedMailAddresses: ['*@beispiel.de']})]);
        });

        it('hides the email address settings while email addresses are not allowed', async () => {
            await openProviderSelection({allowsMail: false, allowedMailAddresses: ['*@beispiel.de']});

            expect(screen.queryByRole('switch', {name: 'E-Mail-Adresse bestätigen lassen'})).not.toBeInTheDocument();
            expect(screen.queryByRole('combobox', {name: /Erlaubte E-Mail-Adressen/})).not.toBeInTheDocument();
        });

        it('offers an active provider without an empty notice', async () => {
            mocks.providers = [{...provider, isEnabled: true}];
            await openProviderSelection();

            expect(await screen.findByRole('switch', {name: 'Servicekonto'})).toBeEnabled();
            expect(screen.queryByText(emptyNotice)).not.toBeInTheDocument();
        });

        it('keeps a selected disabled provider removable and shows the notice after removal', async () => {
            mocks.providers = [provider];
            const {user, setValue} = await openProviderSelection({
                options: [{identityProviderKey: provider.key, additionalScopes: []}],
            });

            const selectedProvider = await screen.findByRole('switch', {name: 'Servicekonto'});
            expect(selectedProvider).toBeChecked();
            expect(selectedProvider).toBeEnabled();
            expect(screen.queryByText(emptyNotice)).not.toBeInTheDocument();

            await user.click(selectedProvider);

            expect(screen.queryByRole('switch', {name: 'Servicekonto'})).not.toBeInTheDocument();
            expect(screen.getByRole('alert')).toHaveTextContent(emptyNotice);
            await user.click(screen.getByRole('button', {name: 'Übernehmen'}));
            expect(setValue).toHaveBeenCalledWith([expect.objectContaining({options: []})]);
        });

        it('waits for providers to load before showing an empty notice', async () => {
            let resolveProviders!: (response: {content: IdentityProviderListDTO[]}) => void;
            mocks.listAll.mockReturnValue(new Promise((resolve) => {
                resolveProviders = resolve;
            }));
            await openProviderSelection();

            expect(screen.queryByText(emptyNotice)).not.toBeInTheDocument();
            expect(screen.getByRole('switch', {name: 'E-Mail-Adresse zulassen'})).toBeDisabled();

            await act(async () => {
                resolveProviders({content: []});
            });

            expect(await screen.findByRole('alert')).toHaveTextContent(emptyNotice);
        });

        it('preserves a provider loading error without claiming no providers are active', async () => {
            mocks.listAll.mockRejectedValue(new Error('Network error'));
            await openProviderSelection();

            expect(await screen.findByText('Beim Abruf der Identitätsanbieter ist ein unbekannter Fehler aufgetreten.')).toBeInTheDocument();
            expect(within(screen.getByRole('dialog')).queryByRole('alert')).not.toBeInTheDocument();
            expect(screen.queryByText(emptyNotice)).not.toBeInTheDocument();
        });
    });

    it('offers only enabled identity providers and keeps a selected disabled one removable', async () => {
        const user = userEvent.setup();
        const createProvider = (key: string, name: string, isEnabled: boolean) => ({
            key,
            metadataIdentifier: key,
            type: IdentityProviderType.Custom,
            name,
            description: '',
            iconAssetKey: null,
            attributes: [],
            isEnabled,
            isTestProvider: false,
        });
        mocks.providers = [
            createProvider('enabled', 'Servicekonto', true),
            createProvider('disabled', 'Altes Servicekonto', false),
            createProvider('disabled-selected', 'Unternehmenskonto', false),
        ];
        const setValue = vi.fn();
        const element = {
            type: ElementType.IdentityConfigElement,
            id: 'identity-config',
            label: 'Benötigte Identitäten',
            required: false,
            disabled: false,
        } as IdentityConfigElement;

        render(
            <TestViewDispatcherProvider>
                <ConfirmProvider>
                    <IdentityConfigView
                        element={element}
                        value={[{
                            id: 'applicant',
                            title: 'Antragstellende Person',
                            description: null,
                            allowsMail: false,
                            isOptional: false,
                            options: [{identityProviderKey: 'disabled-selected', additionalScopes: []}],
                        }]}
                        setValue={setValue}
                        onBlur={vi.fn()}
                        errors={null}
                        isBusy={false}
                        isDeriving={false}
                        authoredElementValues={{}}
                        onAuthoredElementValuesChange={vi.fn()}
                        derivedData={createDerivedRuntimeElementData()}
                        onDerive={async () => createDerivedRuntimeElementData()}
                        onEvent={async () => undefined}
                        onResetErrors={vi.fn()}
                        suppressErrors={false}
                        derivationTriggerIdQueue={[]}
                    />
                </ConfirmProvider>
            </TestViewDispatcherProvider>,
        );

        const editButton = screen.getByText('Antragstellende Person').closest('button')!;
        await waitFor(() => expect(editButton).toBeEnabled());
        await user.click(editButton);

        expect(await screen.findByRole('switch', {name: 'Servicekonto'})).not.toBeChecked();
        expect(screen.queryByRole('switch', {name: 'Altes Servicekonto'})).not.toBeInTheDocument();
        const disabledSelected = screen.getByRole('switch', {name: 'Unternehmenskonto'});
        expect(disabledSelected).toBeChecked();
        expect(disabledSelected).toHaveAccessibleDescription('Dieser Identitätsanbieter ist deaktiviert und wird Beteiligten nicht angeboten.');
    });

    it('lists identity and provider errors directly at the field', async () => {
        const user = userEvent.setup();
        const setValue = vi.fn();
        const element = {
            type: ElementType.IdentityConfigElement,
            id: 'new-identities',
            label: 'Neue Identität',
            required: true,
            maxSlots: 1,
            optionalSlotsAllowed: false,
        } as IdentityConfigElement;

        render(
            <TestViewDispatcherProvider>
                <ConfirmProvider>
                    <IdentityConfigView
                        element={element}
                        value={[{
                            id: 'representative',
                            title: 'Vertretung',
                            description: null,
                            allowsMail: true,
                            isOptional: false,
                            options: [],
                        }]}
                        setValue={setValue}
                        onBlur={vi.fn()}
                        errors={['Titel fehlt. Schlüssel ist ungültig.']}
                        errorDetails={{messages: ['Titel fehlt.', 'Schlüssel ist ungültig.']}}
                        isBusy={false}
                        isDeriving={false}
                        authoredElementValues={{}}
                        onAuthoredElementValuesChange={vi.fn()}
                        derivedData={createDerivedRuntimeElementData()}
                        onDerive={async () => createDerivedRuntimeElementData()}
                        onEvent={async () => undefined}
                        onResetErrors={vi.fn()}
                        suppressErrors={false}
                        derivationTriggerIdQueue={[]}
                    />
                </ConfirmProvider>
            </TestViewDispatcherProvider>,
        );

        const errors = within(await screen.findByRole('alert')).getAllByRole('listitem');
        expect(errors.map((item) => item.textContent)).toEqual(['Titel fehlt.', 'Schlüssel ist ungültig.']);
    });
    it('limits a required identity configuration to one slot', async () => {
        const user = userEvent.setup();
        const setValue = vi.fn();
        const element = {
            type: ElementType.IdentityConfigElement,
            id: 'new-identities',
            label: 'Neue Identität',
            required: true,
            maxSlots: 1,
            optionalSlotsAllowed: false,
        } as IdentityConfigElement;

        render(
            <TestViewDispatcherProvider>
                <ConfirmProvider>
                    <IdentityConfigView
                        element={element}
                        value={[{
                            id: 'representative',
                            title: 'Vertretung',
                            description: null,
                            allowsMail: true,
                            isOptional: false,
                            options: [],
                        }]}
                        setValue={setValue}
                        onBlur={vi.fn()}
                        errors={null}
                        isBusy={false}
                        isDeriving={false}
                        authoredElementValues={{}}
                        onAuthoredElementValuesChange={vi.fn()}
                        derivedData={createDerivedRuntimeElementData()}
                        onDerive={async () => createDerivedRuntimeElementData()}
                        onEvent={async () => undefined}
                        onResetErrors={vi.fn()}
                        suppressErrors={false}
                        derivationTriggerIdQueue={[]}
                    />
                </ConfirmProvider>
            </TestViewDispatcherProvider>,
        );

        expect(screen.getByRole('button', {name: 'Hinzufügen'})).toBeDisabled();
        await user.click(screen.getByText('Vertretung').closest('button')!);
        expect(screen.queryByRole('switch', {name: 'Optional'})).not.toBeInTheDocument();
        expect(screen.getByRole('switch', {name: 'E-Mail-Adresse zulassen'})).toBeInTheDocument();

        const dialog = within(screen.getByRole('dialog'));
        const title = dialog.getByRole('textbox', {name: 'Titel'});
        const key = dialog.getByRole('textbox', {name: 'Eindeutiger Schlüssel'});
        const textboxes = dialog.getAllByRole('textbox');

        expect(textboxes[0]).toBe(title);
        expect(textboxes.at(-1)).toBe(key);
        expect(key).toHaveAccessibleDescription(
            'Über diesen Schlüssel wird die Identität im Prozess referenziert. Er wird automatisch vergeben und kann bei Bedarf angepasst werden.',
        );

        dialog.getByRole('combobox', {name: /Erlaubte E-Mail-Adressen/}).focus();
        await user.tab();
        expect(key).toHaveFocus();
        await user.clear(title);
        await user.click(dialog.getByRole('button', {name: 'Übernehmen'}));
        expect(title).toHaveAttribute('aria-invalid', 'true');
        expect(screen.getByRole('dialog')).toBeVisible();
        expect(dialog.getAllByText('Geben Sie einen Titel für die Identität an.').length).toBeGreaterThan(0);
        expect(setValue).not.toHaveBeenCalled();

        await user.type(title, 'Vertretung');
        await user.click(dialog.getByRole('switch', {name: 'E-Mail-Adresse zulassen'}));
        await user.click(dialog.getByRole('button', {name: 'Übernehmen'}));
        expect(setValue).toHaveBeenCalledWith([expect.objectContaining({
            title: 'Vertretung',
            allowsMail: false,
            options: [],
        })]);
    });

    it('exposes the identity list as one field group without including its action in the name', async () => {
        const element = {
            type: ElementType.IdentityConfigElement,
            id: 'identity-config',
            label: 'Benötigte Identitäten',
            hint: 'Legen Sie fest, welche Identitäten benötigt werden.',
            required: true,
            disabled: false,
        } as IdentityConfigElement;

        render(
            <IdentityConfigView
                element={element}
                value={[]}
                setValue={vi.fn()}
                onBlur={vi.fn()}
                errors={null}
                isBusy={false}
                isDeriving={false}
                authoredElementValues={{}}
                onAuthoredElementValuesChange={vi.fn()}
                derivedData={createDerivedRuntimeElementData()}
                onDerive={async () => createDerivedRuntimeElementData()}
                onEvent={async () => undefined}
                onResetErrors={vi.fn()}
                suppressErrors={false}
                derivationTriggerIdQueue={[]}
            />,
        );

        const group = screen.getByTitle('Benötigte Identitäten').closest('fieldset');
        const addButton = screen.getByRole('button', {name: 'Hinzufügen'});

        expect(group).toHaveAccessibleName('Benötigte Identitäten');
        expect(group).toHaveAccessibleDescription('Legen Sie fest, welche Identitäten benötigt werden.');
        expect(group).not.toHaveAccessibleName(/Hinzufügen/);
        expect(group).toHaveAttribute('aria-required', 'true');
        expect(addButton).not.toHaveClass('MuiButton-outlined');

        await waitFor(() => expect(addButton).toBeEnabled());
    });

    it('uses the compact two-line field height for configured identities', async () => {
        const element = {
            type: ElementType.IdentityConfigElement,
            id: 'identity-config',
            label: 'Benötigte Identitäten',
            required: false,
            disabled: false,
        } as IdentityConfigElement;

        const {container} = render(
            <ConfirmProvider>
                <IdentityConfigView
                    element={element}
                    value={[
                        {
                            id: 'applicant',
                            title: 'Antragstellende Person',
                            description: null,
                            allowsMail: false,
                            isOptional: false,
                            options: [
                                {identityProviderKey: 'bund-id', additionalScopes: []},
                                {identityProviderKey: 'bayern-id', additionalScopes: []},
                            ],
                        },
                    ]}
                    setValue={vi.fn()}
                    onBlur={vi.fn()}
                    errors={null}
                    isBusy={false}
                    isDeriving={false}
                    authoredElementValues={{}}
                    onAuthoredElementValuesChange={vi.fn()}
                    derivedData={createDerivedRuntimeElementData()}
                    onDerive={async () => createDerivedRuntimeElementData()}
                    onEvent={async () => undefined}
                    onResetErrors={vi.fn()}
                    suppressErrors={false}
                    derivationTriggerIdQueue={[]}
                />
            </ConfirmProvider>,
        );

        const list = container.querySelector('[data-dialog-list]');
        const item = container.querySelector('[data-dialog-list-item]');
        const title = screen.getByTitle('Antragstellende Person');
        const subtitle = await screen.findByTitle('Verpflichtend · 2 Identitätsanbieter');

        expect(getComputedStyle(list!).minHeight).toBe('52px');
        expect(getComputedStyle(list!).borderTopStyle).toBe('solid');
        expect(getComputedStyle(item!).minHeight).toBe('50px');
        expect(list?.tagName).toBe('UL');
        expect(item?.tagName).toBe('LI');
        expect(item?.querySelector('button button')).toBeNull();
        expect(getComputedStyle(subtitle).fontSize).toBe('12px');
        expect(getComputedStyle(subtitle).color).not.toBe(getComputedStyle(title).color);
        expect(getComputedStyle(subtitle.parentElement!).gap).toBe('2px');
    });

    it('keeps configured identities available for viewing when the form is read-only', async () => {
        const element = {
            type: ElementType.IdentityConfigElement,
            id: 'identity-config',
            label: 'Benötigte Identitäten',
            required: false,
            disabled: false,
        } as IdentityConfigElement;

        render(
            <TestViewDispatcherProvider>
                <ConfirmProvider>
                    <IdentityConfigView
                        element={element}
                        value={[{
                            id: 'applicant',
                            title: 'Antragstellende Person',
                            description: null,
                            allowsMail: false,
                            isOptional: false,
                            options: [],
                        }]}
                        setValue={vi.fn()}
                        onBlur={vi.fn()}
                        errors={null}
                        isBusy
                        isDeriving={false}
                        authoredElementValues={{}}
                        onAuthoredElementValuesChange={vi.fn()}
                        derivedData={createDerivedRuntimeElementData()}
                        onDerive={async () => createDerivedRuntimeElementData()}
                        onEvent={async () => undefined}
                        onResetErrors={vi.fn()}
                        suppressErrors={false}
                        derivationTriggerIdQueue={[]}
                    />
                </ConfirmProvider>
            </TestViewDispatcherProvider>,
        );

        const addButton = screen.getByRole('button', {name: 'Hinzufügen'});
        const viewButton = screen.getByRole('button', {name: 'Ansehen'});

        expect(addButton).toBeDisabled();
        await waitFor(() => expect(viewButton).toBeEnabled());

        fireEvent.click(viewButton);

        expect(screen.getByText('Identität ansehen')).toBeInTheDocument();
        expect(screen.getAllByRole('button', {name: 'Schließen'})).toHaveLength(2);
        expect(screen.queryByRole('button', {name: 'Übernehmen'})).not.toBeInTheDocument();
    });

    it('offers no variables in identity descriptions', async () => {
        const setValue = vi.fn();
        const user = userEvent.setup();
        const element = {
            type: ElementType.IdentityConfigElement,
            id: 'identity-config',
            label: 'Benötigte Identitäten',
            required: false,
            disabled: false,
        } as IdentityConfigElement;

        render(
            <TestViewDispatcherProvider>
                <ConfirmProvider>
                    <IdentityConfigView
                        element={element}
                        value={[{
                            id: 'applicant',
                            title: 'Antragstellende Person',
                            description: null,
                            allowsMail: false,
                            isOptional: false,
                            options: [],
                        }]}
                        setValue={setValue}
                        onBlur={vi.fn()}
                        errors={null}
                        isBusy={false}
                        isDeriving={false}
                        authoredElementValues={{}}
                        onAuthoredElementValuesChange={vi.fn()}
                        derivedData={createDerivedRuntimeElementData()}
                        onDerive={async () => createDerivedRuntimeElementData()}
                        onEvent={async () => undefined}
                        onResetErrors={vi.fn()}
                        suppressErrors={false}
                        derivationTriggerIdQueue={[]}
                    />
                </ConfirmProvider>
            </TestViewDispatcherProvider>,
        );

        const editButton = screen.getByText('Antragstellende Person').closest('button')!;
        await waitFor(() => expect(editButton).toBeEnabled());
        await user.click(editButton);

        // Customers see the description as written, so it must not offer variables that are never filled in.
        expect(await screen.findByRole('textbox', {name: 'Beschreibung – optional'})).toBeInTheDocument();
        expect(screen.queryByRole('button', {name: 'Variable referenzieren'})).not.toBeInTheDocument();
    });
});

function TestViewDispatcherProvider(props: {children: ReactNode}) {
    const rootElement = generateElementWithDefaultValues(ElementType.FormLayout);

    return <ViewDispatcherContextProvider value={{
        mode: ViewDispatcherMode.Editor,
        rootElement,
        allElements: [rootElement],
        rootAuthoredElementValues: {},
        rootDerivedData: createDerivedRuntimeElementData(),
        inputModeVariables: [{
            source: InputVariableSource.ProcessData,
            path: 'person.name',
            label: 'Name der Person',
        }],
    }}>
        {props.children}
    </ViewDispatcherContextProvider>;
}
