import {Box, Button, Dialog, DialogActions, DialogContent, DialogContentText, Grid, Link, Stack, Typography} from '@mui/material';
import React, {useEffect, useLayoutEffect, useRef, useState} from 'react';
import {DialogTitleWithClose} from '../../components/dialog-title-with-close/dialog-title-with-close';
import {type HelpDialogProps} from './help-dialog-props';
import ExpandMoreOutlinedIcon from '@aivot/mui-material-symbols-400-n25-outlined/KeyboardArrowDown';
import {Accordion, AccordionDetails, AccordionGroup, AccordionSummary} from '../../components/accordion/accordion';
import {PublicDepartmentResponseDTO} from '../../modules/departments/entities/v-department-shadowed-entity';
import {DepartmentApiService} from '../../modules/departments/services/department-api-service';
import {MarkdownContent} from '../../components/markdown-content/markdown-content';
import {formatPhoneNumberForDisplay, normalizePhoneNumberForTelLink} from '../../utils/phone-number-utils';
import {isStringNotNullOrEmpty} from '../../utils/string-utils';
import {alpha} from '@mui/material/styles';

export const HelpDialogId = 'help';

const CollapsedSupportInfoMaxHeight = 144;

function ExpandableSupportInfo(props: {
    markdown: string;
}) {
    const {
        markdown,
    } = props;
    const contentRef = useRef<HTMLDivElement | null>(null);
    const [expanded, setExpanded] = useState(false);
    const [canToggle, setCanToggle] = useState(false);

    useEffect(() => {
        setExpanded(false);
    }, [markdown]);

    useLayoutEffect(() => {
        const contentElement = contentRef.current;
        if (contentElement == null) {
            return undefined;
        }

        const updateCanToggle = () => {
            setCanToggle(contentElement.scrollHeight > CollapsedSupportInfoMaxHeight + 1);
        };

        updateCanToggle();

        const resizeObserver = new ResizeObserver(updateCanToggle);
        resizeObserver.observe(contentElement);

        return () => resizeObserver.disconnect();
    }, [markdown]);

    return (
        <Box>
            <Box
                ref={contentRef}
                sx={{
                    position: 'relative',
                    maxHeight: canToggle && !expanded ? CollapsedSupportInfoMaxHeight : 'none',
                    overflow: 'hidden',
                }}
            >
                <MarkdownContent markdown={markdown}/>
                {
                    canToggle &&
                    !expanded &&
                    <Box
                        aria-hidden="true"
                        sx={(theme) => ({
                            position: 'absolute',
                            right: 0,
                            bottom: 0,
                            left: 0,
                            height: 40,
                            background: `linear-gradient(to bottom, ${alpha(theme.palette.background.paper, 0)}, ${theme.palette.background.paper})`,
                        })}
                    />
                }
            </Box>
            {
                canToggle &&
                <Button
                    size="small"
                    sx={{
                        mt: 1,
                        ml: -1,
                    }}
                    aria-expanded={expanded}
                    onClick={() => setExpanded((prev) => !prev)}
                >
                    {expanded ? 'Weniger anzeigen' : 'Mehr anzeigen'}
                </Button>
            }
        </Box>
    );
}

function SupportContactBlock(props: {
    title: string;
    description: string;
    email?: string | null;
    phone?: string | null;
    info?: string | null;
    mailSubject: string;
}) {
    const {
        title,
        description,
        email,
        phone,
        info,
        mailSubject,
    } = props;
    const normalizedPhoneNumber = normalizePhoneNumberForTelLink(phone);
    const phoneNumberLabel = formatPhoneNumberForDisplay(phone);

    return (
        <Box
            sx={{
                border: '1px solid',
                borderColor: 'divider',
                borderRadius: 1,
                p: 2,
                height: '100%',
            }}
        >
            <Typography
                variant="h6"
                sx={{mb: 0.5}}
            >
                {title}
            </Typography>
            <Typography
                sx={{
                    color: "text.secondary",
                    mb: 1.5
                }}>
                {description}
            </Typography>
            <Stack spacing={1}>
                {
                    email != null &&
                    <Typography>
                        <b>E-Mail:</b>{' '}
                        <Link href={`mailto:${email}?subject=${encodeURIComponent(mailSubject)}`}>
                            {email}
                        </Link>
                    </Typography>
                }
                {
                    phone != null &&
                    phone.trim().length > 0 &&
                    <Typography>
                        <b>Telefon:</b>{' '}
                        {
                            normalizedPhoneNumber != null ?
                                <Link href={`tel:${normalizedPhoneNumber}`}>
                                    {phoneNumberLabel}
                                </Link> :
                                phoneNumberLabel
                        }
                    </Typography>
                }
                {
                    info != null &&
                    info.trim().length > 0 &&
                    <Box
                        sx={{
                            '& > *:first-child': {
                                mt: 0,
                            },
                            '& > *:last-child': {
                                mb: 0,
                            },
                        }}
                    >
                        <ExpandableSupportInfo markdown={info}/>
                    </Box>
                }
            </Stack>
        </Box>
    );
}

export function HelpDialog(props: HelpDialogProps) {
    const application = props.form;
    const isStartForm = application != null;
    const [technicalDepartment, setTechnicalDepartment] = useState<PublicDepartmentResponseDTO>();
    const [specialDepartment, setSpecialDepartment] = useState<PublicDepartmentResponseDTO>();
    const technicalSupportDepartmentId = props.technicalSupportDepartmentId ??
        props.version?.technicalSupportDepartmentId ??
        null;
    const legalSupportDepartmentId = props.legalSupportDepartmentId ??
        props.version?.legalSupportDepartmentId ??
        null;

    useEffect(() => {
        if (technicalSupportDepartmentId == null) {
            setTechnicalDepartment(undefined);
            return;
        }

        let isCancelled = false;

        // Clear stale department data immediately when the configured source is removed or changed.
        setTechnicalDepartment(undefined);
        new DepartmentApiService()
            .retrievePublic(technicalSupportDepartmentId)
            .then((department) => {
                if (!isCancelled) {
                    setTechnicalDepartment(department);
                }
            });

        return () => {
            isCancelled = true;
        };
    }, [technicalSupportDepartmentId]);

    useEffect(() => {
        if (legalSupportDepartmentId == null) {
            setSpecialDepartment(undefined);
            return;
        }

        let isCancelled = false;

        // Clear stale department data immediately when the configured source is removed or changed.
        setSpecialDepartment(undefined);
        new DepartmentApiService()
            .retrievePublic(legalSupportDepartmentId)
            .then((department) => {
                if (!isCancelled) {
                    setSpecialDepartment(department);
                }
            });

        return () => {
            isCancelled = true;
        };
    }, [legalSupportDepartmentId]);

    const mailSubjectTitle = props.version?.publicTitle ?? application?.publicTitle ?? 'Online-Formular';
    const hasSpecialContact = specialDepartment != null;
    const hasTechnicalContact = technicalDepartment != null;
    const hasSupportDetails = [
        specialDepartment?.specialSupportEmail,
        specialDepartment?.specialSupportPhone,
        specialDepartment?.specialSupportInfo,
        technicalDepartment?.technicalSupportEmail,
        technicalDepartment?.technicalSupportPhone,
        technicalDepartment?.technicalSupportInfo,
    ].some(isStringNotNullOrEmpty);

    const FAQs = [
        {
            question: 'Wie funktioniert das Online-Formular?',
            answer: (
                <Stack spacing={2}>
                    <Typography>
                        Füllen Sie die Pflichtfelder aus. Felder mit dem Zusatz „optional“ können Sie freilassen.
                        Bei mehrteiligen Formularen können Sie zwischen den Abschnitten wechseln und frühere Angaben bei
                        Bedarf prüfen oder ergänzen. Wenn alles vollständig ist, wählen Sie „Angaben übermitteln“.
                    </Typography>
                    <Typography>
                        Falls Sie an einer Stelle nicht weiterkommen, prüfen Sie die angezeigten Hinweise. Steht eine
                        Fehlermeldung an einem Feld, korrigieren Sie zuerst die betreffende Eingabe und versuchen Sie
                        es dann erneut.
                    </Typography>
                </Stack>
            ),
        },
        {
            question: 'Welche Zeichen kann ich im Formular verwenden?',
            answer: (
                <Typography>
                    Welche Zeichen und Formate zulässig sind, hängt vom jeweiligen Feld ab. Ein Datumsfeld kann zum
                    Beispiel ein bestimmtes Format verlangen. Wenn das Feld ein Beispiel zeigt, können Sie sich daran
                    orientieren. Wird eine Eingabe abgelehnt, hilft Ihnen die Meldung am Feld dabei, die richtige
                    Schreibweise zu finden.
                </Typography>
            ),
        },
        {
            question: 'Welche Dateiformate kann ich hochladen?',
            answer: (
                <Typography>
                    Achten Sie beim Hinzufügen einer Datei auf die Hinweise am Anlagenfeld. Wenn dort Dateiformate
                    angegeben sind, wählen Sie eine Datei in einem dieser Formate. Falls eine Datei abgelehnt wird,
                    prüfen Sie die Meldung zur betroffenen Datei. Je nach Hinweis können Sie eine andere Version der
                    Datei auswählen oder die Datei erneut hinzufügen.
                </Typography>
            ),
        },
        {
            question: 'Benötige ich zusätzliche Software für dieses Formular?',
            answer: (
                <Stack spacing={2}>
                    <Typography>
                        Sie können das Formular direkt in Ihrem Browser ausfüllen und übermitteln. Für eine Anmeldung
                        oder Online-Zahlung können je nach Verfahren zusätzliche Voraussetzungen gelten. Ob Sie dafür zum
                        Beispiel eine App oder ein weiteres Gerät benötigen, erfahren Sie beim jeweiligen Dienst.
                    </Typography>
                    <Typography>
                        Falls sich eine heruntergeladene PDF-Kopie im Browser nicht öffnen lässt, können Sie die
                        gespeicherte Datei mit einem PDF-Programm öffnen.
                    </Typography>
                </Stack>
            ),
        },
        {
            question: 'Wer ist für dieses Formular zuständig?',
            answer: (
                <Stack spacing={2}>
                    <Typography>
                        Wenn Sie unsicher sind, welche Angaben oder Nachweise benötigt werden, wenden Sie sich an die
                        verantwortliche Stelle. Hinterlegte Kontaktdaten finden Sie unter „Fachliche Unterstützung“.
                    </Typography>
                    <Typography>
                        Wenn die Seite nicht wie erwartet funktioniert, hilft Ihnen die „Technische Unterstützung“,
                        sofern dort ein Kontakt angegeben ist. Beschreiben Sie möglichst, bei welchem Schritt das
                        Problem auftritt und welche Meldung angezeigt wird.
                    </Typography>
                </Stack>
            ),
        },
        {
            question: 'Werden meine Angaben verschlüsselt übertragen?',
            answer: (
                <Typography>
                    Wenn die Adresse des Formulars mit <code>https://</code> beginnt, werden Ihre Angaben auf dem Weg von
                    Ihrem Browser zur Website verschlüsselt übertragen. Informationen dazu, wie die verantwortliche
                    Stelle Ihre Angaben verarbeitet, finden Sie unter „Datenschutz“, sofern die Seite eine
                    Datenschutzerklärung anbietet.
                </Typography>
            ),
        },
        {
            question: 'Kann ich dieses Formular zwischenspeichern und später weiterbearbeiten?',
            // TODO: Revisit the visibility and wording of this FAQ when customer task forms support saving drafts.
            startFormOnly: true,
            answer: (
                <Stack spacing={2}>
                    <Typography>
                        Wenn Ihr Browser das Speichern zulässt, werden Ihre Eingaben als Entwurf in diesem Browser
                        gespeichert. Öffnen Sie später dasselbe Formular auf demselben Gerät und im selben Browser.
                        Wenn ein Entwurf gefunden wird, können Sie mit „Entwurf fortführen“ an Ihren bisherigen Eingaben
                        weiterarbeiten.
                    </Typography>
                    <Typography>
                        Fügen Sie benötigte Anlagen beim Fortsetzen erneut hinzu. Wenn Sie die Website-Daten löschen oder
                        in einem anderen Browser weiterarbeiten, steht Ihnen der gespeicherte Entwurf dort nicht zur
                        Verfügung.
                    </Typography>
                </Stack>
            ),
        },
        {
            question: 'Kann ich meine Angaben nachträglich ändern oder zurückziehen?',
            answer: (
                <Typography>
                    Wenn Ihnen nach der Übermittlung ein Fehler auffällt, wenden Sie sich an die verantwortliche Stelle.
                    Beschreiben Sie kurz, welche Angabe Sie korrigieren möchten. Wenn Sie bereits eine Vorgangskennung
                    haben, geben Sie diese an, damit die Stelle Ihre Anfrage zuordnen kann. Dort erfahren Sie auch, wie
                    Sie vorgehen können, wenn Sie Ihre Angaben zurückziehen möchten.
                </Typography>
            ),
        },
        {
            question: 'Benötige ich ein Konto?',
            answer: (
                <Stack spacing={2}>
                    <Typography>
                        Ob Sie ein Konto brauchen, hängt vom Formular ab. Wenn das Formular ohne Anmeldung zugänglich
                        ist, können Sie direkt mit dem Ausfüllen beginnen. Ist eine Anmeldung erforderlich, zeigt Ihnen
                        die Seite die verfügbaren Anmeldedienste. Sie melden sich mit Ihrem Konto beim gewählten Dienst an
                        und kehren anschließend zum Formular zurück.
                    </Typography>
                    <Typography>
                        Wenn die Seite die direkte Angabe einer E-Mail-Adresse anbietet, können Sie auch diese
                        Möglichkeit wählen. Falls Sie keine der angebotenen Möglichkeiten nutzen können, wenden Sie
                        sich an die verantwortliche Stelle.
                    </Typography>
                </Stack>
            ),
        },
        {
            question: 'Woran erkenne ich, dass meine Angaben übermittelt wurden?',
            answer: (
                <Stack spacing={2}>
                    {isStartForm ? (
                        <Typography>
                            Nach erfolgreicher Übermittlung erscheint die Meldung „Angaben erfolgreich übermittelt“.
                            Sobald die PDF-Kopie bereitsteht, können Sie sie auf der Bestätigungsseite herunterladen und
                            für Ihre Unterlagen speichern. Falls eine Zahlung erforderlich ist, finden Sie dort auch
                            den nächsten Schritt.
                        </Typography>
                    ) : (
                        <Typography>
                            Wenn Sie angeforderte Angaben zu einem bestehenden Vorgang übermitteln, erscheint in der
                            Aufgabe der Hinweis „Angaben übermittelt“.
                        </Typography>
                    )}
                    <Typography>
                        Wenn Sie nach dem Absenden keine Bestätigung sehen und unsicher sind, ob Ihre Angaben angekommen
                        sind, fragen Sie bei der verantwortlichen Stelle nach, bevor Sie das Formular erneut
                        übermitteln.
                    </Typography>
                </Stack>
            ),
        },
    ];

    return (
        <Dialog
            open={props.open}
            maxWidth="md"
            scroll="paper"
            onClose={props.onHide}
            fullWidth={true}
        >
            <DialogTitleWithClose
                onClose={props.onHide}
            >
                Hilfe zu diesem Formular
            </DialogTitleWithClose>
            <DialogContent tabIndex={0}>
                {
                    (hasSpecialContact || hasTechnicalContact) &&
                    <Grid
                        container
                        spacing={2}
                        sx={{
                            mb: 3,
                        }}
                    >
                        <Grid
                            size={{
                                xs: 12,
                                md: 6,
                            }}
                        >
                            {
                                hasSpecialContact &&
                                <SupportContactBlock
                                    title="Fachliche Unterstützung"
                                    description="Unterstützung zum Inhalt und Ausfüllen des Formulars."
                                    email={specialDepartment?.specialSupportEmail}
                                    phone={specialDepartment?.specialSupportPhone}
                                    info={specialDepartment?.specialSupportInfo}
                                    mailSubject={`Fachliche Hilfe: ${mailSubjectTitle}`}
                                />
                            }
                        </Grid>
                        <Grid
                            size={{
                                xs: 12,
                                md: 6,
                            }}
                        >
                            {
                                hasTechnicalContact &&
                                <SupportContactBlock
                                    title="Technische Unterstützung"
                                    description="Unterstützung bei technischen Problemen und Fehlern."
                                    email={technicalDepartment?.technicalSupportEmail}
                                    phone={technicalDepartment?.technicalSupportPhone}
                                    info={technicalDepartment?.technicalSupportInfo}
                                    mailSubject={`Technische Hilfe: ${mailSubjectTitle}`}
                                />
                            }
                        </Grid>
                    </Grid>
                }

                <DialogContentText component="div">
                    <Box sx={{mb: 4}}>
                        <Typography
                            variant={'h5'}
                            sx={{
                                color: 'text.primary'
                            }}
                        >
                            Häufig gestellte Fragen (FAQ)
                        </Typography>
                        <Typography sx={{mt: 1}}>
                            Für eine schnelle Hilfe haben wir Ihnen nachfolgend die häufigsten Fragen zu diesem Formular
                            zusammengestellt.
                            {hasSupportDetails && (
                                <>
                                    {' '}Sollten Sie auf Ihre Frage keine Antwort finden, so nutzen Sie gerne die oben
                                    gezeigten Möglichkeiten, um Kontakt mit uns aufzunehmen. Vielen Dank!
                                </>
                            )}
                        </Typography>
                    </Box>
                    <AccordionGroup>
                        {FAQs
                            .filter((faq) => !faq.startFormOnly || isStartForm)
                            .map((faq) => (
                                <Accordion key={faq.question}>
                                    <AccordionSummary expandIcon={<ExpandMoreOutlinedIcon/>}>
                                        <Typography>{faq.question}</Typography>
                                    </AccordionSummary>
                                    <AccordionDetails>{faq.answer}</AccordionDetails>
                                </Accordion>
                            ))}
                    </AccordionGroup>
                </DialogContentText>
            </DialogContent>
            <DialogActions>
                <Box/>
                <Button
                    onClick={props.onHide}
                >
                    Hilfe schließen
                </Button>
            </DialogActions>
        </Dialog>
    );
}
