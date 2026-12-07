import {render, screen} from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import {describe, expect, it, vi} from 'vitest';
import {ElementType} from '../../data/element-type/element-type';
import {DepartmentApiService} from '../../modules/departments/services/department-api-service';
import {generateElementWithDefaultValues} from '../../utils/generate-element-with-default-values';
import {HelpDialog} from './help.dialog';

describe('HelpDialog', () => {
    it('shows the instructions, draft help and expected confirmation for start forms', async () => {
        const user = userEvent.setup();
        const form = generateElementWithDefaultValues(ElementType.FormLayout);
        render(<HelpDialog open form={form} onHide={vi.fn()}/>);

        expect(screen.getByRole('button', {name: 'Kann ich dieses Formular zwischenspeichern und später weiterbearbeiten?'}))
            .toBeVisible();
        await user.click(screen.getByRole('button', {name: 'Wie funktioniert das Online-Formular?'}));

        expect(screen.getByText(/^Füllen Sie die Pflichtfelder aus\. Felder mit dem Zusatz „optional“ können Sie freilassen\./))
            .toBeVisible();

        await user.click(screen.getByRole('button', {name: 'Woran erkenne ich, dass meine Angaben übermittelt wurden?'}));
        expect(screen.getByText(/Nach erfolgreicher Übermittlung erscheint die Meldung „Angaben erfolgreich übermittelt“/))
            .toBeVisible();
    });

    it('shows the instructions and task confirmation for an existing case', async () => {
        const user = userEvent.setup();
        render(<HelpDialog open onHide={vi.fn()}/>);

        expect(screen.getByRole('button', {name: 'Benötige ich ein Konto?'})).toBeVisible();
        expect(screen.getByRole('button', {name: 'Wie funktioniert das Online-Formular?'})).toBeVisible();
        expect(screen.queryByRole('button', {name: 'Kann ich dieses Formular zwischenspeichern und später weiterbearbeiten?'}))
            .not.toBeInTheDocument();

        await user.click(screen.getByRole('button', {name: 'Woran erkenne ich, dass meine Angaben übermittelt wurden?'}));
        expect(screen.getByText(/erscheint in der Aufgabe der Hinweis „Angaben übermittelt“/)).toBeVisible();
        expect(screen.queryByText(/PDF-Kopie bereitsteht/)).not.toBeInTheDocument();
    });

    it('omits the contact reference if the configured department has no support details', async () => {
        const retrievePublic = vi.spyOn(DepartmentApiService.prototype, 'retrievePublic')
            .mockResolvedValueOnce({id: 42, specialSupportInfo: '   '});

        render(<HelpDialog open onHide={vi.fn()} legalSupportDepartmentId={42}/>);

        expect(await screen.findByRole('heading', {name: 'Fachliche Unterstützung'})).toBeVisible();
        expect(screen.queryByText(/oben gezeigten Möglichkeiten/)).not.toBeInTheDocument();
        retrievePublic.mockRestore();
    });
});
