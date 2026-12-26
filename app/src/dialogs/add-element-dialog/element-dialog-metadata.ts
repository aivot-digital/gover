import {type ElementTypesMap} from '../../data/element-type/element-types-map';
import {ElementType} from '../../data/element-type/element-type';

export const experimentalElementTypes: ReadonlySet<ElementType> = new Set([ElementType.MapPoint]);

export enum ElementTypeGroups {
    Display,
    Information,
    Input,
    DateTime,
    Select,
    Group,
    Step,
    Other,
}

export const elementTypeGroupLabels: Record<ElementTypeGroups, string> = {
    [ElementTypeGroups.Display]: 'Darstellung',
    [ElementTypeGroups.Information]: 'Informationen',
    [ElementTypeGroups.Select]: 'Auswahl',
    [ElementTypeGroups.Input]: 'Eingabe',
    [ElementTypeGroups.DateTime]: 'Datum und Zeit',
    [ElementTypeGroups.Group]: 'Gruppierung',
    [ElementTypeGroups.Step]: 'Abschnitt',
    [ElementTypeGroups.Other]: 'Sonstige',
};

export const elementGroupMap: ElementTypesMap<ElementTypeGroups | null> = {
    [ElementType.Alert]: ElementTypeGroups.Information,
    [ElementType.Image]: ElementTypeGroups.Information,
    [ElementType.LinkButton]: ElementTypeGroups.Information,
    [ElementType.ProcessExecutionSummary]: null,
    [ElementType.GroupLayout]: ElementTypeGroups.Display,
    [ElementType.Step]: ElementTypeGroups.Step,
    [ElementType.FormLayout]: null,
    [ElementType.Checkbox]: ElementTypeGroups.Select,
    [ElementType.Date]: ElementTypeGroups.DateTime,
    [ElementType.Headline]: ElementTypeGroups.Information,
    [ElementType.MultiCheckbox]: ElementTypeGroups.Select,
    [ElementType.Number]: ElementTypeGroups.Input,
    [ElementType.Duration]: ElementTypeGroups.DateTime,
    [ElementType.ReplicatingContainer]: ElementTypeGroups.Input,
    [ElementType.RichText]: ElementTypeGroups.Information,
    [ElementType.Select]: ElementTypeGroups.Select,
    [ElementType.Spacer]: ElementTypeGroups.Display,
    [ElementType.Table]: ElementTypeGroups.Input,
    [ElementType.Text]: ElementTypeGroups.Input,
    [ElementType.PhoneNumber]: ElementTypeGroups.Input,
    [ElementType.Email]: ElementTypeGroups.Input,
    [ElementType.ChipInput]: ElementTypeGroups.Input,
    [ElementType.Time]: ElementTypeGroups.DateTime,
    [ElementType.DateTime]: ElementTypeGroups.DateTime,
    [ElementType.DateRange]: ElementTypeGroups.DateTime,
    [ElementType.TimeRange]: ElementTypeGroups.DateTime,
    [ElementType.DateTimeRange]: ElementTypeGroups.DateTime,
    [ElementType.MapPoint]: ElementTypeGroups.Input,
    [ElementType.DomainAndUserSelect]: ElementTypeGroups.Input,
    [ElementType.AssignmentContext]: ElementTypeGroups.Input,
    [ElementType.DataModelSelect]: ElementTypeGroups.Input,
    [ElementType.DataObjectSelect]: ElementTypeGroups.Input,
    [ElementType.NoCodeInput]: ElementTypeGroups.Input,
    [ElementType.FileUpload]: ElementTypeGroups.Input,
    [ElementType.RichTextInput]: ElementTypeGroups.Input,
    [ElementType.ProcessDataKeyInput]: ElementTypeGroups.Input,
    [ElementType.ProcessInstanceAttachmentSetSelect]: ElementTypeGroups.Input,
    [ElementType.ProcessIdentityIdInput]: ElementTypeGroups.Input,
    [ElementType.SecretSelectInput]: null,
    [ElementType.IconSelectInput]: ElementTypeGroups.Select,
    [ElementType.AssetSelectInput]: ElementTypeGroups.Input,
    [ElementType.DepartmentSelectInput]: null,
    [ElementType.HtmlTemplateInput]: ElementTypeGroups.Input,
    [ElementType.StoragePathSelector]: ElementTypeGroups.Input,
    [ElementType.IntroductionStep]: ElementTypeGroups.Step,
    [ElementType.SummaryStep]: ElementTypeGroups.Step,
    [ElementType.SubmitStep]: ElementTypeGroups.Step,
    [ElementType.SubmittedStep]: ElementTypeGroups.Step,
    [ElementType.DialogLayout]: null,
    [ElementType.StepperLayout]: null,
    [ElementType.ConfigLayout]: null,
    [ElementType.FunctionInput]: null,
    [ElementType.CodeInput]: ElementTypeGroups.Input,
    [ElementType.UiDefinitionInput]: ElementTypeGroups.Input,
    [ElementType.IdentityConfigElement]: ElementTypeGroups.Input,
    [ElementType.PaymentConfigElement]: ElementTypeGroups.Input,
    [ElementType.TabLayout]: null,
    [ElementType.SummaryLayout]: ElementTypeGroups.Display,
    [ElementType.ProcessAttachmentDisplay]: ElementTypeGroups.Display,
    [ElementType.UiStructureReference]: ElementTypeGroups.Display,
    // Only process nodes create review frames.
    [ElementType.ReviewFrame]: null,
};

export const elementTypeDescriptions: Partial<Record<ElementType, string>> = {
    [ElementType.Alert]: 'Zeigt hervorgehobene Hinweise an.',
    [ElementType.Image]: 'Zeigt ein Bild in der Oberfläche an.',
    [ElementType.LinkButton]: 'Öffnet einen Link oder löst eine Aktion in einer Aufgabenansicht aus.',
    [ElementType.ProcessExecutionSummary]: 'Zeigt in einer Mitarbeitendenaufgabe die Zusammenfassung einer früheren Ausführung und gegebenenfalls einen Link zum Vorgangsverlauf.',
    [ElementType.GroupLayout]: 'Fasst inhaltlich zusammengehörige Elemente zusammen.',
    [ElementType.Checkbox]: 'Erfasst eine Bestätigung oder das Aktivieren einer Option.',
    [ElementType.Date]: 'Erfasst ein einzelnes Datum.',
    [ElementType.Headline]: 'Gliedert Inhalte mit einer Überschrift.',
    [ElementType.MultiCheckbox]: 'Ermöglicht die Auswahl mehrerer vorgegebener Optionen.',
    [ElementType.Number]: 'Erfasst Zahlen für Berechnungen und numerische Vergleiche.',
    [ElementType.PhoneNumber]: 'Erfasst Telefonnummern mit Ländervorwahl und integrierter Prüfung.',
    [ElementType.Email]: 'Erfasst eine E-Mail-Adresse und prüft ihre Schreibweise.',
    [ElementType.Duration]: 'Erfasst, wie lange etwas dauert, zum Beispiel eine Tätigkeit oder die Nutzung eines Geräts.',
    [ElementType.ReplicatingContainer]: 'Erfasst mehrere Einträge mit denselben Formularelementen.',
    [ElementType.RichText]: 'Zeigt Erläuterungen und Informationen als formatierten Text an.',
    [ElementType.Select]: 'Ermöglicht die Auswahl einer Option aus einer festgelegten Liste.',
    [ElementType.Spacer]: 'Erzeugt gezielten Abstand zwischen Inhalten.',
    [ElementType.Table]: 'Erfasst strukturierte Daten in Tabellenform.',
    [ElementType.Text]: 'Erfasst frei formulierte Texte in einer oder mehreren Zeilen ohne Formatierung.',
    [ElementType.Time]: 'Erfasst eine einzelne Uhrzeit.',
    [ElementType.FileUpload]: 'Ermöglicht das Hochladen einer oder mehrerer Dateien.',
    [ElementType.ChipInput]: 'Erfasst mehrere kurze Texte in einem Feld, jeweils als eigenen Eintrag.',
    [ElementType.DateTime]: 'Erfasst Datum und Uhrzeit gemeinsam.',
    [ElementType.DateRange]: 'Erfasst ein Start- und Enddatum für einen Zeitraum.',
    [ElementType.TimeRange]: 'Erfasst eine Start- und Enduhrzeit.',
    [ElementType.DateTimeRange]: 'Erfasst Beginn und Ende eines Zeitraums mit Datum und Uhrzeit.',
    [ElementType.MapPoint]: 'Ermöglicht die Auswahl eines Punkts auf der Karte.',
    [ElementType.DomainAndUserSelect]: 'Ermöglicht die Auswahl von Organisationseinheiten, Teams und Mitarbeiter:innen.',
    [ElementType.AssignmentContext]: 'Legt den zulässigen und bevorzugten Personenkreis für eine Aufgabe fest.',
    [ElementType.DataModelSelect]: 'Ermöglicht die Auswahl eines Datenmodells.',
    [ElementType.DataObjectSelect]: 'Ermöglicht die Auswahl eines Datenobjekts aus einem Datenmodell.',
    [ElementType.NoCodeInput]: 'Erfasst einen No-Code-Ausdruck für eine spätere Auswertung.',
    [ElementType.ProcessDataKeyInput]: 'Erfasst einen Datenschlüssel und schlägt vorhandene Pfade vor.',
    [ElementType.ProcessInstanceAttachmentSetSelect]: 'Ermöglicht die Auswahl eines oder mehrerer Anlagensätze eines Vorgangs.',
    [ElementType.ProcessIdentityIdInput]: 'Ermöglicht die Auswahl einer verfügbaren Identität eines Vorgangs.',
    [ElementType.SecretSelectInput]: 'Wählt ein sicher hinterlegtes Geheimnis aus und speichert dessen Schlüssel.',
    [ElementType.IconSelectInput]: 'Ermöglicht Mitarbeiter:innen, ein Symbol (Icon) aus dem Katalog auszuwählen.',
    [ElementType.AssetSelectInput]: 'Ermöglicht die Auswahl einer Datei aus „Dateien und Medien“.',
    [ElementType.HtmlTemplateInput]: 'Belegt die Platzhalter einer HTML-Vorlage mit Texten oder Bildern.',
    [ElementType.StoragePathSelector]: 'Wählt einen Speicheranbieter und einen Ordner oder Zielpfad aus.',
    [ElementType.CodeInput]: 'Erfasst technischen oder ausführbaren Code.',
    [ElementType.RichTextInput]: 'Erfasst Texte mit Formatierungen wie Fettschrift und Listen.',
    [ElementType.UiDefinitionInput]: 'Bearbeitet die UI-Definition einer konfigurierten Oberfläche.',
    [ElementType.IdentityConfigElement]: 'Legt fest, welche Identitäten über Identitätsanbieter oder eine E-Mail-Adresse erfasst werden sollen.',
    [ElementType.PaymentConfigElement]: 'Legt Zahlungsanbieter, Verwendungszweck und Zahlungspositionen fest.',
    [ElementType.SummaryLayout]: 'Zeigt ausgewählte Angaben als kompakte Übersicht an.',
    [ElementType.ProcessAttachmentDisplay]: 'Zeigt vorhandene Anlagen eines Vorgangs zum Ansehen und Herunterladen an.',
    [ElementType.UiStructureReference]: 'Bindet die UI-Definition eines vorherigen Prozesselements ganz oder teilweise ein. Änderungen an der Quelle werden automatisch übernommen.',
    [ElementType.SummaryStep]: 'Zeigt die erfassten Formularangaben zur Prüfung und Bestätigung an.',
    [ElementType.IntroductionStep]: 'Zeigt einleitende Informationen und Datenschutzhinweise vor dem Ausfüllen an.',
    [ElementType.SubmitStep]: 'Zeigt abschließende Hinweise und prüft das Captcha vor der Übermittlung.',
    [ElementType.Step]: 'Fasst Formularelemente zu einem Abschnitt eines mehrstufigen Formulars zusammen.',
};

export function getElementGroupForType(type: ElementType): ElementTypeGroups | null {
    const group = elementGroupMap[type];
    // An explicit null hides the type from authoring selection without disabling its internal use.
    return group === undefined ? ElementTypeGroups.Other : group;
}

export function getElementGroupLabelForType(type: ElementType): string {
    const group = getElementGroupForType(type);
    return elementTypeGroupLabels[group ?? ElementTypeGroups.Other];
}

export function getElementDescriptionForType(type: ElementType): string {
    return elementTypeDescriptions[type] ?? 'Dieses Element steht für den aktuellen Bereich zur Verfügung.';
}
