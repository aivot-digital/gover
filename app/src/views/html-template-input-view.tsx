import {useMemo} from 'react';
import {BaseViewProps} from './base-view';
import {
    HtmlTemplateInputElement,
    HtmlTemplateInputValue,
    type HtmlTemplatePreviewTestValues,
} from '../models/elements/form/input/html-template-input-element';
import {HtmlTemplateInputComponent} from '../components/html-template-input/html-template-input-component';
import {useOptionalProcessNodeEditorContext} from '../modules/process/pages/details/components/process-node-editor/process-node-editor-context';
import {ProcessNodeApiService} from '../modules/process/services/process-node-api-service';
import {hasDerivableAspects} from '../utils/has-derivable-aspects';

export function HtmlTemplateInputView(
    props: BaseViewProps<HtmlTemplateInputElement, HtmlTemplateInputValue>
) {
    const {
        element,
        setValue,
        value,
        errors,
        isBusy: isGloballyDisabled,
        isDeriving,
    } = props;
    const processNode = useOptionalProcessNodeEditorContext();
    const pdfNodeId = processNode?.isEditable &&
        processNode.provider.parentPluginKey === 'de.aivot.core' && processNode.provider.componentKey === 'pdf'
        ? processNode.node.id
        : null;

    const pdfPreview = useMemo(() => {
        if (pdfNodeId == null) {
            return undefined;
        }
        const api = new ProcessNodeApiService();
        return {
            loadPdfPreviewTestData: (signal: AbortSignal) => api.getPdfPreviewTestData(pdfNodeId, signal),
            renderPdfPreview: (template: HtmlTemplateInputValue, signal: AbortSignal, testData: HtmlTemplatePreviewTestValues) =>
                api.previewPdf(pdfNodeId, template, signal, testData),
        };
    }, [pdfNodeId]);

    const isDisabled = useMemo(() => {
        return element.disabled || isGloballyDisabled;
    }, [element.disabled, isGloballyDisabled]);

    const isBusy = useMemo(() => {
        return isDeriving && hasDerivableAspects(element);
    }, [isDeriving, element]);

    return (
        <HtmlTemplateInputComponent
            label={element.label ?? ''}
            hint={element.hint}
            error={errors != null ? errors.join(' ') : undefined}
            required={element.required}
            disabled={Boolean(isDisabled) || isBusy}
            value={value}
            onChange={setValue}
            {...pdfPreview}
        />
    );
}
