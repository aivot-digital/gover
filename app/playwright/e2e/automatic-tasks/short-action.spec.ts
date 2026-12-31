import {completeShortProcess} from '../../fixtures/short-action';
import {test} from '../../fixtures/intervention';

test(`a short automatic action finishes without an extra waiting state`, {tag: ['@requires-auth', '@writes']}, async ({interventionFixture}) => {
    await completeShortProcess(interventionFixture);
});
