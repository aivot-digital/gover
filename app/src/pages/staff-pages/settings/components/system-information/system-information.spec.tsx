import {render, screen} from '@testing-library/react';
import {afterEach, describe, expect, it, vi} from 'vitest';
import {SystemInformation} from './system-information';

vi.mock('../../../../../modules/system/system-api-service', () => ({
    SystemApiService: class {
        getHealth() {
            return new Promise(() => undefined);
        }
    },
}));

vi.mock('../../../../../dialogs/debug-information-dialog/debug-information-dialog', () => ({
    DebugInformationDialog: () => null,
}));

const megabytes = 1024 * 1024;

function getUploadLimitRow(label: string): HTMLElement {
    return screen.getByRole('cell', {name: label}).closest('tr') as HTMLElement;
}

describe('SystemInformation', () => {
    afterEach(() => {
        AppConfig.maxUploadFileSizeInBytes = -1;
        AppConfig.maxUploadTotalSizeInBytes = -1;
        AppConfig.maxAttachmentStorageProviderFileSizeInBytes = 0;
        AppConfig.maxAttachmentFileSizeInBytes = 0;
    });

    it('shows the system-wide, storage provider and effective upload limits', () => {
        AppConfig.maxUploadFileSizeInBytes = 100 * megabytes;
        AppConfig.maxUploadTotalSizeInBytes = 500 * megabytes;
        AppConfig.maxAttachmentStorageProviderFileSizeInBytes = 1.5 * megabytes;
        AppConfig.maxAttachmentFileSizeInBytes = 1.5 * megabytes;

        render(<SystemInformation/>);

        expect(getUploadLimitRow('Systemweit je Datei')).toHaveTextContent('100 MB');
        expect(getUploadLimitRow('Systemweit je Upload')).toHaveTextContent('500 MB für alle gemeinsam gesendeten Dateien');
        expect(getUploadLimitRow('Speicheranbieter für Vorgangsanlagen')).toHaveTextContent('1,5 MB je Datei');
        expect(getUploadLimitRow('Wirksam für Anlagen')).toHaveTextContent('1,5 MB je Datei');
    });

    it('shows missing limits as such', () => {
        render(<SystemInformation/>);

        expect(getUploadLimitRow('Systemweit je Datei')).toHaveTextContent('Keine Grenze');
        expect(getUploadLimitRow('Systemweit je Upload')).toHaveTextContent('Keine Grenze');
        expect(getUploadLimitRow('Speicheranbieter für Vorgangsanlagen')).toHaveTextContent('Keine zusätzliche Grenze');
        expect(getUploadLimitRow('Wirksam für Anlagen')).toHaveTextContent('Keine Grenze');
    });
});
