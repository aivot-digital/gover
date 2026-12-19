import {PhoneNumberFieldElement} from '../models/elements/form/input/phone-number-field-element';
import {EmailFieldElement} from '../models/elements/form/input/email-field-element';
import {DurationFieldElement, DurationLargestUnit, DurationPrecision} from '../models/elements/form/input/duration-field-element';
import {ElementType} from '../data/element-type/element-type';
import {type IntroductionStepElement} from '../models/elements/steps/introduction-step-element';
import {type SummaryStepElement} from '../models/elements/steps/summary-step-element';
import {type SubmitStepElement} from '../models/elements/steps/submit-step-element';
import {type AnyElement, AnyElementType} from '../models/elements/any-element';
import {generateElementIdForType} from './id-utils';
import {DateFieldComponentModelMode, DateFieldElement} from '../models/elements/form/input/date-field-element';
import {FormLayoutElement} from '../models/elements/form-layout-element';
import {BaseElement} from '../models/elements/base-element';
import {StepElement} from '../models/elements/steps/step-element';
import {AlertElement} from '../models/elements/form/content/alert-element';
import {BaseFormElement} from '../models/elements/form/base-form-element';
import {GroupLayout} from '../models/elements/form/layout/group-layout';
import {CheckboxFieldElement} from '../models/elements/form/input/checkbox-field-element';
import {BaseInputElement} from '../models/elements/form/base-input-element';
import {HeadlineElement} from '../models/elements/form/content/headline-element';
import {MultiCheckboxFieldElement} from '../models/elements/form/input/multi-checkbox-field-element';
import {NumberFieldElement} from '../models/elements/form/input/number-field-element';
import {ReplicatingContainerLayout} from '../models/elements/form/layout/replicating-container-layout';
import {RichtextElement} from '../models/elements/form/content/richtext-element';
import {SelectFieldElement} from '../models/elements/form/input/select-field-element';
import {SpacerElement} from '../models/elements/form/content/spacer-element';
import {TableFieldElement} from '../models/elements/form/input/table-field-element';
import {TextFieldElement} from '../models/elements/form/input/text-field-element';
import {TimeFieldComponentModelMode, TimeFieldElement} from '../models/elements/form/input/time-field-element';
import {ImageElement} from '../models/elements/form/content/image-element';
import {SubmittedStepElement} from '../models/elements/steps/submitted-step-element';
import {FileUploadElement} from '../models/elements/form/input/file-upload-element';
import {ChipInputFieldElement} from '../models/elements/form/input/chip-input-field-element';
import {DateTimeFieldElement} from '../models/elements/form/input/date-time-field-element';
import {DateRangeFieldElement} from '../models/elements/form/input/date-range-field-element';
import {TimeRangeFieldElement} from '../models/elements/form/input/time-range-field-element';
import {DateTimeRangeFieldElement} from '../models/elements/form/input/date-time-range-field-element';
import {MapPointFieldElement} from '../models/elements/form/input/map-point-field-element';
import {
    DomainAndUserSelectItemTypes,
    DomainUserSelectFieldElement,
} from '../models/elements/form/input/domain-user-select-field-element';
import {AssignmentContextFieldElement} from '../models/elements/form/input/assignment-context-field-element';
import {DataModelSelectFieldElement} from '../models/elements/form/input/data-model-select-field-element';
import {DataObjectSelectFieldElement} from '../models/elements/form/input/data-object-select-field-element';
import {RichTextInputElement} from '../models/elements/form/input/rich-text-input-element';
import {CodeInputElement, CodeInputFieldLanguage} from '../models/elements/form/input/code-input-element';
import {
    NoCodeInputFieldElement,
    NoCodeInputFieldReturnType,
} from '../models/elements/form/input/no-code-input-field-element';
import {UiDefinitionInputFieldElement} from '../models/elements/form/input/ui-definition-input-field-element';
import {SummaryLayoutElement} from '../models/elements/form/layout/summary-layout-element';
import {ProcessDataKeyInputFieldElement} from '../models/elements/form/input/process-data-key-input-field-element';
import {IdentityConfigElement} from '../models/elements/form/input/identity-config-element';
import {ProcessAttachmentDisplayElement} from '../models/elements/form/content/process-attachment-display-element';
import type {ReviewFrameLayout} from '../models/elements/form/layout/review-frame-layout';
import type {ProcessExecutionSummaryElement} from '../models/elements/form/content/process-execution-summary-element';
import {ProcessInstanceAttachmentSetSelectElement} from '../models/elements/form/input/process-instance-attachment-set-select-element';
import {ProcessIdentityIdInputElement} from '../models/elements/form/input/process-identity-id-input-element';
import {SecretSelectInputElement} from '../models/elements/form/input/secret-select-input-element';
import {AssetSelectInputElement} from '../models/elements/form/input/asset-select-input-element';
import type {IconSelectInputElement} from '../models/elements/form/input/icon-select-input-element';
import {DepartmentSelectInputElement} from '../models/elements/form/input/department-select-input-element';
import {AssetVisibility} from '../modules/assets/models/asset-visibility';
import {getDefaultElementWeight} from './element-widths';
import {HtmlTemplateInputElement} from '../models/elements/form/input/html-template-input-element';
import {
    StoragePathSelectorInputElement,
} from '../models/elements/form/input/storage-path-selector-input-element';
import {OptionsSourceType} from '../models/elements/form/input/options-source-type';
import {SelectFieldPresentation} from '../models/elements/form/input/select-field-presentation';
import {PaymentConfigElement} from '../models/elements/form/input/payment-config-element';
import {LinkButtonElement} from '../models/elements/form/content/link-button-element';
import {UiStructureReferenceElement} from '../models/elements/form/content/ui-structure-reference-element';

function makeBase<T extends ElementType>(t: T, id: string): BaseElement<T> {
    return {
        id: id,
        type: t,
        name: undefined,
        metadata: undefined,
        override: undefined,
        visibility: undefined,
        testProtocolSet: undefined,
    };
}

let currentDefaultParentElement: AnyElement | undefined;

function makeFormBase<T extends ElementType>(t: T, id: string): BaseFormElement<T> {
    return {
        ...makeBase(t, id),
        weight: getDefaultElementWeight(t, currentDefaultParentElement),
    };
}

function makeInputBase<T extends ElementType>(t: T, id: string): Omit<BaseInputElement<T>, 'label'> {
    return {
        ...makeFormBase(t, id),
        destinationKey: undefined,
        disabled: undefined,
        hint: undefined,
        required: undefined,
        technical: undefined,
        validation: undefined,
        value: undefined,
    };
}

const elementConstructors: {
    [ElementType.FormLayout]: (id: string) => FormLayoutElement;
    [ElementType.Step]: (id: string) => StepElement;
    [ElementType.Alert]: (id: string) => AlertElement;
    [ElementType.GroupLayout]: (id: string) => GroupLayout;
    [ElementType.Checkbox]: (id: string) => CheckboxFieldElement;
    [ElementType.Date]: (id: string) => DateFieldElement;
    [ElementType.Headline]: (id: string) => HeadlineElement;
    [ElementType.MultiCheckbox]: (id: string) => MultiCheckboxFieldElement;
    [ElementType.Number]: (id: string) => NumberFieldElement;
    [ElementType.PhoneNumber]: (id: string) => PhoneNumberFieldElement;
    [ElementType.Email]: (id: string) => EmailFieldElement;
    [ElementType.Duration]: (id: string) => DurationFieldElement;
    [ElementType.ReplicatingContainer]: (id: string) => ReplicatingContainerLayout;
    [ElementType.RichText]: (id: string) => RichtextElement;
    [ElementType.Select]: (id: string) => SelectFieldElement;
    [ElementType.Spacer]: (id: string) => SpacerElement;
    [ElementType.Table]: (id: string) => TableFieldElement;
    [ElementType.Text]: (id: string) => TextFieldElement;
    [ElementType.Time]: (id: string) => TimeFieldElement;
    [ElementType.IntroductionStep]: (id: string) => IntroductionStepElement;
    [ElementType.SubmitStep]: (id: string) => SubmitStepElement;
    [ElementType.SummaryStep]: (id: string) => SummaryStepElement;
    [ElementType.Image]: (id: string) => ImageElement;
    [ElementType.SubmittedStep]: (id: string) => SubmittedStepElement;
    [ElementType.FileUpload]: (id: string) => FileUploadElement;
    [ElementType.DialogLayout]: (id: string) => void;
    [ElementType.StepperLayout]: (id: string) => void;
    [ElementType.ConfigLayout]: (id: string) => void;
    [ElementType.FunctionInput]: (id: string) => void;
    [ElementType.CodeInput]: (id: string) => CodeInputElement;
    [ElementType.RichTextInput]: (id: string) => RichTextInputElement;
    [ElementType.UiDefinitionInput]: (id: string) => UiDefinitionInputFieldElement;
    [ElementType.IdentityConfigElement]: (id: string) => IdentityConfigElement;
    [ElementType.TabLayout]: (id: string) => void;
    [ElementType.ChipInput]: (id: string) => ChipInputFieldElement;
    [ElementType.DateTime]: (id: string) => DateTimeFieldElement;
    [ElementType.DateRange]: (id: string) => DateRangeFieldElement;
    [ElementType.TimeRange]: (id: string) => TimeRangeFieldElement;
    [ElementType.DateTimeRange]: (id: string) => DateTimeRangeFieldElement;
    [ElementType.MapPoint]: (id: string) => MapPointFieldElement;
    [ElementType.DomainAndUserSelect]: (id: string) => DomainUserSelectFieldElement;
    [ElementType.AssignmentContext]: (id: string) => AssignmentContextFieldElement;
    [ElementType.DataModelSelect]: (id: string) => DataModelSelectFieldElement;
    [ElementType.DataObjectSelect]: (id: string) => DataObjectSelectFieldElement;
    [ElementType.NoCodeInput]: (id: string) => NoCodeInputFieldElement;
    [ElementType.SummaryLayout]: (id: string) => SummaryLayoutElement;
    [ElementType.ProcessDataKeyInput]: (id: string) => ProcessDataKeyInputFieldElement;
    [ElementType.ProcessInstanceAttachmentSetSelect]: (id: string) => ProcessInstanceAttachmentSetSelectElement;
    [ElementType.ProcessIdentityIdInput]: (id: string) => ProcessIdentityIdInputElement;
    [ElementType.SecretSelectInput]: (id: string) => SecretSelectInputElement;
    [ElementType.AssetSelectInput]: (id: string) => AssetSelectInputElement;
    [ElementType.IconSelectInput]: (id: string) => IconSelectInputElement;
    [ElementType.DepartmentSelectInput]: (id: string) => DepartmentSelectInputElement;
    [ElementType.HtmlTemplateInput]: (id: string) => HtmlTemplateInputElement;
    [ElementType.StoragePathSelector]: (id: string) => StoragePathSelectorInputElement;
    [ElementType.PaymentConfigElement]: (id: string) => PaymentConfigElement;
    [ElementType.ProcessAttachmentDisplay]: (id: string) => ProcessAttachmentDisplayElement;
    [ElementType.LinkButton]: (id: string) => LinkButtonElement;
    [ElementType.ProcessExecutionSummary]: (id: string) => ProcessExecutionSummaryElement;
    [ElementType.UiStructureReference]: (id: string) => UiStructureReferenceElement;
    [ElementType.ReviewFrame]: (id: string) => ReviewFrameLayout;
} = {
    [ElementType.FormLayout]: (id) => ({
        ...makeBase(ElementType.FormLayout, id),
        headline: 'Ihr neues\nOnline-Formular',
        tabTitle: undefined,
        children: [],
        offlineSubmissionText: undefined,
        offlineSignatureNeeded: undefined,
        publicTitle: undefined,
        showOnFormIndexPage: true,
        managingDepartmentId: undefined,
        responsibleDepartmentId: undefined,
        pdfTemplateKey: undefined,
    }),
    [ElementType.Step]: (id) => ({
        ...makeBase(ElementType.Step, id),
        children: [],
        icon: undefined,
        title: undefined,
    }),
    [ElementType.Alert]: (id) => ({
        ...makeFormBase(ElementType.Alert, id),
        title: 'Hinweis',
        text: 'Nutzen Sie diesen Hinweis, um ausfüllenden Personen zusätzliche Informationen hervorgehoben bereitzustellen.',
        alertType: 'info',
    }),
    [ElementType.GroupLayout]: (id) => ({
        ...makeFormBase(ElementType.GroupLayout, id),
        children: [],
        marketplaceLink: null,
    }),
    [ElementType.Checkbox]: (id) => ({
        ...makeInputBase(ElementType.Checkbox, id),
        label: 'Bestätigungsfeld',
    }),
    [ElementType.Date]: (id) => ({
        ...makeInputBase(ElementType.Date, id),
        label: 'Datum',
        mode: DateFieldComponentModelMode.Day,
        autocomplete: undefined,
        placeholder: undefined,
    }),
    [ElementType.Headline]: (id) => ({
        ...makeFormBase(ElementType.Headline, id),
        content: 'Überschrift',
        small: false,
        uppercase: false,
    }),
    [ElementType.MultiCheckbox]: (id) => ({
        ...makeInputBase(ElementType.MultiCheckbox, id),
        label: 'Mehrfachauswahl',
        optionsSource: OptionsSourceType.Manual,
        codeListKey: undefined,
        options: [
            {
                value: 'option_1',
                label: 'Option 1',
            },
            {
                value: 'option_2',
                label: 'Option 2',
            },
            {
                value: 'option_3',
                label: 'Option 3',
            },
        ],
        displayInline: false,
        minimumRequiredOptions: undefined,
        maximumOptions: undefined,
    }),
    [ElementType.PhoneNumber]: (id) => ({
        ...makeInputBase(ElementType.PhoneNumber, id),
        label: 'Telefonnummer',
        defaultCountry: 'DE', preferredCountries: ['DE', 'AT', 'CH'], autocomplete: 'tel',
    }),
    [ElementType.Email]: (id) => ({
        ...makeInputBase(ElementType.Email, id),
        label: 'E-Mail-Adresse',
        allowLocalDomains: false, autocomplete: 'email',
    }),
    [ElementType.Duration]: (id) => ({
        ...makeInputBase(ElementType.Duration, id),
        label: 'Zeitdauer',
        precision: DurationPrecision.Minute,
        largestUnit: DurationLargestUnit.Hour,
        minDuration: undefined,
        maxDuration: undefined,
    }),
    [ElementType.Number]: (id) => ({
        ...makeInputBase(ElementType.Number, id),
        label: 'Zahl',
        placeholder: undefined,
        decimalPlaces: undefined,
        suffix: undefined,
    }),
    [ElementType.ReplicatingContainer]: (id) => ({
        ...makeInputBase(ElementType.ReplicatingContainer, id),
        label: 'Feldgruppe für mehrere Einträge',
        headlineTemplate: 'Datensatz Nr. #',
        children: [],
        minimumRequiredSets: undefined,
        maximumSets: undefined,
        addLabel: undefined,
        removeLabel: undefined,
        sortable: undefined,
    }),
    [ElementType.RichText]: (id) => ({
        ...makeFormBase(ElementType.RichText, id),
        content: 'Textanzeige',
    }),
    [ElementType.Select]: (id) => ({
        ...makeInputBase(ElementType.Select, id),
        label: 'Einzelauswahl',
        optionsSource: OptionsSourceType.Manual,
        codeListKey: undefined,
        options: [
            {
                value: 'option_1',
                label: 'Option 1',
            },
            {
                value: 'option_2',
                label: 'Option 2',
            },
            {
                value: 'option_3',
                label: 'Option 3',
            },
        ],
        autocomplete: undefined,
        presentation: SelectFieldPresentation.Radio,
        dependsOnSelectFieldId: undefined,
        placeholder: undefined,
    }),
    [ElementType.Spacer]: (id) => ({
        ...makeFormBase(ElementType.Spacer, id),
        height: '30',
    }),
    [ElementType.Table]: (id) => ({
        ...makeInputBase(ElementType.Table, id),
        label: 'Tabelle',
        fields: [
            {
                key: 'sp_1',
                label: 'Spalte 1',
                datatype: 'string',
                placeholder: 'Inhalt für Spalte 1',
                decimalPlaces: undefined,
                disabled: false,
                optional: false,
            },
            {
                key: 'sp_2',
                label: 'Spalte 2',
                datatype: 'string',
                placeholder: 'Inhalt für Spalte 2',
                decimalPlaces: undefined,
                disabled: false,
                optional: false,
            },
        ],
        maximumRows: undefined,
        minimumRequiredRows: undefined,
    }),
    [ElementType.Text]: (id) => ({
        ...makeInputBase(ElementType.Text, id),
        label: 'Texteingabe',
        autocomplete: undefined,
        placeholder: undefined,
        isMultiline: false,
        maxCharacters: undefined,
        minCharacters: undefined,
        suggestions: undefined,
        prefix: undefined,
        copyable: false,
        copyValueTemplate: undefined,
    }),
    [ElementType.Time]: (id) => ({
        ...makeInputBase(ElementType.Time, id),
        label: 'Uhrzeit',
        mode: TimeFieldComponentModelMode.Minute,
    }),
    [ElementType.IntroductionStep]: (id) => ({
        ...makeFormBase(ElementType.IntroductionStep, id),
        initiativeName: undefined,
        initiativeLogoLink: undefined,
        initiativeLink: undefined,
        teaserText: undefined,
        organization: undefined,
        eligiblePersons: undefined,
        supportingDocuments: undefined,
        documentsToAttach: undefined,
        expiring: undefined,
        expectedCosts: undefined,
        privacyText: 'Bitte beachten Sie die {privacy}Hinweise zum Datenschutz{/privacy}.',
        children: [],
    }),
    [ElementType.SubmitStep]: (id) => ({
        ...makeFormBase(ElementType.SubmitStep, id),
        textPreSubmit: 'Sie können Ihre Angaben nun übermitteln. Bitte prüfen Sie zuvor, ob Ihre Angaben vollständig und richtig sind.',
        textPostSubmit: undefined,
        textProcessingTime: undefined,
        documentsToReceive: undefined,
            }),
    [ElementType.SummaryStep]: (id) => ({
        ...makeFormBase(ElementType.SummaryStep, id),
    }),
    [ElementType.Image]: (id) => ({
        ...makeFormBase(ElementType.Image, id),
        alt: undefined,
        src: undefined,
        height: undefined,
        width: undefined,
        caption: undefined,
    }),
    [ElementType.SubmittedStep]: (id) => ({
        ...makeFormBase(ElementType.SubmittedStep, id),
    }),
    [ElementType.FileUpload]: (id) => ({
        ...makeInputBase(ElementType.FileUpload, id),
        label: 'Anlage',
        extensions: ['pdf'],
        isMultifile: undefined,
        maxFiles: undefined,
        minFiles: undefined,
        submittedFileName: 'Anlage',
    }),
    [ElementType.DialogLayout]: (id) => ({}),
    [ElementType.StepperLayout]: (id) => ({}),
    [ElementType.ConfigLayout]: (id) => ({}),
    [ElementType.FunctionInput]: (id) => ({}),
    [ElementType.CodeInput]: (id) => ({
        ...makeInputBase(ElementType.CodeInput, id),
        label: 'Codeeingabe',
        language: CodeInputFieldLanguage.Javascript,
        editorHeight: 240,
        wordWrap: false,
    }),
    [ElementType.RichTextInput]: (id) => ({
        ...makeInputBase(ElementType.RichTextInput, id),
        label: 'Texteingabe mit Formatierung',
        reducedMode: false,
        maxCharacters: 5000,
    }),
    [ElementType.UiDefinitionInput]: (id) => ({
        ...makeInputBase(ElementType.UiDefinitionInput, id),
        label: 'UI-Definition',
        elementType: undefined,
        displayContext: undefined,
        openExternalEditor: undefined,
    }),
    [ElementType.IdentityConfigElement]: (id) => ({
        ...makeInputBase(ElementType.IdentityConfigElement, id),
        label: 'Angaben zur Identität',
        options: [],
        allowsMail: false,
    }),
    [ElementType.TabLayout]: (id) => ({}),
    [ElementType.ChipInput]: (id) => ({
        ...makeInputBase(ElementType.ChipInput, id),
        label: 'Mehrfach-Texteingabe',
        placeholder: 'Eintrag hinzufügen',
        suggestions: undefined,
        optionsSource: OptionsSourceType.Manual,
        codeListKey: undefined,
        minItems: undefined,
        maxItems: undefined,
        allowDuplicates: false,
    }),
    [ElementType.DateTime]: (id) => ({
        ...makeInputBase(ElementType.DateTime, id),
        label: 'Datum und Uhrzeit',
        placeholder: undefined,
        mode: TimeFieldComponentModelMode.Minute,
    }),
    [ElementType.DateRange]: (id) => ({
        ...makeInputBase(ElementType.DateRange, id),
        label: 'Datumsspanne',
        mode: DateFieldComponentModelMode.Day,
        placeholder: undefined,
    }),
    [ElementType.TimeRange]: (id) => ({
        ...makeInputBase(ElementType.TimeRange, id),
        label: 'Zeitspanne',
        mode: TimeFieldComponentModelMode.Minute,
    }),
    [ElementType.DateTimeRange]: (id) => ({
        ...makeInputBase(ElementType.DateTimeRange, id),
        label: 'Datums- und Zeitspanne',
        placeholder: undefined,
        mode: TimeFieldComponentModelMode.Minute,
    }),
    [ElementType.MapPoint]: (id) => ({
        ...makeInputBase(ElementType.MapPoint, id),
        label: 'Kartenpunkt',
        zoom: 14,
        centerLatitude: 52.52,
        centerLongitude: 13.405,
    }),
    [ElementType.DomainAndUserSelect]: (id) => ({
        ...makeInputBase(ElementType.DomainAndUserSelect, id),
        label: 'Personenkreis',
        placeholder: 'Organisationseinheit, Team oder Mitarbeiter:in suchen',
        minItems: undefined,
        maxItems: undefined,
        allowedTypes: DomainAndUserSelectItemTypes,
        processAccessConstraint: undefined,
    }),
    [ElementType.AssignmentContext]: (id) => ({
        ...makeInputBase(ElementType.AssignmentContext, id),
        label: 'Verantwortlicher Personenkreis',
        headline: 'Verantwortlicher Personenkreis',
        text: 'Wählen Sie Organisationseinheiten, Teams oder Mitarbeiter:innen aus. Prosuna weist die Aufgabe einer berechtigten Person aus diesem Personenkreis zu.',
        placeholder: 'Organisationseinheit, Team oder Mitarbeiter:in suchen',
        minItems: undefined,
        maxItems: undefined,
        allowedTypes: DomainAndUserSelectItemTypes,
        processAccessConstraint: undefined,
    }),
    [ElementType.DataModelSelect]: (id) => ({
        ...makeInputBase(ElementType.DataModelSelect, id),
        label: 'Datenmodell',
        placeholder: 'Datenmodell auswählen',
    }),
    [ElementType.DataObjectSelect]: (id) => ({
        ...makeInputBase(ElementType.DataObjectSelect, id),
        label: 'Datenobjekt',
        placeholder: 'Datenobjekt auswählen',
        dataModelKey: undefined,
        dataLabelAttributeKey: undefined,
    }),
    [ElementType.NoCodeInput]: (id) => ({
        ...makeInputBase(ElementType.NoCodeInput, id),
        label: 'No-Code-Eingabe',
        returnType: NoCodeInputFieldReturnType.BOOLEAN,
    }),
    [ElementType.SummaryLayout]: (id) => ({
        ...makeFormBase(ElementType.SummaryLayout, id),
        children: [],
    }),
    [ElementType.ProcessDataKeyInput]: (id) => ({
        ...makeInputBase(ElementType.ProcessDataKeyInput, id),
        label: 'Datenschlüssel',
        disableWildCards: false,
        scopeProcessDataKeyInputElementId: undefined,
    }),
    [ElementType.ProcessInstanceAttachmentSetSelect]: (id) => ({
        ...makeInputBase(ElementType.ProcessInstanceAttachmentSetSelect, id),
        label: 'Anlagensätze',
        placeholder: 'Anlagensatz auswählen',
        minItems: undefined,
        maxItems: undefined,
    }),
    [ElementType.ProcessIdentityIdInput]: (id) => ({
        ...makeInputBase(ElementType.ProcessIdentityIdInput, id),
        label: 'Identität',
        placeholder: 'Identität auswählen',
        requiresCommunication: false,
    }),
    [ElementType.SecretSelectInput]: (id) => ({
        ...makeInputBase(ElementType.SecretSelectInput, id),
        label: 'Geheimnis',
        placeholder: 'Geheimnis auswählen',
    }),
    [ElementType.IconSelectInput]: (id) => ({
        ...makeInputBase(ElementType.IconSelectInput, id),
        label: 'Symbol',
    }),
    [ElementType.AssetSelectInput]: (id) => ({
        ...makeInputBase(ElementType.AssetSelectInput, id),
        label: 'Datei',
        placeholder: 'Keine Datei ausgewählt',
        dialogTitle: 'Datei auswählen',
        allowedMimeTypes: undefined,
        assetVisibility: AssetVisibility.All,
    }),
    [ElementType.DepartmentSelectInput]: (id) => ({
        ...makeInputBase(ElementType.DepartmentSelectInput, id),
        label: 'Organisationseinheit',
        placeholder: 'Keine Organisationseinheit ausgewählt',
        dialogTitle: 'Organisationseinheit auswählen',
    }),
    [ElementType.HtmlTemplateInput]: (id) => ({
        ...makeInputBase(ElementType.HtmlTemplateInput, id),
        label: 'HTML-Vorlage',
    }),
    [ElementType.StoragePathSelector]: (id) => ({
        ...makeInputBase(ElementType.StoragePathSelector, id),
        label: 'Speicherpfad',
        placeholder: 'Ordner auswählen',
        storageProviderSelectHint: undefined,
        allowedStorageProviderTypes: undefined,
        allowReadOnlyStorageProviders: false,
    }),
    [ElementType.PaymentConfigElement]: (id) => ({
        ...makeInputBase(ElementType.PaymentConfigElement, id),
        label: 'Zahlung',
    }),
    [ElementType.ProcessAttachmentDisplay]: (id) => ({
        ...makeFormBase(ElementType.ProcessAttachmentDisplay, id),
        attachmentSetKey: undefined,
        label: undefined,
        hint: undefined,
    }),
    [ElementType.LinkButton]: (id) => ({
        ...makeFormBase(ElementType.LinkButton, id),
        label: 'Link öffnen',
        icon: undefined,
        href: undefined,
        openInNewTab: true,
        staffTaskEvent: undefined,
        customerTaskEvent: undefined,
        variant: 'contained',
        color: 'primary',
    }),
    [ElementType.ProcessExecutionSummary]: (id) => ({
        ...makeFormBase(ElementType.ProcessExecutionSummary, id),
        title: '',
        markdown: '',
    }),
    [ElementType.UiStructureReference]: (id) => ({
        ...makeFormBase(ElementType.UiStructureReference, id),
        sourceNodeDataKey: undefined,
        sourceFieldId: undefined,
        sourceElementId: undefined,
    }),
    [ElementType.ReviewFrame]: (id) => ({
        ...makeInputBase(ElementType.ReviewFrame, id),
        label: 'Prüfrahmen',
        options: [],
        pending: undefined,
        showStatusLabel: undefined,
        instruction: undefined,
        details: undefined,
        detailsTitle: undefined,
        children: [],
    }),
};

export function generateElementWithDefaultValues<T extends ElementType>(type: T, parentElement?: AnyElement): AnyElementType<T> {
    const id = generateElementIdForType(type);
    const previousParentElement = currentDefaultParentElement;
    currentDefaultParentElement = parentElement;

    try {
        return elementConstructors[type](id) as AnyElementType<T>;
    } finally {
        currentDefaultParentElement = previousParentElement;
    }
}
