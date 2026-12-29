package de.aivot.prosuna.backend.xdf.v2.services;

import de.aivot.prosuna.backend.elements.enums.SelectInputPresentation;
import de.aivot.prosuna.backend.elements.models.elements.BaseFormElement;
import de.aivot.prosuna.backend.elements.models.elements.BaseInputElement;
import de.aivot.prosuna.backend.elements.models.elements.ElementValidationFunctions;
import de.aivot.prosuna.backend.elements.models.elements.ValidationNoCodeWrapper;
import de.aivot.prosuna.backend.elements.models.elements.form.content.AlertContentElement;
import de.aivot.prosuna.backend.elements.models.elements.form.content.HeadlineContentElement;
import de.aivot.prosuna.backend.elements.models.elements.form.content.RichTextContentElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.*;
import de.aivot.prosuna.backend.elements.models.elements.layout.FormLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.GroupLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.ReplicatingContainerLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.steps.GenericStepElement;
import de.aivot.prosuna.backend.enums.AlertType;
import de.aivot.prosuna.backend.enums.DateType;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.nocode.models.NoCodeExpression;
import de.aivot.prosuna.backend.nocode.models.NoCodeReference;
import de.aivot.prosuna.backend.nocode.models.NoCodeStaticValue;
import de.aivot.prosuna.backend.plugins.core.v1.operators.text.NoCodeRegexMatchOperator;
import de.aivot.prosuna.backend.utils.StringUtils;
import de.aivot.prosuna.backend.xdf.v2.data.XdfFieldType;
import de.aivot.prosuna.backend.xdf.v2.models.*;
import de.aivot.prosuna.backend.xdf.v2.utils.XdfIdCounter;
import de.aivot.prosuna.backend.xdf.v2.utils.XdfStringUtils;
import de.aivot.prosuna.backend.xrepository.services.XRepositoryCodeListService;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

import java.util.LinkedList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

@Service
public class XdfTransformService {
    private final XRepositoryCodeListService xRepositoryCodeListService;
    private final JsonMapper jsonMapper;

    public XdfTransformService(XRepositoryCodeListService xRepositoryCodeListService, JsonMapper jsonMapper) {
        this.xRepositoryCodeListService = xRepositoryCodeListService;
        this.jsonMapper = jsonMapper;
    }

    @Nullable
    public FormLayoutElement transformToProsuna(@Nonnull XdfStammdatenschema0102 xdfStammdatenschema0102) {
        var sd = xdfStammdatenschema0102
                .getStammdatenschema();

        if (sd == null) {
            return null;
        }

        var idCounter = new XdfIdCounter();

        return stammdatenschemaToRootElement(idCounter, sd);
    }

    private FormLayoutElement stammdatenschemaToRootElement(@Nonnull XdfIdCounter idCounter,
                                                            @Nullable XdfStammdatenschema stammdatenschema) {
        if (stammdatenschema == null) {
            return null;
        }

        var publicTitle = XdfStringUtils.cleanString(stammdatenschema.getName());
        var steps = new LinkedList<GenericStepElement>();
        var structure = stammdatenschema.getStruktur();
        for (var stepStruktur : structure == null ? List.<XdfStruktur>of() : structure) {
            var fields = strukturToElements(idCounter, stepStruktur, 0);

            String originalId = null;
            String name = null;
            if (stepStruktur.getEnthaelt() != null) {
                if (stepStruktur.getEnthaelt().getDatenfeldgruppe() != null) {
                    originalId = XdfStringUtils
                            .idfToName(stepStruktur.getEnthaelt().getDatenfeldgruppe().getIdentifikation());
                    name = XdfStringUtils
                            .cleanString(stepStruktur.getEnthaelt().getDatenfeldgruppe().getName());
                } else if (stepStruktur.getEnthaelt().getDatenfeld() != null) {
                    originalId = XdfStringUtils.
                            idfToName(stepStruktur.getEnthaelt().getDatenfeld().getIdentifikation());
                    name = XdfStringUtils
                            .cleanString(stepStruktur.getEnthaelt().getDatenfeld().getName());
                }
            }

            var id = idCounter
                    .countId(originalId != null ? originalId : "schritt");

            var step = new GenericStepElement();

            step.setId(id);
            step.setChildren(fields);
            step.setTitle(name);

            steps.add(step);
        }

        // A dedicated introduction would also require a privacy acknowledgement. Keep the imported flow unchanged.
        var description = getSchemaDescription(stammdatenschema);
        if (description != null && steps.isEmpty()) {
            var step = new GenericStepElement().setTitle("Beschreibung");
            step.setId(idCounter.countId("schritt"));
            steps.add(step);
        }

        var root = new FormLayoutElement()
                .setPublicTitle(publicTitle)
                .setChildren(new LinkedList<>(steps));
        root.setId("root");

        if (description != null) {
            var text = new RichTextContentElement().setContent(description);
            // Even a generated suffix can be an original XDF field ID.
            do {
                text.setId(idCounter.countId("kurzbeschreibung"));
            } while (root.findChild(text.getId()).isPresent());
            var firstStep = steps.getFirst();
            var children = new LinkedList<>(firstStep.getChildren());
            children.addFirst(text);
            firstStep.setChildren(children);
        }

        return root;
    }

    @Nullable
    private static String getSchemaDescription(@Nonnull XdfStammdatenschema schema) {
        return Stream.of(schema.getBeschreibung(), schema.getDefinition(), schema.getBezeichnungEingabe())
                .filter(value -> value != null && !value.isBlank())
                .map(String::strip)
                .findFirst()
                .orElse(null);
    }

    private static final Pattern ANZAHL_REGEX = Pattern.compile("^(0|([1-9][0-9]*)):(\\*|(0|([1-9][0-9]*)))$");

    private List<BaseFormElement> strukturToElements(@Nonnull XdfIdCounter idCounter,
                                                     @Nonnull XdfStruktur struktur,
                                                     int depth) {
        Matcher matcher = ANZAHL_REGEX.matcher(struktur.getAnzahl());
        if (!matcher.matches()) {
            throw new RuntimeException("Invalid Anzahl format: " + struktur.getAnzahl());
        }
        String minAnzahlStr = matcher.group(1);
        String maxAnzahlStr = matcher.group(3);

        int minAnzahl = Integer.parseInt(minAnzahlStr);
        int maxAnzahl;
        if (maxAnzahlStr.equals("*")) {
            maxAnzahl = -1;
        } else {
            maxAnzahl = Integer.parseInt(maxAnzahlStr);
        }

        boolean isRequired = minAnzahl > 0;
        boolean isReplicating = maxAnzahl == -1 || maxAnzahl > 1;

        var enthaelt = struktur.getEnthaelt();
        if (enthaelt == null) {
            return new LinkedList<>();
        }

        var fields = new LinkedList<BaseFormElement>();

        var datenfeldgruppe = enthaelt.getDatenfeldgruppe();
        if (datenfeldgruppe != null) {
            var group = datenfeldGruppeToElements(idCounter, datenfeldgruppe, isRequired, depth);
            fields.add(group);
        }

        var datenfeld = enthaelt.getDatenfeld();
        if (datenfeld != null) {
            var _fields = datenFeldToElements(idCounter, xRepositoryCodeListService, datenfeld, isRequired);
            fields.addAll(_fields);
        }

        var firstElement = fields.isEmpty() ? null : fields.getFirst();

        if (firstElement instanceof FileUploadInputElement fileUploadField) {
            fileUploadField.setIsMultifile(minAnzahl > 0 || maxAnzahl > 1 || maxAnzahl == -1);
            if (minAnzahl > 0) {
                fileUploadField.setMinFiles(minAnzahl);
                fileUploadField.setRequired(true);
            }
            if (maxAnzahl > 1) {
                fileUploadField.setMaxFiles(maxAnzahl);
                fileUploadField.setRequired(true);
            }
        } else if (isReplicating) {
            var label = switch (firstElement) {
                case HeadlineContentElement headline -> headline.getContent();
                case BaseInputElement<?> baseInputElement -> baseInputElement.getLabel();
                case null, default -> "Eintrag";
            };

            var hint = switch (firstElement) {
                case BaseInputElement<?> baseInputElement -> baseInputElement.getHint();
                case null, default -> null;
            };

            var replicatingContainer = new ReplicatingContainerLayoutElement();
            replicatingContainer.setId(idCounter.countId("replicating_container"));
            replicatingContainer.setChildren(fields);
            replicatingContainer.setRequired(isRequired || minAnzahl > 0);
            replicatingContainer.setLabel(label);
            replicatingContainer.setHint(hint);
            replicatingContainer.setHeadlineTemplate(label + " #");
            replicatingContainer.setAddLabel(label + " hinzufügen");
            replicatingContainer.setRemoveLabel(label + " löschen");

            if (minAnzahl > 0) {
                replicatingContainer.setMinimumRequiredSets(minAnzahl);
            }

            if (maxAnzahl > 1) {
                replicatingContainer.setMaximumSets(maxAnzahl);
            }

            return List.of(replicatingContainer);
        }

        return fields;
    }

    private GroupLayoutElement datenfeldGruppeToElements(@Nonnull XdfIdCounter idCounter,
                                                         @Nonnull XdfDatenfeldgruppe datenfeldgruppe,
                                                         boolean isRequired, // TODO: use isRequired?
                                                         int depth) {
        var elements = new LinkedList<BaseFormElement>();

        if (depth >= 1) {
            var headline = new HeadlineContentElement()
                    .setContent(XdfStringUtils.cleanString(datenfeldgruppe.getName()));
            elements.add(headline);
        }

        for (var struktur : datenfeldgruppe.getStruktur()) {
            var fields = strukturToElements(idCounter, struktur, depth + 1);
            elements.addAll(fields);
        }

        var group = new GroupLayoutElement();
        group.setId(idCounter.countId("gruppe"));
        group.setName(XdfStringUtils.idfToName(datenfeldgruppe.getIdentifikation()));
        group.setChildren(elements);

        return group;
    }

    public List<BaseFormElement> datenFeldToElements(XdfIdCounter idCounter,
                                                     XRepositoryCodeListService xRepositoryCodeListService,
                                                     XdfDatenfeld datenfeld,
                                                     boolean isRequired) {
        var fields = new LinkedList<BaseFormElement>();

        var originalId = XdfStringUtils
                .idfToName(datenfeld.getIdentifikation());
        var id = idCounter
                .countId(originalId);
        var name = XdfStringUtils
                .cleanString(datenfeld.getName());

        var feldart = datenfeld.getFeldart().getCode();
        var datentyp = datenfeld.getDatentyp().getCode();

        switch (feldart) {
            case XdfFieldType.INPUT:
                var label = XdfStringUtils
                        .cleanString(datenfeld.getBezeichnungEingabe());
                var hint = XdfStringUtils
                        .cleanString(datenfeld.getHilfetextEingabe());

                XdfPraezisierung praezisierung = null;
                try {
                    praezisierung = parsePraezisierung(datenfeld.getPraezisierung());
                } catch (Exception err) {
                    fields.add(createErrorAlert(
                            "Fehler beim Laden der Präzisierung",
                            "Die Präzisierung des Feldes %s (%s) konnte nicht geladen werden: Präzisierung: \"%s\" - Fehler: %s",
                            name,
                            id,
                            datenfeld.getPraezisierung(),
                            err.getMessage()
                    ));
                }

                switch (datentyp) {
                    case XdfFieldType.TEXT:
                        var textField = new TextInputElement();

                        textField.setId(id);
                        textField.setName(name);
                        textField.setLabel(label);
                        textField.setHint(hint);
                        textField.setRequired(isRequired);

                        if (praezisierung != null) {
                            if (praezisierung.getMinLength() != null) {
                                textField.setMinCharacters(praezisierung.getMinLength());
                                if (praezisierung.getMinLength() > 255) {
                                    textField.setIsMultiline(true);
                                }
                            }

                            if (praezisierung.getMaxLength() != null) {
                                textField.setMaxCharacters(praezisierung.getMaxLength());
                                if (praezisierung.getMaxLength() > 255) {
                                    textField.setIsMultiline(true);
                                }
                            }

                            if (praezisierung.getPattern() != null && !praezisierung.getPattern().isEmpty()) {
                                textField.setValidation(ElementValidationFunctions.of(
                                        NoCodeExpression.of(
                                                NoCodeRegexMatchOperator.OPERATOR_ID,
                                                NoCodeReference.of(id),
                                                NoCodeStaticValue.of(praezisierung.getPattern())
                                        ),
                                        String.format(
                                                "Bitte geben Sie einen Wert an, der dem Muster \"%s\" entspricht.",
                                                praezisierung.getPattern()
                                        )
                                ));
                            }
                        }
                        fields.add(textField);
                        break;
                    case XdfFieldType.BOOL:
                        var radioField = new SelectInputElement().setPresentation(SelectInputPresentation.Radio);

                        radioField.setOptions(List.of(
                                SelectInputElementOption.of("Ja", "ja"),
                                SelectInputElementOption.of("Nein", "nein")
                        ));
                        radioField.setHint(hint);
                        radioField.setId(id);
                        radioField.setName(name);

                        fields.add(radioField);
                        break;
                    case XdfFieldType.NUMBER:
                        var floatNumberField = new NumberInputElement();

                        floatNumberField.setId(id);
                        floatNumberField.setName(name);
                        floatNumberField.setLabel(label);
                        floatNumberField.setHint(hint);
                        floatNumberField.setRequired(isRequired);
                        floatNumberField.setDecimalPlaces(2);
                        floatNumberField.setValidation(getValidateFunc(id, praezisierung));

                        fields.add(floatNumberField);
                        break;
                    case XdfFieldType.INTEGER:
                        var intNumberField = new NumberInputElement();

                        intNumberField.setId(id);
                        intNumberField.setName(name);
                        intNumberField.setLabel(label);
                        intNumberField.setHint(hint);
                        intNumberField.setRequired(isRequired);
                        intNumberField.setDecimalPlaces(0);
                        intNumberField.setValidation(getValidateFunc(id, praezisierung));

                        fields.add(intNumberField);
                        break;
                    case XdfFieldType.CURRENCY:
                        var currencyNumberField = new NumberInputElement();

                        currencyNumberField.setId(id);
                        currencyNumberField.setName(name);
                        currencyNumberField.setLabel(label);
                        currencyNumberField.setHint(hint);
                        currencyNumberField.setRequired(isRequired);
                        currencyNumberField.setDecimalPlaces(2);
                        currencyNumberField.setValidation(getValidateFunc(id, praezisierung));
                        currencyNumberField.setSuffix("€");

                        fields.add(currencyNumberField);
                        break;
                    case XdfFieldType.FILE:
                        var uploadField = new FileUploadInputElement();

                        uploadField.setId(id);
                        uploadField.setName(name);
                        uploadField.setLabel(label);
                        uploadField.setHint(hint);
                        uploadField.setRequired(isRequired);
                        var submittedFileName = StringUtils.toNullableTrimmedString(label);
                        if (submittedFileName == null) {
                            submittedFileName = StringUtils.toNullableTrimmedString(name);
                        }
                        uploadField.setSubmittedFileName(submittedFileName == null ? id : submittedFileName);

                        fields.add(uploadField);
                        break;
                    case XdfFieldType.DATE:
                        var dateField = new DateInputElement();

                        dateField.setId(id);
                        dateField.setName(name);
                        dateField.setLabel(label);
                        dateField.setHint(hint);
                        dateField.setRequired(isRequired);
                        dateField.setMode(DateType.Day);

                        fields.add(dateField);
                        break;
                    default:
                        fields.add(createErrorAlert(
                                "Nicht unterstützter Datentyp",
                                "Datentyp %s für die Feldart %s für das Feld %s (%s) wird nicht unterstützt",
                                datentyp,
                                feldart,
                                name,
                                id
                        ));
                }
                break;
            case XdfFieldType.SELECT:
                var selectLabel = XdfStringUtils
                        .cleanString(datenfeld.getBezeichnungEingabe());
                var selectHint = XdfStringUtils
                        .cleanString(datenfeld.getHilfetextEingabe());


                var selectField = new SelectInputElement();

                selectField.setId(id);
                selectField.setName(name);
                selectField.setLabel(selectLabel);
                selectField.setHint(selectHint);
                selectField.setRequired(isRequired);


                String codeListUrn = XdfStringUtils
                        .cleanString(datenfeld.getCodelisteReferenz().getGenericodeIdentification().getCanonicalVersionUri());

                if (StringUtils.isNotNullOrEmpty(codeListUrn)) {
                    try {
                        var options = xRepositoryCodeListService
                                .getSelectFieldOptionCodeList(codeListUrn);
                        selectField.setOptions(options);
                    } catch (ResponseException e) {
                        fields.add(createErrorAlert(
                                "Codeliste konnte nicht geladen werden",
                                "Die Codeliste mit der URN %s für das Feld %s (%s) konnte nicht geladen werden. Die Fehlermeldung war: %s",
                                codeListUrn,
                                name,
                                id,
                                e.getTitle()
                        ));
                    }
                }

                fields.add(selectField);
                break;
            case XdfFieldType.LABEL:
                var alert = new AlertContentElement();

                alert.setId(id);
                alert.setName(name);
                alert.setTitle(XdfStringUtils.cleanString(datenfeld.getName()));
                alert.setText(XdfStringUtils.cleanString(datenfeld.getBezeichnungEingabe()));
                alert.setAlertType(AlertType.Info);

                fields.add(alert);
                break;
            default:
                fields.add(createErrorAlert(
                        "Nicht unterstützte Feldart",
                        "Feldart %s für das Feld %s (%s) wird nicht unterstützt",
                        datenfeld.getFeldart().getCode(),
                        name,
                        id
                ));
        }

        return fields;
    }

    private AlertContentElement createErrorAlert(String title, String message, Object... args) {
        var msg = String.format(message, args);
        return new AlertContentElement()
                .setTitle(title)
                .setText(msg)
                .setAlertType(AlertType.Error);
    }

    private XdfPraezisierung parsePraezisierung(String raw) throws Exception {
        if (StringUtils.isNullOrEmpty(raw)) {
            return null;
        }

        return jsonMapper.readValue(raw, XdfPraezisierung.class);
    }

    private ElementValidationFunctions getValidateFunc(@Nonnull String fieldId,
                                                       @Nullable XdfPraezisierung praezisierung) {
        if (praezisierung == null) {
            return null;
        }

        if (praezisierung.getMaxValue() == null && praezisierung.getMinValue() == null) {
            return null;
        }

        var validations = new LinkedList<ValidationNoCodeWrapper>();

        if (praezisierung.getMinValue() != null) {
            validations.add(new ValidationNoCodeWrapper()
                    .setNoCode(NoCodeExpression.of(
                            "greater-than-or-equal",
                            NoCodeReference.of(fieldId),
                            NoCodeStaticValue.of(praezisierung.getMinValue())
                    ))
                    .setMessage(String.format("Bitte geben Sie einen Wert größer oder gleich %d ein.", praezisierung.getMinValue())));
        }


        if (praezisierung.getMaxValue() != null) {
            validations.add(new ValidationNoCodeWrapper()
                    .setNoCode(NoCodeExpression.of(
                            "less-than-or-equal",
                            NoCodeReference.of(fieldId),
                            NoCodeStaticValue.of(praezisierung.getMaxValue())
                    ))
                    .setMessage(String.format("Bitte geben Sie einen Wert kleiner oder gleich %d ein.", praezisierung.getMaxValue())));
        }


        var fs = new ElementValidationFunctions().setNoCodeList(validations);
        fs.recalculateReferencedIds();

        return fs;
    }
}
