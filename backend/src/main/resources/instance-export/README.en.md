# Prosuna case export

[Deutsche Fassung](README.md)

**Start with [history.pdf](history.pdf).** This report shows when each task was
handled and what the results were. The first page shows the case number, the
status and the time of export.
[# th:if="${history}"]
This **history package** lists the attachments in the index.
The files themselves are not included.
[/][# th:if="${!history and !hasFiles}"]
This **case package** contains no attachment files, so there is no
`attachments/files/` folder.
[/][# th:if="${hasFiles and selected}"]
This **case package** includes only the attachments selected for export.
[/][# th:if="${hasFiles and !selected}"]
This **case package** includes all attachments that Prosuna can export.
[/]
The package captures the case as it stood at the time of export. If Prosuna
created the package automatically while processing the case, the report ends
just before the task that triggered the export.

> **Before sharing this package**
>
> Check all files for internal notes and personal information.
> The attachment index may also contain confidential file names.[# th:if="${selected}"]
> It also lists attachments you did not select.[/]
[# th:if="${history}"]
## Where can I find the list of attachments?

Open the [attachment index](attachments/index.json) in a text editor to search
for a file name. If you also need the files, export the case as a **case package**
(Vorgangspaket).
[/][# th:if="${hasFiles}"]
## How do I find an attachment?

1. Extract the ZIP file if you haven't already done so.
2. Open the `attachments` folder, then open `files`.
3. Search for the file name, for example `Lageplan.pdf` (site plan).
   Each attachment has its own folder so you can keep both files even if
   they have the same name.

**Missing a file?** Look for the file name in the [attachment index](attachments/index.json).
The `exclusionReason` field explains why the file was omitted.
Earlier ZIP exports of this case are listed only.
[/][# th:if="${!history and !hasFiles}"]
## Why are there no attachment files?
[# th:if="${hasEntries}"]
The [attachment index](attachments/index.json) contains only earlier ZIP exports
of this case. Prosuna lists them without including the files again.
[/][# th:unless="${hasEntries}"]
There were no attachments for this package at the time of export.
The [attachment index](attachments/index.json) is empty.
[/][/]
## How do I find information about a task?

Suppose you want to check where an event was originally going to take place.
Find the relevant task in the report and note its number. For **task 2**,
open the folder under `tasks` whose name starts with `002-`. Prosuna assigns
the number after the hyphen to identify the task uniquely.

The folder contains four files. The `.json` extension means the information is
stored in a format that other programs can process. You can open these files
in a text editor and search for a word such as “Stadtpark” (city park).

| What do you want to know? | Which file should you open? |
| --- | --- |
| When was the task handled and what happened? | `task.json` contains the status, times and events for this task. |
| What information was available at the time? | `process-data.json` shows the case data recorded for this task, such as the event venue. |
| What was the outcome? | `node-data.json` contains the results of this step, such as an approval decision. |
| What changed since the previous task? | `changes.json` shows which details were added, changed or removed. |

In `changes.json`, look for the old value under `before` and the new one under
`after`. If `before` says “Rathaus” and `after` says “Stadtpark”, the event
moved from the town hall to the city park.

If a task has failed or was aborted, `node-data.json` can show what was meant to
be sent, created or stored, such as the addresses and subject of an e-mail. It
does not show whether this happened.

## How is the package organized?

This example shows a package with two tasks. Numbers and file names in your
package may differ.[# th:if="${hasFiles}"] The folder name for the site plan is shortened here.[/]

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

## What other files are there?

| File | Contents |
| --- | --- |
| [process-instance.json](process-instance.json) | Details of the case as a whole, including the case number, file references and status |
| [history.json](history.json) | Tasks in the same order and with the same numbers as in the report |
| [events.json](events.json) | Individual events, including those from previous attempts to run a task |
| [manifest.json](manifest.json) | The time and scope of the export, plus information you can use to check files for changes |

## Technical notes for processing the data

You can skip this section if you only want to read the report.

### Matching cases and tasks

- In `process-instance.json`, `caseNumber` identifies the case and `fileNumbers`
  lists external file references. For a test case, `test` is set to `true`.
- In the folder name `002-4712`, `002` is the task number in the report
  (`number`) and `4712` is the unique task identifier (`taskId`). Use `taskId`
  to match events and attachments to tasks. Events without a task relate to
  the case as a whole.
- In `task.json`, `dataKey` is the data key of the process node. If the task
  was restarted, `restartForTaskId` points to the previous attempt. Superseded
  attempts do not have their own task folders.

### Reading changes

`changes.json` compares the case data with the data recorded for the task
identified by `previousTaskId`. For the first task, the comparison starts
with an empty data set. If `available: false`, the data needed for comparison
is missing, for example because the task is still running or ended without a
result. If `available: true` and the `changes` list is empty, the data sets
match.

In the venue example, the `changes` list contains an entry for the `ort` field.

```json
{
  "path": ["veranstaltung", "ort"],
  "kind": "changed",
  "before": "Rathaus",
  "after": "Stadtpark"
}
```

Here, `path` leads through `veranstaltung` (event) to `ort` (venue). The
`kind` field indicates whether a value was added (`added`), removed (`removed`)
or changed (`changed`). Lists are compared as a whole.

### Checking the export scope and attachments

In `manifest.json`, `exportedAt` gives the time of export.
The `scope` field identifies this as a [# th:if="${history}"]history package (`History`).[/][# th:unless="${history}"]case package (`Instance`).
If `attachmentSelection: true`, attachments were selected individually.[/]

In `attachments/index.json`, `key` identifies the attachment and `setId`
identifies its attachment set, if any. The `path` field gives the location
of the file in the extracted package. An omitted file has no path. Its entry
provides a stable code (`exclusionCode`) and a German explanation
(`exclusionReason`). Use the code for automated processing.

| Code | Why was the file omitted? |
| --- | --- |
[# th:unless="${history}"]| `NOT_SELECTED` | The attachment was not selected for this export. |
[/][# th:if="${history}"]| `HISTORY_ONLY` | A history package lists attachments without including the files. |
[/]| `PREVIOUS_EXPORT` | The attachment is an earlier ZIP export of this case. |

Prosuna uses English names for the folders and files it creates for this export.
The report is in German. Labels, data keys and case details retain their original
language, as do the names of attachments. Prosuna replaces unsuitable characters
and shortens very long file names if needed. You can find the original name under
`originalFileName` in the attachment index.

### Which details from other systems are included?

If the process looks up an address in a register and saves it as case data,
you can find the address in `process-data.json`. You can see changes to it in
`changes.json`. This also applies if the process saves the entire response as
text.

For HTTP requests, `node-data.json` includes the status code (`statusCode`).
Under `request`, the file describes the request without its content and
credentials. This file omits the response headers (`headers`), the original
response text (`rawBody`) and the processed response (`processedResponse`).
For submissions via FIT-Connect, `request` describes the submission, also
without its content and credentials.

### What should I check before sharing the package?

Prosuna omits runtime data, access keys, internal storage paths and links to
the payment page and payment status service. The payment status and reference
remain available. Where Prosuna recognizes such links or keys in text or file
names, it replaces them with `[entfernt]` (removed). Purely technical events
may have no message text.

Prosuna filters known credential fields such as `password` and `access_token`,
including those in JSON responses saved as case data. Free text and fields
with other names may contain confidential information. Pay particular attention
to responses from other systems[# th:if="${hasFiles}"] and to attachments. The contents of the
attached files remain unchanged[/].

### Checking files for changes

In `manifest.json`, `formatVersion` identifies the export format version.
The `sha256` section contains a checksum for every other file in the package.
Calculate the SHA-256 checksum of the extracted file and compare it with the
entry for the same file path. A mismatch indicates that the file has changed
or is damaged. Checksums do not replace a digital signature.
