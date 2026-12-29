import {getConfigurationErrorMessages} from '../../utils/configuration-error-utils';
import {AlertComponent} from '../alert/alert-component';
import {useMemo} from 'react';
import {AnyElement} from '../../models/elements/any-element';
import {Link, Typography} from '@mui/material';
import {SummaryAttachmentsTooLargeKey} from '../summary/summary.component.view';
import {ElementType} from '../../data/element-type/element-type';
import EditOutlinedIcon from '@aivot/mui-material-symbols-400-n25-outlined/Edit';
import {
    AuthoredElementValues,
    DerivedRuntimeElementData,
    isReplicatingContainerElementValue,
    resolveReplicatingContainerElementValues,
} from '../../models/element-data';
import {isAnyElementWithChildren} from '../../models/elements/any-element-with-children';
import {elementAnchorId, followElementAnchor} from '../../utils/element-anchor';
import {stringOrDefault} from '../../utils/string-utils';
import {generateComponentTitle} from '../../utils/generate-component-title';
import {IdentityCustomerInputKey} from '../../modules/identity/constants/identity-customer-input-key';
import {resolveElementState, resolveOverride, resolveReplicatingContainerItemDerivedData, resolveValue} from '../../utils/element-data-utils';

const noLinkKeys = [SummaryAttachmentsTooLargeKey];

const additionErrorKeys: Record<string, string> = {
    [IdentityCustomerInputKey]: 'Angaben zur Identität',
    [SummaryAttachmentsTooLargeKey]: 'Hinzugefügte Anlagen',
};

interface ErrorAlertProps {
    element: AnyElement;
    authoredElementValues: AuthoredElementValues;
    derivedData: DerivedRuntimeElementData;
    description?: string;
}

interface CollectedError {
    id: string;
    rowKeys?: (string | number)[];
    label: string;
    error: string;
}

function resolveCollectedErrorLabel(element: AnyElement, errorDetails: Record<string, any> | null | undefined): string {
    const customLabel = errorDetails?.label;

    if (typeof customLabel === 'string' && customLabel.length > 0) {
        return customLabel;
    }

    return generateComponentTitle(element, true);
}

export function collectErrors(
    element: AnyElement,
    authoredElementValues: AuthoredElementValues,
    derivedData: DerivedRuntimeElementData,
): CollectedError[] {
    const errs = _collectErrors(element, authoredElementValues, derivedData);

    for (const key of Object.keys(additionErrorKeys)) {
        const err = derivedData.elementStates[key]?.error;
        if (err != null && err.length > 0) {
            errs.push({
                id: key,
                label: additionErrorKeys[key],
                error: err,
            });
        }
    }

    return errs;
}

export function _collectErrors(
    definedElement: AnyElement,
    authoredElementValues: AuthoredElementValues,
    derivedData: DerivedRuntimeElementData,
    rowKeys?: (string | number)[],
): CollectedError[] {
    // A dynamic structure can contain other children than the definition, also in each row.
    const element = resolveOverride(definedElement, derivedData);
    const elementState = resolveElementState(element, derivedData);

    if (elementState == null) {
        return [];
    }

    const col: CollectedError[] = [];

    if (elementState.error != null) {
        for (const error of getConfigurationErrorMessages(element.type, [elementState.error], elementState.errorDetails)) {
            col.push({
                id: element.id,
                rowKeys,
                label: resolveCollectedErrorLabel(element, elementState.errorDetails),
                error,
            });
        }
    }

    if (isAnyElementWithChildren(element) && element.children != null) {
        if (element.type === ElementType.ReplicatingContainer) {
            // The form shows these rows, which differ from the authored ones while the server keeps the rows fixed.
            const childElementValues = resolveValue(element, authoredElementValues, derivedData);

            if (Array.isArray(childElementValues)) {
                for (let index = 0; index < childElementValues.length; index++) {
                    const row = childElementValues[index];
                    const currentChildElementValues = resolveReplicatingContainerElementValues(row);
                    if (currentChildElementValues == null) {
                        continue;
                    }

                    const childDerivedData = resolveReplicatingContainerItemDerivedData(element, derivedData, index);
                    const rowKey = isReplicatingContainerElementValue(row) ? row.id ?? index : index;
                    const keys = [...(rowKeys ?? []), rowKey];
                    const rowLabel = stringOrDefault(element.headlineTemplate, 'Datensatz #').replace('#', String(index + 1));
                    for (const child of element.children) {
                        for (const error of _collectErrors(child, currentChildElementValues, childDerivedData, keys)) {
                            col.push({...error, label: `${rowLabel} › ${error.label}`});
                        }
                    }
                }
            }
        } else if (isAnyElementWithChildren(element)) {
            for (const child of element.children) {
                const childErrors = _collectErrors(child, authoredElementValues, derivedData, rowKeys);
                if (childErrors.length > 0) {
                    col.push(...childErrors);
                }
            }
        }
    }

    return col;
}

export function ErrorAlert(props: ErrorAlertProps) {
    const {
        element,
        authoredElementValues,
        derivedData,
    } = props;

    const errors: CollectedError[] = useMemo(() => {
        return collectErrors(element, authoredElementValues, derivedData);
    }, [element, authoredElementValues, derivedData]);

    if (errors.length === 0) {
        return null;
    }

    return (
        <AlertComponent
            title="Dieser Abschnitt enthält fehlerhafte oder fehlende Angaben"
            color="error"
            sx={{
                mt: 4
            }}
        >
            <Typography>
                {props.description ?? 'Bitte korrigieren Sie Ihre Angaben und fahren Sie fort, damit diese erneut überprüft werden.'}
            </Typography>

            <ul
                style={{
                    paddingInlineStart: '20px',
                }}
            >
                {
                    errors
                        .map(({id, rowKeys, label, error}, index) => {
                            const isLinked = !noLinkKeys.includes(id);

                            return (
                                <li key={id + label + index}>
                                    {
                                        isLinked ? (
                                            <Link
                                                component="button"
                                                type="button"
                                                variant="inherit"
                                                color="inherit"
                                                onClick={() => followElementAnchor(elementAnchorId(id, rowKeys))}
                                                title="Klicken Sie hier, um zu dieser Angabe zu springen"
                                                sx={{cursor: 'pointer', fontWeight: '600', textAlign: 'left'}}
                                            >
                                                {label}
                                                <EditOutlinedIcon
                                                    fontSize="small"
                                                    sx={{transform: 'translateY(4px)'}}
                                                />
                                            </Link>
                                        ) : (
                                            <Typography
                                                component="span"
                                                sx={{fontWeight: '600'}}
                                            >
                                                {label}
                                            </Typography>
                                        )
                                    }
                                    : {error}
                                </li>
                            );
                        })
                }
            </ul>
        </AlertComponent>
    );
}
