import React from 'react';
import {fireEvent, render, screen, within} from '@testing-library/react';
import {
    buildProcessInstanceAttachmentSetItems,
    buildTaskProcessInstanceAttachmentSetItems,
    ProcessInstanceAttachmentSetList,
    type ProcessInstanceAttachmentSetListItem,
} from './process-instance-attachment-set-list';
import type {ProcessInstanceAttachmentEntity} from '../entities/process-instance-attachment-entity';
import type {ProcessInstanceAttachmentSetEntity} from '../entities/process-instance-attachment-set-entity';
import {ProcessInstanceApiService} from '../services/process-instance-api-service';
import {ProcessInstanceTaskApiService} from '../services/process-instance-task-api-service';
import {describe, expect, it, vi} from 'vitest';

describe('ProcessInstanceAttachmentSetList', () => {
    it('credits the intervention actor and keeps the node labels for trigger and task uploads', () => {
        const items = buildProcessInstanceAttachmentSetItems([
            {...createAttachmentSet(), intervention: {actor: 'Kim Müller'}},
            {...createAttachmentSet(), id: 2, intervention: {actor: null}},
            {...createAttachmentSet(), id: 3},
            {...createAttachmentSet(), id: 4, processInstanceTaskId: 5},
        ], [], {includeEmpty: true, getNodeLabel: (taskId) => taskId == null ? 'Eingang' : 'Prüfung'});

        render(<ProcessInstanceAttachmentSetList items={items} />);

        expect(screen.getByText('Erstellt durch: Kim Müller')).toBeInTheDocument();
        expect(screen.getByText('Erstellt durch: Manuelle Intervention')).toBeInTheDocument();
        expect(screen.getByText('Erstellt durch: Eingang')).toBeInTheDocument();
        expect(screen.getByText('Erstellt durch: Prüfung')).toBeInTheDocument();
    });

    it('does not attribute intervention evidence to the initial task', () => {
        const instance = {...new ProcessInstanceApiService().initialize(), initialNodeId: 11};
        const task = {...new ProcessInstanceTaskApiService().initialize(), id: 5, processNodeId: 11};
        const trigger = createAttachmentSet();
        const intervention = {...createAttachmentSet(), id: 2, intervention: {actor: null}};
        const items = buildTaskProcessInstanceAttachmentSetItems(instance, task, [trigger, intervention], [
            createAttachment('1', 'eingang.pdf'),
            {...createAttachment('2', 'nachweis.pdf'), attachmentSetId: 2},
        ]);

        expect(items.map((item) => item.attachmentSet)).toEqual([trigger]);
    });

    it('should render attachments without groups flat', () => {
        render(
            <ProcessInstanceAttachmentSetList
                items={[
                    createItem([
                        createAttachment('1', 'birth-certificate.pdf'),
                        createAttachment('2', 'xray.pdf'),
                    ]),
                ]}
            />,
        );

        expect(screen.getByText('birth-certificate.pdf')).toBeInTheDocument();
        expect(screen.getByText('xray.pdf')).toBeInTheDocument();
        expect(screen.queryByRole('group', {name: 'Anlagengruppe'})).not.toBeInTheDocument();
    });

    it('should render attachments with the same group in one outlined group', () => {
        render(
            <ProcessInstanceAttachmentSetList
                items={[
                    createItem([
                        createAttachment('1', 'xray-1.pdf', 'person-1/dog-1'),
                        createAttachment('2', 'xray-2.pdf', 'person-1/dog-1'),
                    ]),
                ]}
            />,
        );

        const group = screen.getByRole('group', {name: 'Anlagengruppe'});

        expect(within(group).getByText('xray-1.pdf')).toBeInTheDocument();
        expect(within(group).getByText('xray-2.pdf')).toBeInTheDocument();
    });

    it('should render attachments with different groups in separate outlined groups', () => {
        render(
            <ProcessInstanceAttachmentSetList
                items={[
                    createItem([
                        createAttachment('1', 'dog-1.pdf', 'person-1/dog-1'),
                        createAttachment('2', 'dog-2.pdf', 'person-1/dog-2'),
                    ]),
                ]}
            />,
        );

        const groups = screen.getAllByRole('group', {name: 'Anlagengruppe'});

        expect(groups).toHaveLength(2);
        expect(within(groups[0]).getByText('dog-1.pdf')).toBeInTheDocument();
        expect(within(groups[1]).getByText('dog-2.pdf')).toBeInTheDocument();
    });

    it('should keep ungrouped attachments outside outlined groups', () => {
        render(
            <ProcessInstanceAttachmentSetList
                items={[
                    createItem([
                        createAttachment('1', 'root.pdf'),
                        createAttachment('2', 'dog.pdf', 'person-1/dog-1'),
                    ]),
                ]}
            />,
        );

        const group = screen.getByRole('group', {name: 'Anlagengruppe'});

        expect(within(group).getByText('dog.pdf')).toBeInTheDocument();
        expect(screen.getByText('root.pdf').closest('[role="group"]')).toBeNull();
    });

    it('should offer replaced attachments separately from the current ones', () => {
        const onDownload = vi.fn();
        const replaced = createAttachment('1', 'replaced.pdf');
        render(
            <ProcessInstanceAttachmentSetList
                items={[{...createItem([createAttachment('2', 'current.pdf')]), replacedAttachments: [replaced]}]}
                onDownload={onDownload}
            />,
        );

        const group = screen.getByRole('group', {name: 'Frühere Stände'});
        expect(within(group).queryByText('current.pdf')).not.toBeInTheDocument();
        fireEvent.click(within(group).getByRole('button', {name: 'replaced.pdf herunterladen'}));
        expect(onDownload).toHaveBeenCalledWith(replaced);
    });
});

function createItem(attachments: ProcessInstanceAttachmentEntity[]): ProcessInstanceAttachmentSetListItem {
    return {
        attachmentSet: createAttachmentSet(),
        attachments,
    };
}

function createAttachment(
    key: string,
    fileName: string,
    group?: string,
): ProcessInstanceAttachmentEntity {
    return {
        key,
        fileName,
        originalFileName: 'OriginalFileName',
        group,
        attachmentSetId: 1,
        processInstanceId: 42,
        processInstanceTaskId: null,
        storageProviderId: 7,
        storagePathFromRoot: '/proc-1/test/attachments/' + key,
        uploadedByUserId: 'user-1',
    };
}

function createAttachmentSet(): ProcessInstanceAttachmentSetEntity {
    return {
        id: 1,
        dataKey: 'documents',
        name: 'Documents',
        processInstanceId: 42,
        processInstanceTaskId: null,
    };
}
