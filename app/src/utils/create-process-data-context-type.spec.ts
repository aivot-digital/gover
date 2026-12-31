import {beforeAll, describe, expect, it} from 'vitest';
import {createProcessDataContextType} from './create-process-data-context-type';
import {createElementGlobalType, createLowCodeContextType} from './create-low-code-context-type';
import {InputVariableSource} from '../models/input-mode';
import {type ProcessNodeWrite} from '../modules/process/entities/process-node-entity';
import {ElementType} from '../data/element-type/element-type';
import {generateElementWithDefaultValues} from './generate-element-with-default-values';
import {type AnyElement} from '../models/elements/any-element';
import {OptionsSourceType} from '../models/elements/form/input/options-source-type';

// The editor reads the declarations with the TypeScript that Monaco ships, so the tests compile them with it, too.
// The modules have no type declarations; a non-literal specifier keeps the type checker from resolving them.
const typescriptServicesModule = 'monaco-editor/languages/features/typescript/lib/typescriptServices.js';
const typescriptLibModule = 'monaco-editor/languages/features/typescript/lib/lib.js';

let ts: any;
let libFileMap: Record<string, string>;

beforeAll(async () => {
    ts = (await import(/* @vite-ignore */ typescriptServicesModule)).typescript;
    libFileMap = (await import(/* @vite-ignore */ typescriptLibModule)).libFileMap;
}, 60_000);

/** Compiles the declarations with the editor's library and returns the errors and the types of the given expressions. */
function compile(declarations: string, expressions: Record<string, string>): { errors: string[]; types: Record<string, string> } {
    const files: Record<string, string> = {
        '/types.d.ts': declarations,
        '/main.ts': Object.entries(expressions).map(([name, expression]) => `const ${name} = ${expression};`).join('\n'),
    };
    const read = (fileName: string) => files[fileName] ?? libFileMap[fileName.replace(/^\//, '')];
    const options = {lib: ['lib.es2024.d.ts'], strict: true, noEmit: true};
    const host = {
        getSourceFile: (fileName: string, languageVersion: number) => {
            const text = read(fileName);
            return text == null ? undefined : ts.createSourceFile(fileName, text, languageVersion);
        },
        getDefaultLibFileName: () => '/lib.es2024.d.ts',
        writeFile: () => undefined,
        getCurrentDirectory: () => '/',
        getDirectories: () => [],
        fileExists: (fileName: string) => read(fileName) != null,
        readFile: read,
        getCanonicalFileName: (fileName: string) => fileName,
        useCaseSensitiveFileNames: () => true,
        getNewLine: () => '\n',
    };
    const program = ts.createProgram(Object.keys(files), options, host);
    const checker = program.getTypeChecker();
    const main = program.getSourceFile('/main.ts');

    const types: Record<string, string> = {};
    for (const statement of main.statements) {
        const declaration = statement.declarationList.declarations[0];
        types[declaration.name.text] = checker.typeToString(checker.getTypeAtLocation(declaration.name));
    }

    const errors = ts.getPreEmitDiagnostics(program)
        .map((diagnostic: any) => ts.flattenDiagnosticMessageText(diagnostic.messageText, '\n'));
    return {errors, types};
}

function origin(name: string): ProcessNodeWrite {
    return {name, dataKey: name.toLowerCase()} as ProcessNodeWrite;
}

describe('createProcessDataContextType', () => {
    it('declares the incoming process data, element data and protected data with their types', () => {
        const declarations = createProcessDataContextType({
            forwardedProcessDataKeys: [
                {processDataKey: 'person.name', label: 'Name', subLabel: null, origin: origin('Antrag'), typeDefinition: 'string'},
                {processDataKey: 'people[*].age', label: 'Alter', subLabel: null, origin: origin('Antrag'), typeDefinition: 'number'},
                {
                    processDataKey: 'status',
                    label: 'Status',
                    subLabel: null,
                    origin: origin('Antrag'),
                    valueOptions: [{value: 'open', label: 'Offen'}],
                },
            ],
            inputVariables: [
                {source: InputVariableSource.ElementData, nodeDataKey: 'pruefung', path: 'result.code', label: 'Code', origin: origin('Prüfung'), typeDefinition: 'number'},
                {source: InputVariableSource.ElementMetadata, nodeDataKey: 'pruefung', path: 'finished', label: 'Abschlusszeitpunkt', typeDefinition: 'string | null'},
                {source: InputVariableSource.ProtectedProcessData, path: 'caseNumber', label: 'Vorgangskennung', typeDefinition: 'string'},
                {source: InputVariableSource.ProtectedProcessData, path: 'attachmentSets', label: 'Anlagensätze', typeDefinition: 'Record<string, {name: string}>'},
            ],
            forwardedAttachmentSets: [
                {dataKey: 'nachweise', label: 'Nachweise', subLabel: null, isMultifile: true, origin: origin('Antrag')},
            ],
        });

        const {errors, types} = compile(declarations, {
            name: '$.person.name',
            age: '$.people[0].age',
            status: '$.status',
            unknownKey: '$.notAnnounced',
            code: '_.pruefung.result.code',
            finished: '$$.taskMetadata.pruefung.finished',
            caseNumber: '$$.caseNumber',
            attachmentSet: '$$.attachmentSets.nachweise.name',
        });

        expect(errors).toEqual([]);
        expect(types).toEqual({
            name: 'string',
            age: 'number',
            status: 'any',
            unknownKey: 'any',
            code: 'number',
            finished: 'string | null',
            caseNumber: 'string',
            attachmentSet: 'string',
        });
        expect(declarations).toContain('Mögliche Werte: `open` (Offen)');
        expect(declarations).toContain('Erzeugt von „Antrag“');
        expect(declarations).toContain('Elementdaten von „Prüfung“');
    });

    it('declares open objects when no metadata is available', () => {
        const {errors, types} = compile(createProcessDataContextType(null), {
            processData: '$.any.path',
            protectedData: '$$.caseNumber',
            elementData: '_.pruefung',
        });

        expect(errors).toEqual([]);
        expect(types).toEqual({processData: 'any', protectedData: 'any', elementData: 'any'});
    });

    it('adds the values that the form writes into the process data, with rows as array items', () => {
        const name = {...generateElementWithDefaultValues(ElementType.Text), id: 'name', destinationKey: 'antrag.name'};
        const age = {...generateElementWithDefaultValues(ElementType.Number), id: 'alter', destinationKey: 'alter'};
        const children = {...generateElementWithDefaultValues(ElementType.ReplicatingContainer), id: 'kinder', destinationKey: 'kinder', children: [age]};
        const form = {...generateElementWithDefaultValues(ElementType.GroupLayout), children: [name, children]} as AnyElement;

        const {errors, types} = compile(createProcessDataContextType(null, form), {
            name: '$.antrag.name',
            age: '$.kinder[0].alter',
        });

        expect(errors).toEqual([]);
        expect(types).toEqual({
            name: 'string | null | undefined',
            age: 'number | null | undefined',
        });
    });

    it('declares only the values and identities of the form before the Vorgang exists', () => {
        const name = {...generateElementWithDefaultValues(ElementType.Text), id: 'name', destinationKey: 'antrag.name'};
        const form = {...generateElementWithDefaultValues(ElementType.GroupLayout), children: [name]} as AnyElement;
        // The metadata of a trigger describes the data after the start, which its form does not receive.
        const triggerMetadata = {
            inputVariables: [
                {source: InputVariableSource.ProtectedProcessData, path: 'caseNumber', label: 'Vorgangskennung', typeDefinition: 'string'},
                {source: InputVariableSource.ProtectedProcessData, path: 'identities', label: 'Identitäten', typeDefinition: 'Record<string, {metadataIdentifier: string | null}>'},
                {source: InputVariableSource.ElementData, nodeDataKey: 'start', path: 'formData', label: 'Formulardaten', typeDefinition: 'Record<string, unknown>'},
            ],
            forwardedIdentities: [
                {identityId: 'applicant', label: 'Antragstellende', subLabel: null, identityProviderKeys: [], origin: origin('Formular')},
            ],
        };

        const {errors, types} = compile(createProcessDataContextType(triggerMetadata, form, true), {
            name: '$.antrag.name',
            provider: '$$.identities.applicant?.metadataIdentifier',
            formData: '_.start',
        });

        expect(errors).toEqual([]);
        expect(types).toEqual({
            name: 'string | null | undefined',
            provider: 'string | null | undefined',
            formData: 'undefined',
        });

        const declarations = createProcessDataContextType(triggerMetadata, form, true);
        expect(declarations).toContain('Antragstellende');
        expect(declarations).not.toContain('caseNumber');

        // Without a form, as in the configuration of a trigger, the process data is empty as well.
        const withoutForm = compile(createProcessDataContextType(triggerMetadata, undefined, true), {name: '$.antrag', identities: '$$.identities'});
        expect(withoutForm.errors).toEqual([]);
        expect(withoutForm.types).toEqual({name: 'undefined', identities: 'undefined'});
    });

    it('quotes keys that are no identifiers and keeps descriptions inside their comments', () => {
        const {errors, types} = compile(createProcessDataContextType({
            forwardedIdentities: [
                {identityId: 'antrag-stellende', label: 'Antragstellende */ Person', subLabel: null, identityProviderKeys: [], origin: origin('Antrag')},
            ],
        }), {
            identity: '$$.identities["antrag-stellende"]',
        });

        expect(errors).toEqual([]);
        expect(types).toEqual({identity: 'any'});
    });

    it('serializes authored select values and table column keys as string literals', () => {
        const select = {
            ...generateElementWithDefaultValues(ElementType.Select),
            id: 'nachname',
            destinationKey: 'nachname',
            optionsSource: OptionsSourceType.Manual,
            options: ["d'Angelo", {value: 'Back\\slash', label: 'Backslash'}],
        };
        const table = {
            ...generateElementWithDefaultValues(ElementType.Table),
            id: 'kinder',
            destinationKey: 'kinder',
            fields: [{key: 'vor-name', label: 'Vorname'}],
        };
        const form = {...generateElementWithDefaultValues(ElementType.GroupLayout), children: [select, table]} as AnyElement;

        const {errors, types} = compile([
            createLowCodeContextType(form),
            createProcessDataContextType(null, form),
        ].join('\n'), {
            select: '$.nachname',
            context: 'ctx.effectiveValues.nachname',
            column: '$.kinder?.[0]?.["vor-name"]',
        });

        expect(errors).toEqual([]);
        expect(types.select).toBe(types.context);
        expect(types.select.split(' | ').sort()).toEqual(['"Back\\\\slash"', '"d\'Angelo"', 'null', 'undefined']);
        expect(types.column).toBe('string | number | null | undefined');
    });
});

describe('createElementGlobalType', () => {
    it('declares ctx and element next to the process data without conflicts', () => {
        const text = {...generateElementWithDefaultValues(ElementType.Text), id: 'vorname', label: 'Vorname */'};
        const form = {...generateElementWithDefaultValues(ElementType.GroupLayout), children: [text]} as AnyElement;

        const {errors, types} = compile([
            createLowCodeContextType(form),
            createElementGlobalType(text),
            createProcessDataContextType(null, form),
        ].join('\n'), {
            value: 'ctx.effectiveValues.vorname',
            id: 'element.id',
        });

        expect(errors).toEqual([]);
        expect(types).toEqual({value: 'string | null | undefined', id: '"vorname"'});
    });
});
