import {describe, expect, it} from 'vitest';
import {ElementType} from '../data/element-type/element-type';
import {
    type AuthoredElementValues,
    ComputedElementValueSource,
    createDerivedRuntimeElementData,
    literalAuthoredValue,
    resolveComputedElementSubStateStates,
    toLiteralAuthoredElementValues,
} from '../models/element-data';
import {
    applyElementErrorSuppressions,
    cleanAuthoredElementValues,
    collectChangedElementErrorSuppressionTargets,
    collectTransientFileUploadItems,
    mapAuthoredElementValues,
    mergeElementErrorSuppressionTargets,
    normalizeReplicatingContainerValues,
    preserveDerivedErrors,
    resolveReplicatingContainerItemDerivedData,
    resolveVisibility,
    resolveValueForResolvedOverride,
    walkAuthoredElementValues,
} from './element-data-utils';
import {AnyElement} from '../models/elements/any-element';

describe('resolveValueForResolvedOverride', () => {
    const field = {
        id: 'field',
        type: ElementType.Text,
    } as AnyElement;

    it('should prefer explicit authored values over stale derived values', () => {
        const derivedData = createDerivedRuntimeElementData({
            effectiveValues: {
                field: 'derived',
            },
            elementStates: {
                field: {
                    valueSource: ComputedElementValueSource.Derived,
                },
            },
        });

        expect(resolveValueForResolvedOverride(field, {field: literalAuthoredValue('authored')}, derivedData)).toBe('authored');
        expect(resolveValueForResolvedOverride(field, {field: literalAuthoredValue(null)}, derivedData)).toBeNull();
    });

    it('should use derived values while no authored override exists', () => {
        const derivedData = createDerivedRuntimeElementData({
            effectiveValues: {
                field: 'derived',
            },
            elementStates: {
                field: {
                    valueSource: ComputedElementValueSource.Derived,
                },
            },
        });

        expect(resolveValueForResolvedOverride(field, {}, derivedData)).toBe('derived');
    });

    it('should show the server value of a locked input instead of an earlier entry', () => {
        const derivedData = createDerivedRuntimeElementData({
            effectiveValues: {
                field: 'server',
            },
            elementStates: {
                field: {
                    disabled: true,
                    valueSource: ComputedElementValueSource.Authored,
                },
            },
        });

        expect(resolveValueForResolvedOverride(field, {field: literalAuthoredValue('authored')}, derivedData)).toBe('server');
    });

    it('should show the fixed rows of the server with what was entered in them', () => {
        const pets = {
            id: 'pets',
            type: ElementType.ReplicatingContainer,
            children: [{id: 'name', type: ElementType.Text}],
        } as AnyElement;
        const derivedData = createDerivedRuntimeElementData({
            effectiveValues: {
                pets: [{id: 'row-1', values: {name: 'Rex'}}, {id: 'row-2', values: {name: 'Bello'}}],
            },
            elementStates: {
                pets: {rowsFixed: true},
            },
        });
        const edited = {id: 'row-2', values: {name: literalAuthoredValue('Bella')}};
        const added = {id: 'row-new', values: {name: literalAuthoredValue('Struppi')}};

        expect(resolveValueForResolvedOverride(pets, {pets: literalAuthoredValue([added, edited])}, derivedData)).toEqual([
            {id: 'row-1', values: {name: literalAuthoredValue('Rex')}},
            edited,
        ]);
        expect(resolveValueForResolvedOverride(pets, {pets: literalAuthoredValue(null)}, derivedData)).toHaveLength(2);
    });

    it('should keep identity values authoritative', () => {
        const derivedData = createDerivedRuntimeElementData({
            effectiveValues: {
                field: 'identity',
            },
            elementStates: {
                field: {
                    valueSource: ComputedElementValueSource.Identity,
                },
            },
        });

        expect(resolveValueForResolvedOverride(field, {field: literalAuthoredValue('authored')}, derivedData)).toBe('identity');
    });
});

describe('resolveVisibility', () => {
    const field = {
        id: 'field',
        type: ElementType.Text,
    } as AnyElement;
    const dynamicField = {
        id: 'dynamicField',
        type: ElementType.Text,
        visibility: {
            type: 'NoCode',
        },
    } as AnyElement;

    it('should keep static elements visible while derived state is missing', () => {
        expect(resolveVisibility(field, createDerivedRuntimeElementData())).toBe(true);
    });

    it('should hide dynamic visibility elements while derived state is missing', () => {
        expect(resolveVisibility(dynamicField, createDerivedRuntimeElementData())).toBe(false);
    });

    it('should use explicit derived visibility when available', () => {
        expect(resolveVisibility(dynamicField, createDerivedRuntimeElementData({
            elementStates: {
                dynamicField: {
                    visible: true,
                },
            },
        }))).toBe(true);
        expect(resolveVisibility(field, createDerivedRuntimeElementData({
            elementStates: {
                field: {
                    visible: false,
                },
            },
        }))).toBe(false);
    });
});

describe('preserveDerivedErrors', () => {
    it('should preserve previous validation errors while keeping fresh derived state authoritative', () => {
        const previousDerivedData = createDerivedRuntimeElementData({
            effectiveValues: {
                field: 'previous value',
            },
            elementStates: {
                field: {
                    visible: true,
                    error: 'Previous validation error',
                    errorDetails: {
                        label: 'Previous label',
                    },
                },
                runtimeFailure: {
                    error: 'Previous runtime error',
                },
            },
        });
        const nextDerivedData = createDerivedRuntimeElementData({
            effectiveValues: {
                field: 'next value',
            },
            elementStates: {
                field: {
                    visible: false,
                    error: null,
                    errorDetails: null,
                    valueSource: ComputedElementValueSource.Derived,
                },
                runtimeFailure: {
                    error: 'Fresh runtime error',
                    errorDetails: {
                        source: 'derivation',
                    },
                },
            },
        });

        expect(preserveDerivedErrors(previousDerivedData, nextDerivedData)).toEqual({
            effectiveValues: {
                field: 'next value',
            },
            elementStates: {
                field: {
                    visible: false,
                    error: 'Previous validation error',
                    errorDetails: {
                        label: 'Previous label',
                    },
                    valueSource: ComputedElementValueSource.Derived,
                },
                runtimeFailure: {
                    error: 'Fresh runtime error',
                    errorDetails: {
                        source: 'derivation',
                    },
                },
            },
        });
        expect(nextDerivedData.elementStates.field?.error).toBeNull();
        expect(previousDerivedData.effectiveValues.field).toBe('previous value');
    });

    it('should drop a previous derivation error once a new derivation no longer reports it', () => {
        const previousDerivedData = createDerivedRuntimeElementData({
            elementStates: {
                lastName: {
                    error: 'Failed to evaluate no-code operator \'not\'',
                    derivationFailed: true,
                },
            },
        });
        const nextDerivedData = createDerivedRuntimeElementData({
            elementStates: {
                lastName: {
                    visible: false,
                    error: null,
                },
            },
        });

        expect(preserveDerivedErrors(previousDerivedData, nextDerivedData).elementStates.lastName).toEqual({
            visible: false,
            error: null,
        });
    });

    it('should preserve replicated-row errors by row id without retaining removed rows or populating new rows', () => {
        const previousDerivedData = createDerivedRuntimeElementData({
            elementStates: {
                rows: {
                    subStates: [
                        {
                            id: 'row-1',
                            states: {
                                rowField: {
                                    error: 'Removed row error',
                                },
                            },
                        },
                        {
                            id: 'row-2',
                            states: {
                                rowField: {
                                    error: 'Retained row error',
                                    errorDetails: {
                                        row: 2,
                                    },
                                },
                            },
                        },
                    ],
                },
            },
        });
        const nextDerivedData = createDerivedRuntimeElementData({
            elementStates: {
                rows: {
                    subStates: [
                        {
                            id: 'row-2',
                            states: {
                                rowField: {
                                    visible: false,
                                    error: null,
                                },
                            },
                        },
                        {
                            id: 'row-3',
                            states: {
                                rowField: {
                                    error: null,
                                },
                            },
                        },
                    ],
                },
            },
        });

        expect(preserveDerivedErrors(previousDerivedData, nextDerivedData).elementStates.rows?.subStates).toEqual([
            {
                id: 'row-2',
                states: {
                    rowField: {
                        visible: false,
                        error: 'Retained row error',
                        errorDetails: {
                            row: 2,
                        },
                    },
                },
            },
            {
                id: 'row-3',
                states: {
                    rowField: {
                        error: null,
                    },
                },
            },
        ]);
    });

    it('should fall back to the row index for legacy sub-states without ids', () => {
        const previousDerivedData = createDerivedRuntimeElementData({
            elementStates: {
                rows: {
                    subStates: [
                        {
                            states: {
                                rowField: {
                                    error: 'Legacy row error',
                                },
                            },
                        },
                    ],
                },
            },
        });
        const nextDerivedData = createDerivedRuntimeElementData({
            elementStates: {
                rows: {
                    subStates: [
                        {
                            states: {
                                rowField: {
                                    error: null,
                                },
                            },
                        },
                    ],
                },
            },
        });

        expect(
            preserveDerivedErrors(previousDerivedData, nextDerivedData)
                .elementStates.rows?.subStates?.[0].states?.rowField?.error,
        ).toBe('Legacy row error');
    });
});

describe('replicating container error suppression', () => {
    const rowField = {
        id: 'rowField',
        type: ElementType.Text,
    } as AnyElement;
    const rows = {
        id: 'rows',
        type: ElementType.ReplicatingContainer,
        children: [rowField],
    } as AnyElement;
    const root = {
        id: 'root',
        type: ElementType.GroupLayout,
        children: [rows],
    } as AnyElement;

    it('should treat an appended row as a container change without suppressing existing row children', () => {
        const previousValues = {
            rows: literalAuthoredValue([
                {
                    id: 'row-1',
                    values: {
                        rowField: literalAuthoredValue('existing'),
                    },
                },
            ]),
        };
        const nextValues = {
            rows: literalAuthoredValue([
                ...(previousValues.rows.value ?? []),
                {
                    id: 'row-2',
                    values: {},
                },
            ]),
        };

        expect(collectChangedElementErrorSuppressionTargets(root, previousValues, nextValues)).toEqual([
            {
                elementId: 'rows',
                parentRows: [],
            },
        ]);
    });

    it('should include the review frame of a changed field if it has a status', () => {
        const review = {
            id: 'root',
            type: ElementType.GroupLayout,
            children: ['changed', 'unchanged', 'unrated'].map((id) => ({
                id: `rating-${id}`,
                type: ElementType.ReviewFrame,
                children: [{id, type: ElementType.Text}],
            })),
        } as AnyElement;
        const ratings = {
            'rating-changed': literalAuthoredValue('corrected'),
            'rating-unchanged': literalAuthoredValue('corrected'),
        };
        const nextValues = {
            ...ratings,
            changed: literalAuthoredValue('new'),
            unrated: literalAuthoredValue('new'),
        };

        expect(collectChangedElementErrorSuppressionTargets(review, ratings, nextValues)).toEqual([
            {elementId: 'rating-changed', parentRows: []},
            {elementId: 'changed', parentRows: []},
            {elementId: 'unrated', parentRows: []},
        ]);
    });

    it('should suppress a changed choice for a field that a list only adds to its rows at runtime', () => {
        const frame = {id: 'choice-city', type: ElementType.ReviewFrame, children: [{id: 'city', type: ElementType.Text}]};
        const definition = {...root, children: [{...rows, children: []}]} as AnyElement;
        const elementStates = {
            rows: {
                override: {...rows, children: [{id: 'details', type: ElementType.GroupLayout, children: []}]} as unknown as AnyElement,
                subStates: [{id: 'row-1', states: {
                    details: {override: {id: 'details', type: ElementType.GroupLayout, children: [frame]} as unknown as AnyElement},
                    'choice-city': {error: 'Bewertung fehlt.'},
                }}],
            },
        };
        const previousValues = {rows: literalAuthoredValue([{id: 'row-1', values: {}}])};
        const nextValues = {rows: literalAuthoredValue([{id: 'row-1', values: {'choice-city': literalAuthoredValue('correct')}}])};

        const displayedData = createDerivedRuntimeElementData({elementStates});

        const targets = collectChangedElementErrorSuppressionTargets(definition, previousValues, nextValues, displayedData);

        const suppressed = applyElementErrorSuppressions(displayedData, targets);
        expect(resolveComputedElementSubStateStates(suppressed.elementStates.rows!.subStates![0])['choice-city']!.error).toBeNull();
    });

    it('should compare the first change in rows that the server computed with their displayed values', () => {
        const frame = (child: unknown) => ({
            id: `choice-${(child as AnyElement).id}`,
            type: ElementType.ReviewFrame,
            children: [child],
        });
        const pets = {id: 'pets', type: ElementType.ReplicatingContainer, children: [frame({id: 'petName', type: ElementType.Text})]};
        const definition = {
            ...root,
            children: [{...rows, children: [frame({id: 'city', type: ElementType.Text}), frame(pets)]}],
        } as AnyElement;
        const computedRow = (id: string) => ({id, values: {
            city: 'Musterstadt', 'choice-city': null, 'choice-pets': 'correct', pets: [{id: `pet-of-${id}`, values: {petName: 'Rex'}}],
        }});
        const displayedData = createDerivedRuntimeElementData({effectiveValues: {rows: [computedRow('row-1'), computedRow('row-2')]}});
        // The form enters the displayed rows together with the change.
        const collectTargets = (change: AuthoredElementValues) => collectChangedElementErrorSuppressionTargets(
            definition,
            {},
            normalizeReplicatingContainerValues(definition, {rows: literalAuthoredValue([
                {id: 'row-1', values: {...toLiteralAuthoredElementValues(computedRow('row-1').values), ...change}},
                computedRow('row-2'),
                {id: 'added', values: {}},
            ])}),
            displayedData,
        ).map((target) => [...target.parentRows.map((row) => row.rowId), target.elementId].join('/'));

        expect(collectTargets({'choice-city': literalAuthoredValue('correct')})).toEqual(['rows', 'row-1/choice-city']);
        expect(collectTargets({pets: literalAuthoredValue([{id: 'pet-of-row-1', values: {
            petName: literalAuthoredValue('Rex'), 'choice-petName': literalAuthoredValue('correct'),
        }}])})).toEqual(['rows', 'row-1/choice-pets', 'row-1/pets', 'row-1/pet-of-row-1/choice-petName']);
    });

    it('should treat a deleted row as a container change without suppressing remaining row children', () => {
        const retainedRow = {
            id: 'row-2',
            values: {
                rowField: literalAuthoredValue('retained'),
            },
        };
        const previousValues = {
            rows: literalAuthoredValue([
                {
                    id: 'row-1',
                    values: {
                        rowField: literalAuthoredValue('deleted'),
                    },
                },
                retainedRow,
            ]),
        };
        const nextValues = {
            rows: literalAuthoredValue([retainedRow]),
        };

        expect(collectChangedElementErrorSuppressionTargets(root, previousValues, nextValues)).toEqual([
            {
                elementId: 'rows',
                parentRows: [],
            },
        ]);
    });

    it('should suppress only the changed row field and follow its stable row id after reordering', () => {
        const previousValues = {
            rows: literalAuthoredValue([
                {
                    id: 'row-1',
                    values: {
                        rowField: literalAuthoredValue('previous'),
                    },
                },
                {
                    id: 'row-2',
                    values: {
                        rowField: literalAuthoredValue('unchanged'),
                    },
                },
            ]),
        };
        const nextValues = {
            rows: literalAuthoredValue([
                {
                    id: 'row-1',
                    values: {
                        rowField: literalAuthoredValue('changed'),
                    },
                },
                previousValues.rows.value?.[1],
            ]),
        };
        const targets = collectChangedElementErrorSuppressionTargets(root, previousValues, nextValues);
        const derivedData = createDerivedRuntimeElementData({
            elementStates: {
                rows: {
                    error: 'Container error',
                    errorDetails: {
                        target: 'container',
                    },
                    subStates: [
                        {
                            id: 'row-2',
                            states: {
                                rowField: {
                                    error: 'Unchanged row error',
                                    errorDetails: {
                                        target: 'row-2',
                                    },
                                },
                            },
                        },
                        {
                            id: 'row-1',
                            states: {
                                rowField: {
                                    error: 'Changed row error',
                                    errorDetails: {
                                        target: 'row-1',
                                    },
                                },
                            },
                        },
                    ],
                },
            },
        });

        expect(targets).toEqual([
            {
                elementId: 'rows',
                parentRows: [],
            },
            {
                elementId: 'rowField',
                parentRows: [
                    {
                        replicatingContainerElementId: 'rows',
                        rowId: 'row-1',
                        rowIndex: 0,
                    },
                ],
            },
        ]);
        expect(applyElementErrorSuppressions(derivedData, targets).elementStates).toEqual({
            rows: {
                error: null,
                errorDetails: null,
                subStates: [
                    {
                        id: 'row-2',
                        states: {
                            rowField: {
                                error: 'Unchanged row error',
                                errorDetails: {
                                    target: 'row-2',
                                },
                            },
                        },
                    },
                    {
                        id: 'row-1',
                        states: {
                            rowField: {
                                error: null,
                                errorDetails: null,
                            },
                        },
                    },
                ],
            },
        });
        expect(derivedData.elementStates.rows?.error).toBe('Container error');
    });

    it.each([
        ['a text', 'XY', true],
        ['a checked box', true, true],
        ['the number zero', 0, true],
        ['a list', ['A'], true],
        ['nothing', null, false],
        ['an empty text', '', false],
        ['an unchecked box', false, false],
        ['an empty list', [], false],
    ])('should compare an authored null with the displayed default of an input: %s', (_, displayedDefault, isChanged) => {
        const field = {id: 'field', type: ElementType.Text} as AnyElement;
        const rows = {id: 'rows', type: ElementType.ReplicatingContainer, children: [field]} as AnyElement;
        const root = {id: 'root', type: ElementType.GroupLayout, children: [{...field, id: 'top'}, rows]} as AnyElement;
        const other = literalAuthoredValue('Kim');

        expect(collectChangedElementErrorSuppressionTargets(
            root,
            {rows: literalAuthoredValue([{id: 'row-1', values: {other}}])},
            {top: literalAuthoredValue(null), rows: literalAuthoredValue([{id: 'row-1', values: {other, field: literalAuthoredValue(null)}}])},
            createDerivedRuntimeElementData({
                effectiveValues: {top: displayedDefault, rows: [{id: 'row-1', values: {other: 'Kim', field: displayedDefault}}]},
            }),
        ).map(({elementId}) => elementId)).toEqual(isChanged ? ['top', 'rows', 'field'] : ['rows']);
    });

    it('should collect nested container changes without marking children of a newly appended nested row', () => {
        const nestedField = {
            id: 'nestedField',
            type: ElementType.Text,
        } as AnyElement;
        const nestedRows = {
            id: 'nestedRows',
            type: ElementType.ReplicatingContainer,
            children: [nestedField],
        } as AnyElement;
        const nestedRoot = {
            id: 'root',
            type: ElementType.GroupLayout,
            children: [
                {
                    id: 'outerRows',
                    type: ElementType.ReplicatingContainer,
                    children: [nestedRows],
                },
            ],
        } as AnyElement;
        const previousValues = {
            outerRows: literalAuthoredValue([
                {
                    id: 'outer-1',
                    values: {
                        nestedRows: literalAuthoredValue([
                            {
                                id: 'nested-1',
                                values: {
                                    nestedField: literalAuthoredValue('unchanged'),
                                },
                            },
                        ]),
                    },
                },
            ]),
        };
        const nextValues = {
            outerRows: literalAuthoredValue([
                {
                    id: 'outer-1',
                    values: {
                        nestedRows: literalAuthoredValue([
                            ...(previousValues.outerRows.value?.[0].values.nestedRows.value ?? []),
                            {
                                id: 'nested-2',
                                values: {},
                            },
                        ]),
                    },
                },
            ]),
        };

        expect(collectChangedElementErrorSuppressionTargets(nestedRoot, previousValues, nextValues)).toEqual([
            {
                elementId: 'outerRows',
                parentRows: [],
            },
            {
                elementId: 'nestedRows',
                parentRows: [
                    {
                        replicatingContainerElementId: 'outerRows',
                        rowId: 'outer-1',
                        rowIndex: 0,
                    },
                ],
            },
        ]);
    });

    it('should deduplicate stable row targets and use the row index for legacy targets', () => {
        const targetAtPreviousIndex = {
            elementId: 'rowField',
            parentRows: [
                {
                    replicatingContainerElementId: 'rows',
                    rowId: 'row-1',
                    rowIndex: 0,
                },
            ],
        };
        const targetAtCurrentIndex = {
            ...targetAtPreviousIndex,
            parentRows: [
                {
                    ...targetAtPreviousIndex.parentRows[0],
                    rowIndex: 1,
                },
            ],
        };
        const legacyTarget = {
            elementId: 'rowField',
            parentRows: [
                {
                    replicatingContainerElementId: 'rows',
                    rowId: null,
                    rowIndex: 1,
                },
            ],
        };
        const derivedData = createDerivedRuntimeElementData({
            elementStates: {
                rows: {
                    subStates: [
                        {
                            states: {
                                rowField: {
                                    error: 'First legacy row error',
                                },
                            },
                        },
                        {
                            states: {
                                rowField: {
                                    error: 'Second legacy row error',
                                },
                            },
                        },
                    ],
                },
            },
        });

        expect(mergeElementErrorSuppressionTargets(
            [targetAtPreviousIndex],
            [targetAtCurrentIndex],
        )).toEqual([targetAtCurrentIndex]);
        expect(
            applyElementErrorSuppressions(derivedData, [legacyTarget])
                .elementStates.rows?.subStates?.[1].states?.rowField?.error,
        ).toBeNull();
        expect(
            applyElementErrorSuppressions(derivedData, [legacyTarget])
                .elementStates.rows?.subStates?.[0].states?.rowField?.error,
        ).toBe('First legacy row error');
    });
});

describe('replicating container row values', () => {
    const field = {
        id: 'rowField',
        type: ElementType.Text,
    } as AnyElement;
    const list = {
        id: 'rows',
        type: ElementType.ReplicatingContainer,
        children: [field],
    } as AnyElement;
    const root = {
        id: 'root',
        type: ElementType.GroupLayout,
        children: [list],
    } as AnyElement;

    it('should walk and map nested row values', () => {
        const authoredValues = {
            rows: literalAuthoredValue([
                {
                    id: 'row-1',
                    values: {
                        rowField: literalAuthoredValue('Ada'),
                    },
                },
            ]),
        };
        const visitedValues: unknown[] = [];

        walkAuthoredElementValues(root, authoredValues, (element, value) => {
            if (element.id === 'rowField') {
                visitedValues.push(value);
            }
        });

        expect(visitedValues).toEqual(['Ada']);
        expect(mapAuthoredElementValues(root, authoredValues, (element, value) => {
            return element.id === 'rowField' ? 'Grace' : value;
        })).toEqual({
            rows: literalAuthoredValue([
                {
                    id: 'row-1',
                    values: {
                        rowField: literalAuthoredValue('Grace'),
                    },
                },
            ]),
        });
    });

    it('should resolve derived data from nested row values', () => {
        const derivedData = createDerivedRuntimeElementData({
            effectiveValues: {
                rows: [
                    {
                        id: 'row-1',
                        values: {
                            rowField: 'derived',
                        },
                    },
                ],
            },
            elementStates: {
                rows: {
                    subStates: [
                        {
                            id: 'row-1',
                            states: {
                                rowField: {
                                    error: 'Row error',
                                },
                            },
                        },
                    ],
                },
            },
        });

        expect(resolveReplicatingContainerItemDerivedData(list, derivedData, 0)).toEqual({
            effectiveValues: {
                rowField: 'derived',
            },
            elementStates: {
                rowField: {
                    error: 'Row error',
                },
            },
        });
    });

    it('should resolve row state by row id before index', () => {
        const derivedData = createDerivedRuntimeElementData({
            effectiveValues: {
                rows: [
                    {
                        id: 'row-2',
                        values: {
                            rowField: 'derived',
                        },
                    },
                ],
            },
            elementStates: {
                rows: {
                    subStates: [
                        {
                            id: 'row-1',
                            states: {
                                rowField: {
                                    error: 'Wrong row',
                                },
                            },
                        },
                        {
                            id: 'row-2',
                            states: {
                                rowField: {
                                    error: 'Right row',
                                },
                            },
                        },
                    ],
                },
            },
        });

        expect(resolveReplicatingContainerItemDerivedData(list, derivedData, 0).elementStates).toEqual({
            rowField: {
                error: 'Right row',
            },
        });
    });

    it('should propagate computed state for a newly added row', () => {
        const derivedData = createDerivedRuntimeElementData({
            effectiveValues: {
                rows: [
                    {
                        id: 'row-1',
                        values: {},
                    },
                    {
                        id: 'row-2',
                        values: {
                            rowField: 'derived',
                        },
                    },
                ],
            },
            elementStates: {
                rows: {
                    subStates: [
                        {
                            id: 'row-1',
                            states: {},
                        },
                        {
                            id: 'row-2',
                            states: {
                                rowField: {
                                    visible: false,
                                    disabled: true,
                                    valueSource: ComputedElementValueSource.Derived,
                                },
                            },
                        },
                    ],
                },
            },
        });

        expect(resolveReplicatingContainerItemDerivedData(list, derivedData, 1)).toEqual({
            effectiveValues: {
                rowField: 'derived',
            },
            elementStates: {
                rowField: {
                    visible: false,
                    disabled: true,
                    valueSource: ComputedElementValueSource.Derived,
                },
            },
        });
    });

    it('should not use another identified row state when the requested row is missing', () => {
        const derivedData = createDerivedRuntimeElementData({
            effectiveValues: {
                rows: [
                    {
                        id: 'new-row',
                        values: {
                            rowField: 'new value',
                        },
                    },
                ],
            },
            elementStates: {
                rows: {
                    subStates: [
                        {
                            id: 'old-row',
                            states: {
                                rowField: {
                                    error: 'Stale error',
                                },
                            },
                        },
                    ],
                },
            },
        });

        expect(resolveReplicatingContainerItemDerivedData(list, derivedData, 0)).toEqual({
            effectiveValues: {
                rowField: 'new value',
            },
            elementStates: {},
        });
    });

    it('should preserve canonical authored row values', () => {
        const values = {
            rows: literalAuthoredValue([
                {
                    id: 'row-1',
                    values: {
                        rowField: literalAuthoredValue('value'),
                    },
                },
            ]),
        };

        expect(normalizeReplicatingContainerValues(root, values)).toEqual(values);
    });

    it('should wrap raw effective values in editable rows', () => {
        const values = {
            rows: literalAuthoredValue([
                {
                    id: 'row-1',
                    values: {
                        rowField: 'derived value',
                    },
                },
            ]),
        };

        expect(normalizeReplicatingContainerValues(root, values)).toEqual({
            rows: literalAuthoredValue([
                {
                    id: 'row-1',
                    values: {
                        rowField: literalAuthoredValue('derived value'),
                    },
                },
            ]),
        });
    });
});

describe('collectTransientFileUploadItems', () => {
    const upload = {
        id: 'upload',
        type: ElementType.FileUpload,
    } as AnyElement;
    const rowUpload = {
        id: 'rowUpload',
        type: ElementType.FileUpload,
    } as AnyElement;
    const rows = {
        id: 'rows',
        type: ElementType.ReplicatingContainer,
        children: [rowUpload],
    } as AnyElement;
    const root = {
        id: 'root',
        type: ElementType.GroupLayout,
        children: [upload, rows],
    } as AnyElement;

    const transientFile = {name: 'transient.pdf', size: 1, uri: 'blob:transient'};
    const storedFile = {name: 'stored.pdf', size: 2, uri: 'process-instance-attachment:stored'};
    const firstRowFile = {name: 'first.pdf', size: 3, uri: 'blob:first'};
    const secondRowFile = {name: 'second.pdf', size: 4, uri: 'blob:second'};

    const authoredValues = {
        upload: literalAuthoredValue([transientFile, storedFile]),
        rows: literalAuthoredValue([
            {id: 'row-1', values: {rowUpload: literalAuthoredValue([firstRowFile])}},
            {id: 'row-1', values: {rowUpload: literalAuthoredValue([secondRowFile])}},
        ]),
    };

    it('should collect the transient items of all upload fields without derived data', () => {
        expect(collectTransientFileUploadItems(root, authoredValues)).toEqual([transientFile, firstRowFile, secondRowFile]);
    });

    it('should leave out the items of hidden upload fields and of rows of hidden containers', () => {
        const derivedData = createDerivedRuntimeElementData({
            elementStates: {
                upload: {visible: false},
                rows: {visible: false},
            },
        });

        expect(collectTransientFileUploadItems(root, authoredValues, derivedData)).toEqual([]);
    });

    it('should match row states by position, so rows sharing an ID stay apart', () => {
        const derivedData = createDerivedRuntimeElementData({
            elementStates: {
                upload: {visible: true},
                rows: {
                    visible: true,
                    subStates: [
                        {id: 'row-1', states: {rowUpload: {visible: false}}},
                        {id: 'row-1', states: {rowUpload: {visible: true}}},
                    ],
                },
            },
        });

        expect(collectTransientFileUploadItems(root, authoredValues, derivedData)).toEqual([transientFile, secondRowFile]);
    });

    it('should collect the items of the upload fields that a dynamic structure contains, which can differ from row to row', () => {
        const dynamic = (id: string, childId: string) => (
            {id, type: ElementType.GroupLayout, children: [{id: childId, type: ElementType.FileUpload}]} as AnyElement
        );
        const layout = {
            id: 'root',
            type: ElementType.GroupLayout,
            children: [
                dynamic('dynamic', 'placeholder'),
                {id: 'rows', type: ElementType.ReplicatingContainer, children: [dynamic('rowGroup', 'rowPlaceholder')]},
            ],
        } as AnyElement;
        const values = {
            placeholder: literalAuthoredValue([secondRowFile]),
            proof: literalAuthoredValue([transientFile]),
            rows: literalAuthoredValue([
                {id: 'row-1', values: {rowProof: literalAuthoredValue([firstRowFile])}},
                {id: 'row-2', values: {rowProof: literalAuthoredValue([secondRowFile])}},
            ]),
        };

        expect(collectTransientFileUploadItems(layout, values, createDerivedRuntimeElementData({
            elementStates: {
                dynamic: {visible: true, override: dynamic('dynamic', 'proof')},
                rows: {
                    visible: true,
                    subStates: [
                        {id: 'row-1', states: {rowGroup: {override: dynamic('rowGroup', 'rowProof')}}},
                        {id: 'row-2', states: {rowGroup: {visible: true}}},
                    ],
                },
            },
        }))).toEqual([transientFile, firstRowFile]);
    });

    it('should collect the items of rows whose state does not match the row', () => {
        const derivedData = createDerivedRuntimeElementData({
            elementStates: {
                rows: {
                    visible: true,
                    subStates: [
                        {id: 'other-row', states: {rowUpload: {visible: false}}},
                    ],
                },
            },
        });

        expect(collectTransientFileUploadItems(root, authoredValues, derivedData)).toEqual([transientFile, firstRowFile, secondRowFile]);
    });

    it('should collect only the items of retained rows and unlocked fields while the server keeps the rows fixed', () => {
        const thirdRowFile = {name: 'third.pdf', size: 5, uri: 'blob:third'};
        const createRow = (id: string, file: unknown) => ({id, values: {rowUpload: literalAuthoredValue([file])}});
        const derivedData = createDerivedRuntimeElementData({
            effectiveValues: {
                rows: ['row-1', 'row-2', 'row-3'].map((id) => ({id, values: {rowUpload: [storedFile]}})),
            },
            elementStates: {
                rows: {
                    visible: true,
                    rowsFixed: true,
                    subStates: [
                        {id: 'row-1', states: {rowUpload: {visible: true}}},
                        {id: 'row-2', states: {rowUpload: {visible: true, disabled: true}}},
                        {id: 'row-3', states: {rowUpload: {visible: true}}},
                    ],
                },
            },
        });

        // The first row was removed and another one added, so no retained row is at its position in the fixed rows.
        expect(collectTransientFileUploadItems(root, {
            rows: literalAuthoredValue([
                createRow('row-3', thirdRowFile),
                createRow('row-new', firstRowFile),
                createRow('row-2', secondRowFile),
            ]),
        }, derivedData)).toEqual([thirdRowFile]);
    });

    it('should collect the items of fields that only their definition disables, because staff input takes them', () => {
        const disabledUpload = {...upload, disabled: true} as AnyElement;
        const derivedData = createDerivedRuntimeElementData({
            elementStates: {upload: {visible: true, disabled: false}},
        });

        expect(collectTransientFileUploadItems(disabledUpload, authoredValues, derivedData)).toEqual([transientFile]);
    });
});

describe('cleanAuthoredElementValues', () => {
    it('should remove the files of upload fields that only a dynamic structure contains, also in rows', () => {
        const file = {name: 'scan.pdf', size: 1, uri: 'blob:scan'};
        const layout = {
            id: 'root',
            type: ElementType.GroupLayout,
            children: [
                {id: 'dynamic', type: ElementType.GroupLayout, children: [{id: 'placeholder', type: ElementType.FileUpload}]},
                {id: 'rows', type: ElementType.ReplicatingContainer, children: [{id: 'name', type: ElementType.Text}]},
            ],
        } as AnyElement;

        expect(cleanAuthoredElementValues(layout, {
            placeholder: literalAuthoredValue([file]),
            proof: literalAuthoredValue([file]),
            rows: literalAuthoredValue([
                {id: 'row-1', values: {name: literalAuthoredValue('Kim'), rowProof: literalAuthoredValue([file])}},
            ]),
        })).toEqual({
            rows: literalAuthoredValue([{id: 'row-1', values: {name: literalAuthoredValue('Kim')}}]),
        });
    });

    it('should keep table rows that look like file items', () => {
        const layout = {
            id: 'root',
            type: ElementType.GroupLayout,
            children: [
                {id: 'links', type: ElementType.Table},
                {id: 'rows', type: ElementType.ReplicatingContainer, children: [{id: 'rowLinks', type: ElementType.Table}]},
                {id: 'dynamic', type: ElementType.GroupLayout, children: []},
            ],
        } as AnyElement;
        const links = literalAuthoredValue([{name: 'Muster', uri: 'https://example.org', size: 3}, {name: 'Lokal', uri: 'blob:muster', size: 1}]);
        const values = {
            links,
            rows: literalAuthoredValue([{id: 'row-1', values: {rowLinks: links}}]),
            // The layout does not contain this table, because only the dynamic structure adds it.
            dynamicLinks: literalAuthoredValue([{name: 'Muster', uri: 'https://example.org', size: 3}, {name: 'Zahl', uri: 4, size: 3}]),
        };

        expect(cleanAuthoredElementValues(layout, values)).toEqual(values);
    });
});
