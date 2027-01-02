export enum ProcessTaskExecutionStep {
    PreparingAttachments = 'PreparingAttachments',
    WaitingForAiProvider = 'WaitingForAiProvider',
    ProcessingResponse = 'ProcessingResponse',
}

export const ProcessTaskExecutionStepLabels: Record<ProcessTaskExecutionStep, string> = {
    [ProcessTaskExecutionStep.PreparingAttachments]: 'Anlagen werden vorbereitet',
    [ProcessTaskExecutionStep.WaitingForAiProvider]: 'Prosuna wartet auf die Antwort des KI-Dienstes',
    [ProcessTaskExecutionStep.ProcessingResponse]: 'Antwort wird verarbeitet',
};
