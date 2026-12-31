import type {Page} from '@playwright/test';

export const chartPath = '/organization-chart';

// React Flow wraps each department or team in a node. Its title identifies the resource even when truncated.
export const card = (page: Page, name: string) =>
    page.locator('.react-flow__node').filter({has: page.getByTitle(name, {exact: true})});
