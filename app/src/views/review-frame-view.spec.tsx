import React, {useState} from 'react';
import {fireEvent, render, screen, waitFor, within} from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import {afterEach, describe, expect, it, vi} from 'vitest';
import {ElementType} from '../data/element-type/element-type';
import {
    type AuthoredElementValues,
    ComputedElementValueSource,
    getLiteralElementValue,
    literalAuthoredValue,
} from '../models/element-data';
import {type AnyElement} from '../models/elements/any-element';
import type {GroupLayout} from '../models/elements/form/layout/group-layout';
import {ReviewFrameIcon, ReviewFrameTone} from '../models/elements/form/layout/review-frame-layout';
import {ElementDerivationContext} from '../modules/elements/components/element-derivation-context';

vi.mock('../hooks/use-app-dispatch', () => ({useAppDispatch: () => vi.fn()}));
vi.mock('../hooks/use-app-selector', () => ({useAppSelector: () => undefined}));

const reviewInstructions = {round: 2, text: 'Bitte geben Sie eine Rückmeldung.', notice: 'Bitte den Nachweis prüfen.'};

function layout(frame: Record<string, unknown> = {}): AnyElement {
    return {
        id: 'root',
        type: ElementType.GroupLayout,
        reviewInstructions,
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

function TaskView(props: {frame?: Record<string, unknown>; error?: string; audience?: 'customer' | 'staff'; showErrorSummary?: boolean}) {
    const [values, setValues] = useState<AuthoredElementValues>({name: literalAuthoredValue('Original')});
    return (
        <ElementDerivationContext
            element={layout(props.frame)}
            taskViewMode={props.audience}
            showErrorSummary={props.showErrorSummary}
            authoredElementValues={values}
            onAuthoredElementValuesChange={setValues}
            onDerive={deriveLikeTheServer(props.error)}
        />
    );
}

describe('ReviewFrameView', () => {
    afterEach(() => {
        vi.restoreAllMocks();
    });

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

    it('presents the request between the field and its choice and the comparison as plain text in the history', async () => {
        render(<TaskView frame={{
            request: 'Schreibweise prüfen',
            detailsTitle: 'Prüfverlauf – Name',
            history: [{
                round: 2, timestamp: '19.12.2026 um 16:33:46 Uhr', actor: 'Prüfung', action: 'Korrigiert',
                comment: '[Klick](https://example.org)', changes: [{before: 'Mustr', after: 'Muster'}],
            }, {
                round: 1, timestamp: '18.12.2026 um 11:10:00 Uhr', actor: 'Ihre Rückmeldung', action: 'Geändert',
                changes: [{label: 'Datensatz Nr. 2 entfernt', before: 'Name: Erika'}],
            }],
        }}/>);
        const request = await screen.findByText('Schreibweise prüfen');
        const input = screen.getByRole('textbox', {name: /Name/});
        const choice = screen.getByRole('button', {name: /Bewertung: Name/});
        expect(input.compareDocumentPosition(request) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
        expect(request.compareDocumentPosition(choice) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
        expect(choice).toHaveAccessibleDescription('Hinweis der Prüfung Schreibweise prüfen');
        expect(screen.queryByRole('button', {name: 'Mehr anzeigen'})).toBeNull();
        fireEvent.click(screen.getByRole('button', {name: 'Prüfverlauf – Name'}));
        const dialog = within(await screen.findByRole('dialog', {name: 'Prüfverlauf – Name'}));
        expect(dialog.getByRole('heading', {name: 'Runde 2 – Prüfung'})).toBeVisible();
        expect(dialog.getByText('19.12.2026 um 16:33:46 Uhr')).toBeVisible();
        expect(dialog.getByText('Vorher').nextElementSibling).toHaveTextContent('Mustr');
        expect(dialog.getByText('Nachher').nextElementSibling).toHaveTextContent('Muster');
        expect(dialog.getByText('[Klick](https://example.org)')).toBeVisible();
        expect(dialog.queryByRole('link')).toBeNull();
        expect(dialog.getByText('Name: Erika')).not.toBeVisible();
        fireEvent.click(dialog.getByText('Datensatz Nr. 2 entfernt'));
        expect(dialog.getByText('Name: Erika')).toBeVisible();
    });

    it('expands overflowing general and field notices independently without changing the choice description', async () => {
        vi.spyOn(HTMLElement.prototype, 'scrollHeight', 'get').mockReturnValue(144);
        vi.spyOn(HTMLElement.prototype, 'clientHeight', 'get').mockReturnValue(72);
        const user = userEvent.setup();
        render(<TaskView audience="customer" frame={{request: 'Schreibweise prüfen'}}/>);

        const field = within(await screen.findByRole('group', {name: 'Bewertung: Name'}));
        const general = screen.getByText(reviewInstructions.notice);
        const request = field.getByText('Schreibweise prüfen');
        expect(general).toHaveStyle({'-webkit-line-clamp': '5'});
        expect(request).toHaveStyle({'-webkit-line-clamp': '3'});
        expect(screen.getAllByRole('button', {name: 'Mehr anzeigen'})).toHaveLength(2);
        const toggle = field.getByRole('button', {name: 'Mehr anzeigen', expanded: false});
        expect(toggle).toHaveAttribute('aria-controls', request.id);
        const choice = field.getByRole('button', {name: /Bewertung: Name/});
        expect(choice).toHaveAccessibleDescription('Hinweis der Prüfung Schreibweise prüfen');

        await user.click(toggle);
        expect(field.getByRole('button', {name: 'Weniger anzeigen', expanded: true})).toHaveFocus();
        expect(request).not.toHaveStyle({overflow: 'hidden'});
        expect(general).toHaveStyle({overflow: 'hidden'});
        expect(choice).toHaveAccessibleDescription('Hinweis der Prüfung Schreibweise prüfen');
        await user.keyboard('{Enter}');
        expect(field.getByRole('button', {name: 'Mehr anzeigen', expanded: false})).toHaveFocus();
    });

    it('presents the participant comment as plain text between the staff field and its choice', async () => {
        const participantComment = 'Siehe [Beleg](https://example.org)';
        render(<TaskView audience="staff" frame={{participantComment}}/>);
        const field = within(await screen.findByRole('group', {name: 'Bewertung: Name'}));
        const input = field.getByRole('textbox', {name: /Name/});
        const title = field.getByText('Rückmeldung der Beteiligten');
        const comment = field.getByText(participantComment);
        const choice = field.getByRole('button', {name: /Bewertung: Name/});
        expect(input.compareDocumentPosition(title) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
        expect(comment.compareDocumentPosition(choice) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
        expect(choice).toHaveAccessibleDescription(`Rückmeldung der Beteiligten ${participantComment}`);
        expect(field.queryByRole('link')).toBeNull();
    });

    it('shows a single correct rating even on a read-only field', async () => {
        render(<TaskView audience="customer" frame={{
            required: false, options: [], detailsTitle: 'Prüfverlauf – Name',
            history: [{round: 1, actor: 'Prüfung', timestamp: '19.12.2026 um 16:33:46 Uhr', action: 'Korrekt', changes: []}],
        }}/>);
        fireEvent.click(await screen.findByRole('button', {name: 'Prüfverlauf – Name'}));
        const dialog = within(await screen.findByRole('dialog'));
        expect(dialog.getByRole('heading', {name: 'Runde 1 – Prüfung'})).toBeVisible();
        expect(dialog.getByText('Korrekt')).toBeVisible();
        expect(dialog.queryByText(/Keine neue Bewertung/)).toBeNull();
    });

    it('marks only gaps between documented rounds and keeps one list item per real entry', async () => {
        const history = [8, 8, 6, 1].map(round => ({
            round, actor: 'Beteiligte „Antragsteller:in“', timestamp: '19.12.2026 um 16:33:46 Uhr', action: 'Geändert', changes: [],
        }));
        render(<TaskView frame={{history, detailsTitle: 'Prüfverlauf – Name'}}/>);
        fireEvent.click(await screen.findByRole('button', {name: 'Prüfverlauf – Name'}));
        const dialog = within(await screen.findByRole('dialog'));
        const entries = dialog.getAllByRole('listitem');
        expect(entries).toHaveLength(4);
        expect(dialog.getAllByText(/Keine neue Bewertung/)).toHaveLength(2);
        expect(entries[1]).toHaveTextContent('Runde 7 – Keine neue Bewertung oder Änderung dokumentiert.');
        expect(entries[2]).toHaveTextContent('Runden 2 bis 5 – Keine neue Bewertung oder Änderung dokumentiert.');
        expect(dialog.getByRole('heading', {name: 'Runde 6 – Beteiligte „Antragsteller:in“'})).toBeVisible();
    });

    it('counts required answers and focuses the next open choice in customer tasks', async () => {
        render(<TaskView audience="customer"/>);
        const next = await screen.findByRole('button', {name: 'Nächste offene Rückmeldung'});
        const choice = screen.getByRole('button', {name: /Nicht bewertet/});
        await waitFor(() => expect(choice).toBeEnabled());
        expect(screen.getByRole('status')).toHaveTextContent('0 von 1 Rückmeldung · 1 offen');
        expect(screen.queryByRole('alert')).toBeNull();
        const notice = screen.getByText(reviewInstructions.notice);
        expect(screen.getByText(reviewInstructions.text).compareDocumentPosition(notice) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
        expect(notice.compareDocumentPosition(screen.getByText('Runde 2')) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
        expect(next.compareDocumentPosition(choice) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
        const frame = screen.getByRole('group', {name: 'Bewertung: Name'});
        frame.scrollIntoView = vi.fn();
        fireEvent.click(next);
        expect(frame.scrollIntoView).toHaveBeenCalledWith(expect.objectContaining({block: 'start'}));
        expect(frame).toHaveAttribute('data-review-highlight');
        expect(choice).toHaveFocus();
        fireEvent.click(choice);
        fireEvent.click(screen.getByRole('menuitem', {name: 'Korrekt'}));
        await waitFor(() => expect(next).toBeDisabled());
        expect(screen.getByRole('status')).toHaveTextContent('1 von 1 Rückmeldung · 0 offen');
    });

    it('focuses the start of a tall frame when its choice is still below the viewport', async () => {
        render(<TaskView audience="staff"/>);
        const next = await screen.findByRole('button', {name: 'Nächste offene Bewertung'});
        const choice = screen.getByRole('button', {name: /Nicht bewertet/});
        await waitFor(() => expect(choice).toBeEnabled());
        vi.spyOn(choice, 'getBoundingClientRect').mockReturnValue(new DOMRect(0, window.innerHeight, 100, 30));
        fireEvent.click(next);
        expect(screen.getByRole('group', {name: 'Bewertung: Name'})).toHaveFocus();
    });

    it('skips hidden and locked choices and counts existing ratings in staff tasks', async () => {
        const root = layout() as GroupLayout;
        const frame = root.children![0];
        const fields = ['hidden', 'locked', 'rated', 'open'].map(id => ({
            ...frame, id, label: id, children: [],
        }));
        render(
            <ElementDerivationContext
                element={{...root, children: fields}}
                taskViewMode="staff"
                authoredElementValues={{rated: literalAuthoredValue('correct')}}
                onAuthoredElementValuesChange={vi.fn()}
                onDerive={async () => ({
                    effectiveValues: {rated: 'correct'},
                    elementStates: {
                        root: {visible: true},
                        hidden: {visible: false},
                        locked: {visible: true, disabled: true},
                        rated: {visible: true},
                        open: {visible: true},
                    },
                })}
            />,
        );

        const open = await screen.findByRole('button', {name: 'open: Nicht bewertet'});
        await waitFor(() => expect(open).toBeEnabled());
        expect(screen.getByRole('button', {name: 'locked: Nicht bewertet'})).toBeDisabled();
        expect(screen.queryByRole('button', {name: /hidden:/})).toBeNull();
        expect(screen.getByRole('status')).toHaveTextContent('1 von 2 Feldern bewertet · 1 offen');
        fireEvent.click(screen.getByRole('button', {name: 'Nächste offene Bewertung'}));
        expect(open).toHaveFocus();
    });

    it('omits navigation for fields that do not need a response', async () => {
        render(<TaskView audience="customer" frame={{options: [], required: false}}/>);
        await screen.findByText('Nicht bewertet');
        expect(screen.queryByRole('button', {name: 'Nächste offene Rückmeldung'})).toBeNull();
    });

    it('shows its error and links it to the status button', async () => {
        render(<TaskView error="Wählen Sie eine Bewertung."/>);

        const message = await screen.findByText('Wählen Sie eine Bewertung.');
        expect(screen.getByRole('button', {name: 'Bewertung: Name: Nicht bewertet'})).toHaveAttribute('aria-describedby', message.id);
    });

    it.each(['staff', 'customer'] as const)('uses the current sticky bar height for validation links in %s tasks', async (audience) => {
        render(<TaskView audience={audience} showErrorSummary error="Wählen Sie eine Bewertung."/>);
        const choice = await screen.findByRole('button', {name: /Nicht bewertet/});
        await waitFor(() => expect(choice).toBeEnabled());
        const frame = screen.getByRole('group', {name: 'Bewertung: Name'});
        const bar = screen.getByRole('button', {name: /Nächste offene/}).parentElement!;
        frame.scrollIntoView = vi.fn();
        const link = screen.getByRole('button', {name: 'Bewertung: Name'});
        for (const height of [48, 96]) {
            Object.defineProperty(bar, 'offsetHeight', {value: height, configurable: true});
            fireEvent.click(link);
            expect(frame.style.scrollMarginTop).toBe(`${height + 24}px`);
            expect(frame.scrollIntoView).toHaveBeenCalledWith(expect.objectContaining({block: 'start'}));
            expect(choice).toHaveFocus();
            expect(frame).toHaveAttribute('data-review-highlight');
        }
    });

    it('shows and changes the status of a single row of a list inside a row', async () => {
        const option = (value: string | null, label: string) => ({value, label, tone: ReviewFrameTone.Neutral, icon: ReviewFrameIcon.Pending});
        const petFrame = {
            id: 'pet-frame',
            type: ElementType.ReviewFrame,
            label: 'Bewertung: Tiername',
            required: true,
            options: [option('correct', 'Korrekt')],
            pending: option(null, 'Nicht bewertet'),
            children: [{id: 'petName', type: ElementType.Text, label: 'Tiername'}],
        };
        const list = (id: string, label: string, headlineTemplate: string, children: unknown[]) => ({
            id, label, headlineTemplate, children, type: ElementType.ReplicatingContainer,
        });
        const root = {
            id: 'root',
            type: ElementType.GroupLayout,
            reviewInstructions,
            children: [list('children', 'Kinder', 'Kind #', [list('pets', 'Haustiere', 'Haustier #', [petFrame])])],
        } as unknown as AnyElement;
        const pet = (id: string, petName: string) => ({id, values: {petName: literalAuthoredValue(petName)}});
        const onChange = vi.fn();
        const petState = (isRequested: boolean) => ({
            'pet-frame': {
                visible: true,
                override: isRequested ? {...petFrame, instruction: 'Bitte Mia prüfen'} : undefined,
            },
            petName: {visible: true, disabled: !isRequested, error: isRequested ? 'Bitte Namen prüfen.' : undefined},
        });
        const Review = () => {
            const [values, setValues] = useState<AuthoredElementValues>({
                children: literalAuthoredValue([{id: 'kim', values: {pets: literalAuthoredValue([pet('bello', 'Bello'), pet('mia', 'Mia')])}}]),
            });
            return (
                <ElementDerivationContext
                    element={root}
                    taskViewMode="staff"
                    showErrorSummary
                    authoredElementValues={values}
                    onAuthoredElementValuesChange={(next) => {
                        setValues(next);
                        onChange(next);
                    }}
                    onDerive={() => Promise.resolve({
                        effectiveValues: {
                            children: [{id: 'kim', values: {pets: [{id: 'bello', values: {petName: 'Bello'}}, {id: 'mia', values: {petName: 'Mia'}}]}}],
                        },
                        elementStates: {
                            root: {visible: true},
                            children: {
                                visible: true,
                                rowsFixed: true,
                                subStates: [{
                                    id: 'kim',
                                    states: {
                                        pets: {
                                            visible: true,
                                            rowsFixed: true,
                                            subStates: [{id: 'bello', states: petState(false)}, {id: 'mia', states: petState(true)}],
                                        },
                                    },
                                }],
                            },
                        },
                    } as never)}
                />
            );
        };
        render(<Review/>);

        const mia = await screen.findByRole('group', {name: 'Haustier 2'});
        await waitFor(() => expect(within(mia).getByRole('textbox', {name: /Tiername/})).toBeEnabled());
        expect(within(mia).getByText('Bitte Mia prüfen')).toBeInTheDocument();
        const bello = screen.getByRole('group', {name: 'Haustier 1'});
        expect(within(bello).getByRole('textbox', {name: /Tiername/})).toBeDisabled();
        expect(within(bello).queryByText('Bitte Mia prüfen')).not.toBeInTheDocument();
        fireEvent.click(screen.getByRole('button', {name: 'Kind 1 › Haustier 2 › Tiername'}));
        expect(within(mia).getByRole('textbox', {name: /Tiername/})).toHaveFocus();
        expect(within(mia).getByRole('group', {name: 'Bewertung: Tiername'})).toHaveAttribute('data-review-highlight');

        const next = screen.getByRole('button', {name: 'Nächste offene Bewertung'});
        expect(screen.getByRole('status')).toHaveTextContent('0 von 2 Feldern bewertet · 2 offen');
        fireEvent.click(next);
        expect(within(bello).getByRole('button', {name: /Nicht bewertet/})).toHaveFocus();
        fireEvent.click(next);
        expect(within(mia).getByRole('button', {name: /Nicht bewertet/})).toHaveFocus();
        expect(within(mia).getByRole('group', {name: 'Bewertung: Tiername'})).toHaveAttribute('data-review-highlight');
        expect(within(bello).getByRole('group', {name: 'Bewertung: Tiername'})).not.toHaveAttribute('data-review-highlight');
        fireEvent.click(within(mia).getByRole('button', {name: 'Bewertung: Tiername: Nicht bewertet'}));
        fireEvent.click(screen.getByRole('menuitem', {name: 'Korrekt'}));

        await waitFor(() => expect(within(mia).getByRole('button', {name: 'Bewertung: Tiername: Korrekt'})).toBeInTheDocument());
        expect(within(bello).getByRole('button', {name: 'Bewertung: Tiername: Nicht bewertet'})).toBeInTheDocument();
        expect(screen.getByRole('status')).toHaveTextContent('1 von 2 Feldern bewertet · 1 offen');
        fireEvent.click(next);
        expect(within(bello).getByRole('button', {name: /Nicht bewertet/})).toHaveFocus();
        expect(JSON.stringify(onChange.mock.lastCall?.[0]).match(/"pet-frame"/g)).toHaveLength(1);
    });

    it('keeps a correction with its computed row and shows the notice when the rows change', async () => {
        const list = {
            id: 'people',
            type: ElementType.ReplicatingContainer,
            label: 'Personen',
            headlineTemplate: 'Person #',
            value: {type: 'NoCode', referencedIds: ['source']},
            children: [{id: 'firstName', type: ElementType.Text, label: 'Vorname'}],
        };
        const frame = {
            id: 'people-frame',
            type: ElementType.ReviewFrame,
            label: 'Bewertung: Personen',
            required: true,
            options: [{value: 'correct', label: 'Korrekt', tone: ReviewFrameTone.Success, icon: ReviewFrameIcon.Check}],
            children: [list],
        };
        const alert = {id: 'changed-rows', type: ElementType.Alert, alertType: 'warning', title: 'Datensätze haben sich geändert', text: 'Bewerten Sie alle noch offenen Datensätze.'};
        const root = {
            id: 'root',
            type: ElementType.GroupLayout,
            children: [{id: 'source', type: ElementType.Text, label: 'Quelle'}, frame],
        } as unknown as AnyElement;
        const Review = () => {
            const [values, setValues] = useState<AuthoredElementValues>({
                source: literalAuthoredValue('Ada, Kim, Tom'),
                people: literalAuthoredValue(['Ada', 'Kim', 'Tom'].map((name) => (
                    {id: name, values: {firstName: literalAuthoredValue(name === 'Kim' ? 'Kimberly' : name)}}
                ))),
            });
            return (
                <ElementDerivationContext
                    element={root}
                    authoredElementValues={values}
                    onAuthoredElementValuesChange={setValues}
                    onDerive={(inputs) => {
                        const source = getLiteralElementValue(inputs, 'source') as string;
                        const names = source.split(', ');
                        return Promise.resolve({
                            effectiveValues: {
                                source,
                                people: names.map((name) => ({id: name, values: {firstName: name === 'Kim' ? 'Kimberly' : name}})),
                            },
                            elementStates: {
                                root: {visible: true},
                                source: {visible: true},
                                'people-frame': {visible: true, override: names.length < 3 ? {...frame, children: [list, alert]} : undefined},
                                'changed-rows': {visible: true},
                                people: {
                                    visible: true,
                                    rowsFixed: true,
                                    subStates: names.map((name) => ({id: name, states: {firstName: {visible: true, disabled: name !== 'Kim'}}})),
                                },
                            },
                        } as never);
                    }}
                />
            );
        };
        render(<Review/>);
        const names = () => screen.getAllByRole('textbox', {name: /Vorname/}).map((input) => (input as HTMLInputElement).value);
        await waitFor(() => expect(names()).toEqual(['Ada', 'Kimberly', 'Tom']));
        await waitFor(() => expect(screen.getByRole('textbox', {name: /Quelle/})).toBeEnabled());
        expect(screen.queryByRole('alert')).not.toBeInTheDocument();

        const source = screen.getByRole('textbox', {name: /Quelle/});
        fireEvent.change(source, {target: {value: 'Kim, Tom'}});
        fireEvent.blur(source);

        await waitFor(() => expect(names()).toEqual(['Kimberly', 'Tom']), {timeout: 3000});
        expect(screen.getByRole('alert')).toHaveTextContent('Datensätze haben sich geändert');
        expect(screen.getByRole('alert')).toHaveTextContent('Bewerten Sie alle noch offenen Datensätze.');
        expect(screen.getAllByRole('textbox', {name: /Vorname/})[0]).toBeEnabled();
        expect(screen.getAllByRole('textbox', {name: /Vorname/})[1]).toBeDisabled();
    });
});
