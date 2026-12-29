import {afterEach, describe, expect, it, vi} from 'vitest';
import {cleanup, render, screen} from '@testing-library/react';
import {ProcessAssignee} from './process-assignee';
import {type IdentityData} from '../../identity/models/identity-data';

vi.mock('../../../hooks/use-app-selector', () => ({useAppSelector: () => null}));
vi.mock('../../permissions/hooks/use-permissions', () => ({useHasSystemPermission: () => false}));

function createIdentity(identity: Partial<IdentityData>): IdentityData {
    return {
        identityId: 'applicant',
        type: 'IdentityProvider',
        providerKey: null,
        metadataIdentifier: null,
        uniqueIdFromIdentityProvider: null,
        emailAddress: null,
        attributes: {},
        communicationProviderBindingId: null,
        communicationProviderData: {},
        ...identity,
    };
}

describe('ProcessAssignee', () => {
    afterEach(cleanup);

    it.each<[string, Partial<IdentityData>]>([
        ['Erika Muster', {
            attributes: {given_name: 'Erika', family_name: 'Muster'},
            emailAddress: 'erika@example.org',
            title: 'Antragstellende',
        }],
        ['erika@example.org', {emailAddress: 'erika@example.org', title: 'Antragstellende'}],
        ['Antragstellende', {title: 'Antragstellende'}],
        ['Zugewiesen · Name nicht hinterlegt', {}],
    ])('shows %s for a task handed over to a participant', (label, identity) => {
        render(<ProcessAssignee userId={null} identityId="applicant" identities={{applicant: createIdentity(identity)}} />);

        expect(screen.getByText(label)).toBeInTheDocument();
        expect(screen.queryByText('Nicht zugewiesen')).not.toBeInTheDocument();
    });

    it('prefers the staff assignment over the identity', () => {
        render(
            <ProcessAssignee
                userId="philipp"
                identityId="applicant"
                identities={{applicant: createIdentity({title: 'Antragstellende'})}}
            />,
        );

        expect(screen.getByText('Zugewiesen · Name nicht verfügbar')).toBeInTheDocument();
        expect(screen.queryByText('Antragstellende')).not.toBeInTheDocument();
    });

    it('shows a task without any assignment as unassigned', () => {
        render(<ProcessAssignee userId={null} identityId={null} />);

        expect(screen.getByText('Nicht zugewiesen')).toBeInTheDocument();
    });

    it('names the current deputies below the assignee', () => {
        render(<ProcessAssignee userId="philipp" deputies={[{id: 'daniel', name: 'Daniel Müller'}]} />);

        expect(screen.getByText('Zugewiesen · Name nicht verfügbar')).toBeInTheDocument();
        expect(screen.getByText('Vertreten durch Daniel Müller')).toBeInTheDocument();
    });

    it('shows no deputy line without an active deputy', () => {
        render(<ProcessAssignee userId="philipp" deputies={[]} />);

        expect(screen.getByText('Zugewiesen · Name nicht verfügbar')).toBeInTheDocument();
        expect(screen.queryByText(/Vertreten durch/)).not.toBeInTheDocument();
    });
});
