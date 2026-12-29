import {act, fireEvent, render, screen} from '@testing-library/react';
import {describe, expect, it, vi} from 'vitest';
import {ConfirmProvider, useConfirm} from './confirm-provider';

type Question = Parameters<ReturnType<typeof useConfirm>>[0];

/** Asks the given question with a click and hands its answer on. */
function Asker(props: {label: string; question: Question; onAnswer: (answer: boolean) => void}) {
    const confirm = useConfirm();
    return (
        <button
            type="button"
            onClick={() => {
                void confirm(props.question).then(props.onAnswer);
            }}
        >
            {props.label}
        </button>
    );
}

/** Renders a page that asks the given question and returns what receives the answer. */
function renderAsker(question: Question) {
    const onAnswer = vi.fn();
    render(
        <ConfirmProvider>
            <Asker
                label="Fragen"
                question={question}
                onAnswer={onAnswer}
            />
        </ConfirmProvider>,
    );
    return onAnswer;
}

const ask = (label = 'Fragen') => fireEvent.click(screen.getByText(label));
const question = (title: string) => screen.queryByRole('dialog', {name: title});
/** Lets the answer of a question reach whoever asked it. */
const answered = () => act(async () => undefined);

describe('ConfirmProvider', () => {
    it('answers true once the question is confirmed and closes it', async () => {
        const onAnswer = renderAsker({title: 'Eintrag übernehmen?'});
        ask();
        expect(question('Eintrag übernehmen?')).toBeVisible();

        fireEvent.click(screen.getByRole('button', {name: 'Bestätigen'}));
        await answered();

        expect(onAnswer).toHaveBeenCalledExactlyOnceWith(true);
        expect(question('Eintrag übernehmen?')).not.toBeInTheDocument();
    });

    it('answers false once the question is cancelled', async () => {
        const onAnswer = renderAsker({title: 'Eintrag übernehmen?'});
        ask();

        fireEvent.click(screen.getByRole('button', {name: 'Abbrechen'}));
        await answered();

        expect(onAnswer).toHaveBeenCalledExactlyOnceWith(false);
        expect(question('Eintrag übernehmen?')).not.toBeInTheDocument();
    });

    it('answers false once the question is closed with the button of its title', async () => {
        const onAnswer = renderAsker({title: 'Eintrag übernehmen?'});
        ask();

        fireEvent.click(screen.getByRole('button', {name: 'Schließen'}));
        await answered();

        expect(onAnswer).toHaveBeenCalledExactlyOnceWith(false);
    });

    it('shows the question as its options describe it', async () => {
        const onAnswer = renderAsker({
            title: 'Ordner löschen',
            isDestructive: true,
            cancelButtonText: 'Behalten',
            children: <p>Alle enthaltenen Dateien werden gelöscht.</p>,
        });
        ask();

        expect(screen.getByText('Alle enthaltenen Dateien werden gelöscht.')).toBeVisible();
        expect(screen.getByRole('button', {name: 'Behalten'})).toBeVisible();
        fireEvent.click(screen.getByRole('button', {name: 'Löschen'}));
        await answered();

        expect(onAnswer).toHaveBeenCalledExactlyOnceWith(true);
    });

    it('can be asked again after an answer', async () => {
        const onAnswer = renderAsker({title: 'Eintrag übernehmen?'});
        ask();
        fireEvent.click(screen.getByRole('button', {name: 'Abbrechen'}));
        await answered();

        ask();
        fireEvent.click(screen.getByRole('button', {name: 'Bestätigen'}));
        await answered();

        expect(onAnswer.mock.calls).toEqual([[false], [true]]);
    });

    describe('with a signal that withdraws the question', () => {
        it('closes the question and answers false once the signal fires', async () => {
            const withdrawn = new AbortController();
            const onAnswer = renderAsker({title: 'Datei öffentlich schalten?', abort: withdrawn.signal});
            ask();
            expect(question('Datei öffentlich schalten?')).toBeVisible();

            // What the question is about no longer applies. Left open, it could still be confirmed.
            act(() => withdrawn.abort());
            await answered();

            expect(onAnswer).toHaveBeenCalledExactlyOnceWith(false);
            expect(question('Datei öffentlich schalten?')).not.toBeInTheDocument();
        });

        it('does not ask a question whose signal has fired already', async () => {
            const withdrawn = new AbortController();
            withdrawn.abort();
            const onAnswer = renderAsker({title: 'Datei öffentlich schalten?', abort: withdrawn.signal});

            ask();
            await answered();

            expect(onAnswer).toHaveBeenCalledExactlyOnceWith(false);
            expect(question('Datei öffentlich schalten?')).not.toBeInTheDocument();
        });

        it('is answered as usual for as long as the signal does not fire', async () => {
            const withdrawn = new AbortController();
            const onAnswer = renderAsker({title: 'Datei öffentlich schalten?', abort: withdrawn.signal});
            ask();

            fireEvent.click(screen.getByRole('button', {name: 'Bestätigen'}));
            await answered();

            expect(onAnswer).toHaveBeenCalledExactlyOnceWith(true);
            // The answer stands; a signal that fires afterwards changes nothing about it.
            act(() => withdrawn.abort());
            await answered();
            expect(onAnswer).toHaveBeenCalledTimes(1);
        });

        it('leaves a later question open when the signal of an answered one fires', async () => {
            const withdrawn = new AbortController();
            const onFirstAnswer = vi.fn();
            const onSecondAnswer = vi.fn();
            render(
                <ConfirmProvider>
                    <Asker
                        label="Erste Frage"
                        question={{title: 'Datei öffentlich schalten?', abort: withdrawn.signal}}
                        onAnswer={onFirstAnswer}
                    />
                    <Asker
                        label="Zweite Frage"
                        question={{title: 'Ordner löschen'}}
                        onAnswer={onSecondAnswer}
                    />
                </ConfirmProvider>,
            );
            ask('Erste Frage');
            fireEvent.click(screen.getByRole('button', {name: 'Abbrechen'}));
            await answered();
            // The dialog hides the page behind it from the accessibility tree, not from a click in a test.
            ask('Zweite Frage');
            expect(question('Ordner löschen')).toBeVisible();

            act(() => withdrawn.abort());
            await answered();

            // The signal belongs to the first question. The one that is shown now is another one.
            expect(question('Ordner löschen')).toBeVisible();
            expect(onSecondAnswer).not.toHaveBeenCalled();
            expect(onFirstAnswer).toHaveBeenCalledExactlyOnceWith(false);
        });
    });
});
