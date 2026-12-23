import {ElementType} from './element-type';
import {type AnyElement} from '../../models/elements/any-element';

export const experimentalFeatureLabel = 'Experimentelle Funktion';

const ElementNames: Record<ElementType, string> = {
    [ElementType.Alert]: 'Hinweis',
    [ElementType.Checkbox]: 'Bestätigungsfeld',
    [ElementType.Image]: 'Bild',
    [ElementType.GroupLayout]: 'Gruppierung',
    [ElementType.Date]: 'Datum',
    [ElementType.Step]: 'Standardabschnitt',
    [ElementType.FormLayout]: 'Formular',
    [ElementType.Headline]: 'Überschrift',
    [ElementType.MultiCheckbox]: 'Mehrfachauswahl',
    [ElementType.Number]: 'Zahl',
    [ElementType.Duration]: 'Zeitdauer',
    [ElementType.ReplicatingContainer]: 'Feldgruppe für mehrere Einträge',
    [ElementType.RichText]: 'Textanzeige',
    [ElementType.Select]: 'Einzelauswahl',
    [ElementType.Spacer]: 'Abstand',
    [ElementType.Table]: 'Tabelle',
    [ElementType.Text]: 'Texteingabe',
    [ElementType.PhoneNumber]: 'Telefonnummer',
    [ElementType.Email]: 'E-Mail-Adresse',
    [ElementType.Time]: 'Uhrzeit',
    [ElementType.IntroductionStep]: 'Allgemeine Informationen',
    [ElementType.SummaryStep]: 'Zusammenfassung',
    [ElementType.SubmitStep]: 'Abschließende Informationen und Captcha',
    [ElementType.SubmittedStep]: 'Angaben übermittelt',
    [ElementType.FileUpload]: 'Anlage(n)',
    [ElementType.DialogLayout]: 'Dialog',
    [ElementType.StepperLayout]: 'Abschnitte',
    [ElementType.ConfigLayout]: 'Konfigurationsbereich',
    [ElementType.FunctionInput]: 'Funktionseingabe',
    [ElementType.CodeInput]: 'Codeeingabe',
    [ElementType.RichTextInput]: 'Texteingabe mit Formatierung',
    [ElementType.UiDefinitionInput]: 'UI-Definition-Editor',
    [ElementType.IdentityConfigElement]: 'Identitätseingabe',
    [ElementType.TabLayout]: 'Tabs',
    [ElementType.ChipInput]: 'Mehrfach-Texteingabe',
    [ElementType.DateTime]: 'Datum und Uhrzeit',
    [ElementType.DateRange]: 'Datumsspanne',
    [ElementType.TimeRange]: 'Zeitspanne',
    [ElementType.DateTimeRange]: 'Datums- und Zeitspanne',
    [ElementType.MapPoint]: `Kartenpunkt (${experimentalFeatureLabel})`,
    [ElementType.DomainAndUserSelect]: 'Auswahl von Organisationseinheiten, Teams und Mitarbeiter:innen',
    [ElementType.AssignmentContext]: 'Verantwortlicher Personenkreis',
    [ElementType.DataModelSelect]: 'Datenmodell-Auswahl',
    [ElementType.DataObjectSelect]: 'Datenobjekt-Auswahl',
    [ElementType.NoCodeInput]: 'No-Code-Eingabe',
    [ElementType.SummaryLayout]: 'Zusammenfassung',
    [ElementType.ProcessDataKeyInput]: 'Datenschlüssel',
    [ElementType.ProcessInstanceAttachmentSetSelect]: 'Anlagensatz-Auswahl',
    [ElementType.ProcessIdentityIdInput]: 'Identitätsauswahl',
    [ElementType.SecretSelectInput]: 'Geheimnis-Auswahl',
    [ElementType.IconSelectInput]: 'Symbolauswahl',
    [ElementType.AssetSelectInput]: 'Datei-Auswahl',
    [ElementType.DepartmentSelectInput]: 'Organisationseinheits-Auswahl',
    [ElementType.HtmlTemplateInput]: 'HTML-Vorlage',
    [ElementType.StoragePathSelector]: 'Speicherpfad-Auswahl',
    [ElementType.ProcessAttachmentDisplay]: 'Anlagensatz-Anzeige',
    [ElementType.PaymentConfigElement]: 'Zahlungskonfiguration',
    [ElementType.LinkButton]: 'Schaltfläche (Button)',
    [ElementType.ProcessExecutionSummary]: 'Zusammenfassung der Ausführung',
    [ElementType.UiStructureReference]: 'UI-Definition einbinden',
    [ElementType.ReviewFrame]: 'Prüfrahmen',
};

export function getElementName(element: AnyElement): string {
    if (element.type === ElementType.GroupLayout && element.marketplaceLink != null) {
        return 'Marktplatz-Baustein';
    }

    return getElementNameForType(element.type);
}

export function getElementNameForType(type: ElementType): string {
    return ElementNames[type];
}
