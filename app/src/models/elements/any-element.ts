import {PhoneNumberFieldElement} from './form/input/phone-number-field-element';
import type {ProcessExecutionSummaryElement} from './form/content/process-execution-summary-element';
import {EmailFieldElement} from './form/input/email-field-element';
import {DurationFieldElement} from './form/input/duration-field-element';
import {type FormLayoutElement} from './form-layout-element';
import {type StepElement} from './steps/step-element';
import {type IntroductionStepElement} from './steps/introduction-step-element';
import {type SubmitStepElement} from './steps/submit-step-element';
import {type SubmittedStepElement} from './steps/submitted-step-element';
import {type SummaryStepElement} from './steps/summary-step-element';
import {type AnyFormElement} from './form/any-form-element';
import {ElementType} from '../../data/element-type/element-type';
import {TextFieldElement} from './form/input/text-field-element';
import {AlertElement} from './form/content/alert-element';
import {HeadlineElement} from './form/content/headline-element';
import {RichtextElement} from './form/content/richtext-element';
import {SpacerElement} from './form/content/spacer-element';
import {TimeFieldElement} from './form/input/time-field-element';
import {ImageElement} from './form/content/image-element';
import {FileUploadElement} from './form/input/file-upload-element';
import {MultiCheckboxFieldElement} from './form/input/multi-checkbox-field-element';
import {TableFieldElement} from './form/input/table-field-element';
import {SelectFieldElement} from './form/input/select-field-element';
import {ReplicatingContainerLayout} from './form/layout/replicating-container-layout';
import {GroupLayout} from './form/layout/group-layout';
import {CheckboxFieldElement} from './form/input/checkbox-field-element';
import {DateFieldElement} from './form/input/date-field-element';
import {NumberFieldElement} from './form/input/number-field-element';
import {CodeInputElement} from './form/input/code-input-element';
import {RichTextInputElement} from './form/input/rich-text-input-element';
import {ChipInputFieldElement} from './form/input/chip-input-field-element';
import {DateTimeFieldElement} from './form/input/date-time-field-element';
import {DateRangeFieldElement} from './form/input/date-range-field-element';
import {TimeRangeFieldElement} from './form/input/time-range-field-element';
import {DateTimeRangeFieldElement} from './form/input/date-time-range-field-element';
import {MapPointFieldElement} from './form/input/map-point-field-element';
import {DomainUserSelectFieldElement} from './form/input/domain-user-select-field-element';
import {AssignmentContextFieldElement} from './form/input/assignment-context-field-element';
import {DataModelSelectFieldElement} from './form/input/data-model-select-field-element';
import {DataObjectSelectFieldElement} from './form/input/data-object-select-field-element';
import {NoCodeInputFieldElement} from './form/input/no-code-input-field-element';
import {UiDefinitionInputFieldElement} from './form/input/ui-definition-input-field-element';
import {SummaryLayoutElement} from './form/layout/summary-layout-element';
import {ProcessDataKeyInputFieldElement} from './form/input/process-data-key-input-field-element';
import {IdentityConfigElement} from './form/input/identity-config-element';
import {ProcessAttachmentDisplayElement} from './form/content/process-attachment-display-element';
import {ProcessInstanceAttachmentSetSelectElement} from './form/input/process-instance-attachment-set-select-element';
import {ProcessIdentityIdInputElement} from './form/input/process-identity-id-input-element';
import {SecretSelectInputElement} from './form/input/secret-select-input-element';
import {HtmlTemplateInputElement} from './form/input/html-template-input-element';
import {ConfigLayoutElement} from './form/layout/config-layout-element';
import {StoragePathSelectorInputElement} from './form/input/storage-path-selector-input-element';
import {AssetSelectInputElement} from './form/input/asset-select-input-element';
import type {IconSelectInputElement} from './form/input/icon-select-input-element';
import {DepartmentSelectInputElement} from './form/input/department-select-input-element';
import {PaymentConfigElement} from './form/input/payment-config-element';
import {LinkButtonElement} from './form/content/link-button-element';
import {UiStructureReferenceElement} from './form/content/ui-structure-reference-element';
import {type ReviewFrameLayout} from './form/layout/review-frame-layout';
import {StepperLayoutElement} from './form/layout/stepper-layout-element';
import {TabLayoutElement} from './form/layout/tab-layout-element';

export type AnyElement =
    FormLayoutElement |

    StepElement |
    IntroductionStepElement |
    SubmitStepElement |
    SubmittedStepElement |
    SummaryStepElement |

    StepperLayoutElement |
    TabLayoutElement |

    AnyFormElement;

export type AnyElementType<T extends ElementType> =
    T extends ElementType.ProcessExecutionSummary ? ProcessExecutionSummaryElement :
    T extends ElementType.PhoneNumber ? PhoneNumberFieldElement :
        T extends ElementType.Email ? EmailFieldElement :
            T extends ElementType.Duration ? DurationFieldElement :
                T extends ElementType.Step ? StepElement :
                    T extends ElementType.Alert ? AlertElement :
                        T extends ElementType.GroupLayout ? GroupLayout :
                            T extends ElementType.Checkbox ? CheckboxFieldElement :
                                T extends ElementType.Date ? DateFieldElement :
                                    T extends ElementType.Headline ? HeadlineElement :
                                        T extends ElementType.MultiCheckbox ? MultiCheckboxFieldElement :
                                            T extends ElementType.Number ? NumberFieldElement :
                                                T extends ElementType.ReplicatingContainer ? ReplicatingContainerLayout :
                                                    T extends ElementType.RichText ? RichtextElement :
                                                        T extends ElementType.Select ? SelectFieldElement :
                                                            T extends ElementType.Spacer ? SpacerElement :
                                                                T extends ElementType.Table ? TableFieldElement :
                                                                    T extends ElementType.Text ? TextFieldElement :
                                                                        T extends ElementType.Time ? TimeFieldElement :
                                                                            T extends ElementType.IntroductionStep ? IntroductionStepElement :
                                                                                T extends ElementType.SubmitStep ? SubmitStepElement :
                                                                                    T extends ElementType.SummaryStep ? SummaryStepElement :
                                                                                        T extends ElementType.Image ? ImageElement :
                                                                                            T extends ElementType.SubmittedStep ? SubmittedStepElement :
                                                                                                T extends ElementType.FileUpload ? FileUploadElement :
                                                                                                    T extends ElementType.CodeInput ? CodeInputElement :
                                                                                                        T extends ElementType.RichTextInput ? RichTextInputElement :
                                                                                                            T extends ElementType.ChipInput ? ChipInputFieldElement :
                                                                                                                T extends ElementType.DateTime ? DateTimeFieldElement :
                                                                                                                    T extends ElementType.DateRange ? DateRangeFieldElement :
                                                                                                                        T extends ElementType.TimeRange ? TimeRangeFieldElement :
                                                                                                                            T extends ElementType.DateTimeRange ? DateTimeRangeFieldElement :
                                                                                                                                T extends ElementType.MapPoint ? MapPointFieldElement :
                                                                                                                                    T extends ElementType.DomainAndUserSelect ? DomainUserSelectFieldElement :
                                                                                                                                        T extends ElementType.AssignmentContext ? AssignmentContextFieldElement :
                                                                                                                                            T extends ElementType.DataModelSelect ? DataModelSelectFieldElement :
                                                                                                                                                T extends ElementType.DataObjectSelect ? DataObjectSelectFieldElement :
                                                                                                                                                    T extends ElementType.ProcessDataKeyInput ? ProcessDataKeyInputFieldElement :
                                                                                                                                                        T extends ElementType.ProcessInstanceAttachmentSetSelect ? ProcessInstanceAttachmentSetSelectElement :
                                                                                                                                                            T extends ElementType.ProcessIdentityIdInput ? ProcessIdentityIdInputElement :
                                                                                                                                                                T extends ElementType.SecretSelectInput ? SecretSelectInputElement :
                                                                                                                                                                    T extends ElementType.HtmlTemplateInput ? HtmlTemplateInputElement :
                                                                                                                                                                        T extends ElementType.StoragePathSelector ? StoragePathSelectorInputElement :
                                                                                                                                                                            T extends ElementType.IconSelectInput ? IconSelectInputElement :
                                                                                                                                                                            T extends ElementType.AssetSelectInput ? AssetSelectInputElement :
                                                                                                                                                                                T extends ElementType.DepartmentSelectInput ? DepartmentSelectInputElement :
                                                                                                                                                                                    T extends ElementType.ProcessAttachmentDisplay ? ProcessAttachmentDisplayElement :
                                                                                                                                                                                        T extends ElementType.UiDefinitionInput ? UiDefinitionInputFieldElement :
                                                                                                                                                                                            T extends ElementType.IdentityConfigElement ? IdentityConfigElement :
                                                                                                                                                                                                T extends ElementType.PaymentConfigElement ? PaymentConfigElement :
                                                                                                                                                                                                    T extends ElementType.LinkButton ? LinkButtonElement :
                                                                                                                                                                                                        T extends ElementType.NoCodeInput ? NoCodeInputFieldElement :
                                                                                                                                                                                                            T extends ElementType.SummaryLayout ? SummaryLayoutElement :
                                                                                                                                                                                                                T extends ElementType.ConfigLayout ? ConfigLayoutElement :
                                                                                                                                                                                                                    T extends ElementType.StepperLayout ? StepperLayoutElement :
                                                                                                                                                                                                                        T extends ElementType.TabLayout ? TabLayoutElement :
                                                                                                                                                                                                                            T extends ElementType.UiStructureReference ? UiStructureReferenceElement :
    T extends ElementType.ReviewFrame ? ReviewFrameLayout : never;
