import {describe, expect, it} from 'vitest';
import {InputVariableSource} from '../../models/input-mode';
import {parseHtmlTemplateSlots} from './html-template-input-utils';
import {collectHtmlTemplateTestPlans} from './html-template-preview-test-data';

describe('collectHtmlTemplateTestPlans', () => {
    it('finds references across sections and uses edited and cleared contents', () => {
        const template = parseHtmlTemplateSlots(`
            <header>{{ $$.caseNumber }}</header><!-- KOPFZEILE -->
            <p data-slot="name" data-slot-type="text">{{ $.ignored }}</p>
            <p data-slot="date" data-slot-type="text">{{ $.ignoredDate }}</p>
            <div title='{{ $.note ?? "$.fake" }}'></div>
            <p>{{ $.amount < 2 && $.amount > 0 }}</p>
            <!-- FUSSZEILE --><footer>{! _.check?.name !}</footer>
        `);
        const plans = collectHtmlTemplateTestPlans(template, {
            slots: {name: '{{ $.person?.name }}'},
            clearedSlots: ['date'],
        }, [{source: InputVariableSource.ProcessData, path: 'person.name', label: 'Name'}]);

        expect(plans.processData?.fields.map(({reference, label}) => [reference, label])).toEqual([
            ['$.person.name', 'Name'],
            ['$.note', '$.note'],
            ['$.amount', '$.amount'],
        ]);
        expect(plans.instanceData?.fields.map(({reference}) => reference)).toEqual(['$$.caseNumber']);
        expect(plans.nodeData?.fields.map(({reference}) => reference)).toEqual(['_.check.name']);
    });

    it('uses JSON for dynamic and overlapping paths without hiding other sources', () => {
        const template = parseHtmlTemplateSlots(`
            <p>{{ $.recipients[0].name }}</p>
            <p>{{ $$.task }} {{ $$.task.id }}</p>
            <p>{{ _.check.result }}</p>
        `);
        const plans = collectHtmlTemplateTestPlans(template, {slots: null}, []);
        expect(plans.processData?.reason).toMatch(/JSON/);
        expect(plans.instanceData?.reason).toMatch(/JSON/);
        expect(plans.nodeData?.reason).toBeUndefined();
    });
});
