package de.aivot.prosuna.backend.plugins.core.v1.nodes.actions;

import com.fasterxml.jackson.annotation.JsonIgnore;
import de.aivot.prosuna.backend.ServerConfiguration;
import de.aivot.prosuna.backend.asset.services.AssetContentResolverService;
import de.aivot.prosuna.backend.core.exceptions.HttpConnectionException;
import de.aivot.prosuna.backend.core.exceptions.HttpResponseTooLargeException;
import de.aivot.prosuna.backend.core.models.HttpServiceHeaders;
import de.aivot.prosuna.backend.core.properties.HttpServiceProperties;
import de.aivot.prosuna.backend.core.services.AuthoredTargetHttpService;
import de.aivot.prosuna.backend.core.services.JsonMapperFactory;
import de.aivot.prosuna.backend.elements.enums.AssetVisibility;
import de.aivot.prosuna.backend.elements.enums.InputMode;
import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.elements.form.input.TextInputElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.ConfigLayoutElement;
import de.aivot.prosuna.backend.elements.models.input.InputModePolicy;
import de.aivot.prosuna.backend.elements.models.input.DynamicTextPolicy;
import de.aivot.prosuna.backend.javascript.models.JavascriptCode;
import de.aivot.prosuna.backend.javascript.services.JavascriptEngineFactoryService;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.plugins.core.CorePlugin;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceAttachmentEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceAttachmentSetEntity;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.process.enums.ProcessNodeExecutionType;
import de.aivot.prosuna.backend.process.enums.ProcessNodeType;
import de.aivot.prosuna.backend.process.enums.ProcessTaskExecutionStep;
import de.aivot.prosuna.backend.process.enums.TemplateOutputFormat;
import de.aivot.prosuna.backend.process.exceptions.*;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionSummaryContext;
import de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown;
import de.aivot.prosuna.backend.process.models.*;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResult;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskCompleted;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeConfigurationValidationContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeDefinitionConfigurationLayoutContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionInitContext;
import de.aivot.prosuna.backend.process.services.*;
import de.aivot.prosuna.backend.process.utils.ProcessHistoryExecutionNotices;
import de.aivot.prosuna.backend.secrets.services.SecretService;
import de.aivot.prosuna.backend.storage.services.StorageService;
import de.aivot.prosuna.backend.utils.MultipartUtils;
import de.aivot.prosuna.backend.utils.NumberUtils;
import de.aivot.prosuna.backend.utils.StringUtils;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.http.client.FilteredHostException;
import org.springframework.boot.ssl.SslBundle;
import org.springframework.boot.ssl.SslBundleKey;
import org.springframework.boot.ssl.SslStoreBundle;
import org.springframework.boot.ssl.pem.PemSslStoreBundle;
import org.springframework.boot.ssl.pem.PemSslStoreDetails;
import org.springframework.core.io.Resource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpMethod;
import org.springframework.http.InvalidMediaTypeException;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.util.CollectionUtils;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.core.JacksonException;
import tools.jackson.dataformat.xml.XmlMapper;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.ConnectException;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.net.http.HttpConnectTimeoutException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;
import javax.net.ssl.SSLHandshakeException;
import javax.xml.stream.XMLStreamException;

import static de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown.text;
import static de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown.section;
import static de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown.safeUrl;
import static de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown.detail;
import static de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown.document;
import static de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown.list;
import static de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown.map;

@Component
public class HttpActionNodeV1 implements ProcessNodeDefinition<HttpActionNodeV1Config> {
    public static final String NODE_KEY = "http_request";

    private static final String SUCCESS_PORT = "success";

    private static final String OUTPUT_NAME_STATUS_CODE = "statusCode";
    private static final String OUTPUT_NAME_HEADERS = "headers";
    private static final String OUTPUT_NAME_RAW_BODY = "rawBody";
    private static final String OUTPUT_NAME_PROCESSED_RESPONSE = "processedResponse";
    private static final String OUTPUT_NAME_FILE_NAME = "fileName";
    private static final String OUTPUT_NAME_MIME_TYPE = "mimeType";
    private static final String OUTPUT_NAME_SIZE_BYTES = "sizeBytes";
    private static final String OUTPUT_NAME_ATTACHMENT_KEY = "attachmentKey";
    private static final String OUTPUT_NAME_STORAGE_PROVIDER_ID = "storageProviderId";
    private static final String OUTPUT_NAME_STORAGE_PATH_FROM_ROOT = "storagePathFromRoot";
    private static final String OUTPUT_NAME_FILES = "files";
    private static final String OUTPUT_HEADERS_TYPE_DEFINITION = "Record<string, Array<string>>";
    private static final String OUTPUT_FILES_TYPE_DEFINITION =
            "Array<{ name: string; originalFileName: string; uri: string; size: number; }>";
    // Diagnostic element data that describes what was actually sent, without header values or contents.
    private static final String NODE_DATA_REQUEST = "request";
    // Session cookies of the target system are no result for later process steps.
    private static final Set<String> UNSTORED_RESPONSE_HEADERS = Set.of("set-cookie", "set-cookie2");
    private static final String DEFAULT_FREE_BODY_CONTENT_TYPE = "text/plain; charset=UTF-8";
    // The mapping of XML webhook bodies, so both turn the same XML into the same structure; it rejects DTDs.
    private static final XmlMapper XML_MAPPER = ServerConfiguration.createXmlMapperBuilder().build();
    private static final Pattern PEM_BLOCK = Pattern.compile("(-----BEGIN [^-]+-----)(.*?)(-----END [^-]+-----)", Pattern.DOTALL);

    private static final Set<String> SUPPORTED_METHODS = Set.of(
            HttpActionNodeV1Config.HTTP_METHOD_OPT_GET,
            HttpActionNodeV1Config.HTTP_METHOD_OPT_POST,
            HttpActionNodeV1Config.HTTP_METHOD_OPT_PUT,
            HttpActionNodeV1Config.HTTP_METHOD_OPT_PATCH,
            HttpActionNodeV1Config.HTTP_METHOD_OPT_DELETE
    );

    private static final Set<String> BODY_METHODS = Set.of(
            HttpActionNodeV1Config.HTTP_METHOD_OPT_POST,
            HttpActionNodeV1Config.HTTP_METHOD_OPT_PUT,
            HttpActionNodeV1Config.HTTP_METHOD_OPT_PATCH
    );

    private static final Set<String> REQUEST_CONTENT_TYPES = Set.of(
            HttpActionNodeV1Config.RequestData.REQUEST_CONTENT_TYPE_OPT_JSON,
            HttpActionNodeV1Config.RequestData.REQUEST_CONTENT_TYPE_OPT_MULTIPARTFORMDATA,
            HttpActionNodeV1Config.RequestData.REQUEST_CONTENT_TYPE_OPT_FORMURLENCODED,
            HttpActionNodeV1Config.RequestData.REQUEST_CONTENT_TYPE_OPT_MANUELL,
            HttpActionNodeV1Config.RequestData.REQUEST_CONTENT_TYPE_OPT_FREIER_INHALT
    );

    private static final Set<String> RESPONSE_BODY_TYPES = Set.of(
            HttpActionNodeV1Config.ResponseConfig.RESPONSE_BODY_TYPE_OPT_JSON,
            HttpActionNodeV1Config.ResponseConfig.RESPONSE_BODY_TYPE_OPT_TEXT,
            HttpActionNodeV1Config.ResponseConfig.RESPONSE_BODY_TYPE_OPT_DATEI,
            HttpActionNodeV1Config.ResponseConfig.RESPONSE_BODY_TYPE_OPT_XML
    );

    private static final String CHECK_BEFORE_REPETITION = "Das Zielsystem kann die Anfrage bereits verarbeitet haben. Prüfen Sie dies, bevor Sie die Aufgabe erneut ausführen.";
    private static final String MULTIPART_ATTACHMENT_FIELD_NAME = "files";
    // For what the timeouts of the client leave out, e.g. resolving the host name.
    private static final Duration CALL_LIMIT_MARGIN = Duration.ofSeconds(10);
    private static final InputModePolicy DYNAMIC_TEXT_INPUT_MODE_POLICY = new InputModePolicy(
            List.of(InputMode.Literal, InputMode.Variable, InputMode.NoCode, InputMode.LowCode),
            InputMode.Literal
    );
    private static final DynamicTextPolicy DYNAMIC_TEXT_POLICY = new DynamicTextPolicy();

    @Value("classpath:/nodes/configs/HttpActionNodeV1Config.json")
    private Resource configResource;

    private final AuthoredTargetHttpService httpService;
    private final HttpServiceProperties httpServiceProperties;
    private final TemplateRenderService templateRenderService;
    private final JavascriptEngineFactoryService javascriptEngineFactoryService;
    private final ProcessInstanceAttachmentService processInstanceAttachmentService;
    private final ProcessInstanceAttachmentSetService processInstanceAttachmentSetService;
    private final StorageService storageService;
    private final SecretService secretService;
    private final AssetContentResolverService assetContentResolverService;

    public HttpActionNodeV1(AuthoredTargetHttpService httpService,
                            HttpServiceProperties httpServiceProperties,
                            TemplateRenderService templateRenderService,
                            JavascriptEngineFactoryService javascriptEngineFactoryService,
                            ProcessInstanceAttachmentService processInstanceAttachmentService,
                            ProcessInstanceAttachmentSetService processInstanceAttachmentSetService,
                            StorageService storageService,
                            SecretService secretService,
                            AssetContentResolverService assetContentResolverService) {
        this.httpService = httpService;
        this.httpServiceProperties = httpServiceProperties;
        this.templateRenderService = templateRenderService;
        this.javascriptEngineFactoryService = javascriptEngineFactoryService;
        this.processInstanceAttachmentService = processInstanceAttachmentService;
        this.processInstanceAttachmentSetService = processInstanceAttachmentSetService;
        this.storageService = storageService;
        this.secretService = secretService;
        this.assetContentResolverService = assetContentResolverService;
    }

    @Nonnull
    @Override
    public String generateExecutionSummary(@Nonnull ProcessNodeExecutionSummaryContext<HttpActionNodeV1Config> context) {
        var summary = new ExecutionSummaryMarkdown(context);
        var configuration = context.configurationOfExecutingNode();
        var endpoint = summary.metadata("endpoint");
        var url = endpoint == null ? safeUrl(configuration.url) : endpoint.toString();
        var code = summary.data(OUTPUT_NAME_STATUS_CODE);
        var category = code instanceof Number number ? switch (number.intValue() / 100) {
            case 2 -> "Erfolgreiche HTTP-Antwort";
            case 3 -> "Weiterleitung";
            case 4 -> "Fehler bei der Anfrage";
            case 5 -> "Fehler beim angesprochenen Server";
            default -> "Information";
        } : "";
        var attachmentKey = StringUtils.toNullableTrimmedString(summary.data(OUTPUT_NAME_ATTACHMENT_KEY));
        // Only executions that recorded their request show it; older ones keep their former summary.
        var request = map(summary.data(NODE_DATA_REQUEST));
        var recorded = !request.isEmpty();
        return "Die HTTP-Schnittstelle wurde" + summary.completedAt() + " aufgerufen."
                + section("Endpunkt", url)
                + (recorded ? detail("Anfrage", describeRequest(request)) : "")
                + (recorded ? detail("Gesendete HTTP-Header", joined(list(request.get("headerNames")), null)) : "")
                + (recorded ? detail("Gesendete Anlagen", joined(list(request.get("attachments")), "fileName")) : "")
                + section("HTTP-Statuscode", text(code) + (category.isEmpty() ? "" : " (" + category + ")"))
                + (recorded ? detail("Antwortformat (Content-Type)", responseContentType(summary.data(OUTPUT_NAME_HEADERS))) : "")
                + (recorded && attachmentKey == null ? detail("Verarbeitetes Ergebnis", describeProcessedResult(configuration)) : "")
                + (attachmentKey == null ? "" : section("Antwortanlage", document(attachmentKey, "Antwortanlage ansehen")))
                + detail("Dateiname", summary.data(OUTPUT_NAME_FILE_NAME))
                + detail("Dateityp (MIME-Typ)", summary.data(OUTPUT_NAME_MIME_TYPE))
                + detail("Dateigröße in Bytes", summary.data(OUTPUT_NAME_SIZE_BYTES))
                + detail("Kurzbeschreibung", context.thisNode().getDescription());
    }

    @Nonnull
    private static String describeRequest(@Nonnull Map<?, ?> request) {
        var method = Objects.toString(request.get("method"), "");
        var contentType = request.get("contentType");
        var size = request.get("bodySizeBytes");
        if (contentType == null && size == null) {
            return method + " ohne Anfrageinhalt";
        }

        var parts = new ArrayList<String>();
        parts.add(method);
        if (contentType != null) {
            parts.add(contentType.toString());
        }
        if (size != null) {
            parts.add(size + " Bytes");
        }
        return String.join(", ", parts);
    }

    /**
     * @param key the entry key of map items, or {@code null} for plain values
     */
    @Nullable
    private static String joined(@Nonnull List<?> items, @Nullable String key) {
        var values = items
                .stream()
                .map(item -> key == null ? item : map(item).get(key))
                .filter(Objects::nonNull)
                .map(Object::toString)
                .toList();
        return values.isEmpty() ? null : String.join(", ", values);
    }

    @Nullable
    private static Object responseContentType(@Nullable Object headers) {
        for (var entry : map(headers).entrySet()) {
            if (org.springframework.http.HttpHeaders.CONTENT_TYPE.equalsIgnoreCase(entry.getKey().toString())) {
                var values = list(entry.getValue());
                return values.isEmpty() ? entry.getValue() : values.getFirst();
            }
        }
        return null;
    }

    @Nullable
    private static String describeProcessedResult(@Nonnull HttpActionNodeV1Config configuration) {
        var responseType = configuration.responseConfig == null ? null : StringUtils.toNullableTrimmedString(configuration.responseConfig.responseBodyType);
        return switch (responseType == null ? HttpActionNodeV1Config.ResponseConfig.RESPONSE_BODY_TYPE_OPT_TEXT : responseType) {
            case HttpActionNodeV1Config.ResponseConfig.RESPONSE_BODY_TYPE_OPT_JSON -> "Antwortdaten aus JSON in den Elementdaten";
            case HttpActionNodeV1Config.ResponseConfig.RESPONSE_BODY_TYPE_OPT_XML -> "Antwortdaten aus XML als JSON-Struktur in den Elementdaten";
            case HttpActionNodeV1Config.ResponseConfig.RESPONSE_BODY_TYPE_OPT_TEXT -> "Antworttext in den Elementdaten";
            default -> null;
        };
    }

    @Nonnull
    @Override
    public String getComponentKey() {
        return NODE_KEY;
    }

    @Nonnull
    @Override
    public String getComponentVersion() {
        return "1.0.0";
    }

    @Nonnull
    @Override
    public String getParentPluginKey() {
        return CorePlugin.PLUGIN_KEY;
    }

    @Nonnull
    @Override
    public ProcessNodeType getType() {
        return ProcessNodeType.Action;
    }

    @Override
    public boolean runsOutsideTransaction() {
        return true;
    }

    @Nonnull
    @Override
    public ProcessNodeExecutionType[] getExecutionTypes() {
        return new ProcessNodeExecutionType[]{ProcessNodeExecutionType.Automatic};
    }

    @Nonnull
    @Override
    public String getName() {
        return "HTTP-Schnittstelle aufrufen";
    }

    @Nonnull
    @Override
    public String getAbstract() {
        return "Ruft eine HTTP-Schnittstelle auf, übermittelt bei Bedarf Daten und stellt die Antwort im Vorgang bereit.";
    }

    @Nonnull
    @Override
    public String getDescription() {
        return """
                # Wofür verwenden Sie dieses Prozesselement?

                Verbinden Sie einen Vorgang mit einem Fachsystem oder einem anderen Dienst, der eine HTTP-Schnittstelle bereitstellt. Sie können dort Informationen abrufen oder Daten aus dem Vorgang übermitteln und die Antwort in weiteren Schritten verwenden.

                # Was richten Sie ein?

                Geben Sie die Adresse der HTTP-Schnittstelle an und wählen Sie die vom Zielsystem verlangte HTTP-Methode. Parameter für die Adresse tragen Sie unter „URL-Parameter“ ein; Prosuna kodiert Namen und Werte dabei, auch wenn sie Leerzeichen, Umlaute oder Sonderzeichen enthalten.

                Falls ein Zugang erforderlich ist, richten Sie Basic mit Nutzername und gespeichertem Passwort oder einen Bearer-Token ein. Einen festen Token hinterlegen Sie als gespeichertes Geheimnis, einen Token aus einem vorherigen Schritt fügen Sie über eine Variable ein. Verlangt das Zielsystem ein Client-Zertifikat, wählen Sie unter „Client-Zertifikat“ eine private .p12- oder .pfx-Datei oder ein PEM-Zertifikat aus „Dateien und Medien“ und das Geheimnis mit dem Passwort oder dem privaten Schlüssel. Zusätzliche HTTP-Header ergänzen Sie gesondert, vertrauliche Werte wie API-Schlüssel unter „HTTP-Header aus Geheimnissen“.

                Für POST, PUT und PATCH wählen Sie das Format des Anfrageinhalts. Als JSON senden Sie alle Vorgangsdaten, die Angaben unter einem Vorgangsdatenpfad oder mit Low-Code zusammengestellte Daten. Mit „Freier Inhalt mit Low-Code“ erstellt ein Low-Code-Skript den Inhalt als Text, zum Beispiel ein XML-Dokument. Für JSON und freien Inhalt können Sie den Content-Type festlegen. Bei Formulardaten legen Sie Feldnamen und Werte fest. Mit „Formulardaten mit Dateien (Multipart)“ übertragen Sie vollständige Anlagensätze unter dem Feldnamen „files“ oder unter eigenen Feldnamen, bei Bedarf zusammen mit Formularfeldern. „Ohne Anfrageinhalt“ sendet keine Daten im Anfragekörper. GET und DELETE werden hier ebenfalls ohne Anfrageinhalt ausgeführt.

                Tragen Sie die zugelassenen HTTP-Statuscodes ein, zum Beispiel 200 oder 201. Legen Sie anschließend fest, ob die Antwort als JSON, XML, Text oder Datei verarbeitet werden soll. Für eine Datei geben Sie den gewünschten Namen einschließlich Dateiendung an.

                # Was passiert bei der Ausführung?

                Prosuna setzt die benötigten Angaben aus dem Vorgang ein, sendet die Anfrage und wartet auf die Antwort. Der Vorgangsverlauf zeigt währenddessen den aktuellen Schritt. Sie können den Vorgang in dieser Zeit sperren oder beenden. Zuerst prüft Prosuna den Statuscode. Danach werden JSON-Antworten eingelesen, XML-Antworten in eine JSON-Struktur umgewandelt und Textantworten als Text übernommen. Eine als Datei empfangene Antwort wird als Anlage zum Vorgang gespeichert.

                Wenn der Statuscode zugelassen ist und die Antwort verarbeitet werden konnte, setzt Prosuna den Vorgang über „Antwort verarbeitet“ fort. Andernfalls schlägt die Aufgabe fehl, ebenso bei einem Verbindungsfehler. Für diesen Schritt entsteht keine Mitarbeitendenaufgabe.

                # Welches Ergebnis steht danach bereit?

                In den Elementdaten stehen der HTTP-Statuscode und die Antwortheader bereit; Set-Cookie-Header speichert Prosuna nicht. Bei JSON-, XML- und Textantworten stehen dort zusätzlich der Antworttext und die Antwortdaten. Bei einer Datei stehen stattdessen Angaben zur gespeicherten Anlage und ein Dateiverweis bereit.

                Unter „request“ hält Prosuna in den Elementdaten fest, was gesendet wurde: Methode, Protokoll, Host und Port der Adresse, die Namen der URL-Parameter und Header, Feldnamen von Formulardaten, Content-Type und Größe des Anfrageinhalts sowie Namen und Größen der übertragenen Anlagen. Den Pfad der Adresse, die Werte von Headern und URL-Parametern und den Anfrageinhalt selbst speichert Prosuna dort nicht, weil sie Zugangsdaten oder personenbezogene Daten enthalten können. Prosuna speichert diese Angaben unmittelbar vor dem Senden. Sie liegen deshalb auch vor, wenn die Aufgabe danach fehlschlägt, und belegen allein nicht, dass das Zielsystem die Anfrage erhalten hat.

                Die Ergebnisse werden nicht automatisch in die Vorgangsdaten übernommen. Weitere Prozesselemente können die Elementdaten verwenden. Der Vorgangsverlauf zeigt als Endpunkt Protokoll, Host und Port der Adresse, außerdem Methode, Format und Größe der Anfrage, die Namen der gesendeten Header und Anlagen, den HTTP-Statuscode, das Antwortformat und wo das verarbeitete Ergebnis bereitsteht.

                # Wie sieht ein Beispiel aus?

                Ein Fachsystem soll die Angaben zur Person erhalten. Sie wählen POST, das Format JSON, die Quelle „Ausgewählte Vorgangsdaten“ und den Vorgangsdatenpfad „person“. Die Schnittstelle antwortet mit 201 und einer JSON-Antwort mit der externen Kennung. Wenn Sie 201 zugelassen haben, stellt Prosuna die Antwort in den Elementdaten für den nächsten Schritt bereit.

                # Was ist zu beachten?

                Die Einstellungen müssen zu den Vorgaben der angesprochenen Schnittstelle passen. Ein zugelassener HTTP-Statuscode bedeutet nicht automatisch, dass die gewünschte fachliche Bearbeitung im Zielsystem abgeschlossen ist. Prüfen Sie bei Bedarf die Antwortdaten in einem nachfolgenden Schritt.

                Ein Bearer-Token muss bei der Ausführung gültig sein. Dieses Element beschafft oder erneuert ihn nicht selbst und unterstützt keine Anmeldeabläufe nach OAuth oder mit JWT. Selbst signierte Serverzertifikate werden nicht unterstützt.

                Weiterleitungen des Zielsystems folgt Prosuna nur, wenn Sie weder HTTP-Header aus Geheimnissen noch ein Client-Zertifikat verwenden, damit diese Zugangsdaten nicht an eine andere Adresse gelangen. Andernfalls gilt der Statuscode der Weiterleitung, zum Beispiel 301 oder 302, als Antwort. Tragen Sie in diesem Fall die endgültige Adresse der Schnittstelle ein.

                Prosuna wiederholt einen fehlgeschlagenen Aufruf nicht automatisch. War das Zielsystem vorübergehend nicht erreichbar, starten Sie die fehlgeschlagene Aufgabe neu. Wenn die Aufgabe nach dem Absenden fehlschlägt oder der Vorgangsverlauf „Ergebnis unbekannt“ zeigt, kann die Anfrage im Zielsystem bereits eine Änderung ausgelöst haben. Prüfen Sie das Ergebnis dort, bevor Sie einen solchen Aufruf wiederholen. Eine bereits gespeicherte Antwortdatei löscht Prosuna, wenn die Aufgabe fehlschlägt oder ihr Ergebnis nicht übernommen wird.

                Low-Code-Skripte in der Konfiguration dieses Prozesselements können Daten nur lesen. Führen Sie Änderungen an Anlagensätzen und Datenobjekten sowie HTTP-POST-Anfragen aus Skripten, zum Beispiel zum Abrufen eines Tokens, in einem vorherigen Prozesselement aus.

                Adressen, die auf den Prosuna-Server selbst, auf Link-Local-Adressen wie Metadatendienste von Cloud-Anbietern oder auf andere besondere Netze verweisen, sind gesperrt, auch als Ziel einer Weiterleitung. Adressen in privaten Netzen bleiben erreichbar. Antworten, die nicht als Datei gespeichert werden, liest Prosuna bis zu einer vom Betrieb festgelegten Größe, standardmäßig 10 MB. Für Dateien gilt die Größenbeschränkung des Speicheranbieters für Anlagen. Die Wartezeiten für Verbindungsaufbau und Antwort gelten für alle HTTP-Aufrufe gemeinsam.

                Beim Export eines Prozesses werden gespeicherte Geheimnisse, Header aus Geheimnissen und das Client-Zertifikat nicht übernommen. Wählen Sie sie nach dem Import neu aus.
                """;
    }

    @Nonnull
    @Override
    public Class<HttpActionNodeV1Config> getNodeConfigurationClass() {
        return HttpActionNodeV1Config.class;
    }

    @Nonnull
    @Override
    @JsonIgnore
    public ConfigLayoutElement getConfigurationLayout(@Nonnull ProcessNodeDefinitionConfigurationLayoutContext context) throws ResponseException {
        var layout = loadConfigLayoutFromResource(configResource);

        // This legacy node loads its layout from a static resource instead of its annotated configuration class.
        // Keep dynamic execution opt-in in Java so the trusted policy remains visible next to the node behavior.
        for (var fieldId : List.of(
                HttpActionNodeV1Config.URL_FIELD_ID,
                HttpActionNodeV1Config.BearerAuthConfig.BEARER_TOKEN_FIELD_ID
        )) {
            layout.findChild(fieldId, TextInputElement.class)
                    .ifPresent(field -> field.setInputModePolicy(DYNAMIC_TEXT_INPUT_MODE_POLICY));
        }

        for (var fieldId : List.of(
                HttpActionNodeV1Config.URL_FIELD_ID,
                HttpActionNodeV1Config.BearerAuthConfig.BEARER_TOKEN_FIELD_ID,
                HttpActionNodeV1Config.ResponseConfig.RESPONSE_FILE_NAME_FIELD_ID
        )) {
            layout.findChild(fieldId, TextInputElement.class)
                    .ifPresent(field -> field.setDynamicTextPolicy(DYNAMIC_TEXT_POLICY));
        }

        return layout;
    }

    @Nonnull
    @Override
    public List<ProcessNodePort> getPorts(@Nonnull HttpActionNodeV1Config configuration) {
        return List.of(
                new ProcessNodePort(
                        SUCCESS_PORT,
                        "Antwort verarbeitet",
                        "Der Vorgang wird hier fortgesetzt, wenn der Statuscode zugelassen ist und die Antwort wie festgelegt verarbeitet wurde."
                )
        );
    }

    @Nonnull
    @Override
    public List<ProcessNodeOutput> getOutputs() {
        return List.of(
                new ProcessNodeOutput(OUTPUT_NAME_STATUS_CODE, "HTTP-Statuscode", "Der Statuscode der HTTP-Antwort.", "number"),
                new ProcessNodeOutput(OUTPUT_NAME_HEADERS, "Antwortheader", "Die Header der HTTP-Antwort mit ihren jeweiligen Werten, ohne Set-Cookie.", OUTPUT_HEADERS_TYPE_DEFINITION),
                new ProcessNodeOutput(OUTPUT_NAME_RAW_BODY, "Antworttext", "Der als Text gelesene Antwortinhalt bei JSON-, XML- und Textantworten.", "string | null"),
                new ProcessNodeOutput(OUTPUT_NAME_PROCESSED_RESPONSE, "Antwortdaten", "Der eingelesene JSON-Wert, die in eine JSON-Struktur umgewandelte XML-Antwort beziehungsweise der Antworttext. Eine zusätzliche Nachbearbeitung findet hier nicht statt.", "unknown"),
                new ProcessNodeOutput(OUTPUT_NAME_FILE_NAME, "Dateiname der Antwortanlage", "Der Dateiname der gespeicherten Antwortanlage.", "string | null"),
                new ProcessNodeOutput(OUTPUT_NAME_MIME_TYPE, "Dateityp (MIME-Typ)", "Der von der Schnittstelle angegebene Dateityp der Antwortdatei; ohne Angabe wird application/octet-stream verwendet.", "string | null"),
                new ProcessNodeOutput(OUTPUT_NAME_SIZE_BYTES, "Dateigröße in Bytes", "Die Größe der gespeicherten Antwortdatei in Bytes.", "number | null"),
                new ProcessNodeOutput(OUTPUT_NAME_ATTACHMENT_KEY, "Anlagenschlüssel", "Der Schlüssel der gespeicherten Anlage.", "string | null"),
                new ProcessNodeOutput(OUTPUT_NAME_STORAGE_PROVIDER_ID, "Speicheranbieter-ID", "Die ID des Speicheranbieters der gespeicherten Anlage.", "number | null"),
                new ProcessNodeOutput(OUTPUT_NAME_STORAGE_PATH_FROM_ROOT, "Speicherpfad", "Der Speicherpfad der gespeicherten Anlage.", "string | null"),
                new ProcessNodeOutput(OUTPUT_NAME_FILES, "Dateiverweise", "Eine Liste mit dem Dateiverweis auf die gespeicherte Antwortanlage. Bei JSON-, XML- und Textantworten bleibt diese Liste leer.", OUTPUT_FILES_TYPE_DEFINITION)
        );
    }

    @Nonnull
    @Override
    public ProcessNodeDefinitionMetadata getMetadata(@Nonnull ProcessNodeEntity processNodeEntity,
                                                     @Nonnull HttpActionNodeV1Config configuration,
                                                     @Nonnull ProcessNodeDefinitionMetadata previousMetadata) {
        if (HttpActionNodeV1Config.ResponseConfig.RESPONSE_BODY_TYPE_OPT_DATEI.equals(configuration.responseConfig.responseBodyType)) {
            return ProcessNodeDefinitionMetadata
                    .reuse(previousMetadata)
                    .addForwardedAttachmentSet(
                            processNodeEntity.getDataKey(),
                            StringUtils.isNotNullOrEmpty(configuration.responseConfig.responseFileName)
                                    ? configuration.responseConfig.responseFileName
                                    : Objects.requireNonNullElse(processNodeEntity.getName(), "HTTP-Anfrage"),
                            null,
                            false,
                            processNodeEntity
                    );
        }

        return previousMetadata;
    }

    @Nonnull
    @Override
    public AuthoredElementValues cleanConfigurationForExport(@Nonnull AuthoredElementValues configuration) {
        configuration.remove(HttpActionNodeV1Config.BasicAuthConfig.PASSWORD_SECRET_KEY_FIELD_ID);
        configuration.remove(HttpActionNodeV1Config.BearerSecretAuthConfig.BEARER_TOKEN_SECRET_KEY_FIELD_ID);
        configuration.remove(HttpActionNodeV1Config.CLIENT_CERTIFICATE_ASSET_KEY_FIELD_ID);
        configuration.remove(HttpActionNodeV1Config.CLIENT_CERTIFICATE_SECRET_KEY_FIELD_ID);
        // The rows only make sense with their secrets, which belong to this installation.
        configuration.remove(HttpActionNodeV1Config.AdditionalSettings.SECRET_HEADERS_FIELD_ID);
        return configuration;
    }

    @Nullable
    @Override
    public Map<String, List<String>> validateConfiguration(@Nonnull ProcessNodeConfigurationValidationContext<HttpActionNodeV1Config> context) {
        var requestData = context.configuration().requestData;
        if (requestData == null || !CollectionUtils.isEmpty(requestData.requestFormFields)) {
            return null;
        }

        // The layout cannot require the form fields itself, because files alone are a complete multipart request.
        var requestContentType = normalizeRequestContentType(requestData.requestContentType);
        if (HttpActionNodeV1Config.RequestData.REQUEST_CONTENT_TYPE_OPT_FORMURLENCODED.equals(requestContentType)) {
            return Map.of(HttpActionNodeV1Config.RequestData.REQUEST_FORM_FIELDS_FIELD_ID, List.of("Geben Sie mindestens ein Formularfeld an."));
        }
        if (HttpActionNodeV1Config.RequestData.REQUEST_CONTENT_TYPE_OPT_MULTIPARTFORMDATA.equals(requestContentType)
                && CollectionUtils.isEmpty(requestData.requestFormAttachmentSetDataKeys)
                && CollectionUtils.isEmpty(requestData.requestFormAttachmentParts)) {
            return Map.of(HttpActionNodeV1Config.RequestData.REQUEST_FORM_FIELDS_FIELD_ID, List.of("Geben Sie mindestens ein Formularfeld an oder wählen Sie Anlagensätze aus."));
        }
        return null;
    }

    @Override
    public ProcessNodeExecutionResult init(@Nonnull ProcessNodeExecutionInitContext<HttpActionNodeV1Config> context) throws ProcessNodeExecutionException {
        var configuration = context.getConfigurationOfExecutingNode();
        var method = normalizeMethod(configuration.httpMethod);
        if (!SUPPORTED_METHODS.contains(method)) {
            throw new ProcessNodeExecutionExceptionInvalidConfiguration("Die HTTP-Methode %s wird nicht unterstützt.", StringUtils.quote(configuration.httpMethod));
        }

        var uri = buildUri(context, configuration);
        var headers = buildHeaders(context, configuration);
        var responseType = normalizeResponseBodyType(configuration.responseConfig);
        var allowedStatusCodes = parseAllowedStatusCodes(configuration.responseConfig);
        var clientCertificate = loadClientCertificate(configuration);
        var maxResponseBytes = resolveMaxResponseBytes(responseType);
        // Basic and bearer credentials need no exception, because the client drops Authorization on another origin.
        var sendsOtherCredentials = clientCertificate != null
                || (configuration.additionalSettings != null && !CollectionUtils.isEmpty(configuration.additionalSettings.secretHeaders));

        var readTimeoutSeconds = httpServiceProperties.getReadTimeoutSeconds();

        // After a redirect, the first server has already received the request, whatever happens to the next one.
        var redirected = new AtomicBoolean();
        ResponseEntity<byte[]> response;
        PreparedRequest request;
        try {
            request = prepareRequest(context, configuration, method, uri, headers);
            requireValidHeaderValues(request.headers());
            response = context.runExternalCall(
                    Map.of(NODE_DATA_REQUEST, request.snapshot()),
                    ProcessTaskExecutionStep.WaitingForResponse,
                    CALL_LIMIT_MARGIN
                            .plusSeconds(httpServiceProperties.getConnectionTimeoutSeconds())
                            // The client waits without a limit for 0, so a day only ends requests that hang.
                            .plus(readTimeoutSeconds == 0 ? Duration.ofDays(1) : Duration.ofSeconds(readTimeoutSeconds)),
                    () -> httpService.request(
                            HttpMethod.valueOf(method),
                            uri,
                            request.body(),
                            request.headers(),
                            maxResponseBytes,
                            clientCertificate,
                            sendsOtherCredentials ? null : () -> redirected.set(true)
                    )
            );
        } catch (HttpResponseTooLargeException e) {
            throw new ProcessNodeExecutionExceptionIO(
                    e,
                    "Die Antwort der HTTP-Schnittstelle ist größer als die zulässigen %s. " + CHECK_BEFORE_REPETITION,
                    formatMegabytes(maxResponseBytes)
            ).setHistoryDetails(ProcessHistoryExecutionNotices.DETAILS);
        } catch (HttpConnectionException e) {
            var filteredHost = findCause(e, FilteredHostException.class);
            if (filteredHost != null) {
                var blocked = new ProcessNodeExecutionExceptionInvalidConfiguration(
                        e,
                        "Die Adresse %s ist für HTTP-Aufrufe aus Prozessen gesperrt, weil sie auf den Prosuna-Server selbst oder ein besonderes Netz verweist. Der Betrieb kann Adressbereiche mit PROSUNA_HTTP_ALLOWED_ADDRESSES freigeben.",
                        StringUtils.quote(filteredHost.getHost())
                );
                throw redirected.get() ? ProcessHistoryExecutionNotices.withAdvice(blocked, CHECK_BEFORE_REPETITION) : blocked;
            }
            // Without a connection, the target system cannot have received the request.
            if (!redirected.get() && (findCause(e, ConnectException.class) != null
                    || findCause(e, HttpConnectTimeoutException.class) != null
                    || findCause(e, SSLHandshakeException.class) != null)) {
                // The two-argument overload drops the cause; use the cause-preserving formatted overload.
                throw new ProcessNodeExecutionExceptionIO(
                        e,
                        "%s",
                        "Bei der Kommunikation mit der HTTP-Schnittstelle ist ein Fehler aufgetreten."
                );
            }
            throw new ProcessNodeExecutionExceptionIO(
                    e,
                    "%s",
                    "Bei der Kommunikation mit der HTTP-Schnittstelle ist ein Fehler aufgetreten. " + CHECK_BEFORE_REPETITION
            ).setHistoryDetails(ProcessHistoryExecutionNotices.DETAILS);
        } catch (InterruptedException | TimeoutException e) {
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            throw new ProcessNodeExecutionExceptionIO(
                    e,
                    "%s",
                    "Die HTTP-Anfrage wurde unterbrochen. Das Zielsystem kann sie bereits verarbeitet haben. Prüfen Sie dies, bevor Sie die Aufgabe erneut ausführen."
            ).setHistoryDetails(ProcessHistoryExecutionNotices.DETAILS);
        } catch (ProcessNodeExecutionException e) {
            throw e;
        } catch (Exception e) {
            var failure = new ProcessNodeExecutionExceptionUnknown(
                    e,
                    "Die HTTP-Anfrage konnte nicht vorbereitet oder ausgeführt werden."
            );
            throw redirected.get() ? ProcessHistoryExecutionNotices.withAdvice(failure, CHECK_BEFORE_REPETITION) : failure;
        }

        ProcessNodeExecutionResult result;
        try {
            context.reportStep(ProcessTaskExecutionStep.ProcessingResponse);
            result = handleResponse(context, responseType, allowedStatusCodes, uri, response, request.snapshot());
        } catch (ProcessNodeExecutionException e) {
            // With a client error, the target system says that it rejected the request.
            if (response.getStatusCode().is4xxClientError() && !redirected.get()) throw e;
            throw ProcessHistoryExecutionNotices.withAdvice(e, CHECK_BEFORE_REPETITION);
        } catch (RuntimeException e) {
            throw ProcessHistoryExecutionNotices.withAdvice(new ProcessNodeExecutionExceptionUnknown(
                    e,
                    "Die Antwort der HTTP-Schnittstelle konnte nicht verarbeitet werden."
            ), CHECK_BEFORE_REPETITION);
        }
        // The history shows this address, so it leaves out the path, which can hold the credential of a webhook.
        result.setRuntimeData(ExecutionSummaryMarkdown.withMetadata(result.getRuntimeData(),
                Map.of("endpoint", safeUrl(origin(uri)))));
        return result;
    }

    /**
     * @param body     what the HTTP client serializes, or {@code null} for a request without a body
     * @param snapshot the element data entry that records what was sent
     */
    private record PreparedRequest(@Nullable Object body,
                                   @Nonnull HttpServiceHeaders headers,
                                   @Nonnull Map<String, Object> snapshot) {
    }

    @Nonnull
    private PreparedRequest prepareRequest(@Nonnull ProcessNodeExecutionInitContext<HttpActionNodeV1Config> context,
                                           @Nonnull HttpActionNodeV1Config configuration,
                                           @Nonnull String method,
                                           @Nonnull URI uri,
                                           @Nonnull HttpServiceHeaders headers) throws Exception {
        var requestData = configuration.requestData;
        if (!BODY_METHODS.contains(method) || requestData == null) {
            return prepared(method, uri, null, headers, null, List.of(), List.of());
        }

        var requestContentType = normalizeRequestContentType(requestData.requestContentType);
        if (!REQUEST_CONTENT_TYPES.contains(requestContentType)) {
            throw new ProcessNodeExecutionExceptionInvalidConfiguration(
                    "Der Datentyp für ausgehende Daten %s wird nicht unterstützt.",
                    StringUtils.quote(requestData.requestContentType)
            );
        }

        return switch (requestContentType) {
            case HttpActionNodeV1Config.RequestData.REQUEST_CONTENT_TYPE_OPT_JSON -> {
                var contentType = resolveBodyContentType(requestData, HttpServiceHeaders.APPLICATION_JSON);
                var payload = encodeText(buildJsonBody(context, requestData), contentType);
                yield prepared(method, uri, payload, headers, contentType, List.of(), List.of());
            }
            case HttpActionNodeV1Config.RequestData.REQUEST_CONTENT_TYPE_OPT_FORMURLENCODED -> {
                var payload = buildFormUrlEncodedBody(context, requestData);
                yield prepared(method, uri, payload, headers, MediaType.APPLICATION_FORM_URLENCODED, List.of(), List.of());
            }
            case HttpActionNodeV1Config.RequestData.REQUEST_CONTENT_TYPE_OPT_MULTIPARTFORMDATA -> {
                var formFields = buildFormFields(context, requestData);
                if (!CollectionUtils.isEmpty(requestData.requestFormAttachmentSetDataKeys)
                        || !CollectionUtils.isEmpty(requestData.requestFormAttachmentParts)) {
                    context.reportStep(ProcessTaskExecutionStep.PreparingAttachments);
                }
                var attachments = new ArrayList<Map<String, Object>>();
                var payload = buildMultipartBody(context, requestData, formFields, attachments).build();
                yield prepared(method, uri, payload, headers, MediaType.MULTIPART_FORM_DATA, attachments, List.copyOf(formFields.keySet()));
            }
            case HttpActionNodeV1Config.RequestData.REQUEST_CONTENT_TYPE_OPT_FREIER_INHALT -> {
                var contentType = resolveBodyContentType(requestData, DEFAULT_FREE_BODY_CONTENT_TYPE);
                var payload = encodeText(buildFreeBody(context, requestData), contentType);
                yield prepared(method, uri, payload, headers, contentType, List.of(), List.of());
            }
            case HttpActionNodeV1Config.RequestData.REQUEST_CONTENT_TYPE_OPT_MANUELL ->
                    prepared(method, uri, null, headers, null, List.of(), List.of());
            default -> throw new ProcessNodeExecutionExceptionInvalidConfiguration("Der Datentyp für ausgehende Daten ist ungültig.");
        };
    }

    /**
     * Records the request without its contents: header values, the body and every part of the URL except its origin
     * can hold credentials or personal data. The body is described by its size, form fields and attachments by their names.
     *
     * @param contentType the type from the configuration of the body, or {@code null} without a body. A header can
     *                    also set a Content-Type, but its value may come from a secret, so it is not recorded.
     */
    @Nonnull
    private static PreparedRequest prepared(@Nonnull String method,
                                            @Nonnull URI uri,
                                            @Nullable Object body,
                                            @Nonnull HttpServiceHeaders headers,
                                            @Nullable MediaType contentType,
                                            @Nonnull List<Map<String, Object>> attachments,
                                            @Nonnull List<String> formFieldNames) {
        var requestHeaders = contentType == null ? headers : withContentType(headers, contentType);
        var headerNames = new ArrayList<String>();
        requestHeaders.forEach((name, value) -> headerNames.add(name));

        var snapshot = new LinkedHashMap<String, Object>();
        snapshot.put("method", method);
        snapshot.put("origin", origin(uri));
        snapshot.put("queryParameterNames", queryParameterNames(uri));
        snapshot.put("headerNames", headerNames);
        snapshot.put("contentType", contentType == null ? null : contentType.toString());
        if (body instanceof byte[] bytes) {
            snapshot.put("bodySizeBytes", bytes.length);
        } else if (body instanceof String text) {
            snapshot.put("bodySizeBytes", text.getBytes(StandardCharsets.UTF_8).length);
        } else {
            snapshot.put("bodySizeBytes", null);
        }
        snapshot.put("formFieldNames", formFieldNames);
        snapshot.put("attachments", attachments);
        return new PreparedRequest(body, requestHeaders, snapshot);
    }

    @Nonnull
    private static HttpServiceHeaders withContentType(@Nonnull HttpServiceHeaders headers,
                                                      @Nonnull MediaType contentType) {
        return HttpServiceHeaders
                .create()
                .with(headers)
                .withContentType(contentType.toString());
    }

    /**
     * The JDK client rejects such values with a message that quotes them, which the history and the log would store.
     */
    private static void requireValidHeaderValues(@Nonnull HttpServiceHeaders headers) throws ProcessNodeExecutionExceptionInvalidConfiguration {
        var invalidHeaderNames = new ArrayList<String>();
        headers.forEach((name, value) -> {
            if (value.chars().anyMatch(character -> character > 255 || character == 127 || (character < ' ' && character != '\t'))) {
                invalidHeaderNames.add(name);
            }
        });
        if (!invalidHeaderNames.isEmpty()) {
            throw new ProcessNodeExecutionExceptionInvalidConfiguration(
                    "Der Wert des HTTP-Headers %s enthält Zeichen, die in HTTP-Headern nicht zulässig sind. Prüfen Sie den Wert oder das gewählte Geheimnis.",
                    StringUtils.quote(invalidHeaderNames.getFirst())
            );
        }
    }

    @Nonnull
    private static MediaType resolveBodyContentType(@Nonnull HttpActionNodeV1Config.RequestData requestData,
                                                    @Nonnull String defaultContentType) throws ProcessNodeExecutionExceptionInvalidConfiguration {
        var configuredContentType = StringUtils.toNullableTrimmedString(requestData.requestBodyContentType);
        try {
            return MediaType.parseMediaType(configuredContentType == null ? defaultContentType : configuredContentType);
        } catch (InvalidMediaTypeException e) {
            throw new ProcessNodeExecutionExceptionInvalidConfiguration(
                    e,
                    "Der Content-Type %s ist ungültig. Geben Sie ihn zum Beispiel als „application/xml“ an.",
                    StringUtils.quote(configuredContentType)
            );
        }
    }

    /**
     * Encodes the body in the charset of its Content-Type, or in UTF-8. Bytes keep the HTTP client from choosing
     * ISO-8859-1 for text types without a charset.
     */
    @Nonnull
    private static byte[] encodeText(@Nonnull String text, @Nonnull MediaType contentType) throws ProcessNodeExecutionExceptionInvalidConfiguration {
        var charset = contentType.getCharset() != null ? contentType.getCharset() : StandardCharsets.UTF_8;
        // String.getBytes would replace such characters with "?" and send altered data.
        if (!charset.newEncoder().canEncode(text)) {
            throw new ProcessNodeExecutionExceptionInvalidConfiguration(
                    "Der Anfrageinhalt enthält Zeichen, die sich im Zeichensatz %s nicht darstellen lassen. Geben Sie im Content-Type einen anderen Zeichensatz an, zum Beispiel UTF-8.",
                    charset.name()
            );
        }
        return text.getBytes(charset);
    }

    @Nonnull
    private String buildFreeBody(@Nonnull ProcessNodeExecutionInitContext<HttpActionNodeV1Config> context,
                                 @Nonnull HttpActionNodeV1Config.RequestData requestData) throws Exception {
        var result = evaluateRequestCode(context, requestData.requestBodyLowCode);
        if (result == null) {
            return "";
        }
        if (!(result instanceof String text)) {
            throw new ProcessNodeExecutionExceptionInvalidDataType(
                    "Das Low-Code-Skript für den Anfrageinhalt muss einen Text zurückgeben, zum Beispiel ein XML-Dokument als Zeichenkette."
            );
        }
        return text;
    }

    @Nullable
    private static String origin(@Nonnull URI uri) {
        try {
            return new URI(uri.getScheme(), null, uri.getHost(), uri.getPort(), null, null, null).toString();
        } catch (Exception e) {
            return null;
        }
    }

    @Nonnull
    private static List<String> queryParameterNames(@Nonnull URI uri) {
        var rawQuery = uri.getRawQuery();
        if (StringUtils.isNullOrEmpty(rawQuery)) {
            return List.of();
        }

        var names = new ArrayList<String>();
        for (var parameter : rawQuery.split("&")) {
            // Without "=", the parameter can itself be the credential of a webhook address.
            if (!parameter.contains("=")) {
                continue;
            }
            var rawName = parameter.split("=", 2)[0];
            try {
                names.add(URLDecoder.decode(rawName, StandardCharsets.UTF_8));
            } catch (IllegalArgumentException e) {
                names.add(rawName);
            }
        }
        return names;
    }

    private long resolveMaxResponseBytes(@Nonnull String responseType) {
        var maxResponseBytes = httpServiceProperties.getMaxResponseSize().toBytes();
        if (HttpActionNodeV1Config.ResponseConfig.RESPONSE_BODY_TYPE_OPT_DATEI.equals(responseType)) {
            // A file response becomes an attachment, so the limit of the storage provider for attachments applies.
            var maxFileBytes = processInstanceAttachmentService.getEffectiveMaxFileSizeInBytes();
            return maxFileBytes > 0 ? maxFileBytes : maxResponseBytes;
        }
        return maxResponseBytes;
    }

    @Nonnull
    private static String formatMegabytes(long bytes) {
        return NumberUtils.formatGermanNumber(bytes / (1024d * 1024d), 0, 2) + " MB";
    }

    @Nullable
    private static <T extends Throwable> T findCause(@Nonnull Throwable error, @Nonnull Class<T> type) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (type.isInstance(cause)) {
                return type.cast(cause);
            }
        }
        return null;
    }

    @Nullable
    private SslBundle loadClientCertificate(@Nonnull HttpActionNodeV1Config configuration) throws ProcessNodeExecutionException {
        var assetKey = StringUtils.toNullableTrimmedString(configuration.clientCertificateAssetKey);
        if (assetKey == null) {
            return null;
        }

        byte[] content;
        try {
            // A PKCS#12 file holds the private key, so only private assets qualify.
            content = assetContentResolverService.resolveContent(assetKey, AssetVisibility.Private, "Das Client-Zertifikat");
        } catch (ResponseException e) {
            throw new ProcessNodeExecutionExceptionInvalidConfiguration(e, "%s", e.getTitle());
        }

        var secretKey = StringUtils.toNullableTrimmedString(configuration.clientCertificateSecretKey);
        try {
            SslBundle bundle;
            if (isPem(content)) {
                var privateKey = readSecretValue(
                        secretKey,
                        "Wählen Sie das gespeicherte Geheimnis mit dem privaten Schlüssel zum Client-Zertifikat aus.",
                        "Der private Schlüssel zum Client-Zertifikat konnte nicht gelesen werden."
                );
                var details = PemSslStoreDetails
                        .forCertificates(new String(content, StandardCharsets.UTF_8))
                        .withPrivateKey(normalizePem(privateKey));
                bundle = SslBundle.of(new PemSslStoreBundle(details, null));
            } else {
                var password = secretKey == null ? "" : readSecretValue(
                        secretKey,
                        "Wählen Sie das gespeicherte Geheimnis mit dem Passwort des Client-Zertifikats aus.",
                        "Das Passwort des Client-Zertifikats konnte nicht gelesen werden."
                );
                var keyStore = KeyStore.getInstance("PKCS12");
                keyStore.load(new ByteArrayInputStream(content), password.toCharArray());
                bundle = SslBundle.of(SslStoreBundle.of(keyStore, password, null), SslBundleKey.of(password));
            }
            // Builds the key material now, so a wrong password or key is reported before the request.
            bundle.createSslContext();
            return bundle;
        } catch (ProcessNodeExecutionException e) {
            throw e;
        } catch (Exception ignored) {
            // Not kept as the cause: Spring's message quotes a secret or file without complete PEM markers.
            throw new ProcessNodeExecutionExceptionInvalidConfiguration(
                    "Das Client-Zertifikat konnte nicht gelesen werden. Prüfen Sie die Datei und das gewählte Geheimnis mit dem Passwort oder privaten Schlüssel."
            );
        }
    }

    private static boolean isPem(@Nonnull byte[] content) {
        return new String(content, 0, Math.min(content.length, 64), StandardCharsets.US_ASCII)
                .stripLeading()
                .startsWith("-----BEGIN ");
    }

    /**
     * The value field of a stored secret holds one line, so a pasted PEM key may arrive without its line breaks.
     */
    @Nonnull
    private static String normalizePem(@Nonnull String pem) {
        var matcher = PEM_BLOCK.matcher(pem);
        var normalized = new StringBuilder();
        while (matcher.find()) {
            normalized
                    .append(matcher.group(1)).append('\n')
                    .append(matcher.group(2).replaceAll("\\s+", "")).append('\n')
                    .append(matcher.group(3)).append('\n');
        }
        return normalized.isEmpty() ? pem : normalized.toString();
    }

    @Nonnull
    private ProcessNodeExecutionResult handleResponse(@Nonnull ProcessNodeExecutionInitContext<HttpActionNodeV1Config> context,
                                                      @Nonnull String responseType,
                                                      @Nonnull Set<Integer> allowedStatusCodes,
                                                      @Nonnull URI requestUri,
                                                      @Nonnull ResponseEntity<byte[]> response,
                                                      @Nonnull Map<String, Object> requestSnapshot) throws ProcessNodeExecutionException {
        var statusCode = response.getStatusCode().value();
        var headers = copyHeaders(response.getHeaders());

        // Checked before the body is read, so an error page in another format reports the status, not a parser error.
        if (!allowedStatusCodes.contains(statusCode)) {
            throw new ProcessNodeExecutionExceptionIO(
                    new ExternalServiceResponseException(decodeResponseBody(response)),
                    "Die HTTP-Schnittstelle hat mit dem Statuscode %d geantwortet. Für diese Aufgabe sind folgende Statuscodes zugelassen: %s.",
                    statusCode,
                    allowedStatusCodes.stream().sorted().map(String::valueOf).toList()
            );
        }

        if (HttpActionNodeV1Config.ResponseConfig.RESPONSE_BODY_TYPE_OPT_DATEI.equals(responseType)) {
            var metadata = createBaseMetadata(statusCode, headers, null, null);

            byte[] responseBytes = response.getBody() != null ? response.getBody() : new byte[0];
            // PostgreSQL cannot store NUL characters, which the target system can send in an encoded file name.
            String fileName = resolveResponseFileName(context, response, responseBytes, requestUri).replace("\0", "");
            String mimeType = resolveResponseMimeType(response);

            ProcessInstanceAttachmentEntity attachment;
            try {
                attachment = processInstanceAttachmentService.create(
                        new ProcessInstanceAttachmentSetEntity()
                                .setName(fileName)
                                .setDataKey(context.getThisNode().getDataKey())
                                .setProcessInstanceId(context.getThisProcessInstance().getId())
                                .setProcessInstanceTaskId(context.getThisTask().getId()),
                        ProcessInstanceAttachmentEntity.of(
                                fileName,
                                1,
                                context.getThisProcessInstance().getId(),
                                context.getThisTask().getId(),
                                responseBytes
                        )
                );
            } catch (ResponseException | RuntimeException e) {
                throw new ProcessNodeExecutionExceptionUnknown(
                        e,
                        "Die als Datei empfangene HTTP-Antwort konnte nicht als Anlage zum Vorgang gespeichert werden."
                );
            }

            metadata.put(OUTPUT_NAME_FILE_NAME, fileName);
            metadata.put(OUTPUT_NAME_MIME_TYPE, mimeType);
            metadata.put(OUTPUT_NAME_SIZE_BYTES, responseBytes.length);
            metadata.put(OUTPUT_NAME_ATTACHMENT_KEY, attachment.getKey());
            metadata.put(OUTPUT_NAME_STORAGE_PROVIDER_ID, attachment.getStorageProviderId());
            metadata.put(OUTPUT_NAME_STORAGE_PATH_FROM_ROOT, attachment.getStoragePathFromRoot());
            try {
                metadata.put(OUTPUT_NAME_FILES, List.of(FileUploadMultipartInputService.buildAttachmentItem(attachment, responseBytes.length)));
            } catch (ResponseException e) {
                throw new ProcessNodeExecutionExceptionUnknown(
                        e,
                        "Der Dateiverweis für die als Datei empfangene HTTP-Antwort konnte nicht bereitgestellt werden."
                );
            }
            metadata.put(NODE_DATA_REQUEST, requestSnapshot);

            return ProcessNodeExecutionResultTaskCompleted.of(SUCCESS_PORT)
                    .setNodeData(metadata);
        }

        String rawBody;
        Object processedResponse;
        try {
            rawBody = HttpActionNodeV1Config.ResponseConfig.RESPONSE_BODY_TYPE_OPT_XML.equals(responseType)
                    ? decodeXmlResponseBody(response)
                    : decodeResponseBody(response);
            processedResponse = parseResponseBody(responseType, rawBody, response);
        } catch (JacksonException | XMLStreamException e) {
            throw new ProcessNodeExecutionExceptionInvalidDataType(
                    e,
                    "Die Antwort der HTTP-Schnittstelle konnte nicht als %s verarbeitet werden.",
                    responseTypeLabel(responseType)
            );
        }

        var metadata = createBaseMetadata(statusCode, headers, rawBody, processedResponse);
        metadata.put(NODE_DATA_REQUEST, requestSnapshot);
        return ProcessNodeExecutionResultTaskCompleted
                .of(SUCCESS_PORT)
                .setNodeData(metadata);
    }

    @Nonnull
    private URI buildUri(@Nonnull ProcessNodeExecutionInitContext<HttpActionNodeV1Config> context,
                         @Nonnull HttpActionNodeV1Config configuration) throws ProcessNodeExecutionException {
        var renderedUrl = configuration.url;
        if (StringUtils.isNullOrEmpty(renderedUrl)) {
            throw new ProcessNodeExecutionExceptionMissingValue("Geben Sie die Zieladresse (URL) für den HTTP-Aufruf an.");
        }

        var queryParameters = buildQueryParameters(context, configuration.queryParameters);
        try {
            var builder = UriComponentsBuilder.fromUriString(renderedUrl.trim());
            for (var parameter : queryParameters) {
                builder.queryParam(encodeQueryComponent(parameter.getKey()), encodeQueryComponent(parameter.getValue()));
            }
            var uri = builder
                    .build(true)
                    .toUri();
            // The JDK client rejects an address without a valid host name with a message that quotes the whole URL.
            if (uri.getHost() != null) {
                return uri;
            }
        } catch (Exception ignored) {
            // Not kept as the cause: its message quotes the path or the query, which can hold credentials.
        }
        throw new ProcessNodeExecutionExceptionInvalidConfiguration(
                "Die Zieladresse (URL) für den HTTP-Aufruf ist ungültig. Prüfen Sie Protokoll und Hostnamen und ob Leerzeichen und Sonderzeichen kodiert sind."
        );
    }

    @Nonnull
    private List<Map.Entry<String, String>> buildQueryParameters(@Nonnull ProcessNodeExecutionInitContext<HttpActionNodeV1Config> context,
                                                                 @Nullable List<Map<String, Object>> rows) throws ProcessNodeExecutionException {
        var parameters = new ArrayList<Map.Entry<String, String>>();
        if (rows == null) {
            return parameters;
        }

        for (var row : rows) {
            if (row == null) {
                continue;
            }

            var name = interpolateNullable(context, readRowValue(row, "name"), TemplateOutputFormat.SingleLineText);
            if (StringUtils.isNullOrEmpty(name)) {
                throw new ProcessNodeExecutionExceptionInvalidConfiguration("Geben Sie für jeden URL-Parameter einen Parameternamen an.");
            }

            var value = interpolateNullable(context, readRowValue(row, "value"), TemplateOutputFormat.SingleLineText);
            parameters.add(Map.entry(name.trim(), value == null ? "" : value));
        }

        return parameters;
    }

    @Nonnull
    private static String encodeQueryComponent(@Nonnull String value) {
        // %20 instead of the form encoding's +, which servers that follow RFC 3986 strictly would keep as a plus sign.
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }

    @Nonnull
    private HttpServiceHeaders buildHeaders(@Nonnull ProcessNodeExecutionInitContext<HttpActionNodeV1Config> context,
                                            @Nonnull HttpActionNodeV1Config configuration) throws ProcessNodeExecutionException {
        var headers = HttpServiceHeaders.create();
        addAdditionalHeaders(context, headers, configuration.additionalSettings);
        addSecretHeaders(headers, configuration.additionalSettings);
        addAuthenticationHeader(context, headers, configuration);
        return headers;
    }

    private void addSecretHeaders(@Nonnull HttpServiceHeaders headers,
                                  @Nullable HttpActionNodeV1Config.AdditionalSettings additionalSettings) throws ProcessNodeExecutionException {
        if (additionalSettings == null || additionalSettings.secretHeaders == null) {
            return;
        }

        for (var header : additionalSettings.secretHeaders) {
            if (header == null) {
                continue;
            }

            var name = StringUtils.toNullableTrimmedString(header.name);
            if (name == null) {
                throw new ProcessNodeExecutionExceptionInvalidConfiguration("Geben Sie für jeden HTTP-Header aus einem Geheimnis einen Headernamen an.");
            }

            var value = readSecretValue(
                    header.secretKey,
                    "Wählen Sie für den HTTP-Header %s das gespeicherte Geheimnis aus.".formatted(StringUtils.quote(name)),
                    "Das gespeicherte Geheimnis für den HTTP-Header %s konnte nicht gelesen werden.".formatted(StringUtils.quote(name))
            );
            headers.with(name, value.trim());
        }
    }

    private void addAdditionalHeaders(@Nonnull ProcessNodeExecutionInitContext<HttpActionNodeV1Config> context,
                                      @Nonnull HttpServiceHeaders headers,
                                      @Nullable HttpActionNodeV1Config.AdditionalSettings additionalSettings) {
        if (additionalSettings == null || additionalSettings.additionalHeaders == null) {
            return;
        }

        for (var row : additionalSettings.additionalHeaders) {
            if (row == null) {
                continue;
            }

            // Header names and values must stay on one line.
            var key = interpolateNullable(context, readRowValue(row, "field"), TemplateOutputFormat.SingleLineText);
            if (StringUtils.isNullOrEmpty(key)) {
                continue;
            }

            var value = interpolateNullable(context, readRowValue(row, "value"), TemplateOutputFormat.SingleLineText);
            headers.with(key.trim(), value == null ? "" : value);
        }
    }

    private void addAuthenticationHeader(@Nonnull ProcessNodeExecutionInitContext<HttpActionNodeV1Config> context,
                                         @Nonnull HttpServiceHeaders headers,
                                         @Nonnull HttpActionNodeV1Config configuration) throws ProcessNodeExecutionException {
        var authMethod = StringUtils.toNullableTrimmedString(configuration.authMethod);
        if (authMethod == null) {
            return;
        }

        switch (authMethod) {
            case HttpActionNodeV1Config.AUTH_METHOD_OPT_BASIC_NUTZERNAME_UND_PASSWORT -> {
                var basicAuthConfig = configuration.basicAuthConfig;
                if (basicAuthConfig == null) {
                    throw new ProcessNodeExecutionExceptionInvalidConfiguration("Geben Sie den Nutzernamen und das gespeicherte Passwort für die Basic-Authentifizierung an.");
                }

                var username = basicAuthConfig.username;
                if (StringUtils.isNullOrEmpty(username)) {
                    throw new ProcessNodeExecutionExceptionMissingValue("Geben Sie den Nutzernamen für die Basic-Authentifizierung an.");
                }

                var password = readSecretValue(
                        basicAuthConfig.passwordSecretKey,
                        "Wählen Sie das gespeicherte Geheimnis mit dem Passwort für die Basic-Authentifizierung aus.",
                        "Das gespeicherte Passwort für die Basic-Authentifizierung konnte nicht gelesen werden."
                );
                headers.withBasicAuth(username.trim(), password);
            }
            case HttpActionNodeV1Config.AUTH_METHOD_OPT_BEARER_HEADERTOKEN -> {
                var bearerAuthConfig = configuration.bearerAuthConfig;
                if (bearerAuthConfig == null) {
                    throw new ProcessNodeExecutionExceptionInvalidConfiguration("Geben Sie den Bearer-Token für den Zugang zur HTTP-Schnittstelle an.");
                }

                var bearerToken = bearerAuthConfig.bearerToken;
                if (StringUtils.isNullOrEmpty(bearerToken)) {
                    throw new ProcessNodeExecutionExceptionMissingValue("Geben Sie den Bearer-Token für den Zugang zur HTTP-Schnittstelle an.");
                }

                headers.withAuthorizationBearer(bearerToken.trim());
            }
            case HttpActionNodeV1Config.AUTH_METHOD_OPT_BEARER_GEHEIMNIS -> {
                var bearerSecretAuthConfig = configuration.bearerSecretAuthConfig;
                var bearerToken = readSecretValue(
                        bearerSecretAuthConfig == null ? null : bearerSecretAuthConfig.bearerTokenSecretKey,
                        "Wählen Sie das gespeicherte Geheimnis mit dem Bearer-Token aus.",
                        "Der gespeicherte Bearer-Token konnte nicht gelesen werden."
                );
                if (bearerToken.isBlank()) {
                    throw new ProcessNodeExecutionExceptionMissingValue("Das gespeicherte Geheimnis für den Bearer-Token ist leer.");
                }
                headers.withAuthorizationBearer(bearerToken.trim());
            }
            default -> throw new ProcessNodeExecutionExceptionInvalidConfiguration(
                    "Die Authentifizierungsmethode %s wird nicht unterstützt.",
                    StringUtils.quote(authMethod)
            );
        }
    }

    /**
     * @param missingMessage    the complete message if no secret is selected
     * @param unreadableMessage the complete message if the secret cannot be decrypted
     */
    @Nonnull
    private String readSecretValue(@Nullable String rawSecretKey,
                                   @Nonnull String missingMessage,
                                   @Nonnull String unreadableMessage) throws ProcessNodeExecutionException {
        var secretKeyString = StringUtils.toNullableTrimmedString(rawSecretKey);
        if (secretKeyString == null) {
            throw new ProcessNodeExecutionExceptionMissingValue("%s", missingMessage);
        }

        UUID secretKey;
        try {
            secretKey = UUID.fromString(secretKeyString);
        } catch (IllegalArgumentException e) {
            throw new ProcessNodeExecutionExceptionInvalidConfiguration(
                    e,
                    "Der Geheimnis-Schlüssel %s ist ungültig.",
                    StringUtils.quote(secretKeyString)
            );
        }

        var secret = secretService
                .retrieve(secretKey)
                .orElseThrow(() -> new ProcessNodeExecutionExceptionInvalidConfiguration(
                        "Das Geheimnis mit dem Schlüssel %s wurde nicht gefunden.",
                        StringUtils.quote(secretKeyString)
                ));

        try {
            return secretService.decrypt(secret);
        } catch (Exception e) {
            throw new ProcessNodeExecutionExceptionUnknown(e, "%s", unreadableMessage);
        }
    }

    @Nonnull
    private String buildJsonBody(@Nonnull ProcessNodeExecutionInitContext<HttpActionNodeV1Config> context,
                                 @Nonnull HttpActionNodeV1Config.RequestData requestData) throws Exception {
        var jsonConfig = requestData.requestContentTypeJsonConfig;
        if (jsonConfig == null) {
            throw new ProcessNodeExecutionExceptionInvalidConfiguration("Legen Sie fest, welche Daten als JSON-Anfrageinhalt gesendet werden sollen.");
        }

        var jsonSource = StringUtils.toNullableTrimmedString(jsonConfig.requestJsonSource);
        if (Objects.equals(jsonSource, HttpActionNodeV1Config.RequestData.RequestContentTypeJsonConfig.REQUEST_JSON_SOURCE_OPT_ALLE_VORGANGSDATEN)) {
            return JsonMapperFactory
                    .getInstance()
                    .writeValueAsString(context.getCurrentProcessExecutionData().getProcessData());
        }

        if (Objects.equals(jsonSource, HttpActionNodeV1Config.RequestData.RequestContentTypeJsonConfig.REQUEST_JSON_SOURCE_OPT_LOWCODE)) {
            return JsonMapperFactory
                    .getInstance()
                    .writeValueAsString(normalizeJsonCompatible(evaluateRequestCode(context, jsonConfig.requestJsonLowCode)));
        }

        if (jsonSource != null && !Objects.equals(jsonSource, HttpActionNodeV1Config.RequestData.RequestContentTypeJsonConfig.REQUEST_JSON_SOURCE_OPT_VORGANGSDATEN)) {
            throw new ProcessNodeExecutionExceptionInvalidConfiguration(
                    "Die JSON-Datenquelle %s wird nicht unterstützt.",
                    StringUtils.quote(jsonSource)
            );
        }

        var payload = resolveConfiguredProcessDataValue(context, jsonConfig.requestJsonProcessDataKey);
        return JsonMapperFactory
                .getInstance()
                .writeValueAsString(payload);
    }

    @Nullable
    private Object resolveConfiguredProcessDataValue(@Nonnull ProcessNodeExecutionInitContext<HttpActionNodeV1Config> context,
                                                     @Nullable String rawProcessDataKey) throws ProcessNodeExecutionException {
        var processDataKey = normalizeProcessDataKey(rawProcessDataKey);
        if (processDataKey == null) {
            throw new ProcessNodeExecutionExceptionMissingValue("Geben Sie den Vorgangsdatenpfad für den JSON-Anfrageinhalt an.");
        }

        if (processDataKey.isEmpty()) {
            return context.getCurrentProcessExecutionData().getProcessData();
        }

        Object value;
        try {
            value = ProcessDataValueUtils.resolveProcessDataValue(
                    context.getCurrentProcessExecutionData(),
                    processDataKey
            );
        } catch (IllegalArgumentException e) {
            throw new ProcessNodeExecutionExceptionInvalidConfiguration(
                    e,
                    "Der Vorgangsdatenpfad %s für den JSON-Anfrageinhalt ist ungültig.",
                    StringUtils.quote(rawProcessDataKey)
            );
        }

        // Sending null would hide a missing value from the target system and from the history.
        if (value == null) {
            throw new ProcessNodeExecutionExceptionMissingValue(
                    "Unter dem Vorgangsdatenpfad %s ist kein Wert für den JSON-Anfrageinhalt vorhanden.",
                    StringUtils.quote(rawProcessDataKey)
            );
        }
        return value;
    }

    @Nonnull
    private String buildFormUrlEncodedBody(@Nonnull ProcessNodeExecutionInitContext<HttpActionNodeV1Config> context,
                                           @Nonnull HttpActionNodeV1Config.RequestData requestData) throws ProcessNodeExecutionException {
        var fields = buildFormFields(context, requestData);
        var body = new StringBuilder();
        for (var entry : fields.entrySet()) {
            if (!body.isEmpty()) {
                body.append('&');
            }
            body
                    .append(URLEncoder.encode(entry.getKey(), StandardCharsets.UTF_8))
                    .append('=')
                    .append(URLEncoder.encode(entry.getValue(), StandardCharsets.UTF_8));
        }
        return body.toString();
    }

    @Nonnull
    private MultipartUtils.MultipartBodyPublisher buildMultipartBody(@Nonnull ProcessNodeExecutionInitContext<HttpActionNodeV1Config> context,
                                                                     @Nonnull HttpActionNodeV1Config.RequestData requestData,
                                                                     @Nonnull Map<String, String> formFields,
                                                                     @Nonnull List<Map<String, Object>> sentAttachments) throws ProcessNodeExecutionException {
        var publisher = new MultipartUtils.MultipartBodyPublisher();

        for (var entry : formFields.entrySet()) {
            publisher.addPart(entry.getKey(), entry.getValue());
        }

        if (requestData.requestFormAttachmentSetDataKeys != null) {
            for (var attachmentSetDataKey : requestData.requestFormAttachmentSetDataKeys) {
                addAttachmentParts(context, publisher, MULTIPART_ATTACHMENT_FIELD_NAME, attachmentSetDataKey, sentAttachments);
            }
        }

        if (requestData.requestFormAttachmentParts != null) {
            for (var part : requestData.requestFormAttachmentParts) {
                if (part == null) {
                    continue;
                }

                var fieldName = StringUtils.toNullableTrimmedString(part.fieldName);
                if (fieldName == null) {
                    throw new ProcessNodeExecutionExceptionInvalidConfiguration("Geben Sie für jeden Eintrag unter „Anlagensätze mit eigenem Feldnamen“ einen Feldnamen an.");
                }
                if (part.attachmentSetDataKeys == null || part.attachmentSetDataKeys.isEmpty()) {
                    throw new ProcessNodeExecutionExceptionInvalidConfiguration(
                            "Wählen Sie für das Dateifeld %s mindestens einen Anlagensatz aus.",
                            StringUtils.quote(fieldName)
                    );
                }

                for (var attachmentSetDataKey : part.attachmentSetDataKeys) {
                    addAttachmentParts(context, publisher, fieldName, attachmentSetDataKey, sentAttachments);
                }
            }
        }

        return publisher;
    }

    private void addAttachmentParts(@Nonnull ProcessNodeExecutionInitContext<HttpActionNodeV1Config> context,
                                    @Nonnull MultipartUtils.MultipartBodyPublisher publisher,
                                    @Nonnull String fieldName,
                                    @Nullable String attachmentSetDataKey,
                                    @Nonnull List<Map<String, Object>> sentAttachments) throws ProcessNodeExecutionException {
        if (attachmentSetDataKey == null) {
            return;
        }

        for (var attachment : resolveProcessAttachmentsBySetDataKey(context, attachmentSetDataKey)) {
            try (var attachmentContent = storageService.getDocumentContent(
                    attachment.getStorageProviderId(),
                    attachment.getStoragePathFromRoot()
            )) {
                var content = attachmentContent.readAllBytes();
                publisher.addPart(fieldName, attachment.getFileName(), content);

                var sentAttachment = new LinkedHashMap<String, Object>();
                sentAttachment.put("fieldName", fieldName);
                sentAttachment.put("fileName", attachment.getFileName());
                sentAttachment.put("sizeBytes", content.length);
                sentAttachments.add(sentAttachment);
            } catch (IOException | ResponseException e) {
                throw new ProcessNodeExecutionExceptionUnknown(
                        e,
                        "Der Inhalt der Anlage %s konnte für die HTTP-Anfrage nicht geladen werden.",
                        StringUtils.quote(attachment.getFileName())
                );
            }
        }
    }

    @Nonnull
    private Map<String, String> buildFormFields(@Nonnull ProcessNodeExecutionInitContext<HttpActionNodeV1Config> context,
                                                @Nonnull HttpActionNodeV1Config.RequestData requestData) throws ProcessNodeExecutionException {
        var fields = new LinkedHashMap<String, String>();
        if (requestData.requestFormFields == null) {
            return fields;
        }

        for (var row : requestData.requestFormFields) {
            if (row == null) {
                continue;
            }

            // The HTTP client encodes form fields, so values keep their line breaks.
            var name = interpolateNullable(context, readRowValue(row, "name"), TemplateOutputFormat.SingleLineText);
            var value = interpolateNullable(context, readRowValue(row, "value"), TemplateOutputFormat.PlainText);
            if (StringUtils.isNullOrEmpty(name)) {
                throw new ProcessNodeExecutionExceptionInvalidConfiguration("Geben Sie für jedes Formularfeld einen Feldnamen an.");
            }

            fields.put(name.trim(), value == null ? "" : value);
        }

        return fields;
    }

    @Nonnull
    private List<ProcessInstanceAttachmentEntity> resolveProcessAttachmentsBySetDataKey(@Nonnull ProcessNodeExecutionInitContext<HttpActionNodeV1Config> context,
                                                                                        @Nonnull String attachmentSetDataKey) throws ProcessNodeExecutionException {
        var normalizedDataKey = StringUtils.toNullableTrimmedString(attachmentSetDataKey);
        if (normalizedDataKey == null) {
            return List.of();
        }

        var attachmentSets = processInstanceAttachmentSetService
                .findAllByProcessInstanceIdAndDataKey(context.getThisProcessInstance().getId(), normalizedDataKey);

        if (attachmentSets.isEmpty()) {
            throw new ProcessNodeExecutionExceptionMissingValue(
                    "Der Anlagensatz mit dem Datenschlüssel %s wurde im Vorgang %d nicht gefunden.",
                    StringUtils.quote(normalizedDataKey),
                    context.getThisProcessInstance().getId()
            );
        }

        var attachments = new ArrayList<ProcessInstanceAttachmentEntity>();
        for (var attachmentSet : attachmentSets) {
            attachments.addAll(processInstanceAttachmentService.findAllByAttachmentSetId(attachmentSet.getId()));
        }

        if (attachments.isEmpty()) {
            throw new ProcessNodeExecutionExceptionMissingValue(
                    "Der Anlagensatz mit dem Datenschlüssel %s enthält keine Anlagen.",
                    StringUtils.quote(normalizedDataKey)
            );
        }

        return attachments;
    }

    @Nullable
    private Object evaluateRequestCode(@Nonnull ProcessNodeExecutionInitContext<HttpActionNodeV1Config> context,
                                       @Nullable String code) throws Exception {
        if (StringUtils.isNullOrEmpty(code)) {
            return null;
        }

        try (var engine = javascriptEngineFactoryService.getEngine()) {
            ProcessDataService.fillJsEngineWithData(context.getCurrentProcessExecutionData(), engine);
            return engine
                    .evaluateCode(new JavascriptCode().setCode(code))
                    .asObject();
        }
    }

    @Nullable
    private Object parseResponseBody(@Nonnull String responseType,
                                     @Nullable String rawBody,
                                     @Nonnull ResponseEntity<byte[]> response) throws JacksonException {
        if (HttpActionNodeV1Config.ResponseConfig.RESPONSE_BODY_TYPE_OPT_TEXT.equals(responseType)) {
            return rawBody;
        }

        if (StringUtils.isNullOrEmpty(rawBody)) {
            return null;
        }

        if (HttpActionNodeV1Config.ResponseConfig.RESPONSE_BODY_TYPE_OPT_XML.equals(responseType)) {
            // Without a charset in the Content-Type, the parser reads the encoding from the XML declaration.
            var mediaType = response.getHeaders().getContentType();
            return mediaType != null && mediaType.getCharset() != null
                    ? XML_MAPPER.readValue(rawBody, Object.class)
                    : XML_MAPPER.readValue(response.getBody(), Object.class);
        }

        return JsonMapperFactory
                .getInstance()
                .readValue(rawBody, Object.class);
    }

    @Nonnull
    private static String responseTypeLabel(@Nonnull String responseType) {
        return switch (responseType) {
            case HttpActionNodeV1Config.ResponseConfig.RESPONSE_BODY_TYPE_OPT_JSON -> "JSON";
            case HttpActionNodeV1Config.ResponseConfig.RESPONSE_BODY_TYPE_OPT_XML -> "XML";
            default -> "Text";
        };
    }

    @Nullable
    private String decodeResponseBody(@Nonnull ResponseEntity<byte[]> response) {
        byte[] body = response.getBody();
        if (body == null) {
            return null;
        }

        Charset charset = StandardCharsets.UTF_8;
        var mediaType = response.getHeaders().getContentType();
        if (mediaType != null && mediaType.getCharset() != null) {
            charset = mediaType.getCharset();
        }

        return new String(body, charset);
    }

    /**
     * Reads the text in the encoding the parser uses. Without a charset in the Content-Type, XML names it itself, in a
     * byte order mark or its declaration.
     * Read as UTF-8, a UTF-16 response would contain NUL characters, which PostgreSQL cannot store.
     */
    @Nullable
    private String decodeXmlResponseBody(@Nonnull ResponseEntity<byte[]> response) throws XMLStreamException {
        byte[] body = response.getBody();
        var mediaType = response.getHeaders().getContentType();
        if (body == null || body.length == 0 || (mediaType != null && mediaType.getCharset() != null)) {
            return decodeResponseBody(response);
        }

        var reader = XML_MAPPER.tokenStreamFactory().getXMLInputFactory().createXMLStreamReader(new ByteArrayInputStream(body));
        try {
            var text = new String(body, Charset.forName(reader.getEncoding()));
            return text.startsWith("\uFEFF") ? text.substring(1) : text;
        } finally {
            reader.close();
        }
    }

    @Nonnull
    private Map<String, Object> createBaseMetadata(@Nullable Integer statusCode,
                                                   @Nonnull Map<String, Object> headers,
                                                   @Nullable String rawBody,
                                                   @Nullable Object processedResponse) {
        var metadata = new LinkedHashMap<String, Object>();
        metadata.put(OUTPUT_NAME_STATUS_CODE, statusCode);
        metadata.put(OUTPUT_NAME_HEADERS, headers);
        metadata.put(OUTPUT_NAME_RAW_BODY, rawBody);
        metadata.put(OUTPUT_NAME_PROCESSED_RESPONSE, processedResponse);
        metadata.put(OUTPUT_NAME_FILE_NAME, null);
        metadata.put(OUTPUT_NAME_MIME_TYPE, null);
        metadata.put(OUTPUT_NAME_SIZE_BYTES, null);
        metadata.put(OUTPUT_NAME_ATTACHMENT_KEY, null);
        metadata.put(OUTPUT_NAME_STORAGE_PROVIDER_ID, null);
        metadata.put(OUTPUT_NAME_STORAGE_PATH_FROM_ROOT, null);
        metadata.put(OUTPUT_NAME_FILES, List.of());
        return metadata;
    }

    @Nonnull
    private Map<String, Object> copyHeaders(@Nonnull org.springframework.http.HttpHeaders headers) {
        var copied = new LinkedHashMap<String, Object>();
        headers.forEach((key, value) -> {
            if (!UNSTORED_RESPONSE_HEADERS.contains(key.toLowerCase(Locale.ROOT))) {
                copied.put(key, List.copyOf(value));
            }
        });
        return copied;
    }

    @Nonnull
    private String resolveResponseFileName(@Nonnull ProcessNodeExecutionInitContext<HttpActionNodeV1Config> context,
                                           @Nonnull ResponseEntity<byte[]> response,
                                           @Nonnull byte[] responseBytes,
                                           @Nonnull URI requestUri) {
        var configuredFileName = context.getConfigurationOfExecutingNode().responseConfig == null
                ? null
                : context.getConfigurationOfExecutingNode().responseConfig.responseFileName;
        if (StringUtils.isNotNullOrEmpty(configuredFileName)) {
            return configuredFileName.trim();
        }

        var contentDispositionHeader = response.getHeaders().getFirst(org.springframework.http.HttpHeaders.CONTENT_DISPOSITION);
        if (StringUtils.isNotNullOrEmpty(contentDispositionHeader)) {
            try {
                var parsed = ContentDisposition.parse(contentDispositionHeader);
                if (StringUtils.isNotNullOrEmpty(parsed.getFilename())) {
                    return parsed.getFilename();
                }
            } catch (Exception ignored) {
            }
        }

        var pathSegment = StringUtils.getLastPathSegment(requestUri.getPath());
        if (StringUtils.isNotNullOrEmpty(pathSegment)) {
            return pathSegment;
        }

        if (responseBytes.length == 0) {
            return "response.bin";
        }

        return "response.bin";
    }

    @Nonnull
    private String resolveResponseMimeType(@Nonnull ResponseEntity<byte[]> response) {
        var mediaType = response.getHeaders().getContentType();
        return mediaType != null ? mediaType.toString() : MediaType.APPLICATION_OCTET_STREAM_VALUE;
    }

    @Nullable
    private String interpolateNullable(@Nonnull ProcessNodeExecutionInitContext<HttpActionNodeV1Config> context,
                                       @Nullable Object value,
                                       @Nonnull TemplateOutputFormat outputFormat) {
        if (value == null) {
            return null;
        }

        return templateRenderService.interpolate(context.getCurrentProcessExecutionData(), value.toString(), outputFormat);
    }

    @Nullable
    private static String readRowValue(@Nonnull Map<String, Object> row,
                                       @Nonnull String key) {
        var value = row.get(key);
        return value == null ? null : value.toString();
    }

    @Nonnull
    private static String normalizeMethod(@Nullable String method) {
        return StringUtils.isNullOrEmpty(method)
                ? HttpActionNodeV1Config.HTTP_METHOD_OPT_GET
                : method.trim().toUpperCase(Locale.ROOT);
    }

    @Nonnull
    private static String normalizeRequestContentType(@Nullable String requestContentType) {
        return StringUtils.isNullOrEmpty(requestContentType)
                ? HttpActionNodeV1Config.RequestData.REQUEST_CONTENT_TYPE_OPT_JSON
                : requestContentType.trim();
    }

    @Nonnull
    private static String normalizeResponseBodyType(@Nullable HttpActionNodeV1Config.ResponseConfig responseConfig) throws ProcessNodeExecutionExceptionInvalidConfiguration {
        var responseBodyType = responseConfig == null ? null : responseConfig.responseBodyType;
        var normalizedResponseBodyType = StringUtils.isNullOrEmpty(responseBodyType)
                ? HttpActionNodeV1Config.ResponseConfig.RESPONSE_BODY_TYPE_OPT_TEXT
                : responseBodyType.trim();

        if (!RESPONSE_BODY_TYPES.contains(normalizedResponseBodyType)) {
            throw new ProcessNodeExecutionExceptionInvalidConfiguration(
                    "Der Antworttyp %s wird nicht unterstützt.",
                    StringUtils.quote(responseBodyType)
            );
        }

        return normalizedResponseBodyType;
    }

    @Nonnull
    private static Set<Integer> parseAllowedStatusCodes(@Nullable HttpActionNodeV1Config.ResponseConfig responseConfig) throws ProcessNodeExecutionExceptionInvalidConfiguration {
        if (responseConfig == null || responseConfig.responseStatusCode == null || responseConfig.responseStatusCode.isEmpty()) {
            return Set.of(200);
        }

        var statusCodes = new LinkedHashSet<Integer>();
        for (var rawStatusCode : responseConfig.responseStatusCode) {
            var rawStatusCodeString = StringUtils.toNullableTrimmedString(rawStatusCode);
            if (rawStatusCodeString == null) {
                continue;
            }

            Integer statusCode = parseStatusCode(rawStatusCodeString);
            if (statusCode == null || statusCode < 100 || statusCode > 599) {
                throw new ProcessNodeExecutionExceptionInvalidConfiguration(
                        "Der zugelassene HTTP-Statuscode %s ist ungültig. Geben Sie eine ganze Zahl von 100 bis 599 an.",
                        StringUtils.quote(rawStatusCodeString)
                );
            }
            statusCodes.add(statusCode);
        }

        return statusCodes.isEmpty() ? Set.of(200) : Set.copyOf(statusCodes);
    }

    @Nullable
    private static Integer parseStatusCode(@Nullable Object rawValue) {
        return switch (rawValue) {
            case null -> null;
            case Integer i -> i;
            case Long l -> l.intValue();
            case Double d -> d.intValue();
            case Float f -> f.intValue();
            case BigDecimal bigDecimal -> bigDecimal.intValue();
            case Number number -> number.intValue();
            case String s -> {
                try {
                    yield Integer.parseInt(s.trim());
                } catch (NumberFormatException e) {
                    yield null;
                }
            }
            default -> null;
        };
    }

    @Nullable
    private static String normalizeProcessDataKey(@Nullable String rawProcessDataKey) throws ProcessNodeExecutionExceptionInvalidConfiguration {
        var processDataKey = StringUtils.toNullableTrimmedString(rawProcessDataKey);
        if (processDataKey == null) {
            return null;
        }

        if (processDataKey.equals("$")) {
            return "";
        }
        if (processDataKey.startsWith("$.")) {
            return processDataKey.substring(2);
        }
        if (processDataKey.startsWith("_") || processDataKey.startsWith("$$")) {
            throw new ProcessNodeExecutionExceptionInvalidConfiguration("Wählen Sie für den JSON-Anfrageinhalt einen Pfad aus der Vorgangsdatenebene.");
        }

        return processDataKey;
    }

    @Nullable
    private static Object normalizeJsonCompatible(@Nullable Object value) throws Exception {
        if (value == null) {
            return null;
        }

        byte[] serialized = JsonMapperFactory
                .getInstance()
                .writeValueAsBytes(value);

        return JsonMapperFactory
                .getInstance()
                .readValue(serialized, Object.class);
    }
}
