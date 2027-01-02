import RuleOutlinedIcon from '@aivot/mui-material-symbols-400-n25-outlined/Rule';
import Category from '@aivot/mui-material-symbols-400-n25-outlined/Category';
import PhoneOutlinedIcon from '@aivot/mui-material-symbols-400-n25-outlined/Call';
import EmailOutlinedIcon from '@aivot/mui-material-symbols-400-n25-outlined/Mail';
import TimerOutlinedIcon from '@aivot/mui-material-symbols-400-n25-outlined/Timer';
import {ElementType} from './element-type';
import MenuOutlinedIcon from '@aivot/mui-material-symbols-400-n25-outlined/Menu';
import ExpandOutlinedIcon from '@aivot/mui-material-symbols-400-n25-outlined/Expand';
import ImageOutlinedIcon from '@aivot/mui-material-symbols-400-n25-outlined/Image';
import NotesOutlinedIcon from '@aivot/mui-material-symbols-400-n25-outlined/Notes';
import EditNoteOutlinedIcon from '@aivot/mui-material-symbols-400-n25-outlined/EditNote';
import ErrorOutlineOutlinedIcon from '@aivot/mui-material-symbols-400-n25-outlined/Error';
import TextFieldsOutlinedIcon from '@aivot/mui-material-symbols-400-n25-outlined/TextFields';
import NumbersOutlinedIcon from '@aivot/mui-material-symbols-400-n25-outlined/Numbers';
import TableChartOutlinedIcon from '@aivot/mui-material-symbols-400-n25-outlined/TableChart';
import UploadFileOutlinedIcon from '@aivot/mui-material-symbols-400-n25-outlined/UploadFile';
import PlaylistAddOutlinedIcon from '@aivot/mui-material-symbols-400-n25-outlined/PlaylistAdd';
import CalendarMonthOutlinedIcon from '@aivot/mui-material-symbols-400-n25-outlined/CalendarMonth';
import AccessTimeOutlinedIcon from '@aivot/mui-material-symbols-400-n25-outlined/Schedule';
import CheckBoxOutlinedIcon from '@aivot/mui-material-symbols-400-n25-outlined/CheckBox';
import CheckCircleOutlineOutlinedIcon from '@aivot/mui-material-symbols-400-n25-outlined/CheckCircle';
import ListAltOutlinedIcon from '@aivot/mui-material-symbols-400-n25-outlined/ListAlt';
import CheckCircleOutlinedIcon from '@aivot/mui-material-symbols-400-n25-outlined/CheckCircle';
import InfoOutlinedIcon from '@aivot/mui-material-symbols-400-n25-outlined/Info';
import InsertDriveFileOutlinedIcon from '@aivot/mui-material-symbols-400-n25-outlined/Draft';
import DescriptionOutlinedIcon from '@aivot/mui-material-symbols-400-n25-outlined/Description';
import ChecklistOutlinedIcon from '@aivot/mui-material-symbols-400-n25-outlined/Checklist';
import TitleOutlinedIcon from '@aivot/mui-material-symbols-400-n25-outlined/Title';
import ExtensionOutlinedIcon from '@aivot/mui-material-symbols-400-n25-outlined/Extension';
import CalendarClock from '@aivot/mui-material-symbols-400-n25-outlined/CalendarClock';
import PlaceOutlinedIcon from '@aivot/mui-material-symbols-400-n25-outlined/LocationOn';
import LocalOfferOutlinedIcon from '@aivot/mui-material-symbols-400-n25-outlined/Sell';
import GroupsOutlinedIcon from '@aivot/mui-material-symbols-400-n25-outlined/Groups';
import AssignmentIndOutlinedIcon from '@aivot/mui-material-symbols-400-n25-outlined/AssignmentInd';
import FolderData from '@aivot/mui-material-symbols-400-n25-outlined/FolderData';
import DataObject from '@aivot/mui-material-symbols-400-n25-outlined/DataObject';
import CodeOutlinedIcon from '@aivot/mui-material-symbols-400-n25-outlined/Code';
import {NoCodeIcon} from '../../modules/nocode/data/no-code-icon';
import AttachFileOutlinedIcon from '@aivot/mui-material-symbols-400-n25-outlined/AttachFile';
import PaymentsOutlinedIcon from '@aivot/mui-material-symbols-400-n25-outlined/Payments';
import FolderOutlinedIcon from '@aivot/mui-material-symbols-400-n25-outlined/Folder';
import TouchAppOutlinedIcon from '@aivot/mui-material-symbols-400-n25-outlined/TouchApp';
import KeyOutlinedIcon from '@aivot/mui-material-symbols-400-n25-outlined/Key';

import {type AnyElement} from '../../models/elements/any-element';
import {type SvgIconComponent} from '../../types/svg-icon-component';
import Dashboard2 from '@aivot/mui-material-symbols-400-n25-outlined/Dashboard2';
import DatasetLinked from '@aivot/mui-material-symbols-400-n25-outlined/DatasetLinked';
import Segment from '@aivot/mui-material-symbols-400-n25-outlined/Segment';
import {getStepIcon} from '../step-icons';

const ElementIcons: Record<ElementType, SvgIconComponent> = {
    [ElementType.Alert]: ErrorOutlineOutlinedIcon,
    [ElementType.Checkbox]: CheckBoxOutlinedIcon,
    [ElementType.Image]: ImageOutlinedIcon,
    [ElementType.GroupLayout]: MenuOutlinedIcon,
    [ElementType.Date]: CalendarMonthOutlinedIcon,
    [ElementType.Step]: InsertDriveFileOutlinedIcon,
    [ElementType.FormLayout]: DescriptionOutlinedIcon,
    [ElementType.Headline]: TitleOutlinedIcon,
    [ElementType.MultiCheckbox]: ChecklistOutlinedIcon,
    [ElementType.Number]: NumbersOutlinedIcon,
    [ElementType.Duration]: TimerOutlinedIcon,
    [ElementType.PhoneNumber]: PhoneOutlinedIcon,
    [ElementType.Email]: EmailOutlinedIcon,
    [ElementType.ReplicatingContainer]: PlaylistAddOutlinedIcon,
    [ElementType.RichText]: NotesOutlinedIcon,
    [ElementType.Select]: ListAltOutlinedIcon,
    [ElementType.Spacer]: ExpandOutlinedIcon,
    [ElementType.Table]: TableChartOutlinedIcon,
    [ElementType.Text]: TextFieldsOutlinedIcon,
    [ElementType.Time]: AccessTimeOutlinedIcon,
    [ElementType.IntroductionStep]: InfoOutlinedIcon,
    [ElementType.SummaryStep]: ErrorOutlineOutlinedIcon,
    [ElementType.SubmitStep]: CheckCircleOutlineOutlinedIcon,
    [ElementType.SubmittedStep]: CheckCircleOutlinedIcon,
    [ElementType.FileUpload]: UploadFileOutlinedIcon,
    [ElementType.DialogLayout]: UploadFileOutlinedIcon,
    [ElementType.StepperLayout]: UploadFileOutlinedIcon,
    [ElementType.ConfigLayout]: UploadFileOutlinedIcon,
    [ElementType.FunctionInput]: UploadFileOutlinedIcon,
    [ElementType.CodeInput]: CodeOutlinedIcon,
    [ElementType.RichTextInput]: EditNoteOutlinedIcon,
    [ElementType.UiDefinitionInput]: Dashboard2,
    [ElementType.IdentityConfigElement]: UploadFileOutlinedIcon,
    [ElementType.TabLayout]: UploadFileOutlinedIcon,
    [ElementType.ChipInput]: LocalOfferOutlinedIcon,
    [ElementType.DateTime]: CalendarClock,
    [ElementType.DateRange]: CalendarMonthOutlinedIcon,
    [ElementType.TimeRange]: AccessTimeOutlinedIcon,
    [ElementType.DateTimeRange]: CalendarClock,
    [ElementType.MapPoint]: PlaceOutlinedIcon,
    [ElementType.DomainAndUserSelect]: GroupsOutlinedIcon,
    [ElementType.AssignmentContext]: AssignmentIndOutlinedIcon,
    [ElementType.DataModelSelect]: FolderData,
    [ElementType.DataObjectSelect]: DataObject,
    [ElementType.NoCodeInput]: NoCodeIcon,
    [ElementType.SummaryLayout]: Segment,
    [ElementType.ProcessDataKeyInput]: DataObject,
    [ElementType.ProcessInstanceAttachmentSetSelect]: AttachFileOutlinedIcon,
    [ElementType.ProcessIdentityIdInput]: LocalOfferOutlinedIcon,
    [ElementType.SecretSelectInput]: KeyOutlinedIcon,
    [ElementType.IconSelectInput]: Category,
    [ElementType.AssetSelectInput]: InsertDriveFileOutlinedIcon,
    [ElementType.DepartmentSelectInput]: GroupsOutlinedIcon,
    [ElementType.HtmlTemplateInput]: DescriptionOutlinedIcon,
    [ElementType.StoragePathSelector]: FolderOutlinedIcon,
    [ElementType.ProcessAttachmentDisplay]: AttachFileOutlinedIcon,
    [ElementType.PaymentConfigElement]: PaymentsOutlinedIcon,
    [ElementType.LinkButton]: TouchAppOutlinedIcon,
    [ElementType.ProcessExecutionSummary]: DescriptionOutlinedIcon,
    [ElementType.UiStructureReference]: DatasetLinked,
    [ElementType.ReviewFrame]: RuleOutlinedIcon,
};

export function getElementIcon(element: AnyElement): SvgIconComponent {
    if (element.type === ElementType.GroupLayout && element.marketplaceLink != null) {
        return ExtensionOutlinedIcon;
    }

    switch (element.type) {
        case ElementType.Step:
        case ElementType.IntroductionStep:
        case ElementType.SummaryStep:
        case ElementType.SubmitStep:
        case ElementType.SubmittedStep:
            return getStepIcon(element);
    }

    return getElementIconForType(element.type);
}

export function getElementIconForType(elementType: ElementType): SvgIconComponent {
    return ElementIcons[elementType];
}
