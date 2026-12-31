import {getConfigurationErrorMessages} from '../../utils/configuration-error-utils';
import {AppInfo} from '../../app-info';
import {AlertComponent} from '../alert/alert-component';
import {useId, useMemo, useState} from 'react';
import {AnyElement} from '../../models/elements/any-element';
import {Box, Button, Link, Typography} from '@mui/material';
import {SummaryAttachmentsTooLargeKey} from '../summary/summary.component.view';
import {ElementType} from '../../data/element-type/element-type';
import KeyboardArrowDown from '@aivot/mui-material-symbols-400-n25-outlined/KeyboardArrowDown';
import {
    AuthoredElementValues,
    DerivedRuntimeElementData,
    isReplicatingContainerElementValue,
    resolveAuthoredReplicatingContainerElementValues,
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
    derivationFailed?: boolean | null;
    diagnostic?: string;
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
        const diagnostic = elementState.errorDetails?.derivation?.message;
        for (const error of getConfigurationErrorMessages(element.type, [elementState.error], elementState.errorDetails)) {
            col.push({
                id: element.id,
                rowKeys,
                label: resolveCollectedErrorLabel(element, elementState.errorDetails),
                error,
                derivationFailed: elementState.derivationFailed,
                diagnostic: AppInfo.mode === 'staff' && elementState.derivationFailed && typeof diagnostic === 'string'
                    ? diagnostic
                    : undefined,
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
                    const currentChildElementValues = resolveAuthoredReplicatingContainerElementValues(row) ??
                        resolveReplicatingContainerElementValues(row);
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

    const calculationErrors = errors.filter(error => error.derivationFailed);
    const validationErrors = errors.filter(error => !error.derivationFailed);

    return (
        <>
            <ErrorList
                title="Fehler bei der Berechnung"
                description={AppInfo.mode === 'customer'
                    ? 'Bitte wenden Sie sich an die verantwortliche Stelle. Kontaktdaten finden Sie unter „Hilfe“, sofern diese hinterlegt sind.'
                    : 'Die Eingaben können erst vollständig geprüft werden, wenn die Berechnungen erfolgreich sind.'}
                errors={calculationErrors}
            />
            <ErrorList
                title="Dieser Abschnitt enthält fehlerhafte oder fehlende Angaben"
                description={props.description ?? 'Bitte korrigieren Sie Ihre Angaben und fahren Sie fort, damit diese erneut überprüft werden.'}
                errors={validationErrors}
            />
        </>
    );
}

function ErrorList({title, description, errors}: {title: string; description: string; errors: CollectedError[]}) {
    if (errors.length === 0) {
        return null;
    }

    return (
        <AlertComponent title={title} color="error" sx={{mt: 4}}>
            <Typography>{description}</Typography>
            <Box component="ul" sx={{mt: 1, mb: 0, pl: 2.5, listStyleType: 'disc', '& > li + li': {mt: 1}}}>
                {errors.map((error, index) => (
                    <ErrorListItem key={`${error.id}-${index}`} {...error}/>
                ))}
            </Box>
        </AlertComponent>
    );
}

function ErrorListItem({id, rowKeys, label, error, derivationFailed, diagnostic}: CollectedError) {
    const [expanded, setExpanded] = useState(false);
    const detailsId = useId();
    const anchorId = elementAnchorId(id, rowKeys);
    const isLinked = !noLinkKeys.includes(id) && (!derivationFailed || AppInfo.mode === 'staff');

    return (
        <li>
            <Box sx={{display: 'flex', flexWrap: 'wrap', alignItems: 'baseline', columnGap: 1.5}}>
                <Box component="span" sx={{flex: '1 1 24rem', overflowWrap: 'anywhere'}}>
                    {isLinked ? (
                        <Link
                            href={`#${anchorId}`}
                            color="inherit"
                            onClick={event => {
                                event.preventDefault();
                                followElementAnchor(anchorId);
                            }}
                            title="Klicken Sie hier, um zu dieser Angabe zu springen"
                            sx={{fontWeight: 600}}
                        >
                            {label}
                        </Link>
                    ) : (
                        <Typography component="span" sx={{fontWeight: 600}}>{label}</Typography>
                    )}
                    {error && `: ${error}`}
                </Box>
                {diagnostic && (
                    <Button
                        type="button"
                        size="small"
                        color="inherit"
                        aria-label={`Technische Details für ${label}`}
                        aria-expanded={expanded}
                        aria-controls={detailsId}
                        onClick={() => setExpanded(current => !current)}
                        endIcon={<KeyboardArrowDown sx={{transform: expanded ? 'rotate(180deg)' : undefined}}/>}
                    >
                        Technische Details
                    </Button>
                )}
            </Box>
            {diagnostic && (
                <Box
                    component="pre"
                    id={detailsId}
                    hidden={!expanded}
                    sx={{
                        m: 0,
                        mt: 1,
                        p: 1.5,
                        bgcolor: 'action.hover',
                        borderRadius: 1,
                        fontSize: '0.875rem',
                        whiteSpace: 'pre-wrap',
                        overflowWrap: 'anywhere',
                    }}
                >
                    {diagnostic}
                </Box>
            )}
        </li>
    );
}
