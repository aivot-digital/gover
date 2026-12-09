import {render, screen, waitFor, within} from '@testing-library/react';
import {afterEach, describe, expect, it, vi} from 'vitest';
import {type ProcessEntity} from '../entities/process-entity';
import {type ProcessNodeProblems} from '../entities/process-node-problems';
import {type ProcessVersionEntity} from '../entities/process-version-entity';
import {ProcessDefinitionVersionApiService} from '../services/process-definition-version-api-service';
import {ProcessNodeApiService} from '../services/process-node-api-service';
import {ProcessPublishDialog} from './process-publish-dialog';

vi.mock('../../permissions/hooks/use-permissions', () => ({
    useHasProcessPermission: () => true,
}));
vi.mock('../../../hooks/use-app-dispatch', () => ({
    useAppDispatch: () => vi.fn(),
}));
const process = {id: 3, publishedVersion: null} as ProcessEntity;
const version = {processVersion: 2} as ProcessVersionEntity;

describe('ProcessPublishDialog', () => {
    afterEach(() => {
        vi.restoreAllMocks();
    });

    it('reports node problems once per opening and blocks publishing with an open output port', async () => {
        const missingConnection = 'Es gibt keine Verbindung von diesem Prozesselement über den Ausgangsport „Weiter“. Verbinden Sie diesen Ausgangsport mit einem Prozesselement.';
        const nodeProblems: ProcessNodeProblems[] = [{
            node: {...ProcessNodeApiService.initialize(), id: 42, name: 'Unterlagen prüfen'},
            problems: [missingConnection],
            elementProblems: [],
            commonErrors: {},
            derivedRuntimeElementData: {effectiveValues: {}, elementStates: {}},
        }];
        const validate = vi.spyOn(ProcessDefinitionVersionApiService.prototype, 'validate')
            .mockResolvedValue({versionProblems: [], nodeProblems});
        const onNodeProblems = vi.fn();

        const {rerender} = render(
            <ProcessPublishDialog
                open={true}
                process={process}
                version={version}
                availableNodeProviders={[]}
                onPublish={vi.fn()}
                onNodeProblems={onNodeProblems}
                onClose={vi.fn()}
            />,
        );

        await waitFor(() => expect(onNodeProblems).toHaveBeenCalledWith(nodeProblems));
        expect(within(screen.getByRole('alert')).getByText(missingConnection)).toBeVisible();
        expect(screen.getByRole('button', {name: 'Prozessversion veröffentlichen'})).toBeDisabled();

        // A parent re-render passes a new callback, which must not start another validation.
        rerender(
            <ProcessPublishDialog
                open={true}
                process={process}
                version={version}
                availableNodeProviders={[]}
                onPublish={vi.fn()}
                onNodeProblems={vi.fn()}
                onClose={vi.fn()}
            />,
        );

        expect(validate).toHaveBeenCalledTimes(1);
    });
});
