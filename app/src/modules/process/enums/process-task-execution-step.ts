export enum ProcessTaskExecutionStep {
    PreparingAttachments = 'PreparingAttachments',
    WaitingForAiProvider = 'WaitingForAiProvider',
    WaitingForResponse = 'WaitingForResponse',
    ProcessingResponse = 'ProcessingResponse',
    CreatingDocument = 'CreatingDocument',
    SendingEmail = 'SendingEmail',
    StoringAttachments = 'StoringAttachments',
}

export const ProcessTaskExecutionStepLabels: Record<ProcessTaskExecutionStep, string> = {
    [ProcessTaskExecutionStep.PreparingAttachments]: 'Anlagen werden vorbereitet',
    [ProcessTaskExecutionStep.WaitingForAiProvider]: 'Prosuna wartet auf die Antwort des KI-Dienstes',
    [ProcessTaskExecutionStep.WaitingForResponse]: 'Prosuna wartet auf die Antwort des Zielsystems',
    [ProcessTaskExecutionStep.ProcessingResponse]: 'Antwort wird verarbeitet',
    [ProcessTaskExecutionStep.CreatingDocument]: 'Dokument wird erstellt',
    [ProcessTaskExecutionStep.SendingEmail]: 'E-Mail wird versendet',
    [ProcessTaskExecutionStep.StoringAttachments]: 'Anlagen werden gespeichert',
};
