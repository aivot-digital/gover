import React, {useState} from 'react';
import {fireEvent, render, screen, waitFor, within} from '@testing-library/react';
import {describe, expect, it, vi} from 'vitest';
import {ElementType} from '../data/element-type/element-type';
import {
    type AuthoredElementValues,
    ComputedElementValueSource,
    getLiteralElementValue,
    literalAuthoredValue,
} from '../models/element-data';
import {type AnyElement} from '../models/elements/any-element';
import {ReviewFrameIcon, ReviewFrameTone} from '../models/elements/form/layout/review-frame-layout';
import {ElementDerivationContext} from '../modules/elements/components/element-derivation-context';

vi.mock('../hooks/use-app-dispatch', () => ({useAppDispatch: () => vi.fn()}));
vi.mock('../hooks/use-app-selector', () => ({useAppSelector: () => undefined}));

function layout(frame: Record<string, unknown> = {}): AnyElement {
    return {
        id: 'root',
        type: ElementType.GroupLayout,
        children: [
            {
                id: 'frame',
                type: ElementType.ReviewFrame,
                label: 'Bewertung: Name',
                required: true,
                options: [
                    {value: 'correct', label: 'Korrekt', tone: ReviewFrameTone.Success, icon: ReviewFrameIcon.Check},
                    {value: 'corrected', label: 'Selbst korrigieren', tone: ReviewFrameTone.Info, icon: ReviewFrameIcon.Edit},
                ],
                pending: {value: null, label: 'Nicht bewertet', tone: ReviewFrameTone.Neutral, icon: ReviewFrameIcon.Pending},
                children: [
                    {id: 'name', type: ElementType.Text, label: 'Name'},
                    {id: 'note', type: ElementType.Text, label: 'Kommentar'},
                ],
                ...frame,
            },
        ],
    } as unknown as AnyElement;
}

/** Locks the name like the server does: it only unlocks after "Selbst korrigieren". */
function deriveLikeTheServer(error?: string) {
    return (values: AuthoredElementValues) => {
        const corrected = getLiteralElementValue(values, 'frame') === 'corrected';
        return Promise.resolve({
            effectiveValues: {
                frame: getLiteralElementValue(values, 'frame'),
                name: corrected ? getLiteralElementValue(values, 'name') : 'Original',
                note: null,
            },
            elementStates: {
                root: {visible: true},
                frame: {visible: true, disabled: false, error},
                name: {visible: true, disabled: !corrected, valueSource: ComputedElementValueSource.Authored},
                note: {visible: corrected},
            },
        });
    };
}

function TaskView(props: {frame?: Record<string, unknown>; error?: string}) {
    const [values, setValues] = useState<AuthoredElementValues>({name: literalAuthoredValue('Original')});
    return (
        <ElementDerivationContext
            element={layout(props.frame)}
            authoredElementValues={values}
            onAuthoredElementValuesChange={setValues}
            onDerive={deriveLikeTheServer(props.error)}
        />
    );
}

describe('ReviewFrameView', () => {
    it('unlocks the framed field only after the matching choice in its menu', async () => {
        render(<TaskView/>);
        const nameField = () => screen.getByRole('textbox', {name: /Name/});
        const statusButton = await screen.findByRole('button', {name: 'Bewertung: Name: Nicht bewertet'});
        await waitFor(() => expect(statusButton).toBeEnabled());
        expect(nameField()).toBeDisabled();
        expect(screen.queryByRole('textbox', {name: /Kommentar/})).not.toBeInTheDocument();

        fireEvent.click(statusButton);
        const menu = screen.getByRole('menu');
        // A required choice cannot be taken back.
        expect(within(menu).queryByRole('menuitem', {name: 'Nicht bewertet'})).not.toBeInTheDocument();
        fireEvent.click(within(menu).getByRole('menuitem', {name: 'Selbst korrigieren'}));

        await waitFor(() => expect(nameField()).toBeEnabled());
        expect(screen.getByRole('button', {name: 'Bewertung: Name: Selbst korrigieren'})).toHaveAttribute('aria-haspopup', 'menu');
        // The choice sits below the field and before the comment it unlocks.
        const [field, choice, comment] = [nameField(), screen.getByRole('button', {name: 'Bewertung: Name: Selbst korrigieren'}), screen.getByRole('textbox', {name: /Kommentar/})];
        expect(field.compareDocumentPosition(choice) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
        expect(choice.compareDocumentPosition(comment) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
    });

    it('lets people remove earlier uploads once the field is unlocked', async () => {
        const stored = {name: 'Anlage.pdf', originalFileName: 'impfpass.pdf', uri: 'process-instance-attachment:stored', size: 10};
        const upload = {id: 'proof', type: ElementType.FileUpload, label: 'Nachweis', extensions: ['pdf']};
        const Review = () => {
            const [values, setValues] = useState<AuthoredElementValues>({proof: literalAuthoredValue([stored])});
            return (
                <ElementDerivationContext
                    element={layout({children: [upload]})}
                    authoredElementValues={values}
                    onAuthoredElementValuesChange={setValues}
                    onDerive={(inputs) => Promise.resolve({
                        effectiveValues: {frame: getLiteralElementValue(inputs, 'frame'), proof: getLiteralElementValue(inputs, 'proof')},
                        elementStates: {
                            root: {visible: true},
                            frame: {visible: true, disabled: false},
                            proof: {
                                visible: true,
                                disabled: getLiteralElementValue(inputs, 'frame') !== 'corrected',
                                valueSource: ComputedElementValueSource.Authored,
                            },
                        },
                    })}
                />
            );
        };
        render(<Review/>);
        const statusButton = await screen.findByRole('button', {name: 'Bewertung: Name: Nicht bewertet'});
        await waitFor(() => expect(statusButton).toBeEnabled());
        expect(screen.getByRole('button', {name: 'Anlage.pdf herunterladen'})).toBeInTheDocument();
        expect(screen.queryByRole('button', {name: 'Anlage.pdf entfernen'})).not.toBeInTheDocument();

        fireEvent.click(statusButton);
        fireEvent.click(screen.getByRole('menuitem', {name: 'Selbst korrigieren'}));
        fireEvent.click(await screen.findByRole('button', {name: 'Anlage.pdf entfernen'}));

        // The field is empty again, so it takes the new file.
        expect(await screen.findByRole('button', {name: /Datei auswählen/})).toBeEnabled();
        expect(screen.queryByText('Anlage.pdf')).not.toBeInTheDocument();
    });

    it('lets people take back a choice that is not required', async () => {
        render(<TaskView frame={{required: false}}/>);
        fireEvent.click(await screen.findByRole('button', {name: 'Bewertung: Name: Nicht bewertet'}));
        fireEvent.click(screen.getByRole('menuitem', {name: 'Korrekt'}));
        fireEvent.click(await screen.findByRole('button', {name: 'Bewertung: Name: Korrekt'}));

        fireEvent.click(screen.getByRole('menuitem', {name: 'Nicht bewertet'}));

        expect(await screen.findByRole('button', {name: 'Bewertung: Name: Nicht bewertet'})).toBeInTheDocument();
    });

    it('only shows the status if it offers no choice', async () => {
        render(<TaskView frame={{
            options: [],
            required: false,
            pending: {value: null, label: 'Von der Prüfung bestätigt', tone: ReviewFrameTone.Success, icon: ReviewFrameIcon.Check},
        }}/>);

        expect(await screen.findByText('Von der Prüfung bestätigt')).toBeInTheDocument();
        expect(screen.queryByRole('button', {name: /Bewertung: Name/})).not.toBeInTheDocument();
        expect(screen.getByRole('textbox', {name: /Name/})).toBeDisabled();
    });

    it('keeps the history in a dialog and the instruction and status label in view', async () => {
        render(<TaskView frame={{
            details: '- Runde 1: **Korrektur nötig**',
            detailsTitle: 'Bisheriger Austausch',
            instruction: 'Bitte den Namen prüfen',
            showStatusLabel: true,
        }}/>);

        expect(await screen.findByText('Bitte den Namen prüfen')).toBeInTheDocument();
        expect(screen.getByRole('button', {name: 'Bewertung: Name: Nicht bewertet'})).toHaveTextContent('Nicht bewertet');
        expect(screen.queryByText('Korrektur nötig')).not.toBeInTheDocument();

        fireEvent.click(screen.getByRole('button', {name: 'Bisheriger Austausch: Bewertung: Name'}));

        const dialog = await screen.findByRole('dialog', {name: 'Bisheriger Austausch'});
        expect(within(dialog).getByText('Korrektur nötig')).toBeInTheDocument();
    });

    it('shows its error and links it to the status button', async () => {
        render(<TaskView error="Wählen Sie eine Bewertung."/>);

        const message = await screen.findByText('Wählen Sie eine Bewertung.');
        expect(screen.getByRole('button', {name: 'Bewertung: Name: Nicht bewertet'})).toHaveAttribute('aria-describedby', message.id);
    });
});
