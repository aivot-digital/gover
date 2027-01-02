# Changelog

## [5.0.0](https://github.com/aivot-digital/gover/compare/v4.5.3...v5.0.0) (TBD)

### Features

* **App:** Upgrade frontend dependencies, including React 19, MUI 9 and MUI X 9.
* **App:** Introduce Vite as the new build tool for the frontend, replacing CRA, to improve the development experience and build performance.
* **System:** Decoupled the frontend, backend and oidc-provider by introducing new configuration variables
* **System:** Added SBOM generation to the build process, providing a Software Bill of Materials for better transparency and security.
* **System:** Implemented a license compliance check in the build process to ensure all dependencies comply with licensing requirements.
* **Backend:** Upgraded most backend maven dependencies to the latest versions
* **Frontend:** Replace JSX.Element type with ReactNode in the frontend codebase.
* **Frontend:** Introduce new app shells with an improved UI/UX for both the customer and staff applications.
* **System:** Replaced Puppet PDF generator with a new generator based on Gotenberg, which supports more engines and is easier to maintain.
* **System:** Reworked the data structure for holding and processing form data.
* **System:** Reworked form versioning system for ease of use.
* **System:** Added data object management to the backend and app.
* **Build-System:** Pre-Release builds are now published to a separate 'gover-next' package.
* **Build-System:** Create separate workflow to build "next" images.
* **System:** Add new prototype for processes.
* **System:** Improve plugin system for better extensibility and maintainability.
* **System:** Add generic storage provider functionality.
* **System:** Render Markdown with one shared policy in the app, mails and PDFs. Raw HTML is shown as text, link targets are limited to web, e-mail, phone and SMS addresses and relative URLs, images are reduced to their alternative text. Tables and footnotes are not supported and appear as text.
* **System:** Insert process data into templates according to how each field is used. In Markdown fields, `{{ }}` shows values as typed and `{! !}` keeps their formatting but shows link targets. Text fields insert values as single lines, AI prompts and payment descriptions as plain text, so names such as `O'Brien & Söhne` are no longer HTML-escaped. Values of Markdown fields arrive as the text readers see, without formatting characters or the backslashes the editor stores, wherever a field only shows text or a variable is inserted „Als Text“; Low-Code can use `_text_v1.fromMarkdown` for the same.
* **System:** Send readable plain text in the text part of mails and to OZG-Cloud instead of Markdown. The mail element outputs its content as Markdown instead of HTML.
* **System:** Escape untrusted text in form PDFs, staff payment tasks, the payment page, AI answers in execution summaries and the HTML error page.
* **System:** Fill only the slots of an HTML template that the template uses.
* **App:** Let customers enter formatted text in forms and form requests with the Markdown field. Customers get a short toolbar with bold, italic and lists and cannot create links. New Markdown fields are limited to 5,000 characters.
* **App:** Limit the rich text editor to what mails, PDFs and the app can show. Underline, superscript, subscript and highlight are no longer available, Markdown the editor cannot edit is shown as a protected part, and opening a field no longer changes its value.
* **App:** Let authors choose whether a variable is inserted into a Markdown field as text or with its formatting. Payment texts and text slots of HTML templates offer the variable picker as well. Identity descriptions no longer offer variables, as they were never filled in.
* **Payment:** Add a required XBezahldienste version setting (1.0.0, 1.1.0 or 1.2.0) to ePayBL, ePay21 and pmPayment connections. It preselects 1.0.0, which connections saved without a version keep using; switch it once the payment provider supports the newer version. Tax rates are sent without trailing zeros, e.g. `19` instead of `19.0000`.
* **Payment:** Move GiroCheckout connections to GiroCheckout 2.0, as the previous GiroCheckout system no longer exists. A required GiroCheckout system setting chooses between GiroCheckout 2.0, which it preselects, and the GiroCheckout 2.0 test system. GiroCheckout payments are recorded with the payment method „Sonstige“, as giropay is no longer available.
* **Payment:** Let GiroCheckout connections start payments on a payment page („Bezahlseite“), where payers choose between several payment methods, or with a single payment method („Bezahlart“) as before. The settings use the GiroCheckout 2.0 terms „Kundennummer“, „Bezahlart-ID“ and „Bezahlseiten-ID“; saved connections keep their values and use „Bezahlart“.
* **Payment:** Stop naming the payment service provider in the payment notes shown to participants, e.g. „ePayBL“, which payers do not know as the operator of the payment.
* **App:** Let staff save the settings of payment, communication and storage providers and data objects when a required field keeps its preselected value.
* **System:** Run AI elements, „HTTP-Schnittstelle aufrufen“, „Daten über FIT-Connect senden“, „Dokument erstellen (PDF)“, the automatic mode of „E-Mail versenden“ and „Anlagen bei Speicheranbieter speichern“ without holding a database connection and the lock on their process instance. Slow requests no longer delay other process work, and staff can lock or terminate the instance meanwhile. Sending an e-mail after its manual review still holds both until the mail server has answered. The history shows the running element as „Wird ausgeführt“ together with its current step, e.g. „Anlagen werden vorbereitet (Anlage 3 von 7)“. If the backend stops during a request, the task fails with „Ergebnis unbekannt“ instead of being repeated automatically. If „HTTP-Schnittstelle aufrufen“ connects but gets no complete response or cannot process or store it, the history asks staff to check the target system before they repeat the task. These elements share the parallel executions that `PROSUNA_PROCESS_EXECUTION_CONCURRENCY` (default 4) allows per backend. Allow the API container at least 45 seconds to stop, as the example Compose files do. Scripts in the configuration of these elements, including the manual mode of „E-Mail versenden“, can only read data, also while staff open or submit the assigned task. They can no longer change attachment sets or data objects or send HTTP POST requests, e.g. to fetch a token for an HTTP request; use an earlier element for this, e.g. „Low-Code ausführen“, whose scripts work as before. A published process version with such a script fails at this element until a corrected process version is published. Instances that already run on the old version keep its elements, so they still fail there after a restart.
  * **Update:** Stop all backends of the previous version before starting the new one; a rolling update is not supported. The previous version cannot read the new task status `Executing` (database value `11`), so it fails to load the history of an instance while one of these elements is running.
  * **Rollback:** Prevent new tasks of all elements that run this way from starting, including form submissions and payment requests, e.g. by blocking access to Prosuna, and keep the new version running until `select count(*) from process_instance_tasks where status = 11` returns `0`. Tasks interrupted earlier end with „Ergebnis unbekannt“ after about five minutes. Stop the new version and run the query again. If it still returns `0`, start the previous version, otherwise start the new version again and wait. The time that the API container gets to stop does not ensure this.
* **System:** Delete the file response that „HTTP-Schnittstelle aufrufen“ or the PDF that „Dokument erstellen (PDF)“ has already stored if its task fails, is interrupted or its result is discarded, and show it only once the task is completed, so a repeated task and later elements never use it.
* **System:** Record in the element data of „Daten über FIT-Connect senden“ under `request` what is sent, without client ID, client secret and content, and stop after five minutes. The history then points out that the submission may still have been delivered. Once the five minutes are over or the task has ended, no further request is sent, neither the repetition of a failed one nor a follow-up that the server asks for, such as a redirect.
* **System:** Record in the element data what „Dokument erstellen (PDF)“, the automatic mode of „E-Mail versenden“ and „Anlagen bei Speicheranbieter speichern“ are about to create, send or store. If the task fails or is interrupted, staff can see the addresses and the subject of the e-mail or the target paths of the files. Running the storage element again overwrites the files at the same paths; nothing is deleted at the target.
* **System:** Stop waiting for the mail server after ten minutes in the automatic mode of „E-Mail versenden“. If the connection is lost during sending, the error message now points out that the e-mail may already have been sent. It also points out if the mail server accepted the e-mail for only some of the addresses. In the manual mode, the open task shows the same warning until the e-mail is sent or the task is closed.
* **System:** Check all entries of „Anlagen bei Speicheranbieter speichern“ before storing the first file, so a missing attachment set, a read-only storage provider or an invalid target path leaves no files at the target. Stop storing further files if the settings of the storage provider change meanwhile, so the files of one task do not end up in different places. Stop storing a single file after one hour. If storing fails, the error message points out that folders and files created earlier remain at the target.
* **System:** Stop reading a file from a storage provider after ten minutes if an e-mail, PDF, HTTP or AI element or a script needs its whole content. A provider that stalled in the middle of a file could otherwise block the execution of other elements.
* **System:** Stop checking a file for viruses and storing it after 30 minutes, also for the attachments of all elements. A virus scanner or storage provider that accepts a connection but reads nothing could otherwise block the execution of other elements. Reading the file again for the storage index counts towards this limit. Storage on the local disk keeps the previous file and no partial one if storing fails. An S3 storage removes the parts of a large file that was not stored completely.
* **System:** Keep the size and the metadata in the storage index consistent with the stored file if several uploads replace the same file at the same time, or if the settings of the storage provider change during an upload. If the provider points to another place by then, the upload fails with a message, and the file of an attachment is deleted at the place that received it. Reject file paths with a percent sign before the upload unless the storage provider replaces it, because such files could not be opened.
* **System:** Send the e-mail notification about an assigned task only after the assignment is stored. Drop it if staff have reassigned or ended the task before the e-mail is handed to the mail server. Record a failed notification as a warning with its own title, so the history no longer shows it as the reason if the task fails as well.
* **System:** Run „Formulareingang“ and „Zahlung anfordern“ in the same way without holding a database connection and the lock on their process instance while Prosuna creates the PDF copy or waits for the payment provider. This includes sending a payment request that staff have checked: they still wait for the result, and if the payment cannot be created or the message cannot be sent, the task stays open with their inputs. Sending it again uses a payment that has already been created. If it is unknown whether the payment was created, staff first confirm that they have checked it at the payment provider. If the connection is lost while they wait, their inputs stay visible, but they can only change or send them again if the task returns to them. New form submissions share the parallel executions of `PROSUNA_PROCESS_EXECUTION_CONCURRENCY`. Scripts in the payment configuration of „Formulareingang“ and in the configuration of „Zahlung anfordern“, e.g. for the price of a payment position, can only read data, also while staff check the request or participants open the payment page with its configured message; scripts within the form work as before. The „Kopie der Angaben“ now shows the submitted values without calculating them again.
  * **Update:** Check the published process versions with these elements. If such a script changes attachment sets or data objects or sends an HTTP POST request, the element fails until a corrected process version is published. For „Formulareingang“, this affects every submission of the form: its instance is created but fails, and restarting it does not help, because it keeps its process version.
* **Payment:** Record a payment before the payment provider is called. The history now names every payment by the „Request-ID“ that the payment provider received (GiroCheckout: `merchantTxId`), so staff can look for it there. It also points out a payment whose outcome is unknown and an earlier payment that can still be paid after a restart. The link of the earlier attempt then no longer offers its open payment, also on a page that is already open, and if it is paid nevertheless, the history shows it. The link of the new attempt, the page of the instance and the submission page then ask people not to pay again and no longer lead to the new payment. The browser that submitted the form also gets the receipt of an earlier form payment there; any other receipt stays with the link of the attempt that was paid. If the earlier payment is confirmed before the new one is requested, no new one is created. If it is confirmed while the new one is being created, nobody is asked to pay the new one, and the task fails or returns to staff, whose next attempt takes over the earlier payment. A payment that is confirmed while the task is still executing is processed immediately afterwards, and participants are not asked to pay it.
* **System:** Store the „Kopie der Angaben“ of a form only once if its task is restarted. If the element fails before the payment is requested, the copy is deleted, and the submission page does not offer it for download until the task has run again. After a later failure, e.g. a cancelled payment, it stays available until the restart replaces it. The submission page can check the status again after a failure and then offers the payment and the copy of the latest attempt.
* **App:** Offer to adapt No-Code expressions that check for the value of an option when this value is changed in the same form, UI definition or preset. Low-Code scripts are not adapted.
* **Payment:** Limit tax rates of payment positions to two decimal places. A published process version that still contains a tax rate with more decimal places fails when the payment is created until a corrected process version is published.
* **System:** Check the extension, content type and content of uploaded files together in forms, tasks, interventions and when starting a process manually. Files that are wrongly named, such as an HTML table saved as `.xls` or a macro-enabled workbook saved as `.xlsx`, are rejected with a hint on what to check. `application/octet-stream` is accepted if the content proves the format. CSV, TXT and Markdown files and password-protected DOCX, XLSX and PPTX files reported with this type are still only accepted if it is listed in `PROSUNA_CONTENT_TYPES`. Formats that an installation added itself are still only checked against `PROSUNA_FILE_EXTENSIONS` and `PROSUNA_CONTENT_TYPES`. An unusual content type that an installation allowed for one of the default formats may no longer be accepted for it.
* **System:** Apply the same check and both lists to files sent to webhooks. Before updating, check which formats connected systems send, and whether each file has an extension and a content type: calls with other files are now rejected with HTTP 406 and no longer start a process instance. The content of files in „Dateien und Medien“ and CSV imports of code lists must match the extension as well. FIT-Connect submissions are still imported if the content of an attachment does not match its extension; the process history names these attachments.
* **App:** Let form authors require that a directly entered email address is confirmed with a one-time code („E-Mail-Adresse bestätigen lassen“) and limit it to certain addresses or domains („Erlaubte E-Mail-Adressen“). If a required identity uses one of these settings, the steps of the form stay hidden until the address is confirmed. The derivation and cost calculation of a form now also reject requests while a required identity is missing.
* **Identity:** Update the attributes of the standard identity providers BundID, BayernID, Mein Unternehmenskonto and Servicekonto Schleswig-Holstein to their current specifications. Mein Unternehmenskonto now also offers the attributes of personal accounts. Only new installations list the new attributes; identity providers of existing installations stay unchanged. The Keycloak setup must provide the same attributes.

## [4.6.3](https://github.com/aivot-digital/gover/compare/v4.6.2...v4.6.3) (2026-11-20)

### Breaking Changes
- **UTF-8 handling of environment variables:** Before updating, check whether `GOVER_SECRETS_KEY` contains non-ASCII characters, such as umlauts or `ß`. If it does, the corrected character decoding changes the effective encryption key, making existing secrets unreadable after the update. Ensure you have their original values available and re-enter the affected secrets after updating.

### Bug Fixes
* **Mail:** Fix non-ASCII sender names in the `From` header of outgoing mails.
* **Reverse Proxy:** Pin Traefik backend network on multi-homed routed services.

### Improvements
* **Services:** Updated patch versions of all services in the docker compose setup.
* **Image:** Updated base image to `eclipse-temurin:21.0.13_9-jre-noble`.
* **Image:** Disabled the JVM Base64 intrinsics (`-XX:-UseBASE64Intrinsics`) for Gover and Keycloak.
* **Backend:** Updated the following backend dependencies:
    * spring-boot to `3.5.16`
    * postgresql to `42.7.14`
    * json to `20260814`
    * java-jwt to `4.6.2`
    * thymeleaf to `3.1.7.RELEASE`
    * flyway to `11.20.3`
    * commons-codec to `1.23.0`


## [4.6.2](https://github.com/aivot-digital/gover/compare/v4.6.1...v4.6.2) (2026-05-05)

### Bug Fixes
* **Destination:** Fix sending disabled and technical fields to the http destination.


## [4.6.1](https://github.com/aivot-digital/gover/compare/v4.6.0...v4.6.1) (2026-04-14)

### Bug Fixes
* **App:** Fix an issue in the PDF template when a payment provider returns an empty payment method.


## [4.6.0](https://github.com/aivot-digital/gover/compare/v4.5.4...v4.6.0) (2026-03-17)

### Bug Fixes
* **App:** Fix issue with restricted url patterns for destinations.

### Features
* **App:** Add a new destination type for OZG-Cloud. Send customer input data as well as attachments.
* **App:** Add a new flag to toggle the confetti effect on form submission.

### Improvements
* **Services:** Updated minor versions of all services in the docker compose setup.
* **Image:** Updated base image to `eclipse-temurin:21.0.10_7-jre`.
* **Backend:** Updated the following backend dependencies:
    * spring-boot to `3.4.13`
    * postgresql to `42.7.9`
    * minio to `8.6.0`
    * altcha-captcha to `1.3.0`
    * graaljs to `24.2.2`
* **Backend:** Fixed a broken dependency in the backend (`okhttp3`).
* **Backend:** Removed outdated references to `javax.annotation` and `org.jetbrains.annotations`

## [4.5.4](https://github.com/aivot-digital/gover/compare/v4.5.3...v4.5.4) (2025-11-13)

### Features
* **Server:** Add uptime check for IdP and API to container entrypoint.
* **Server:** Add support for ePay21 payment provider.

### Bug Fixes
* **Server:** Disable NGINX server tokens to prevent version disclosure.
* **Server:** Consolidate Cache Control headers in NGINX configuration to avoid problems with caching proxies.

## [4.5.3](https://github.com/aivot-digital/gover/compare/v4.5.2...v4.5.3) (2025-08-16)

### Bug Fixes
* **App:** Fix missing data from group containers in replicating lists in the summary view.
* **App:** Fix cached data showing up in the submission details summary view.

## [4.5.2](https://github.com/aivot-digital/gover/compare/v4.5.1...v4.5.2) (2025-07-24)

### Bug Fixes
* **Backend:** Fix issue with broken preset derivation in the backend.

## [4.5.1](https://github.com/aivot-digital/gover/compare/v4.5.0...v4.5.1) (2025-07-22)

### Bug Fixes
* **Payment:** Fix issue with missing context object int the payment quantity calculation low code.
* **Development:** Fix broken keycloak setup in the development environment.
* **Backend:** Upgrade GraalVM to the newest polyglot version.
* **PDF-Print:** Fix issue with empty PDF print not resolving disabled or technical fields correctly.
* **PDF-Print:** Preserve line breaks for multiline text input fields in rendered PDFs.
* **App:** Fix an issue with the sorting in the department memberships list of user profiles.
* **App:** Fix an issue with the sorting of user memberships in the department details view.

## [4.5.0](https://github.com/aivot-digital/gover/compare/v4.4.0...v4.5.0) (2025-06-27)

### Features
* **Dev:** Introduce settings to override visibilities of elements in the ViewDispatcher.
* **App:** New Low-Code introduced, which is modular, powerful, and future-proof. It allows access to APIs, stored secrets, and documents.
* **App:** Editor for the new Low-Code automatically warns of risky references. The previous Low-Code will remain for the time being, with a recommended transition by the end of 2025.
* **App:** Forms can now be pre-filled via a URL link with predefined values. This function is available in the form's admin tools under "Formular vorbefüllen".

### Improvements
* **Forms:** The form editor has been comprehensively revised and restructured for better accessibility and clarity.
* **Forms:** Form design has been refined, with a redesigned heading hierarchy.
* **Forms:** Content in information boxes can now be displayed in two columns to use space more efficiently.
* **Forms:** The element search in the editor has been expanded to allow jumping between results using buttons.
* **Forms:** Form history now saves status changes, such as "published" or "withdrawn," in addition to content changes.
* **Forms:** Heading elements now have a clearer distinction between compact and primary modes, and correct capitalization is used by default.

### Bug Fixes & Optimizations
* **App:** Element IDs are now generated more compactly to save space in links.
* **App:** Structured lists and file elements now correctly interpret a "0" as "unlimited".
* **App:** The process for deleting payment providers and user account providers has been unified.
* **Export:** PDF exports now better support umlauts and list multiple attachments separated by commas.
* **UI:** Minor spelling errors and inconsistent wording in the user interface have been corrected.

## [4.4.0](https://github.com/aivot-digital/gover/compare/v4.3.2...v4.4.0) (2025-05-14)

### Features
* **App:** Revamped user account integration with UI management, supporting OpenID Connect and parallel pre-production/production setups for existing providers (Bund ID, Bayern ID, Mein Unternehmenskonto, Servicekonto SH). Enables integration of custom IdPs via Keycloak User Federation.
* **App:** Implemented Altcha Captcha, an open-source, accessible Proof-of-Work solution for bot protection, integrated centrally without external dependencies.
* **Forms:** Expanded section icon library and introduced a searchable selection component for easier icon discovery.

### Improvements
* **Forms:** Visually redesigned form history with "read more" for long entries and syntax highlighting for JSON changes.
* **Forms:** Enhanced internal form functionality by allowing combination of internal marking with mandatory user account authentication, keeping form step content private while showing general info and section titles publicly.
* **App:** Updated Bund ID and Bayern ID integration to Release 9.
* **App:** Users can now customize the number of entries displayed per page in application processing.
* **App:** Redis in-memory cache status is now displayed in the system status.
* **App:** Authenticated user account in forms is now included in the PDF export.
* **Export:** Prosuna form exports now indicate which information is excluded for technical or data privacy reasons.

### Important Notes
#### User Account Migration Required
Existing user account configurations for BundID, Bayern ID, Mein Unternehmenskonto, and Servicekonto Schleswig-Holstein are incompatible with this release due to significant technical changes. 
Reconfiguration is necessary, potentially causing approximately 2 days of downtime. Please contact support for assistance with this migration process.

## [4.3.2](https://github.com/aivot-digital/gover/compare/v4.3.1...v4.3.2) (2025-04-24)

### Improvements

* **App:** Add config option to specify baseline version for Flyway migrations

## [4.3.1](https://github.com/aivot-digital/gover/compare/v4.3.0...v4.3.1) (2025-04-23)

### Bug Fixes

* **App:** Fix issue with disabled fields not printing in PDF
* **App:** Fix decimal places in tables not working correctly
* **App:** Fix optional values in tables not working correctly
* **App:** Fix display of empty optional values of tables in PDF

## [4.3.0](https://github.com/aivot-digital/gover/compare/v4.2.6...v4.3.0) (2025-04-09)

### Features

* **App:** Enable asynchronous execution of API requests and form operations (validation, visibility, calculations)
* **App:** Introduce secure management of secrets (passwords & API keys), encrypted and context-bound
* **App:** Allow self-configuration of payment providers, including test and production environments
* **App:** Add customizable notification settings per user
* **App:** Redesign UI for settings pages (e.g., users, departments, payment providers) for better usability

### Improvements

* **PDF:** More compact and clearer PDF layout based on form element widths
* **Forms:** Mark forms as internal to hide them from public index (accessible via direct link)
* **Media:** Option to restrict documents and media to internal access only
* **Forms:** Downloadable QR codes for each form entry

### Bug Fixes & Optimizations

* **UI:** Add menu for easier navigation instead of relying on “Back” button
* **Forms:** Display select fields more compactly side by side
* **Media:** Add optional captions to image elements (e.g., for copyright info)
* **Forms:** Improve default FAQ texts for clarity
* **Notifications:** Optimize toast messages for better feedback
* **Email:** Remove base64 attachments from JSON payload to save space
* **History:** Drag & Drop now creates only one history entry instead of two
* **App:** Various minor bug fixes and improvements

### Upcoming

* **Accounts:** Integration of organizational user accounts (e.g., via AD or LDAP)
* **No-Code:** Further expansion of no-code capabilities for complex workflows

## [4.2.6](https://github.com/aivot-digital/gover/compare/v4.2.5...v4.2.6) (2024-10-30)

### Bug Fixes

**App:** Fix min height for code editor
**App:** Fix path for element select
**Server:** Removed test protocol from prosuna export
**Server:** Prevents presets with duplicate names
**Server:** Fix export of payment data
**Server:** Fix typo in department delete message
**Server:** Fix theme id from export
**App:** Fix page size selection for table

## [4.2.5](https://github.com/aivot-digital/gover/compare/v4.2.4...v4.2.5) (2024-08-30)

### Bug Fixes

**Server:** Fix form access without version

## [4.2.4](https://github.com/aivot-digital/gover/compare/v4.2.3...v4.2.4) (2024-08-21)

### Bug Fixes

**Server:** Fix form delete error which results from revision references

## [4.2.3](https://github.com/aivot-digital/gover/compare/v4.2.2...v4.2.3) (2024-07-28)

### Features

* **App:** Add submission id to destination data
* **App:** Add date, place and signature option to pdf print

### Bug Fixes

* **App:** Fix missing error message when uploading assets
* **App:** Fix broken links when referencing assets with special characters in their name
* **App:** Fix broken error page when the clamav service is not available
* **App:** Removed payment details from public form endpoints
* **App:** Removed unnecessary console log when navigating between segments
* **App:** Fix naming of children of duplicated marketplace elements
* **App:** Fix length limits for title and slug when creating forms
* **App:** Fix broken imports when theme is not present in target system
* **App:** Fix title changing in form editor

## [4.2.2](https://github.com/aivot-digital/gover/compare/v4.2.1...v4.2.2) (2024-06-17)

### Features

* **Server:** Add flag for smtp tls requirement
* **Server:** Updated README.md

### Bug Fixes

* **Project:** Fix broken authorization settings in staff realm export
* **Project:** Updated ClamAV version in docker-compose.yml
* **Project:** Fix ePayBL certificate name in docker-compose.yml
* **Project:** Fix Keycloak terminating proxy ssl settings in docker-compose.yml
* **Project:** Fix Traefik setup in docker-compose.yml
* **Project:** Updated Quarkus payload size for Keycloak to support MUK payloads
* **Project:** Removed MinIO setup from docker-compose.yml

## [4.2.1](https://github.com/aivot-digital/gover/compare/v4.2.0...v4.2.1) (2024-06-15)

### Features

* **Server:** Add option for base64 certificate for payment provider ePayBL

## [4.2.0](https://github.com/aivot-digital/gover/compare/v4.1.1...v4.2.0) (2024-06-15)

### Features

* **Server:** giropay is integrated
* **Server:** S3 storage compatibility
* **App:** Autocomplete attributes for browsers can be selected in elements (e.g. the browser can automatically fill in the first name)
* **App:** Improvement of the accessibility of Prosuna forms and support for compliance with accessibility, e.g. through contrast checkers in the themes, references to alt attributes, etc.

## [4.1.1](https://github.com/aivot-digital/gover/compare/v4.1.0...v4.1.1) (2024-05-15)

### Bug Fixes

* **App:** Removed unnecessary feature toggles
* **App:** Fix logo dimensions

## [4.1.0](https://github.com/aivot-digital/gover/compare/v4.0.0...v4.1.0) (2024-05-13)

### Features

* **App:** Add support payment provider ePayBL (XBezahldienste)
* **App:** Add support payment provider pmPayment (XBezahldienste)
* **App:** Extended pdf templating
* **App:** Add support for form printing as pdf for offline submissions
* **App:** Add generic url to load the latest version of a form

### Bug Fixes

* **App:** Added several bug fixes

## [4.0.0](https://github.com/aivot-digital/gover/compare/v3.1.0...v4.0.0) (2024-03-21)

### Features

* **App:** Add Keycloak as the major identity provider
* **App:** Add support for BundID
* **App:** Add support for BayernID
* **App:** Add support for MUK
* **App:** Add support for Servicekonto Schleswig-Holstein
* **App:** Improved asset management
* **App:** Major UI/UX improvements
* **App:** Add dedicated view for submission processing
* **App:** Improved mail reporting
* **Server:** Removed support for API keys

## [3.1.0](https://github.com/aivot-digital/gover/compare/v3.0.1...v3.1.0) (2023-09-22)

### Features

* **App:** Add api key support for the backend endpoints
* **App:** Add versioning to presets


## [3.0.1](https://github.com/aivot-digital/gover/compare/v3.0.0...v3.0.1) (2023-08-02)

### Bug Fixes

* **App:** Fix adding of patch functions in element editor
* **App:** Fix number fields loosing values when revisiting step and blurring input
* **App:** Fix min and max value of number field element

## [3.0.0](https://github.com/aivot-digital/gover/compare/v2.1.8...v3.0.0) (2023-07-29)

### Features

* **App:** Add departments and user roles
* **App:** Add asset management
* **App:** Add theming support
* **App:** Add submission lists for forms

### Bug Fixes

* **App:** Various bug fixes

## [2.1.8](https://github.com/aivot-digital/gover/compare/v2.1.7...v2.1.8) (2023-05-10)

### Bug Fixes

* **App:** Fix timeout for smtp server connection test

## [2.1.7](https://github.com/aivot-digital/gover/compare/v2.1.6...v2.1.7) (2023-05-07)

### Features

* **App:** Add function to test smtp server connection

## [2.1.6](https://github.com/aivot-digital/gover/compare/v2.1.5...v2.1.6) (2023-04-24)

### Bug Fixes

* **App:** Fix users password setting in users list as an admin

## [2.1.5](https://github.com/aivot-digital/gover/compare/v2.1.4...v2.1.5) (2023-04-23)

### Bug Fixes

* **App:** Add missing function for max file size

## [2.1.4](https://github.com/aivot-digital/gover/compare/v2.1.3...v2.1.4) (2023-04-23)

### Features

* **App:** Added destination max size property and file size check

## [2.1.3](https://github.com/aivot-digital/gover/compare/v2.1.2...v2.1.3) (2023-04-10)

### Bug Fixes

* **App:** Fix submit of applications without attachments
* **App:** Removed Hessen favicon
* **App:** Fix email validation on submit page
* **App:** Fix email sending to destination after renaming of destination field
* **App:** Fix missing styling when dragging files over fiel upload element
* **App:** Fix min/max file counter in file upload element
* **App:** Fix min/max counter resetting when disabling multiple files in file input element editor

## [2.1.2](https://github.com/aivot-digital/gover/compare/v2.1.1...v2.1.2) (2023-04-09)

### Bug Fixes

* **App:** Removed unnecessary Prosuna from dashboard tab title


## [2.1.1](https://github.com/aivot-digital/gover/compare/v2.1.0...v2.1.1) (2023-04-08)

### Features

* **App:** Updated file upload element with new styling and validations


## [2.1.0](https://github.com/aivot-digital/gover/compare/v2.0.3...v2.1.0) (2023-04-02)

### Features

* **Project:** Added different ports for customer and staff app in the dev environment
* **Project:** Bump the version for the prosuna jar file
* **App:** Add new element for file uploads

### Bug Fixes

* **App:** Fix auth state handling and prevent incorrect reset on wrong email/password
* **Server:** Exclude ResponseStatusExceptions and AccessDeniedExceptions from admin logging


## [2.0.3](https://github.com/aivot-digital/gover/compare/v2.0.2...v2.0.3) (2023-01-13)

### Bug Fixes

* **Project:** Remove unused dependency minio and fix outdated imports
* **App:** Fix summary displaying invisible container elements (container, replicating container)

## [2.0.2](https://github.com/aivot-digital/gover/compare/v2.0.1...v2.0.2) (2023-01-12)

### Features

* **Server:** Patches for elements are now handled by the sever

### Bug Fixes

* **Server:** Fix warnings during the server startup

## [2.0.1](https://github.com/aivot-digital/gover/compare/v2.0.0...v2.0.1) (2023-01-10)

### Features

* **Project:** Add auto redirect for the admin app. Appending index.html is no longer necessary
* **Project:** Migrate @mui DatePicker from @mui/lab to @mui/x-date-pickers
* **Project:** Remove unused library @mui/lab
* **Project:** Update README.md with new path for the admin app

### Bug Fixes

* **Project:** Fix local development settings


## [2.0.0](https://github.com/aivot-digital/gover/compare/v1.0.6...v2.0.0) (2023-01-05)

### Features

* **Project:** Unify frontend, backend and central repositories into one
* **Project:** Improve Dockerfile
* **Project:** Improve Maven-Setup
* **Project:** Adjust README.md for new project structure, build process and deployment process
* **Server:** Internalize app hosting
* **Server:** Internalize media file hosting
* **App:** Open edit view when adding new departments, presets, links and destinations
* **App:** Add code refresh button to admin tools dialog
* **App:** Remove dysfunctional buttons from admin tools dialog
* **App:** Remove broken expand all button from element tree header
* **App:** Hide FadingPaper-Element on Submit-Page when no data is present

## [1.0.6](https://github.com/aivot-digital/gover/compare/v1.0.5...v1.0.6) (2022-12-27)

### Features

* **Project:** Update the version of dependent repositories

## [1.0.5](https://github.com/aivot-digital/gover/compare/v1.0.4...v1.0.5) (2022-12-27)

### Features

* **Project:** Update the version of dependent repositories

## [1.0.4](https://github.com/aivot-digital/gover/compare/v1.0.3...v1.0.4) (2022-12-16)

### Bug Fixes

* **Project:** Fix Dockerfile

## [1.0.3](https://github.com/aivot-digital/gover/compare/v1.0.2...v1.0.3) (2022-12-16)

### Features

* **Project:** Improve README.md and build files

## [1.0.2](https://github.com/aivot-digital/gover/compare/v1.0.1...v1.0.2) (2022-12-05)

### Features

* **Project:** Upgrade version in readme

## [1.0.1](https://github.com/aivot-digital/gover/compare/v1.0.0...v1.0.1) (2022-11-19)

### Bug Fixes

* **Project:** Fix theming example syntax in README.md

## 1.0.0 (2022-11-19)

### Features

* Initial Version
