import {expect, type Page} from '@playwright/test';
import {Permission} from '../../src/data/permissions/permission';
import {press} from '../reporting/scenario';
import {openStaff} from './administration';
import {end, freeTask, literal, manualStart, selection, type AssignmentFixture} from './assignment';
import {cleanupOwned} from './process';

export interface Department {
    id: number;
    name: string;
    depth: number;
    parentDepartmentId: number | null;
    postalAddress: string | null;
    imprint: string | null;
    commonPrivacy: string | null;
    commonAccessibility: string | null;
    technicalSupportEmail: string | null;
    technicalSupportPhone: string | null;
    technicalSupportInfo: string | null;
    specialSupportEmail: string | null;
    specialSupportPhone: string | null;
    specialSupportInfo: string | null;
    defaultMailSignature: string | null;
    themeId: number | null;
}

export const inheritable = [
    'postalAddress', 'imprint', 'commonPrivacy', 'commonAccessibility', 'technicalSupportEmail', 'technicalSupportPhone',
    'technicalSupportInfo', 'specialSupportEmail', 'specialSupportPhone', 'specialSupportInfo', 'defaultMailSignature', 'themeId',
] as const;

export const refusal = 'Die Organisationseinheit verwaltet noch einen oder mehrere Prozesse und kann deshalb nicht gelöscht werden.';
export const constraintMessage = 'Diese Organisationseinheit kann (noch) nicht gelöscht werden, da sie noch Prozesse verwaltet.';
export const standardSolution = 'Bitte übertragen Sie die Prozesse an eine andere Organisationseinheit und versuchen Sie es erneut:';

/** Settings of a top-level department in which every inheritable value is set and recognizable. */
export function fullSettings(tag: string) {
    return {
        postalAddress: `${tag}-Straße 1, 12345 ${tag}stadt`,
        imprint: `Impressum ${tag}`,
        commonPrivacy: `Datenschutz ${tag}`,
        commonAccessibility: `Barrierefreiheit ${tag}`,
        technicalSupportEmail: `technik-${tag.toLowerCase()}@example.test`,
        technicalSupportPhone: '+49301234501',
        technicalSupportInfo: `Technische Hilfe ${tag}`,
        specialSupportEmail: `fach-${tag.toLowerCase()}@example.test`,
        specialSupportPhone: '+49301234502',
        specialSupportInfo: `Fachliche Hilfe ${tag}`,
        defaultMailSignature: `Signatur ${tag}`,
    };
}

export async function createDepartment(fixture: AssignmentFixture, label: string, values: Partial<Department> = {}) {
    const name = `${fixture.prefix} ${label}`;
    const department = await fixture.api.post<Department>('/api/departments/', {...values, name});
    fixture.deferCleanup(() => cleanupOwned<Department>(fixture.api, '/api/departments/', department.id,
        current => current.name === name));
    expect(department.name).toBe(name);
    return department;
}

export const department = (fixture: AssignmentFixture, id: number) => fixture.api.get<Department>(`/api/departments/${id}/`);
export const effective = (fixture: AssignmentFixture, id: number) => fixture.api.get<Department>(`/api/departments-shadowed/${id}/`);

export function settingsOf(value: Department) {
    return Object.fromEntries(inheritable.map(key => [key, value[key]]));
}

export async function createProcess(fixture: AssignmentFixture, departmentId: number) {
    return fixture.create([
        manualStart(), freeTask(2, 'work', literal([selection('user', fixture.user.id)])), end(3),
    ], {departmentId});
}

interface DepartmentEvent {
    entityRef: string;
    entityType: string;
    triggerType: string;
    message: string;
}

export async function auditEntries(fixture: AssignmentFixture, entityRef: number, type: 'Delete' | 'Update') {
    await fixture.api.ensurePermissions(Permission.AUDIT_LOG_READ);
    const entries = await fixture.api.all<DepartmentEvent>(`/api/audit-logs/?entityRef=${entityRef}&triggerType=${type}`);
    // The audit list accepts partial references. Match the exact department before counting its events.
    return entries.filter(entry => entry.entityType === 'DepartmentEntity' &&
        entry.entityRef === String(entityRef) && entry.triggerType === type);
}

export const deletionCheck = (login: Pick<AssignmentFixture, 'api'>, departmentId: number) =>
    login.api.get<{managedProcessCount: number}>(`/api/departments/${departmentId}/deletion-check/`);

export async function openDeleteDialog(page: Page, departmentId: number) {
    await openStaff(page, `/departments/${departmentId}`);
    await expect(page.getByRole('button', {name: 'Löschen', exact: true})).toBeEnabled({timeout: 30_000});
    await press(page, 'Löschen');
}
