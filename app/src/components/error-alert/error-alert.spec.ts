import {describe, expect, it} from 'vitest';
import {ElementType} from '../../data/element-type/element-type';
import {createDerivedRuntimeElementData, literalAuthoredValue} from '../../models/element-data';
import {type IntroductionStepElement} from '../../models/elements/steps/introduction-step-element';
import {collectErrors} from './error-alert';

function createIntroductionStepElement(id: string): IntroductionStepElement {
    return {
        type: ElementType.IntroductionStep,
        id,
        name: null,
        testProtocolSet: null,
        visibility: null,
        override: null,
        metadata: null,
        initiativeName: null,
        initiativeLogoLink: null,
        initiativeLink: null,
        teaserText: null,
        organization: null,
        eligiblePersons: null,
        supportingDocuments: null,
        documentsToAttach: null,
        expiring: null,
        expectedCosts: null,
        privacyText: null,
        children: [],
    };
}

describe('collectErrors', () => {
    it('should prefer the backend-provided public label for introduction step validation errors', () => {
        const element = createIntroductionStepElement('intro');
        const derivedData = createDerivedRuntimeElementData({
            elementStates: {
                intro: {
                    error: 'Bitte bestätigen Sie, dass Sie die Hinweise zum Datenschutz zur Kenntnis genommen haben.',
                    errorDetails: {
                        label: 'Kenntnisnahme der Datenschutzhinweise',
                    },
                },
            },
        });

        expect(collectErrors(element, {}, derivedData)).toEqual([
            {
                id: 'intro',
                label: 'Kenntnisnahme der Datenschutzhinweise',
                error: 'Bitte bestätigen Sie, dass Sie die Hinweise zum Datenschutz zur Kenntnis genommen haben.',
            },
        ]);
    });

    it('should collect errors from replicating container row values', () => {
        const element = {
            id: 'rows',
            type: ElementType.ReplicatingContainer,
            label: 'Rows',
            children: [
                {
                    id: 'street',
                    type: ElementType.Text,
                    label: 'Street',
                },
            ],
        } as any;
        const derivedData = createDerivedRuntimeElementData({
            elementStates: {
                rows: {
                    subStates: [
                        {
                            id: 'row-1',
                            states: {
                                street: {
                                    error: 'Street is required',
                                },
                            },
                        },
                    ],
                },
            },
        });

        expect(collectErrors(element, {
            rows: literalAuthoredValue([
                {
                    id: 'row-1',
                    values: {
                        street: literalAuthoredValue(''),
                    },
                },
            ]),
        }, derivedData)).toEqual([
            {
                id: 'street',
                label: 'Street',
                error: 'Street is required',
            },
        ]);
    });

    it('should collect the errors of fixed rows that the server restored after they were removed', () => {
        const element = {
            id: 'rows',
            type: ElementType.ReplicatingContainer,
            label: 'Rows',
            children: [{id: 'street', type: ElementType.Text, label: 'Street'}],
        } as any;
        const derivedData = createDerivedRuntimeElementData({
            effectiveValues: {
                rows: [{id: 'row-1', values: {street: 'Hauptstraße'}}, {id: 'row-2', values: {street: null}}],
            },
            elementStates: {
                rows: {
                    rowsFixed: true,
                    subStates: [
                        {id: 'row-1', states: {street: {}}},
                        {id: 'row-2', states: {street: {error: 'Street is required'}}},
                    ],
                },
            },
        });

        expect(collectErrors(element, {
            rows: literalAuthoredValue([{id: 'row-1', values: {street: literalAuthoredValue('Hauptstraße')}}]),
        }, derivedData)).toEqual([{id: 'street', label: 'Street', error: 'Street is required'}]);
    });
});
