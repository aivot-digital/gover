import {render, screen, within} from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import {afterEach, describe, expect, it, vi} from 'vitest';
import {ErrorAlert} from './error-alert';
import {ElementType} from '../../data/element-type/element-type';
import {type AnyElement} from '../../models/elements/any-element';
import {createDerivedRuntimeElementData, literalAuthoredValue} from '../../models/element-data';

const appInfo = vi.hoisted(() => ({mode: 'staff'}));
vi.mock('../../app-info', () => ({AppInfo: appInfo}));

describe('ErrorAlert', () => {
    afterEach(() => {
        appInfo.mode = 'staff';
    });

    it('directs participants to help and keeps correctable inputs separate from calculation failures', () => {
        appInfo.mode = 'customer';
        const element = {
            id: 'step', type: ElementType.Step, children: [
                {id: 'amount', type: ElementType.Text, label: 'Betrag'},
                {id: 'name', type: ElementType.Text, label: 'Name'},
            ],
        } as AnyElement;
        const derivedData = createDerivedRuntimeElementData({elementStates: {
            step: {},
            amount: {
                error: 'Bei der Berechnung dieses Feldes ist ein Fehler aufgetreten.',
                derivationFailed: true,
                errorDetails: {derivation: {step: 'Value', message: 'Unexpected diagnostic'}},
            },
            name: {error: 'Geben Sie Ihren Namen ein.'},
        }});

        render(<ErrorAlert element={element} authoredElementValues={{}} derivedData={derivedData}/>);

        const [calculation, validation] = screen.getAllByRole('alert');
        expect(calculation).toHaveTextContent('Fehler bei der Berechnung');
        expect(calculation).toHaveTextContent('Betrag');
        expect(calculation).toHaveTextContent('Kontaktdaten finden Sie unter „Hilfe“');
        expect(calculation).not.toHaveTextContent('korrigieren');
        expect(calculation).not.toHaveTextContent('Technische Details');
        expect(calculation).not.toHaveTextContent('Unexpected diagnostic');
        expect(within(calculation).queryByRole('button')).not.toBeInTheDocument();
        expect(within(calculation).queryByRole('link')).not.toBeInTheDocument();
        expect(within(validation).getByRole('link', {name: 'Name'})).toHaveAttribute('href', '#name');
        expect(validation).toHaveTextContent('Bitte korrigieren Sie Ihre Angaben');
        expect(validation).toHaveTextContent('Geben Sie Ihren Namen ein.');
        expect(validation).not.toHaveTextContent('Betrag');
    });

    it('explains incomplete validation and expands each field diagnostic independently', async () => {
        const user = userEvent.setup();
        const element = {
            id: 'step', type: ElementType.Step, children: [1, 2, 3].map(index => ({
                id: `field${index}`, type: ElementType.Text, label: `Texteingabe ${index}`,
            })),
        } as AnyElement;
        const failure = (message: string) => ({
            error: 'Die Sichtbarkeit konnte nicht bestimmt werden.',
            derivationFailed: true,
            errorDetails: {derivation: {step: 'Visibility', message}},
        });
        const derivedData = createDerivedRuntimeElementData({elementStates: {
            step: {},
            field1: failure('First failure'),
            field2: {error: 'Dieses Feld ist ein Pflichtfeld und darf nicht leer sein.'},
            field3: failure('Third failure'),
        }});

        render(<ErrorAlert element={element} authoredElementValues={{}} derivedData={derivedData}/>);

        const [calculation, validation] = screen.getAllByRole('alert');
        expect(calculation).toHaveTextContent('Die Eingaben können erst vollständig geprüft werden');
        expect(within(calculation).getAllByRole('listitem')).toHaveLength(2);
        expect(within(validation).getByRole('listitem')).toHaveTextContent('Texteingabe 2');
        const first = within(calculation).getByRole('button', {name: 'Technische Details für Texteingabe 1', expanded: false});
        const third = within(calculation).getByRole('button', {name: 'Technische Details für Texteingabe 3', expanded: false});
        expect(first).toHaveAttribute('aria-controls', screen.getByText('First failure').id);
        await user.click(first);
        expect(first).toHaveAttribute('aria-expanded', 'true');
        expect(screen.getByText('First failure')).toBeVisible();
        expect(third).toHaveAttribute('aria-expanded', 'false');
        expect(screen.getByText('Third failure')).not.toBeVisible();
        await user.keyboard('{Enter}');
        expect(screen.getByText('First failure')).not.toBeVisible();
    });

    it('shows the editor hint for a calculated row without contact or input correction instructions', () => {
        const element = {
            id: 'rows', type: ElementType.ReplicatingContainer, children: [
                {id: 'amount', type: ElementType.Text, label: 'Betrag'},
            ],
        } as AnyElement;
        const derivedData = createDerivedRuntimeElementData({
            effectiveValues: {rows: [{id: 'row', values: {}}]},
            elementStates: {
                rows: {subStates: [{id: 'row', states: {
                    amount: {
                        error: 'Prüfen Sie die Einstellungen unter „Dynamischer Wert“.',
                        derivationFailed: true,
                        errorDetails: {derivation: {step: 'Value', message: 'Invalid row expression'}},
                    },
                }}]},
            },
        });

        render(<ErrorAlert element={element} authoredElementValues={{}} derivedData={derivedData}/>);

        const alert = screen.getByRole('alert');
        expect(alert).toHaveTextContent('Betrag');
        expect(alert).toHaveTextContent('„Dynamischer Wert“');
        expect(within(alert).getByText('Invalid row expression')).not.toBeVisible();
        expect(alert).not.toHaveTextContent('korrigieren');
        expect(alert).not.toHaveTextContent('Hilfe');
    });

    it('preserves empty error markers on ordinary form fields', () => {
        render(<ErrorAlert element={{id: 'field', type: ElementType.Text, label: 'Angabe'} as AnyElement}
            authoredElementValues={{}} derivedData={createDerivedRuntimeElementData({elementStates: {field: {error: ''}}})}/>);
        expect(within(screen.getByRole('alert')).getAllByRole('listitem')).toHaveLength(1);
    });

    it('falls back to the field error when the summary contains no readable messages', () => {
        render(<ErrorAlert element={{id: 'configuration', type: ElementType.PaymentConfigElement, label: 'Zahlung'} as AnyElement}
            authoredElementValues={{}} derivedData={createDerivedRuntimeElementData({elementStates: {
                configuration: {error: 'Anbieter nicht verfügbar.', errorDetails: {messages: [null, 1, '', '   ']}},
            }})}/>);
        expect(within(screen.getByRole('alert')).getAllByRole('listitem')).toHaveLength(1);
        expect(screen.getByRole('alert')).toHaveTextContent('Anbieter nicht verfügbar.');
    });

    it('lists the errors of fields that only the displayed structure of a row contains', () => {
        const list = {id: 'rows', type: ElementType.ReplicatingContainer, label: 'Adressen', children: []};
        const group = {id: 'details', type: ElementType.GroupLayout, children: []};
        const city = {id: 'city', type: ElementType.Text, label: 'Ort'};
        render(<ErrorAlert
            element={{id: 'root', type: ElementType.GroupLayout, children: [list]} as unknown as AnyElement}
            authoredElementValues={{rows: literalAuthoredValue([{id: 'row-1', values: {}}])}}
            derivedData={createDerivedRuntimeElementData({
                effectiveValues: {rows: [{id: 'row-1', values: {}}]},
                elementStates: {root: {}, rows: {
                    override: {...list, children: [group]} as unknown as AnyElement,
                    subStates: [{id: 'row-1', states: {
                        details: {override: {...group, children: [city]} as unknown as AnyElement},
                        city: {error: 'Bewertung fehlt.'},
                    }}],
                }},
            })}
        />);
        const errors = within(screen.getByRole('alert')).getAllByRole('listitem');
        expect(errors).toHaveLength(1);
        expect(errors[0]).toHaveTextContent('Bewertung fehlt.');
    });

    it.each([ElementType.PaymentConfigElement, ElementType.IdentityConfigElement])('lists individual configuration errors for %s', (type) => {
        render(<ErrorAlert
            element={{id: 'configuration', type, label: 'Konfiguration'} as AnyElement}
            authoredElementValues={{}}
            derivedData={createDerivedRuntimeElementData({elementStates: {
                configuration: {error: 'Konfiguration fehlerhaft.', errorDetails: {messages: ['Beschreibung fehlt.', 'Position 2: Betrag fehlt.']}},
            }})}
        />);

        const errors = within(screen.getByRole('alert')).getAllByRole('listitem');
        expect(errors).toHaveLength(2);
        expect(errors[0]).toHaveTextContent('Beschreibung fehlt.');
        expect(errors[1]).toHaveTextContent('Position 2: Betrag fehlt.');
        expect(screen.queryByText('Konfiguration fehlerhaft.')).not.toBeInTheDocument();
    });
});
