import {type AnyElement} from '../models/elements/any-element';
import {ElementType} from '../data/element-type/element-type';
import ShortUniqueId from 'short-unique-id';
import {v7 as uuidv7} from 'uuid';

const uid = new ShortUniqueId();

const idRegex = /^[a-z][a-zA-Z0-9_]*$/;

export function checkId(root: AnyElement, id?: string): string | null {
    if (id == null || id.length === 0) {
        return 'Bitte geben Sie eine ID ein.';
    }

    if (!id.match(idRegex)) {
        return 'IDs müssen mit einem Kleinbuchstaben beginnen. Sie dürfen nur aus Kleinbuchstaben, Großbuchstaben, Zahlen und Unterstrichen (_) bestehen.';
    }

    if (countIdOccurrences(root, id) > 1) {
        return 'Es existiert bereits ein Element mit dieser ID.';
    }

    return null;
}

function countIdOccurrences(comp: AnyElement, id: string): number {
    let occurrences = 0;

    if (comp.id === id) {
        occurrences++;
    }

    if ('children' in comp) {
        // @ts-ignore TODO: Fix typing here
        occurrences += comp.children.reduce((acc: number, child: AnyElement) => acc + countIdOccurrences(child, id), 0);
    }

    return occurrences;
}

const prefixMap: Record<ElementType, string> = {
    [ElementType.FormLayout]: 'rt',
    [ElementType.Step]: 'st',
    [ElementType.Alert]: 'al',
    [ElementType.GroupLayout]: 'gp',
    [ElementType.Checkbox]: 'cx',
    [ElementType.Date]: 'dt',
    [ElementType.Headline]: 'hd',
    [ElementType.MultiCheckbox]: 'mx',
    [ElementType.Number]: 'nm',
    [ElementType.Duration]: 'du',
    [ElementType.ReplicatingContainer]: 'rp',
    [ElementType.RichText]: 'rx',
    [ElementType.Select]: 'sl',
    [ElementType.Spacer]: 'sp',
    [ElementType.Table]: 'tb',
    [ElementType.Text]: 'tx',
    [ElementType.PhoneNumber]: 'ph',
    [ElementType.Email]: 'em',
    [ElementType.Time]: 'ti',
    [ElementType.IntroductionStep]: 'in',
    [ElementType.SubmitStep]: 'sb',
    [ElementType.SummaryStep]: 'sm',
    [ElementType.Image]: 'im',
    [ElementType.SubmittedStep]: 'sx',
    [ElementType.FileUpload]: 'fu',
    [ElementType.DialogLayout]: 'da',
    [ElementType.StepperLayout]: 'sr',
    [ElementType.ConfigLayout]: 'cl',
    [ElementType.FunctionInput]: 'fi',
    [ElementType.CodeInput]: 'ci',
    [ElementType.RichTextInput]: 'ri',
    [ElementType.UiDefinitionInput]: 'ui',
    [ElementType.IdentityConfigElement]: 'ii',
    [ElementType.TabLayout]: 'tl',
    [ElementType.ChipInput]: 'ch',
    [ElementType.DateTime]: 'zt',
    [ElementType.DateRange]: 'zr',
    [ElementType.TimeRange]: 'tr',
    [ElementType.DateTimeRange]: 'dz',
    [ElementType.MapPoint]: 'mp',
    [ElementType.DomainAndUserSelect]: 'du',
    [ElementType.AssignmentContext]: 'ac',
    [ElementType.DataModelSelect]: 'dm',
    [ElementType.DataObjectSelect]: 'do',
    [ElementType.NoCodeInput]: 'nc',
    [ElementType.SummaryLayout]: 'sy',
    [ElementType.ProcessDataKeyInput]: 'pk',
    [ElementType.ProcessInstanceAttachmentSetSelect]: 'as',
    [ElementType.ProcessIdentityIdInput]: 'pi',
    [ElementType.SecretSelectInput]: 'ss',
    [ElementType.IconSelectInput]: 'ic',
    [ElementType.AssetSelectInput]: 'as',
    [ElementType.DepartmentSelectInput]: 'ds',
    [ElementType.HtmlTemplateInput]: 'ht',
    [ElementType.StoragePathSelector]: 'ps',
    [ElementType.ProcessAttachmentDisplay]: 'pa',
    [ElementType.PaymentConfigElement]: 'pc',
    [ElementType.LinkButton]: 'lb',
    [ElementType.ProcessExecutionSummary]: 'pes',
    [ElementType.UiStructureReference]: 'ur',
    [ElementType.ReviewFrame]: 'rf',
};

export function generateElementIdForType(type: ElementType): string {
    return generateElementId(prefixMap[type]);
}

function generateElementId(prefix: string): string {
    const _uid = uid.rnd(10);
    return prefix + '_' + _uid;
}

export function generateId(length: number = 10) {
    return uid.rnd(length);
}

export function generateUUIDv7() {
    return uuidv7();
}
