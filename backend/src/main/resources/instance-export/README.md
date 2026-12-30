# Vorgangsexport aus Prosuna

[English version](README.en.md)

**Öffnen Sie zuerst [history.pdf](history.pdf).** Das Protokoll zeigt, wann welche
Aufgabe bearbeitet wurde und welche Ergebnisse vorliegen. Auf der ersten Seite
finden Sie die Vorgangskennung, den Status und den Zeitpunkt des Exports.
[# th:if="${history}"]
In diesem **Verlaufspaket** finden Sie eine Übersicht der Anlagen. Die Dateien
selbst sind nicht beigefügt.
[/][# th:if="${!history and !hasFiles}"]
Dieses **Vorgangspaket** enthält keine Anlagen als Dateien.
Deshalb fehlt der Ordner `attachments/files/`.
[/][# th:if="${hasFiles and selected}"]
Dieses **Vorgangspaket** enthält nur die für den Export ausgewählten Anlagen.
[/][# th:if="${hasFiles and !selected}"]
Dieses **Vorgangspaket** enthält alle Anlagen, die Prosuna exportieren kann.
[/]
Das Paket zeigt den Stand zum Zeitpunkt des Exports. Wenn Prosuna das Paket
während der Bearbeitung automatisch erstellt hat, endet das Protokoll unmittelbar
vor der Aufgabe, die den Export ausgelöst hat.

> **Bevor Sie das Paket weitergeben**
>
> Prüfen Sie alle Dateien auf interne Vermerke und personenbezogene Angaben.
> Auch das Anlagenverzeichnis kann vertrauliche Dateinamen enthalten.[# th:if="${selected}"]
> Es führt auch die Anlagen auf, die Sie nicht ausgewählt haben.[/]
[# th:if="${history}"]
## Wo finde ich die Übersicht der Anlagen?

Öffnen Sie das [Anlagenverzeichnis](attachments/index.json) mit einem Texteditor.
Dort können Sie nach einem Dateinamen suchen. Wenn Sie auch die Dateien benötigen,
exportieren Sie den Vorgang als **Vorgangspaket**.
[/][# th:if="${hasFiles}"]
## Wie finde ich eine Anlage?

1. Entpacken Sie die ZIP-Datei, falls Sie das noch nicht getan haben.
2. Öffnen Sie den Ordner `attachments` und darin den Ordner `files`.
3. Suchen Sie dort nach dem Dateinamen, zum Beispiel `Lageplan.pdf`.
   Jede Anlage liegt in einem eigenen Unterordner. So bleiben auch zwei Dateien
   mit demselben Namen erhalten.

**Eine Datei fehlt?** Suchen Sie im [Anlagenverzeichnis](attachments/index.json)
nach dem Dateinamen. Unter `exclusionReason` steht, warum die Datei fehlt.
Frühere ZIP-Exporte dieses Vorgangs sind nur aufgelistet.
[/][# th:if="${!history and !hasFiles}"]
## Warum sind keine Dateien beigefügt?
[# th:if="${hasEntries}"]
Das [Anlagenverzeichnis](attachments/index.json) enthält ausschließlich frühere
ZIP-Exporte dieses Vorgangs. Prosuna listet sie auf und fügt sie dem Paket kein
zweites Mal bei.
[/][# th:unless="${hasEntries}"]
Zum Zeitpunkt des Exports lagen keine Anlagen für dieses Paket vor.
Das [Anlagenverzeichnis](attachments/index.json) ist daher leer.
[/][/]
## Wie finde ich die Angaben zu einer Aufgabe?

Nehmen wir an, Sie möchten wissen, welcher Veranstaltungsort zuerst vorgesehen war.
Suchen Sie im Protokoll die passende Aufgabe und merken Sie sich ihre Nummer.
Für **Aufgabe 2** öffnen Sie unter `tasks` den Ordner, dessen Name mit `002-`
beginnt. Die Zahl nach dem Bindestrich vergibt Prosuna, um die Aufgabe eindeutig
zu kennzeichnen.

Dort finden Sie vier Dateien. Die Endung `.json` bedeutet, dass die Angaben so
gespeichert sind, dass auch andere Programme sie verarbeiten können. Sie können
die Dateien mit einem Texteditor öffnen und nach einem Wort wie „Stadtpark“ suchen.

| Was möchten Sie wissen? | Welche Datei hilft weiter? |
| --- | --- |
| Wann wurde die Aufgabe bearbeitet und was ist dabei passiert? | `task.json` enthält den Status, die Zeitpunkte und die Ereignisse zur Aufgabe. |
| Welche Angaben lagen damals vor? | `process-data.json` zeigt den Stand der Vorgangsdaten bei dieser Aufgabe, etwa den Veranstaltungsort. |
| Welches Ergebnis hatte die Aufgabe? | `node-data.json` enthält die Ergebnisse dieses Schritts, zum Beispiel eine Entscheidung über die Freigabe. |
| Was hat sich zur vorherigen Aufgabe geändert? | `changes.json` zeigt, welche Angaben hinzugekommen sind, geändert oder entfernt wurden. |

In `changes.json` steht der frühere Wert unter `before` und der neue unter
`after`. Wenn Sie bei `before` „Rathaus“ und bei `after` „Stadtpark“ lesen,
wurde die Veranstaltung vom Rathaus in den Stadtpark verlegt.

Ist eine Aufgabe fehlgeschlagen oder abgebrochen, kann `node-data.json` zeigen,
was gesendet, erstellt oder gespeichert werden sollte, zum Beispiel die Adressen
und den Betreff einer E-Mail. Ob das geschehen ist, geht daraus nicht hervor.

## Wie ist das Paket aufgebaut?

Das Beispiel zeigt ein Paket mit zwei Aufgaben. Die Nummern und Dateinamen
in Ihrem Paket können abweichen.[# th:if="${hasFiles}"] Der Ordnername für den Lageplan ist abgekürzt.[/]

```text
[# th:if="${history}"]Verlaufspaket[/][# th:unless="${history}"]Vorgangspaket[/]-V-2026-00478.zip
├── README.md
├── README.en.md
├── manifest.json
├── process-instance.json
├── history.pdf
├── history.json
├── events.json
├── tasks/
│   ├── 001-4711/
│   │   ├── task.json
│   │   ├── process-data.json
│   │   ├── node-data.json
│   │   └── changes.json
│   └── 002-4712/
│       ├── task.json
│       ├── process-data.json
│       ├── node-data.json
│       └── changes.json
└── attachments/
[# th:if="${hasFiles}"]    ├── index.json
    └── files/
        └── 7bca9a31…/
            └── Lageplan.pdf[/][# th:unless="${hasFiles}"]    └── index.json[/]
```

## Welche weiteren Dateien gibt es?

| Datei | Inhalt |
| --- | --- |
| [process-instance.json](process-instance.json) | Angaben zum gesamten Vorgang, zum Beispiel Vorgangskennung, Aktenzeichen und Status |
| [history.json](history.json) | Die Aufgaben in der Reihenfolge und mit den Nummern aus dem Protokoll |
| [events.json](events.json) | Einzelne Ereignisse, auch aus früheren Versuchen, eine Aufgabe auszuführen |
| [manifest.json](manifest.json) | Zeitpunkt und Umfang des Exports sowie Angaben, mit denen Sie die Dateien auf Veränderungen prüfen können |

## Technische Hinweise zur Weiterverarbeitung

Wenn Sie nur das Protokoll lesen möchten, können Sie diesen Abschnitt überspringen.

### Vorgang und Aufgaben zuordnen

- In `process-instance.json` steht die Vorgangskennung unter `caseNumber`. Die Aktenzeichen
  finden Sie unter `fileNumbers`. Bei einem Testvorgang steht `test` auf `true`.
- Im Ordnernamen `002-4712` steht `002` für die Nummer im Protokoll (`number`)
  und `4712` für die eindeutige Kennung der Aufgabe (`taskId`). Über `taskId`
  lassen sich Ereignisse und Anlagen einer Aufgabe zuordnen. Ereignisse ohne
  Aufgabe beziehen sich auf den gesamten Vorgang.
- In `task.json` steht der Datenschlüssel des Prozesselements unter `dataKey`.
  Bei erneuter Ausführung verweist `restartForTaskId` auf den vorherigen Versuch.
  Ersetzte Versuche erhalten keinen eigenen Aufgabenordner.

### Änderungen auswerten

`changes.json` vergleicht die Vorgangsdaten mit denen der Aufgabe, die
`previousTaskId` angibt. Für die erste Aufgabe beginnt der Vergleich mit einem
leeren Datenbestand. Bei `available: false` fehlt die Vergleichsgrundlage,
zum Beispiel weil die Aufgabe noch ausgeführt wird oder ohne Ergebnis endete.
Bei `available: true` und einer leeren Liste `changes` sind die verglichenen
Daten gleich.

Im Beispiel zum Veranstaltungsort enthält die Liste `changes` einen Eintrag für das Feld `ort`.

```json
{
  "path": ["veranstaltung", "ort"],
  "kind": "changed",
  "before": "Rathaus",
  "after": "Stadtpark"
}
```

`path` führt hier über `veranstaltung` zum Feld `ort`. Unter `kind` steht,
ob ein Wert hinzugefügt (`added`), entfernt (`removed`) oder geändert (`changed`)
wurde. Listen werden als Ganzes verglichen.

### Umfang und Anlagen prüfen

In `manifest.json` steht unter `exportedAt` der Exportzeitpunkt.
Das Feld `scope` kennzeichnet dieses Paket als [# th:if="${history}"]Verlaufspaket (`History`).[/][# th:unless="${history}"]Vorgangspaket (`Instance`).
Bei `attachmentSelection: true` wurden Anlagen einzeln ausgewählt.[/]

In `attachments/index.json` kennzeichnet `key` die Anlage und `setId` den
zugehörigen Anlagensatz, sofern vorhanden. `path` gibt den Speicherort im
entpackten Paket an. Bei einer ausgelassenen Datei fehlt der Pfad. Der Eintrag
enthält dann einen festen Code (`exclusionCode`) und eine deutsche Erklärung
(`exclusionReason`). Verwenden Sie für die automatische Auswertung den Code.

| Code | Warum fehlt die Datei? |
| --- | --- |
[# th:unless="${history}"]| `NOT_SELECTED` | Die Anlage wurde für diesen Export nicht ausgewählt. |
[/][# th:if="${history}"]| `HISTORY_ONLY` | Im Verlaufspaket sind die Anlagen nur aufgelistet. |
[/]| `PREVIOUS_EXPORT` | Die Anlage ist ein früheres ZIP-Paket aus diesem Vorgang. |

Prosuna gibt den Ordnern und den für den Export erzeugten Dateien im Paket
englische Namen. Das Protokoll ist auf Deutsch. Bezeichnungen, Datenschlüssel
und Angaben aus dem Vorgang bleiben in ihrer ursprünglichen Sprache. Das gilt
auch für die Dateinamen der Anlagen. Im Paket ersetzt Prosuna ungeeignete Zeichen
und kürzt bei Bedarf sehr lange Dateinamen. Den ursprünglichen Namen finden Sie
im Anlagenverzeichnis unter `originalFileName`.

### Welche Angaben aus anderen Systemen sind enthalten?

Fragt der Prozess zum Beispiel eine Adresse bei einem Register ab und übernimmt
sie in die Vorgangsdaten, finden Sie die Adresse in `process-data.json`.
Änderungen daran sehen Sie in `changes.json`. Das gilt auch, wenn der Prozess
die gesamte Antwort als Text übernimmt.

Bei einer HTTP-Abfrage enthält `node-data.json` den Statuscode (`statusCode`).
Unter `request` beschreibt die Datei die Anfrage ohne Inhalt und Zugangsdaten.
Die Kopfzeilen (`headers`), der ursprüngliche Antworttext (`rawBody`) und die
verarbeitete Antwort (`processedResponse`) fehlen in dieser Datei. Bei einem
Versand über FIT-Connect finden Sie unter `request` Angaben zur Einreichung,
ebenfalls ohne Inhalt und Zugangsdaten.

### Was sollte ich vor der Weitergabe prüfen?

Prosuna lässt Laufzeitdaten, Zugriffsschlüssel, interne Speicherpfade und die
Links zur Bezahlseite und zur Statusabfrage aus. Zahlungsstatus und Referenz
bleiben erhalten. Wo Prosuna solche Links oder Schlüssel in Texten oder
Dateinamen erkennt, steht stattdessen `[entfernt]`. Bei rein technischen
Ereignissen kann der Nachrichtentext fehlen.

Prosuna filtert bekannte Felder für Zugangsdaten, etwa `password` und
`access_token`, auch in übernommenen JSON-Antworten. In freien Texten oder
anders benannten Feldern können vertrauliche Angaben stehen. Prüfen Sie
deshalb besonders die Antworten anderer Systeme[# th:if="${hasFiles}"] und die Anlagen. Die Inhalte
der beigefügten Dateien bleiben unverändert[/].

### Dateien auf Veränderungen prüfen

In `manifest.json` steht unter `formatVersion` die Version des Exportformats.
Unter `sha256` finden Sie zu jeder anderen Datei im Paket eine Prüfsumme.
Berechnen Sie die SHA-256-Prüfsumme der entpackten Datei und vergleichen Sie
diese mit dem Eintrag für denselben Dateipfad. Eine Abweichung weist auf eine
veränderte oder beschädigte Datei hin. Die Prüfsummen ersetzen keine digitale
Signatur.
