import {PhoneNumberFieldEditor} from './phone-number-field-editor';
import {EmailFieldEditor} from './email-field-editor';
import {DurationFieldEditor} from './duration-field-editor';
import {ElementType} from '../data/element-type/element-type';
import {type ElementTypesMap} from '../data/element-type/element-types-map';
import {TextFieldEditor} from './text-field-editor';
import {type BaseEditor} from './base-editor';
import {RootComponentEditor} from '../components/form/root.component.editor';
import {StepComponentEditor} from '../components/step/step.component.editor';
import {NumberFieldEditor} from './number-field-editor';
import {AlertEditor} from './alert-editor';
import {SelectFieldEditor} from './select-field-editor';
import {DateFieldEditor} from './date-field-editor';
import {ImageEditor} from '../components/image/image-editor';
import {
    MultiCheckboxFieldComponentEditor,
} from '../components/multi-checkbox-field/multi-checkbox-field.component.editor';
import {HeadlineComponentEditor} from '../components/headline/headline.component.editor';
import {ReplicatingContainerEditor} from '../components/replicating-container/replicating-container.editor';
import {RichtextComponentEditor} from '../components/richtext/richtext.component.editor';
import {SpacerComponentEditor} from '../components/spacer/spacer.component.editor';
import {TableFieldComponentEditor} from '../components/table-field/table-field.component.editor';
import {
    GeneralInformationComponentEditor,
} from '../components/general-information/general-information.component.editor';
import {SubmitComponentEditor} from '../components/submit/submit.component.editor';
import {FileUploadEditor} from '../components/file-upload-field/file-upload.editor';
import {ContainerEditor} from './container-editor';
import {ChipInputFieldEditor} from './chip-input-field-editor';
import {DateTimeFieldEditor} from './date-time-field-editor';
import {DateRangeFieldEditor} from './date-range-field-editor';
import {TimeRangeFieldEditor} from './time-range-field-editor';
import {DateTimeRangeFieldEditor} from './date-time-range-field-editor';
import {TimeFieldEditor} from './time-field-editor';
import {MapPointFieldEditor} from './map-point-field-editor';
import {DomainUserSelectFieldEditor} from './domain-user-select-field-editor';
import {AssignmentContextFieldEditor} from './assignment-context-field-editor';
import {DataModelSelectFieldEditor} from './data-model-select-field-editor';
import {DataObjectSelectFieldEditor} from './data-object-select-field-editor';
import {RichTextInputFieldEditor} from './rich-text-input-field-editor';
import {CodeInputFieldEditor} from './code-input-field-editor';
import {NoCodeInputFieldEditor} from './no-code-input-field-editor';
import {UiDefinitionInputFieldEditor} from './ui-definition-input-field-editor';
import {ProcessAttachmentDisplayEditor} from './process-attachment-display-editor';
import {
    ProcessInstanceAttachmentSetSelectFieldEditor,
} from './process-instance-attachment-set-select-field-editor';
import {StoragePathSelectorInputFieldEditor} from './storage-path-selector-input-field-editor';
import {ProcessDataKeyInputFieldEditor} from './process-data-key-input-field-editor';
import {LinkButtonEditor} from './link-button-editor';
import {UiStructureReferenceEditor} from './ui-structure-reference-editor';
import {ProcessIdentityIdInputFieldEditor} from './process-identity-id-input-field-editor';
import {SecretSelectInputFieldEditor} from './secret-select-input-field-editor';
import {AssetSelectInputFieldEditor} from './asset-select-input-field-editor';

export interface EditorTab {
    label: string;
    editor: BaseEditor<any>;
}

export interface EditorSet {
    default: BaseEditor<any>;
    additionalTabs?: EditorTab[];
}

export const editors: ElementTypesMap<EditorSet | null> = {
    [ElementType.FormLayout]: {
        default: RootComponentEditor,
    },
    [ElementType.Step]: {
        default: StepComponentEditor,
    },
    [ElementType.Alert]: {
        default: AlertEditor,
    },
    [ElementType.Image]: {
        default: ImageEditor,
    },
    [ElementType.GroupLayout]: {
        default: ContainerEditor,
    },
    [ElementType.Checkbox]: null,
    [ElementType.Date]: {
        default: DateFieldEditor,
    },
    [ElementType.Headline]: {
        default: HeadlineComponentEditor,
    },
    [ElementType.MultiCheckbox]: {
        default: MultiCheckboxFieldComponentEditor,
    },
    [ElementType.PhoneNumber]: {default: PhoneNumberFieldEditor},
    [ElementType.Email]: {default: EmailFieldEditor},
    [ElementType.Duration]: {default: DurationFieldEditor},
    [ElementType.Number]: {
        default: NumberFieldEditor,
    },
    [ElementType.ReplicatingContainer]: {
        default: ReplicatingContainerEditor,
    },
    [ElementType.RichText]: {
        default: RichtextComponentEditor,
    },
    [ElementType.Select]: {
        default: SelectFieldEditor,
    },
    [ElementType.Spacer]: {
        default: SpacerComponentEditor,
    },
    [ElementType.Table]: {
        default: TableFieldComponentEditor,
    },
    [ElementType.Text]: {
        default: TextFieldEditor,
    },
    [ElementType.Time]: {
        default: TimeFieldEditor,
    },
    [ElementType.IntroductionStep]: {
        default: GeneralInformationComponentEditor,
    },
    [ElementType.SummaryStep]: null,
    [ElementType.SubmitStep]: {
        default: SubmitComponentEditor,
    },
    [ElementType.SubmittedStep]: {
        default: SubmitComponentEditor,
    },
    [ElementType.FileUpload]: {
        default: FileUploadEditor,
    },
    [ElementType.DialogLayout]: null,
    [ElementType.StepperLayout]: null,
    [ElementType.ConfigLayout]: null,
    [ElementType.FunctionInput]: null,
    [ElementType.CodeInput]: {
        default: CodeInputFieldEditor,
    },
    [ElementType.RichTextInput]: {
        default: RichTextInputFieldEditor,
    },
    [ElementType.UiDefinitionInput]: {
        default: UiDefinitionInputFieldEditor,
    },
    [ElementType.IdentityConfigElement]: null,
    [ElementType.PaymentConfigElement]: null,
    [ElementType.TabLayout]: null,
    [ElementType.ChipInput]: {
        default: ChipInputFieldEditor,
    },
    [ElementType.DateTime]: {
        default: DateTimeFieldEditor,
    },
    [ElementType.DateRange]: {
        default: DateRangeFieldEditor,
    },
    [ElementType.TimeRange]: {
        default: TimeRangeFieldEditor,
    },
    [ElementType.DateTimeRange]: {
        default: DateTimeRangeFieldEditor,
    },
    [ElementType.MapPoint]: {
        default: MapPointFieldEditor,
    },
    [ElementType.DomainAndUserSelect]: {
        default: DomainUserSelectFieldEditor,
    },
    [ElementType.AssignmentContext]: {
        default: AssignmentContextFieldEditor,
    },
    [ElementType.DataModelSelect]: {
        default: DataModelSelectFieldEditor,
    },
    [ElementType.DataObjectSelect]: {
        default: DataObjectSelectFieldEditor,
    },
    [ElementType.NoCodeInput]: {
        default: NoCodeInputFieldEditor,
    },
    [ElementType.SummaryLayout]: null,
    [ElementType.ProcessDataKeyInput]: {
        default: ProcessDataKeyInputFieldEditor,
    },
    [ElementType.ProcessInstanceAttachmentSetSelect]: {
        default: ProcessInstanceAttachmentSetSelectFieldEditor,
    },
    [ElementType.ProcessIdentityIdInput]: {
        default: ProcessIdentityIdInputFieldEditor,
    },
    [ElementType.SecretSelectInput]: {
        default: SecretSelectInputFieldEditor,
    },
    [ElementType.IconSelectInput]: null,
    [ElementType.AssetSelectInput]: {
        default: AssetSelectInputFieldEditor,
    },
    [ElementType.DepartmentSelectInput]: null,
    [ElementType.HtmlTemplateInput]: null,
    [ElementType.StoragePathSelector]: {
        default: StoragePathSelectorInputFieldEditor,
    },
    [ElementType.ProcessAttachmentDisplay]: {
        default: ProcessAttachmentDisplayEditor,
    },
    [ElementType.LinkButton]: {
        default: LinkButtonEditor,
    },
    [ElementType.ProcessExecutionSummary]: null,
    [ElementType.UiStructureReference]: {
        default: UiStructureReferenceEditor,
    },
    [ElementType.ReviewFrame]: null,
};
