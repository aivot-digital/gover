import {expect, type Page} from '@playwright/test';
import {isolatedQuery} from '../../fixtures/isolation';
import type {AuthoredValue, Node} from '../../fixtures/process';
import {readNode, type ProcessEditorTarget} from '../../pages/assignment-editor';

export async function seedLegacy(process: ProcessEditorTarget, node: Node, contextId: string, previous: AuthoredValue, clear = true) {
    const current = await readNode(process, node.id);
    if (!/^e2e-[a-f0-9]{12}-[a-f0-9]{8}$/.test(process.slug) || !Number.isSafeInteger(node.id) || !Number.isSafeInteger(process.processId)) {
        throw new Error('Legacy setup requires a marked test-only process.');
    }
    const encode = (value: unknown) =>
        `convert_from(decode('${Buffer.from(JSON.stringify(value)).toString('base64')}','base64'),'UTF8')::jsonb`;
    const owned = `node.id = ${node.id} AND node.process_id = ${process.processId}
        AND process.id = node.process_id AND process.slug = '${process.slug}' AND node.process_version = 1`;
    const stored = JSON.parse(
        isolatedQuery(`SELECT jsonb_build_object('configuration',node.configuration,'dataKey',node.data_key,'name',node.name,'key',node.process_node_definition_key)
        FROM process_nodes AS node JOIN processes AS process ON process.id=node.process_id WHERE ${owned};`),
    ) as {configuration: Node['configuration']; dataKey: string; name: string; key: string};
    expect(stored, 'Database node matches the new test resource from the live API').toMatchObject({
        dataKey: current.dataKey,
        name: current.name,
        key: current.processNodeDefinitionKey,
    });
    const configuration = {...stored.configuration};
    if (clear)
        for (const key of [contextId + '_selection', contextId + '_general_preference', contextId + '_repeat_preference'])
            delete configuration[key];
    configuration[contextId] = previous;
    const sql = `UPDATE process_nodes AS node SET configuration = ${encode(configuration)}
        FROM processes AS process WHERE ${owned} AND node.configuration = ${encode(stored.configuration)}
        RETURNING node.id;`;
    const changed = isolatedQuery(sql);
    expect(changed, 'Only the freshly-created owned process node may be updated').toBe(String(node.id));
    const legacy = await readNode(process, node.id);
    expect(legacy.configuration[contextId]).toEqual(previous);
    return legacy;
}

export async function insertLegacyDraft(page: Page, userId: string, base: Node, mine: Node) {
    await page.evaluate(
        async ({userId, base, mine}) => {
            await new Promise<void>((resolve, reject) => {
                const request = indexedDB.open('prosuna_editor_drafts', 3);
                request.onerror = () => reject(request.error);
                request.onsuccess = () => {
                    const db = request.result;
                    const transaction = db.transaction('drafts', 'readwrite');
                    transaction.objectStore('drafts').put({
                        userId,
                        key: `process-node/${base.id}/configuration`,
                        tabId: crypto.randomUUID(),
                        base,
                        mine,
                        baseLockVersion: base.lockVersion ?? null,
                        savedAt: Date.now(),
                        shareable: true,
                    });
                    transaction.oncomplete = () => {
                        db.close();
                        resolve();
                    };
                    transaction.onabort = () => {
                        db.close();
                        reject(transaction.error);
                    };
                };
            });
        },
        {userId, base, mine},
    );
}
