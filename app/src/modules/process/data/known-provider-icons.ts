import AltRoute from '@aivot/mui-material-symbols-400-n25-outlined/AltRoute';
import AttachFileAdd from '@aivot/mui-material-symbols-400-n25-outlined/AttachFileAdd';
import CallSplit from '@aivot/mui-material-symbols-400-n25-outlined/CallSplit';
import Code from '@aivot/mui-material-symbols-400-n25-outlined/Code';
import FactCheck from '@aivot/mui-material-symbols-400-n25-outlined/FactCheck';
import Webhook from '@aivot/mui-material-symbols-400-n25-outlined/Webhook';
import {type SvgIconComponent} from '../../../types/svg-icon-component';
import {NoCodeIcon} from '../../nocode/data/no-code-icon';
import LineEndSquare from '@aivot/mui-material-symbols-400-n25-outlined/LineEndSquare';
import Mail from '@aivot/mui-material-symbols-400-n25-outlined/Mail';
import EditDocument from '@aivot/mui-material-symbols-400-n25-outlined/EditDocument';
import FileExport from '@aivot/mui-material-symbols-400-n25-outlined/FileExport';
import Api from '@aivot/mui-material-symbols-400-n25-outlined/Api';
import RuleFolder from '@aivot/mui-material-symbols-400-n25-outlined/RuleFolder';
import Schema from '@aivot/mui-material-symbols-400-n25-outlined/Schema';
import ApprovalDelegation from '@aivot/mui-material-symbols-400-n25-outlined/ApprovalDelegation';
import Counter1 from '@aivot/mui-material-symbols-400-n25-outlined/Counter1';
import EditNote from '@aivot/mui-material-symbols-400-n25-outlined/EditNote';
import RateReview from '@aivot/mui-material-symbols-400-n25-outlined/RateReview';
import AdsClick from '@aivot/mui-material-symbols-400-n25-outlined/AdsClick';
import SmartToy from '@aivot/mui-material-symbols-400-n25-outlined/SmartToy';
import Neurology from '@aivot/mui-material-symbols-400-n25-outlined/Neurology';
import Chat from '@aivot/mui-material-symbols-400-n25-outlined/Chat';
import Send from '@aivot/mui-material-symbols-400-n25-outlined/Send';
import DynamicForm from '@aivot/mui-material-symbols-400-n25-outlined/DynamicForm';
import RequestQuote from '@aivot/mui-material-symbols-400-n25-outlined/RequestQuote';
import Cloud from '@aivot/mui-material-symbols-400-n25-outlined/Cloud';
import CloudUpload from '@aivot/mui-material-symbols-400-n25-outlined/CloudUpload';
import MoveToInbox from '@aivot/mui-material-symbols-400-n25-outlined/MoveToInbox';
import FormsAddOn from '@aivot/mui-material-symbols-400-n25-outlined/FormsAddOn';
import Signature from '@aivot/mui-material-symbols-400-n25-outlined/Signature';
import ContractEdit from '@aivot/mui-material-symbols-400-n25-outlined/ContractEdit';
import NoteAdd from '@aivot/mui-material-symbols-400-n25-outlined/NoteAdd';

export const KnownProviderIcons: Record<string, SvgIconComponent> = {
    'ai_completion': SmartToy,
    'ai_process_data_transformation': Neurology,
    'if': AltRoute,
    'switch': CallSplit,
    'webhook': Webhook,
    'fit_connect_trigger': MoveToInbox,
    'form': FormsAddOn,
    'js': Code,
    'no-code': NoCodeIcon,
    'check-and-update': FactCheck,
    'data_mapping': Schema,
    'http_request': Api,
    'mail': Mail,
    'pdf': EditDocument,
    'export_process_instance': FileExport,
    'attach_media_files': AttachFileAdd,
    'data_type_validation': RuleFolder,
    'default-termination': LineEndSquare,
    'approval': ApprovalDelegation,
    'counter': Counter1,
    'data_change': EditNote,
    'data_review': RateReview,
    'manual_action': AdsClick,
    'manual_trigger': AdsClick,
    'communication_message': Chat,
    'fit_connect_send_json': Send,
    'form_request': DynamicForm,
    'ozg_cloud_send': Cloud,
    'payment_request': RequestQuote,
    'simple_signature': Signature,
    'simple_signature_request': ContractEdit,
    'create_text_file': NoteAdd,
    'write_external_storage': CloudUpload,
};
