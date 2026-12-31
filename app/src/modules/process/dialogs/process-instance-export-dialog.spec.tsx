import {act, render, screen, waitFor} from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import {ThemeProvider} from '@mui/material';
import {afterEach, beforeEach, describe, expect, it, vi} from 'vitest';
import {BaseTheme} from '../../../theming/base-theme';
import {downloadBlobFile} from '../../../utils/download-utils';
import {ProcessInstanceExportApiService} from '../services/process-instance-export-api-service';
import {ProcessInstanceExportDialog} from './process-instance-export-dialog';

vi.mock('../../../utils/download-utils', () => ({downloadBlobFile: vi.fn()}));

function setup() {
    const onClose = vi.fn();
    const {unmount} = render(<ThemeProvider theme={BaseTheme}><ProcessInstanceExportDialog instanceId={17} onClose={onClose}/></ThemeProvider>);
    return {user: userEvent.setup(), onClose, unmount, button: screen.getByRole('button', {name: 'Herunterladen'})};
}

describe('ProcessInstanceExportDialog', () => {
    beforeEach(() => {
        vi.mocked(downloadBlobFile).mockClear();
        vi.spyOn(ProcessInstanceExportApiService.prototype, 'options').mockResolvedValue({
            tasks: [11, 12].map(id => ({id, name: 'Freigabe', started: '2026-12-01T10:00:00Z'})),
            attachments: [{key: 'a', name: 'Brief.pdf', taskId: 11}, {key: 'b', name: 'Anlage.pdf', taskId: 12}],
        });
    });
    afterEach(() => vi.restoreAllMocks());

    it('groups both actions on the left and cancels without exporting', async () => {
        const download = vi.spyOn(ProcessInstanceExportApiService.prototype, 'download');
        const {user, onClose, button} = setup();
        await waitFor(() => expect(button).toBeEnabled());
        button.focus();
        await user.tab();
        const cancel = screen.getByRole('button', {name: 'Abbrechen'});
        expect(button.parentElement).toHaveStyle({justifyContent: 'flex-start'});
        expect(button.nextElementSibling).toBe(cancel);
        expect(cancel).toHaveFocus();
        await user.click(cancel);
        expect(onClose).toHaveBeenCalledOnce();
        expect(download).not.toHaveBeenCalled();
    });

    it('downloads the PDF from the staff API using the server filename', async () => {
        const send = vi.spyOn(ProcessInstanceExportApiService.prototype, 'fetch').mockResolvedValue(new Response('pdf', {
            headers: {'Content-Type': 'application/pdf', 'Content-Disposition': "attachment; filename*=UTF-8''Pr%C3%BCfung.pdf"},
        }));
        const {user, onClose, button} = setup();
        await waitFor(() => expect(button).toBeEnabled());
        await user.click(button);
        expect(send).toHaveBeenCalledWith('POST', '/api/process-instances/17/export/', '{"scope":"Pdf"}', expect.anything());
        await waitFor(() => expect(onClose).toHaveBeenCalledOnce());
        expect(downloadBlobFile).toHaveBeenCalledWith('Prüfung.pdf', expect.anything());
    });

    it('retries loading options and downloads a complete ZIP without a file selection', async () => {
        vi.mocked(ProcessInstanceExportApiService.prototype.options).mockRejectedValueOnce(new Error('offline'));
        const send = vi.spyOn(ProcessInstanceExportApiService.prototype, 'fetch').mockResolvedValue(new Response('zip', {
            headers: {'Content-Type': 'application/zip', 'Content-Disposition': "attachment; filename*=UTF-8''Vorgangspaket-17.zip"},
        }));
        const {user, onClose, button} = setup();
        const retry = await screen.findByRole('button', {name: 'Erneut versuchen'});
        expect(button).toBeDisabled();
        await user.click(retry);
        await user.click(screen.getByRole('combobox', {name: /Exportumfang/}));
        await user.click(await screen.findByRole('option', {name: /Vorgangspaket/}));
        await user.click(button);
        await waitFor(() => expect(onClose).toHaveBeenCalledOnce());
        expect(send).toHaveBeenCalledWith('POST', '/api/process-instances/17/export/', '{"scope":"Instance"}',
            expect.objectContaining({headers: {Accept: 'application/zip, application/json'}}));
        expect(downloadBlobFile).toHaveBeenCalledWith('Vorgangspaket-17.zip', expect.anything());
    });

    it('starts just one download when the button is double-clicked', async () => {
        const pending = Promise.withResolvers<Response>();
        const send = vi.spyOn(ProcessInstanceExportApiService.prototype, 'fetch').mockReturnValue(pending.promise);
        const {user, onClose, button} = setup();
        await waitFor(() => expect(button).toBeEnabled());

        await user.dblClick(button);
        expect(button).toBeDisabled();
        expect(send).toHaveBeenCalledOnce();
        expect(downloadBlobFile).not.toHaveBeenCalled();

        await act(async () => pending.resolve(new Response('pdf', {
            headers: {'Content-Type': 'application/pdf', 'Content-Disposition': 'attachment; filename="Vorgangsverlauf.pdf"'},
        })));
        await waitFor(() => expect(onClose).toHaveBeenCalledOnce());
        expect(downloadBlobFile).toHaveBeenCalledOnce();
        expect(downloadBlobFile).toHaveBeenCalledWith('Vorgangsverlauf.pdf', expect.anything());
    });

    it.each(['cancel', 'unmount'])('aborts the transfer on %s and ignores late responses', async (action) => {
        const pending = Promise.withResolvers<Response>();
        const send = vi.spyOn(ProcessInstanceExportApiService.prototype, 'fetch').mockReturnValue(pending.promise);
        const {user, onClose, button, unmount} = setup();
        await waitFor(() => expect(button).toBeEnabled());
        await user.click(button);
        expect(button).toBeDisabled();
        const options = send.mock.calls[0][3];
        expect(options?.abort?.aborted).toBe(false);
        expect(options?.abortBeforeSend).toBe(options?.abort);
        if (action === 'cancel') await user.click(screen.getByRole('button', {name: 'Abbrechen'}));
        else unmount();
        expect(options?.abort?.aborted).toBe(true);
        await act(async () => pending.resolve(new Response('pdf', {headers: {'Content-Type': 'application/pdf'}})));
        expect(downloadBlobFile).not.toHaveBeenCalled();
        expect(onClose).toHaveBeenCalledTimes(action === 'cancel' ? 1 : 0);
    });

    it.each([['text/html', '<html>Sign in</html>'], ['application/pdf', '']])('rejects invalid %s downloads', async (type, body) => {
        vi.spyOn(ProcessInstanceExportApiService.prototype, 'fetch').mockResolvedValue(new Response(body, {headers: {'Content-Type': type}}));
        const {user, onClose, button} = setup();
        await waitFor(() => expect(button).toBeEnabled());
        await user.click(button);
        expect(await screen.findByText(/Der Export konnte nicht erstellt werden/)).toBeVisible();
        expect(downloadBlobFile).not.toHaveBeenCalled();
        expect(onClose).not.toHaveBeenCalled();
    });

    it('requires both inclusive task bounds and distinguishes repeat visits', async () => {
        const download = vi.spyOn(ProcessInstanceExportApiService.prototype, 'download').mockResolvedValue({fileName: 'a.pdf', blob: new Blob()});
        const {user, button} = setup();
        await user.click(await screen.findByRole('checkbox', {name: /Ausschnitt/}));
        expect(button).toBeDisabled();
        await user.click(screen.getByRole('combobox', {name: /Erste Aufgabe/}));
        await user.click(await screen.findByRole('option', {name: /2\. Freigabe/}));
        await user.click(screen.getByRole('combobox', {name: /Letzte Aufgabe/}));
        expect(screen.queryByRole('option', {name: /1\. Freigabe/})).toBeNull();
        await user.click(await screen.findByRole('option', {name: /2\. Freigabe/}));
        await user.click(button);
        expect(download).toHaveBeenCalledWith({scope: 'Pdf', firstTaskId: 12, lastTaskId: 12}, expect.any(AbortSignal));
    });

    it('never sends PDF bounds in a package and keeps the dialog open on failure', async () => {
        const download = vi.spyOn(ProcessInstanceExportApiService.prototype, 'download').mockRejectedValue(new Error('offline'));
        const {user, button, onClose} = setup();
        await user.click(await screen.findByRole('checkbox', {name: /Ausschnitt/}));
        await user.click(screen.getByRole('combobox', {name: /Exportumfang/}));
        await user.click(await screen.findByRole('option', {name: /Vorgangspaket/}));
        await user.click(screen.getByRole('checkbox', {name: /ausgewählte Anlagen/}));
        expect(button).toBeDisabled();
        await user.click(screen.getByRole('checkbox', {name: /Brief.pdf/}));
        await user.click(button);
        expect(download).toHaveBeenCalledWith({scope: 'Instance', attachmentKeys: ['a']}, expect.any(AbortSignal));
        expect(await screen.findByText(/Der Export konnte nicht erstellt werden/)).toBeVisible();
        expect(onClose).not.toHaveBeenCalled();
    });
});
