import {PhoneNumberFieldElement, PhoneNumberValidation} from '../models/elements/form/input/phone-number-field-element';
import {EmailFieldElement} from '../models/elements/form/input/email-field-element';
import {isBlankPhoneNumber, normalizePhoneNumber} from './phone-number-utils';
import {validateEmailAddress} from './email-address-utils';
import {DurationFieldElement, DurationPrecision} from '../models/elements/form/input/duration-field-element';
import {validateDurationSeconds} from '../components/duration-field/duration-value';
import {isValidProcessDataPath} from './process-data-path';
import {type ProcessDataKeyInputFieldElement} from '../models/elements/form/input/process-data-key-input-field-element';
import {InputMode} from '../models/input-mode';
import {pluralize} from './humanization-utils';
import {AnyElement} from '../models/elements/any-element';
import {AnyInputElement, isAnyInputElement} from '../models/elements/form/input/any-input-element';
import {ElementType} from '../data/element-type/element-type';
import * as yup from 'yup';
import {NumberSchema, Schema, StringSchema} from 'yup';
import {isAnyElementWithChildren} from '../models/elements/any-element-with-children';
import {
    isReplicatingContainerLayout,
    ReplicatingContainerLayout,
} from '../models/elements/form/layout/replicating-container-layout';
import {TextFieldElement} from '../models/elements/form/input/text-field-element';
import {type RichTextInputElement} from '../models/elements/form/input/rich-text-input-element';
import {SelectFieldElement} from '../models/elements/form/input/select-field-element';
import {
    applyComputedErrors,
    AuthoredElementValues,
    ComputedElementErrors,
    ComputedElementStates,
    createComputedElementSubState,
    createDerivedRuntimeElementData,
    DerivedRuntimeElementData,
    isReplicatingContainerElementValue,
    resolveComputedElementSubState,
    resolveComputedElementSubStateStates,
    getLiteralElementValue,
    resolveReplicatingContainerElementValues,
} from '../models/element-data';
import {ChipInputFieldElement} from '../models/elements/form/input/chip-input-field-element';
import {MultiCheckboxFieldElement} from '../models/elements/form/input/multi-checkbox-field-element';
import {TableFieldElement} from '../models/elements/form/input/table-field-element';
import {FileUploadElement} from '../models/elements/form/input/file-upload-element';
import {DateRangeFieldElement} from '../models/elements/form/input/date-range-field-element';
import {TimeRangeFieldElement} from '../models/elements/form/input/time-range-field-element';
import {DateTimeRangeFieldElement} from '../models/elements/form/input/date-time-range-field-element';
import {MapPointFieldElement} from '../models/elements/form/input/map-point-field-element';
import {
    DomainAndUserSelectItem,
    DomainUserSelectFieldElement,
} from '../models/elements/form/input/domain-user-select-field-element';
import {
    AssignmentContextFieldElement,
    AssignmentContextValue,
} from '../models/elements/form/input/assignment-context-field-element';
import {DataModelSelectFieldElement} from '../models/elements/form/input/data-model-select-field-element';
import type {IconSelectInputElement} from '../models/elements/form/input/icon-select-input-element';
import {DataObjectSelectFieldElement} from '../models/elements/form/input/data-object-select-field-element';
import {NoCodeInputFieldElement} from '../models/elements/form/input/no-code-input-field-element';
import {
    createDomainAndUserSelectValueKey,
    normalizeDomainAndUserSelectItem,
} from '../components/domain-user-select-field/domain-user-select-options';
import {OptionsSourceType} from '../models/elements/form/input/options-source-type';
import {
    compareInstantIso,
    CalendarDatePrecision,
    dateValueToDateTime,
    isInstantIso,
    localTimeIsoToDateTime,
} from './temporal-utils';
import {DateFieldComponentModelMode} from '../models/elements/form/input/date-field-element';
import {isAuthoredInputValue} from '../models/input-mode';


export function prosunaSchemaToYup(elem: AnyElement, states: ComputedElementStates): Record<string, Schema> {
    // Invisible elements will not be validated
    if (states[elem.id]?.visible === false) {
        return {};
    }

    let elementDataShape: Record<string, Schema> = {};

    if (isAnyInputElement(elem)) {
        // Get mapper function based on element type, default to generic mapper
        const schemaMapper = YupSchemaMap[elem.type] ?? genericFieldToYup;

        // Generate schema for the element
        const elementSchema = authoredInputValueToYup(elem, schemaMapper(elem, states));

        // Extend the existing shape with the new element schema
        elementDataShape = {
            ...elementDataShape,
            [elem.id]: elementSchema,
        };
    }

    // If element has children, recursively generate schema. Omit children of replicating containers because they were handled previously.
    if (isAnyElementWithChildren(elem) && !isReplicatingContainerLayout(elem)) {
        for (const child of elem.children ?? []) {
            const childSchema = prosunaSchemaToYup(child, states);

            elementDataShape = {
                ...elementDataShape,
                ...childSchema,
            };
        }
    }

    return elementDataShape;
}

function authoredInputValueToYup(element: AnyInputElement, literalValueSchema: Schema): Schema {
    const allowedModes = element.inputModePolicy?.allowedModes ?? [InputMode.Literal];
    const requiredMessage = `${element.label || 'Dieses Feld'} ist ein Pflichtfeld.`;

    return yup.lazy((value: unknown) => {
        if (value === undefined) {
            // Without an authored value, the backend derives and checks the value of the value function, e.g. a preselected option.
            return element.required && element.value?.type == null ?
                yup.mixed().required(requiredMessage) :
                yup.mixed().notRequired();
        }

        if (!isAuthoredInputValue(value)) {
            return yup.mixed().nullable().test(
                'authored-input-value',
                'Der Eingabewert ist ungültig.',
                () => false,
            );
        }

        if (!allowedModes.includes(value.type)) {
            return yup.mixed().test(
                'allowed-input-mode',
                'Der gewählte Eingabemodus ist für dieses Feld nicht erlaubt.',
                () => false,
            );
        }

        if (value.type !== InputMode.Literal) {
            // Dynamic payloads are structurally validated by the backend against the trusted element policy.
            return yup.mixed().defined('Geben Sie einen Wert für dieses Feld an.');
        }

        return yup.object({
            type: yup.string().typeError('Der Eingabemodus ist ungültig.').oneOf([InputMode.Literal], 'Der Eingabemodus ist ungültig.').required('Geben Sie einen Eingabemodus an.'),
            value: literalValueSchema,
        }).typeError('Die Angaben haben ein ungültiges Format.');
    }) as unknown as Schema;
}

const YupSchemaMap: {
    [T in ElementType]?: (elem: any, states: ComputedElementStates) => Schema;
} = {
    [ElementType.Text]: textFieldToYup,
    [ElementType.PhoneNumber]: phoneNumberFieldToYup,
    [ElementType.Email]: emailFieldToYup,
    [ElementType.RichTextInput]: richTextInputFieldToYup,
    [ElementType.Number]: numberFieldToYup,
    [ElementType.Duration]: durationFieldToYup,
    [ElementType.Select]: selectFieldToYup,
    [ElementType.ChipInput]: chipInputFieldToYup,
    [ElementType.MultiCheckbox]: multiCheckboxFieldToYup,
    [ElementType.Table]: tableFieldToYup,
    [ElementType.FileUpload]: fileUploadFieldToYup,
    [ElementType.DateRange]: dateRangeFieldToYup,
    [ElementType.TimeRange]: timeRangeFieldToYup,
    [ElementType.DateTimeRange]: dateTimeRangeFieldToYup,
    [ElementType.MapPoint]: mapPointFieldToYup,
    [ElementType.DomainAndUserSelect]: domainUserSelectFieldToYup,
    [ElementType.AssignmentContext]: assignmentContextFieldToYup,
    [ElementType.DataModelSelect]: dynamicSelectFieldToYup,
    [ElementType.DataObjectSelect]: dynamicSelectFieldToYup,
    [ElementType.ProcessDataKeyInput]: processDataKeyInputFieldToYup,
    [ElementType.NoCodeInput]: noCodeInputFieldToYup,
    [ElementType.HtmlTemplateInput]: htmlTemplateInputFieldToYup,
    [ElementType.StoragePathSelector]: storagePathSelectorInputFieldToYup,
    [ElementType.ReplicatingContainer]: replicatingContainerToYup,
    [ElementType.ProcessInstanceAttachmentSetSelect]: chipInputFieldToYup,
    [ElementType.ProcessIdentityIdInput]: dynamicSelectFieldToYup,
    [ElementType.SecretSelectInput]: dynamicSelectFieldToYup,
    [ElementType.IconSelectInput]: iconSelectFieldToYup,
    [ElementType.AssetSelectInput]: dynamicSelectFieldToYup,
    [ElementType.DepartmentSelectInput]: departmentSelectFieldToYup,
};

function countedArraySchema(opts: {
    required?: boolean | null;
    label?: string | null;
    minItems?: number | null;
    maxItems?: number | null;
}) {
    const requiredMessage = `${opts.label || 'Dieses Feld'} ist ein Pflichtfeld.`;
    let schema = yup.array().typeError('Die Einträge haben ein ungültiges Format.').nullable().test('minimum-items', function (value) {
        const count = value?.length ?? 0;
        // Unlike array.min(), this permits an empty optional field with a configured minimum.
        // Required controls emptiness; the minimum applies once entries exist.
        if (count === 0) {
            return !opts.required || this.createError({message: requiredMessage});
        }
        return count >= (opts.minItems ?? 0) || this.createError({message: `Mindestens ${opts.minItems} ${pluralize(opts.minItems ?? 0, 'Eintrag', 'Einträge')} erforderlich.`});
    });
    if (opts.required) schema = schema.required(requiredMessage);
    if ((opts.maxItems ?? 0) > 0) schema = schema.max(opts.maxItems!, `Maximal ${opts.maxItems} ${pluralize(opts.maxItems!, 'Eintrag', 'Einträge')} erlaubt.`);
    return schema;
}

function multiCheckboxFieldToYup(elem: MultiCheckboxFieldElement): Schema {
    return countedArraySchema({...elem, minItems: elem.minimumRequiredOptions, maxItems: elem.maximumOptions});
}

function tableFieldToYup(elem: TableFieldElement): Schema {
    return countedArraySchema({...elem, minItems: elem.minimumRequiredRows, maxItems: elem.maximumRows});
}

function fileUploadFieldToYup(elem: FileUploadElement): Schema {
    return countedArraySchema({
        ...elem,
        minItems: elem.isMultifile ? elem.minFiles : undefined,
        maxItems: elem.isMultifile ? elem.maxFiles : 1,
    });
}

function genericFieldToYup(elem: AnyInputElement): Schema {
    if (elem.required) {
        return yup.mixed().required(`${elem.label || 'Dieses Feld'} ist ein Pflichtfeld.`);
    } else {
        return yup.mixed().nullable();
    }
}

function htmlTemplateInputFieldToYup(elem: AnyInputElement): Schema {
    let schema: Schema = yup
        .object().typeError('Die Angaben haben ein ungültiges Format.')
        .shape({
            assetKey: yup.string().typeError('Wählen Sie eine gültige HTML-Vorlage aus.').nullable(),
            slots: yup.object().typeError('Die Angaben haben ein ungültiges Format.').nullable(),
        })
        .nullable();

    if (elem.required) {
        schema = schema
            .test(
                'html-template-asset-key-required',
                `${elem.label || 'Dieses Feld'} ist ein Pflichtfeld.`,
                (value: any) => typeof value?.assetKey === 'string' && value.assetKey.trim().length > 0,
            );
    }

    return schema;
}

function storagePathSelectorInputFieldToYup(elem: AnyInputElement): Schema {
    return yup
        .object().typeError('Die Angaben haben ein ungültiges Format.')
        .shape({
            storageProviderId: yup.number().typeError('Wählen Sie einen gültigen Speicheranbieter aus.').nullable(),
            path: yup.string().typeError('Geben Sie einen gültigen Speicherpfad an.').trim().nullable(),
        })
        .nullable()
        .test(
            'storage-path-selector-complete',
            `${elem.label || 'Dieses Feld'} ist ein Pflichtfeld.`,
            (value: any) => {
                const hasStorageProvider = value?.storageProviderId != null;
                const hasPath = typeof value?.path === 'string' && value.path.trim().length > 0;

                if (!hasStorageProvider && !hasPath) {
                    return elem.required !== true;
                }

                return hasStorageProvider && hasPath;
            },
        );
}

function textFieldToYup(elem: TextFieldElement): Schema {
    let textFieldSchema: StringSchema<string | undefined | null> = yup
        .string().typeError('Bitte geben Sie einen Text ein.')
        .trim();

    if (elem.minCharacters) {
        textFieldSchema = textFieldSchema
            .min(elem.minCharacters, `Mindestens ${elem.minCharacters} Zeichen erforderlich.`);
    }

    if (elem.maxCharacters) {
        textFieldSchema = textFieldSchema
            .max(elem.maxCharacters, `Maximal ${elem.maxCharacters} Zeichen erlaubt.`);
    }

    if (elem.required) {
        textFieldSchema = textFieldSchema
            .required(`${elem.label || 'Dieses Feld'} ist ein Pflichtfeld.`);
    } else {
        textFieldSchema = textFieldSchema
            .nullable();
    }

    return textFieldSchema;
}

function phoneNumberFieldToYup(elem: PhoneNumberFieldElement): Schema {
    const schema = yup.string().typeError('Bitte geben Sie eine gültige Telefonnummer mit Ländervorwahl ein.').trim().nullable().test('phone-number', 'Bitte geben Sie eine gültige Telefonnummer mit Ländervorwahl ein.',
        value => isBlankPhoneNumber(value) || normalizePhoneNumber(value, elem.validationMode ?? PhoneNumberValidation.Possible) != null);
    return elem.required ? schema.required(`${elem.label || 'Dieses Feld'} ist ein Pflichtfeld.`) : schema;
}

function emailFieldToYup(elem: EmailFieldElement): Schema {
    const schema = yup.string().typeError('Bitte geben Sie eine gültige E-Mail-Adresse ein.').trim().nullable().test('email-address', 'Bitte geben Sie eine gültige E-Mail-Adresse ein.',
        value => validateEmailAddress(value, elem.allowLocalDomains ?? false) == null);
    return elem.required ? schema.required(`${elem.label || 'Dieses Feld'} ist ein Pflichtfeld.`) : schema;
}

function durationFieldToYup(elem: DurationFieldElement): Schema {
    const schema = yup.number().typeError('Bitte geben Sie eine gültige Zeitdauer ein.').strict().nullable().test('duration', 'Ungültige Zeitdauer.', function (value) {
        const error = validateDurationSeconds(value, elem.precision ?? DurationPrecision.Minute, elem.minDuration, elem.maxDuration, elem.largestUnit);
        return error == null || this.createError({message: error});
    });
    return elem.required ? schema.required(`${elem.label || 'Dieses Feld'} ist ein Pflichtfeld.`) : schema;
}

function richTextInputFieldToYup(elem: RichTextInputElement): Schema {
    // Not trimmed: the backend limits the stored Markdown as it is.
    let richTextSchema: StringSchema<string | undefined | null> = yup
        .string().typeError('Bitte geben Sie einen Text ein.');

    // Non-positive limits mean unlimited, as in the editor component and the backend.
    if (elem.maxCharacters != null && elem.maxCharacters > 0) {
        richTextSchema = richTextSchema
            .max(elem.maxCharacters, `Zu viele Zeichen. Maximal ${elem.maxCharacters} Zeichen erlaubt.`);
    }

    if (elem.required) {
        return richTextSchema
            .required(`${elem.label || 'Dieses Feld'} ist ein Pflichtfeld.`);
    }

    return richTextSchema
        .nullable();
}

function numberFieldToYup(elem: AnyInputElement): Schema {
    let numberFieldSchema: NumberSchema<number | undefined | null> = yup
        .number().typeError('Bitte geben Sie eine gültige Zahl ein.');

    if (elem.required) {
        numberFieldSchema = numberFieldSchema
            .required(`${elem.label || 'Dieses Feld'} ist ein Pflichtfeld.`);
    } else {
        numberFieldSchema = numberFieldSchema
            .nullable();
    }

    return numberFieldSchema;
}

function departmentSelectFieldToYup(elem: AnyInputElement): Schema {
    let departmentSchema: NumberSchema<number | undefined | null> = yup
        .number().typeError('Wählen Sie eine gültige Organisationseinheit aus.')
        .strict()
        .integer('Bitte wählen Sie eine gültige Organisationseinheit aus.')
        .positive('Bitte wählen Sie eine gültige Organisationseinheit aus.');

    if (elem.required) {
        departmentSchema = departmentSchema
            .required(`${elem.label || 'Dieses Feld'} ist ein Pflichtfeld.`);
    } else {
        departmentSchema = departmentSchema.nullable();
    }

    return departmentSchema;
}

function selectFieldToYup(elem: SelectFieldElement): Schema {
    let selectFieldSchema: StringSchema<string | undefined | null> = yup
        .string().typeError('Wählen Sie einen gültigen Eintrag aus.')
        .trim();

    if (elem.required) {
        selectFieldSchema = selectFieldSchema
            // Let the required error take precedence over the option-membership check.
            .transform((value) => value === '' ? undefined : value)
            .required(`${elem.label || 'Dieses Feld'} ist ein Pflichtfeld.`);
    } else {
        selectFieldSchema = selectFieldSchema
            .nullable();
    }

    if ((elem.optionsSource ?? OptionsSourceType.Manual) === OptionsSourceType.Manual && elem.options) {
        const validValues = (elem.options ?? [])
            .map(opt => typeof opt === 'string' ? opt : opt.value);

        if (validValues.length > 0) {
            selectFieldSchema = selectFieldSchema
                .oneOf(validValues, `Ungültiger Wert ausgewählt.`);
        }
    }

    return selectFieldSchema;
}

function iconSelectFieldToYup(elem: IconSelectInputElement): Schema {
    const message = 'Wählen Sie ein gültiges Symbol aus.';
    const schema = yup.string()
        .transform((_, raw: unknown) => typeof raw === 'string' ? raw.trim() : raw)
        .typeError(message)
        .matches(/^[a-zA-Z][a-zA-Z0-9_-]{0,63}$/, {message, excludeEmptyString: true});
    return elem.required ? schema.required('Wählen Sie ein Symbol aus.') : schema.nullable();
}

function dynamicSelectFieldToYup(elem: DataModelSelectFieldElement | DataObjectSelectFieldElement): Schema {
    let selectFieldSchema: StringSchema<string | undefined | null> = yup
        .string().typeError('Wählen Sie einen gültigen Eintrag aus.')
        .trim();

    if (elem.required) {
        selectFieldSchema = selectFieldSchema
            .required(`${elem.label || 'Dieses Feld'} ist ein Pflichtfeld.`);
    } else {
        selectFieldSchema = selectFieldSchema
            .nullable();
    }

    return selectFieldSchema;
}

function processDataKeyInputFieldToYup(elem: ProcessDataKeyInputFieldElement): Schema {
    let processDataKeySchema: StringSchema<string | undefined | null> = yup
        .string().typeError('Geben Sie einen gültigen Datenschlüssel ein.')
        .trim();

    if (elem.required) {
        processDataKeySchema = processDataKeySchema
            .required(`${elem.label || 'Dieses Feld'} ist ein Pflichtfeld.`);
    } else {
        processDataKeySchema = processDataKeySchema
            .nullable();
    }

    return processDataKeySchema
        .test(
            'process-data-path',
            elem.disableWildCards
                ? 'Verwenden Sie einen Pfad wie person.name oder items[0].name.'
                : 'Verwenden Sie einen Pfad wie person.name, items[0].name oder items[*].name.',
            (value) => value == null || value.length === 0 || isValidProcessDataPath(value, !elem.disableWildCards),
        );
}

function replicatingContainerToYup(elem: ReplicatingContainerLayout, states: ComputedElementStates): Schema {
    const rowSchema = yup.lazy((row, options) => {
        const path = (options as {path?: string}).path;
        const rowIndex = typeof path === 'string' ? parseArrayIndex(path) : -1;
        const rowId = isReplicatingContainerElementValue(row) ? row.id : null;
        const rowStates = resolveComputedElementSubStateStates(resolveComputedElementSubState(states[elem.id]?.subStates, rowId, rowIndex));
        let childShape: Record<string, Schema> = {};

        for (const child of elem.children ?? []) {
            const childSchema = prosunaSchemaToYup(child, rowStates);
            childShape = {
                ...childShape,
                ...childSchema,
            };
        }

        return yup
            .object().nonNullable('Die Angaben haben ein ungültiges Format.').typeError('Die Angaben haben ein ungültiges Format.')
            .shape({
                id: yup.string().typeError('Die Kennung des Eintrags hat ein ungültiges Format.').nullable(),
                values: yup
                    .object().nonNullable('Die Angaben haben ein ungültiges Format.').typeError('Die Angaben haben ein ungültiges Format.')
                    .shape(childShape),
            });
    });

    return countedArraySchema({
        ...elem,
        minItems: elem.minimumRequiredSets,
        maxItems: elem.maximumSets,
    })
        .of(rowSchema);
}

function parseArrayIndex(path: string): number {
    const match = path.match(/\[(\d+)]$/);
    return match == null ? -1 : parseInt(match[1], 10);
}

function chipInputFieldToYup(elem: ChipInputFieldElement): Schema {
    let chipSchema = countedArraySchema(elem)
        .of(yup.string().nonNullable('Bitte geben Sie einen Text ein.').typeError('Bitte geben Sie einen Text ein.').trim());

    if (elem.allowDuplicates !== true) {
        chipSchema = chipSchema
            .test(
                'no-duplicates',
                'Mehrfach vorhandene Einträge sind nicht erlaubt.',
                (value) => value == null || new Set(value).size === value.length,
            );
    }

    return chipSchema;
}

function dateRangeFieldToYup(elem: DateRangeFieldElement): Schema {
    const precision = dateModeToPrecision(elem.mode);
    return buildRangeSchema(
        elem,
        (value) => dateValueToDateTime(value, precision)?.toMillis() ?? null,
        compareNumbers,
    );
}

function timeRangeFieldToYup(elem: TimeRangeFieldElement): Schema {
    return buildRangeSchema(
        elem,
        (value) => localTimeIsoToDateTime(value)?.toMillis() ?? null,
        compareNumbers,
    );
}

function dateTimeRangeFieldToYup(elem: DateTimeRangeFieldElement): Schema {
    return buildRangeSchema(
        elem,
        (value) => isInstantIso(value) ? value : null,
        (start, end) => compareInstantIso(start, end)!,
    );
}

function dateModeToPrecision(mode: DateFieldComponentModelMode | null | undefined): CalendarDatePrecision {
    switch (mode) {
        case DateFieldComponentModelMode.Month:
            return 'month';
        case DateFieldComponentModelMode.Year:
            return 'year';
        default:
            return 'day';
    }
}

function compareNumbers(left: number, right: number): number {
    return left - right;
}

function buildRangeSchema<T>(
    elem: DateRangeFieldElement | TimeRangeFieldElement | DateTimeRangeFieldElement,
    parseValue: (value: string) => T | null,
    compareValues: (left: T, right: T) => number,
): Schema {
    let rangeSchema: Schema = yup
        .object().typeError('Die Angaben haben ein ungültiges Format.')
        .shape({
            start: temporalRangeBoundarySchema(parseValue),
            end: temporalRangeBoundarySchema(parseValue),
        })
        .test(
            'range-complete',
            'Bitte geben Sie sowohl den Start- als auch den Endwert an.',
            (value: any) => {
                if (value == null) {
                    return true;
                }

                const startFilled = value?.start != null && value.start.length > 0;
                const endFilled = value?.end != null && value.end.length > 0;

                // Valid states: both empty or both filled.
                return (startFilled && endFilled) || (!startFilled && !endFilled);
            },
        )
        .test(
            'range-order',
            'Der Startwert darf nicht größer als der Endwert sein.',
            (value: any) => {
                if (value == null) {
                    return true;
                }

                const start = value.start ?? undefined;
                const end = value.end ?? undefined;
                if (start == null || end == null || start.length === 0 || end.length === 0) {
                    return true;
                }

                const startValue = parseValue(start);
                const endValue = parseValue(end);
                if (startValue == null || endValue == null) {
                    return true;
                }

                return compareValues(startValue, endValue) <= 0;
            },
        );

    if (elem.required) {
        rangeSchema = rangeSchema
            .required(`${elem.label || 'Dieses Feld'} ist ein Pflichtfeld.`)
            .test(
                'range-filled',
                `${elem.label || 'Dieses Feld'} ist ein Pflichtfeld.`,
                (value: any) => value?.start != null && value.start.length > 0 && value?.end != null && value.end.length > 0,
            );
    } else {
        rangeSchema = rangeSchema
            .nullable();
    }

    return rangeSchema;
}

function temporalRangeBoundarySchema<T>(parseValue: (value: string) => T | null): Schema {
    return yup
        .string().typeError('Geben Sie ein gültiges Datum oder eine gültige Uhrzeit ein.')
        .nullable()
        .test(
            'temporal-format',
            'Der Wert besitzt kein gültiges Datums- oder Zeitformat.',
            (value) => value == null || value.length === 0 || parseValue(value) != null,
        );
}

function mapPointFieldToYup(elem: MapPointFieldElement): Schema {
    let mapPointSchema: Schema = yup
        .object().typeError('Die Angaben haben ein ungültiges Format.')
        .shape({
            latitude: yup.number().typeError('Geben Sie einen gültigen Breitengrad als Zahl an.').nullable(),
            longitude: yup.number().typeError('Geben Sie einen gültigen Längengrad als Zahl an.').nullable(),
            address: yup.string().typeError('Die Adresse hat ein ungültiges Format.').nullable(),
        })
        .test(
            'map-point-pair',
            'Bitte geben Sie sowohl Breitengrad als auch Längengrad an.',
            (value: any) => {
                if (value == null) {
                    return true;
                }

                const hasLat = value?.latitude != null;
                const hasLon = value?.longitude != null;
                return (hasLat && hasLon) || (!hasLat && !hasLon);
            },
        );

    if (elem.required) {
        mapPointSchema = mapPointSchema
            .required(`${elem.label || 'Dieses Feld'} ist ein Pflichtfeld.`)
            .test(
                'map-point-required',
                `${elem.label || 'Dieses Feld'} ist ein Pflichtfeld.`,
                (value: any) => value?.latitude != null && value?.longitude != null,
            );
    } else {
        mapPointSchema = mapPointSchema
            .nullable();
    }

    return mapPointSchema;
}

function noCodeInputFieldToYup(elem: NoCodeInputFieldElement): Schema {
    const requiredMessage = `${elem.label || 'Dieses Feld'} ist ein Pflichtfeld.`;

    let noCodeSchema: Schema = yup
        .object().typeError('Die Angaben haben ein ungültiges Format.')
        .shape({
            noCode: yup.mixed().nullable(),
        });

    if (elem.required) {
        noCodeSchema = noCodeSchema
            .required(requiredMessage)
            .test(
                'no-code-required',
                requiredMessage,
                (value: any) => value?.noCode != null,
            );
    } else {
        noCodeSchema = noCodeSchema
            .nullable();
    }

    return noCodeSchema;
}

function createDomainAndUserSelectionSchema(
    opts: {
        required: boolean;
        label: string;
        minItems?: number | null;
        maxItems?: number | null;
        allowedTypes?: string[] | null;
    },
): yup.ArraySchema<(DomainAndUserSelectItem | undefined)[] | undefined | null, yup.AnyObject, '', ''> {
    let itemSchema = countedArraySchema(opts)
        .of(
            yup
                .object({
                    type: yup.string().typeError('Wählen Sie eine gültige Organisationseinheit, ein Team oder eine Person aus.').oneOf(['orgUnit', 'team', 'user'], 'Wählen Sie eine gültige Organisationseinheit, ein Team oder eine Person aus.').required('Wählen Sie eine Organisationseinheit, ein Team oder eine Person aus.'),
                    id: yup.string().typeError('Die Kennung des ausgewählten Eintrags ist ungültig.').trim().required('Die Kennung des ausgewählten Eintrags muss angegeben werden.'),
                }).typeError('Die Angaben haben ein ungültiges Format.')
                .required('Wählen Sie eine Organisationseinheit, ein Team oder eine Person aus.')
                .test(
                    'normalize-item',
                    'Ungültiger Eintrag.',
                    (value) => normalizeDomainAndUserSelectItem(value) != null,
                ),
        );

    itemSchema = itemSchema
        .test(
            'no-duplicates',
            'Mehrfach vorhandene Einträge sind nicht erlaubt.',
            (value) => {
                if (value == null) {
                    return true;
                }

                const normalizedValues = value
                    .map((entry) => normalizeDomainAndUserSelectItem(entry))
                    .filter((entry): entry is DomainAndUserSelectItem => entry != null);

                return new Set(normalizedValues.map(createDomainAndUserSelectValueKey)).size === normalizedValues.length;
            },
        );

    if (opts.allowedTypes != null) {
        const allowedTypes = new Set(opts.allowedTypes);
        itemSchema = itemSchema
            .test(
                'allowed-types',
                'Eintragstyp ist laut Konfiguration nicht erlaubt.',
                (value) => {
                    if (value == null) {
                        return true;
                    }

                    return value
                        .map((entry) => normalizeDomainAndUserSelectItem(entry))
                        .filter((entry): entry is DomainAndUserSelectItem => entry != null)
                        .every((entry) => allowedTypes.has(entry.type));
                },
            );
    }

    return itemSchema;
}

function domainUserSelectFieldToYup(elem: DomainUserSelectFieldElement): Schema {
    return createDomainAndUserSelectionSchema({
        required: elem.required === true,
        label: elem.label ?? 'Dieses Feld',
        minItems: elem.minItems,
        maxItems: elem.maxItems,
        allowedTypes: elem.allowedTypes,
    });
}

function assignmentContextFieldToYup(elem: AssignmentContextFieldElement): Schema {
    const domainSelectionSchema = createDomainAndUserSelectionSchema({
        required: elem.required === true,
        label: elem.label ?? 'Dieses Feld',
        minItems: elem.minItems,
        maxItems: elem.maxItems,
        allowedTypes: elem.allowedTypes,
    });

    let assignmentContextSchema: Schema = yup
        .object().typeError('Die Angaben haben ein ungültiges Format.')
        .shape({
            domainAndUserSelection: domainSelectionSchema,
            generalAssigneePreference: yup.string().typeError('Wählen Sie eine gültige Bevorzugung für die zuständige Person aus.').oneOf([
                'none',
                'previousProcessStepAssignee',
                'uninvolvedUser',
                'processInstanceAssignee',
            ], 'Wählen Sie eine gültige Bevorzugung für die zuständige Person aus.').nullable().test(
                'process-instance-assignee-option-enabled',
                'Die Bevorzugung der dem Vorgang zugewiesenen Person ist hier nicht zulässig.',
                (value) => elem.disableProcessInstanceAssigneeOption !== true || value !== 'processInstanceAssignee',
            ),
            repeatExecutionAssigneePreference: yup.string().typeError('Wählen Sie eine gültige Bevorzugung bei erneuter Ausführung aus.').oneOf([
                'none',
                'previousIterationAssignee',
                'differentFromPreviousIterationAssignee',
            ], 'Wählen Sie eine gültige Bevorzugung bei erneuter Ausführung aus.').nullable().test(
                'repeat-execution-assignee-preference-options-enabled',
                'Eine Bevorzugung bei erneuter Ausführung ist hier nicht zulässig.',
                (value) => elem.disableAssignmentContextRepeatExecutionAssigneePreferenceOptions !== true ||
                    value == null || value === 'none',
            ),
        })
        .test(
            'assignment-context-preference-requires-selection',
            'Für eine Bevorzugung muss ein Personenkreis ausgewählt sein.',
            (value: unknown) => {
                if (value == null) {
                    return true;
                }

                const typedValue = value as AssignmentContextValue;
                const hasSelection = (typedValue.domainAndUserSelection ?? []).length > 0;
                const hasPreference =
                    typedValue.generalAssigneePreference === 'previousProcessStepAssignee' ||
                    typedValue.generalAssigneePreference === 'uninvolvedUser' ||
                    typedValue.generalAssigneePreference === 'processInstanceAssignee' ||
                    typedValue.repeatExecutionAssigneePreference === 'previousIterationAssignee' ||
                    typedValue.repeatExecutionAssigneePreference === 'differentFromPreviousIterationAssignee';

                return !hasPreference || hasSelection;
            },
        );

    if (elem.required) {
        assignmentContextSchema = assignmentContextSchema.required(`${elem.label || 'Dieses Feld'} ist ein Pflichtfeld.`);
    } else {
        assignmentContextSchema = assignmentContextSchema.nullable();
    }

    return assignmentContextSchema;
}

interface MapFormManagerErrorsToComputedErrorsOptions {
    rootPath?: string;
}

export function mapFormManagerErrorsToComputedErrors(
    rootElement: AnyElement,
    authoredElementValues: AuthoredElementValues,
    errors: Partial<Record<string, string>> | null | undefined,
    options?: MapFormManagerErrorsToComputedErrorsOptions,
): ComputedElementErrors {
    if (errors == null) {
        return {};
    }

    const normalizedErrors = Object.entries(errors)
        .filter((entry): entry is [string, string] => entry[1] != null && entry[1].length > 0);

    if (normalizedErrors.length === 0) {
        return {};
    }

    const rootPath = options?.rootPath ?? 'data';

    function buildPath(element: AnyElement, parents: Array<AnyElement | number>): string {
        let path = rootPath;

        for (const parent of parents) {
            if (typeof parent === 'number') {
                path += `[${parent}].values`;
            } else if (isAnyInputElement(parent)) {
                path += `.${parent.id}.value`;
            }
        }

        return `${path}.${element.id}`;
    }

    function findErrorForPath(path: string, includeDescendants: boolean): string | null {
        const exactMatch = normalizedErrors.find(([errorPath]) => errorPath === path);
        if (exactMatch != null) {
            return exactMatch[1];
        }

        if (!includeDescendants) {
            return normalizedErrors.find(([errorPath]) => errorPath === `${path}.value`)?.[1] ?? null;
        }

        const descendantMatch = normalizedErrors.find(([errorPath]) => (
            errorPath.startsWith(`${path}.`) ||
            errorPath.startsWith(`${path}[`)
        ));

        return descendantMatch?.[1] ?? null;
    }

    function hasComputedElementErrors(computedErrors: ComputedElementErrors): boolean {
        return Object.values(computedErrors).some((computedError) => {
            if (computedError == null) {
                return false;
            }

            if (computedError.error != null) {
                return true;
            }

            if (computedError.subStates == null) {
                return false;
            }

            return computedError.subStates.some((subState) => {
                return Object.values(resolveComputedElementSubStateStates(subState)).some((subStateError) => {
                    return subStateError?.error != null || subStateError?.subStates != null;
                });
            });
        });
    }

    function mapErrors(
        element: AnyElement,
        currentAuthoredElementValues: AuthoredElementValues,
        parents: Array<AnyElement | number> = [],
    ): ComputedElementErrors {
        let nextComputedErrors: ComputedElementErrors = {};

        if (isAnyInputElement(element)) {
            const elementPath = buildPath(element, parents);
            const elementError = findErrorForPath(elementPath, !isReplicatingContainerLayout(element));

            if (isReplicatingContainerLayout(element)) {
                const childValues = getLiteralElementValue<unknown[]>(currentAuthoredElementValues, element.id);
                const rowErrors = Array.isArray(childValues) ?
                    childValues.map((childValue, index) => {
                        const rowValues = resolveReplicatingContainerElementValues(childValue);
                        if (rowValues == null) {
                            return {};
                        }

                        let childComputedErrors: ComputedElementErrors = {};
                        for (const child of element.children ?? []) {
                            childComputedErrors = {
                                ...childComputedErrors,
                                ...mapErrors(child, rowValues, [...parents, element, index]),
                            };
                        }

                        return createComputedElementSubState(isReplicatingContainerElementValue(childValue) ? childValue.id : null, childComputedErrors);
                    }) :
                    [];

                if (elementError != null || rowErrors.some((rowError) => hasComputedElementErrors(rowError.states ?? {}))) {
                    nextComputedErrors[element.id] = {
                        ...(elementError != null ? {error: elementError} : {}),
                        subStates: rowErrors,
                    };
                }
            } else if (elementError != null) {
                nextComputedErrors[element.id] = {
                    error: elementError,
                };
            }
        }

        if (isAnyElementWithChildren(element) && !isReplicatingContainerLayout(element)) {
            for (const child of element.children ?? []) {
                nextComputedErrors = {
                    ...nextComputedErrors,
                    ...mapErrors(child, currentAuthoredElementValues, [...parents, element]),
                };
            }
        }

        return nextComputedErrors;
    }

    return mapErrors(rootElement, authoredElementValues);
}

export function applyYupErrorsToElementData(
    rootElement: AnyElement,
    authoredElementValues: AuthoredElementValues,
    errors: Partial<Record<string, string>>,
    baseDerivedData?: DerivedRuntimeElementData,
): DerivedRuntimeElementData {
    const nextDerivedData = createDerivedRuntimeElementData(baseDerivedData);
    nextDerivedData.elementStates = applyComputedErrors(
        mapFormManagerErrorsToComputedErrors(rootElement, authoredElementValues, errors, {rootPath: 'data'}),
        {
            ...nextDerivedData.elementStates,
        },
    );
    return nextDerivedData;
}

/**
 * @deprecated use prosunaSchemaToYup
 */
export const prosunaSchemaToYup2 = prosunaSchemaToYup;
