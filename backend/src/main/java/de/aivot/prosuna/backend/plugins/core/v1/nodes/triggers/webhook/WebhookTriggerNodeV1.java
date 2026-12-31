package de.aivot.prosuna.backend.plugins.core.v1.nodes.triggers.webhook;

import com.fasterxml.jackson.annotation.JsonIgnore;
import de.aivot.prosuna.backend.elements.enums.OverrideFunctionType;
import de.aivot.prosuna.backend.elements.exceptions.ElementDataConversionException;
import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.elements.ElementOverrideFunctions;
import de.aivot.prosuna.backend.elements.models.elements.ElementValidationFunctions;
import de.aivot.prosuna.backend.elements.models.elements.ElementVisibilityFunctions;
import de.aivot.prosuna.backend.elements.models.elements.form.content.RichTextContentElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.SecretSelectInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.SelectInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.SelectInputElementOption;
import de.aivot.prosuna.backend.elements.models.elements.form.input.TextInputElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.ConfigLayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.layout.GroupLayoutElement;
import de.aivot.prosuna.backend.elements.utils.ElementPOJOMapper;
import de.aivot.prosuna.backend.javascript.models.JavascriptCode;
import de.aivot.prosuna.backend.javascript.services.JavascriptEngineFactoryService;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.nocode.models.NoCodeExpression;
import de.aivot.prosuna.backend.nocode.models.NoCodeReference;
import de.aivot.prosuna.backend.nocode.models.NoCodeStaticValue;
import de.aivot.prosuna.backend.plugins.core.CorePlugin;
import de.aivot.prosuna.backend.plugins.core.v1.operators.bool.NoCodeAndOperator;
import de.aivot.prosuna.backend.plugins.core.v1.operators.bool.NoCodeOrOperator;
import de.aivot.prosuna.backend.plugins.core.v1.operators.common.NoCodeEqualsOperator;
import de.aivot.prosuna.backend.plugins.core.v1.operators.text.NoCodeRegexMatchOperator;
import de.aivot.prosuna.backend.process.entities.ProcessEntity;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.process.enums.ProcessNodeExecutionType;
import de.aivot.prosuna.backend.process.enums.ProcessNodeType;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionException;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionUnknown;
import de.aivot.prosuna.backend.process.filters.ProcessNodeFilter;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionSummaryContext;
import de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown;
import de.aivot.prosuna.backend.process.models.ProcessNodeDefinition;
import de.aivot.prosuna.backend.process.models.ProcessNodeDefinitionMetadata;
import de.aivot.prosuna.backend.process.models.ProcessNodeOutput;
import de.aivot.prosuna.backend.process.models.ProcessNodePort;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResult;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskCompleted;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeDefinitionConfigurationLayoutContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeConfigurationValidationContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeDefinitionTestingLayoutContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionInitContext;
import de.aivot.prosuna.backend.process.repositories.ProcessNodeRepository;
import de.aivot.prosuna.backend.process.services.PublicUrlService;
import de.aivot.prosuna.backend.secrets.entities.SecretEntity;
import de.aivot.prosuna.backend.secrets.services.SecretService;
import de.aivot.prosuna.backend.security.ApiKeyJwtDecoder;
import de.aivot.prosuna.backend.utils.FormattedStringBuilder;
import de.aivot.prosuna.backend.utils.StringUtils;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown.detail;
import static de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown.map;
import static de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown.safeUrl;
import static de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown.timestamp;

@Component
public class WebhookTriggerNodeV1 implements ProcessNodeDefinition<WebhookTriggerConfigV1> {
    public static final String NODE_KEY = "webhook";
    private static final String PORT_NAME = "input";
    private static final String COPY_VALUE_TEMPLATE_PATH_SEGMENT = "__copy_value__";
    private static final String COPY_REQUEST_BODY_PATH_SEGMENT = "__request_body_path_segment__";

    public static final String INITIAL_DATA_KEY_PAYLOAD = "payload";
    public static final String INITIAL_DATA_KEY_ATTACHMENTS = "attachments";
    public static final String INITIAL_DATA_KEY_FILES = "files";
    public static final String INITIAL_DATA_KEY_REQUEST = "request";
    public static final String INITIAL_DATA_KEY_STARTED = "started";
    public static final String INITIAL_DATA_KEY_TRANSFORMED = "transformed";
    private static final String OUTPUT_ATTACHMENTS_TYPE_DEFINITION =
            "Array<{ key: string; filename: string; originalFilename: string; group: string | null; " +
                    "storageProviderId: number; storagePathFromRoot: string; }>";
    private static final String OUTPUT_FILES_TYPE_DEFINITION =
            "Array<{ name: string; originalFileName: string; uri: string; size: number; }>";
    private static final String OUTPUT_REQUEST_TYPE_DEFINITION =
            "{ method: string; headers: Record<string, Array<string>>; queryParameters: Record<string, Array<string>>; }";

    // The testing view never shows the value of a stored secret.
    private static final String TOKEN_PLACEHOLDER = "<Token>";

    private final PublicUrlService publicUrlService;
    private final ProcessNodeRepository processDefinitionNodeRepository;
    private final JavascriptEngineFactoryService javascriptEngineFactoryService;
    private final SecretService secretService;

    @Autowired
    public WebhookTriggerNodeV1(PublicUrlService publicUrlService,
                                ProcessNodeRepository processDefinitionNodeRepository,
                                JavascriptEngineFactoryService javascriptEngineFactoryService,
                                SecretService secretService) {
        this.publicUrlService = publicUrlService;
        this.processDefinitionNodeRepository = processDefinitionNodeRepository;
        this.javascriptEngineFactoryService = javascriptEngineFactoryService;
        this.secretService = secretService;
    }

    @Nonnull
    @Override
    public String generateExecutionSummary(@Nonnull ProcessNodeExecutionSummaryContext<WebhookTriggerConfigV1> context) {
        var summary = new ExecutionSummaryMarkdown(context);
        var headers = map(map(summary.data("request")).get("headers"));
        var referrer = headers.entrySet().stream()
                .filter(entry -> "referer".equalsIgnoreCase(entry.getKey().toString()))
                .map(entry -> entry.getValue() instanceof java.util.List<?> values ? values.isEmpty() ? "" : values.getFirst() : entry.getValue())
                .findFirst().orElse(null);
        var source = safeUrl(referrer);
        var receivedAt = summary.data(INITIAL_DATA_KEY_STARTED);
        if (timestamp(receivedAt).isEmpty()) {
            receivedAt = context.thisProcessInstance().getStarted();
        }
        return "Der Vorgang wurde" + summary.at(receivedAt) + " durch einen Aufruf über einen Webhook ausgelöst"
                + (source.isEmpty() ? "" : " (angegebene Herkunft: " + source + ")") + "."
                + detail("Kurzbeschreibung", context.thisNode().getDescription());
    }

    @Nonnull
    @Override
    public String getParentPluginKey() {
        return CorePlugin.PLUGIN_KEY;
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
    public AuthoredElementValues getInitialConfiguration() {
        return new AuthoredElementValues()
                .putLiteral(WebhookTriggerConfigV1.DATA_TRANSFER_CONFIG_KEY, WebhookTriggerConfigV1.DATA_TRANSFER_OPTION_AUTOMATIC);
    }

    @Nonnull
    @Override
    public ProcessNodeType getType() {
        return ProcessNodeType.Trigger;
    }

    @Nonnull
    @Override
    public ProcessNodeExecutionType[] getExecutionTypes() {
        return new ProcessNodeExecutionType[]{ProcessNodeExecutionType.Automatic};
    }

    @Nonnull
    @Override
    public String getName() {
        return "Webhook";
    }

    @Nonnull
    @Override
    public String getAbstract() {
        return "Startet einen neuen Vorgang durch den Aufruf eines anderen Systems.";
    }

    @Nonnull
    @Override
    public String getDescription() {
        return """
                ### Wofür verwenden Sie dieses Prozesselement?

                Lassen Sie einen neuen Vorgang durch ein anderes System starten, beispielsweise nach einer Meldung aus einem Fachsystem. Dazu stellt Prosuna eine Webhook-Adresse bereit, an die das andere System seinen Aufruf sendet.

                ### Was richten Sie ein?

                Wählen Sie die HTTP-Methode und legen Sie ein URL-Segment für den Webhook fest. Bei POST, PUT oder PATCH wählen Sie außerdem unter „Datenformat“ JSON, XML oder Multipart für Felder und Dateien. Stimmen Sie diese Einstellungen mit dem aufrufenden System ab. Über das Kopiersymbol am URL-Segment erhalten Sie die vollständige passende Adresse.

                Aktivieren Sie bei Bedarf „Authentifizierung erforderlich“ und legen Sie entweder einen Benutzernamen und ein Passwort oder ein Token fest. Passwort und Token wählen Sie als gespeichertes Geheimnis aus. Das Token sendet das andere System als URL-Parameter oder als Bearer-Token im Authorization-Header mit. Ohne diese Option sind Aufrufe ohne Zugangsdaten möglich.

                Für JSON und XML können Sie „Schema zur Prüfung verwenden“ aktivieren und ein JSON-Schema beziehungsweise XSD-Schema hinterlegen. Aufrufe, deren Daten nicht dazu passen, werden abgelehnt. Bei Multipart nennen Sie unter „Dateifelder“ die Felder, deren Dateien nachfolgende Prozesselemente als Anlagensätze verwenden sollen.

                Unter „Datenübernahme“ wählen Sie, ob die empfangenen Werte unverändert übernommen oder vorher mit Low-Code umgewandelt werden. Mit „Daten in Vorgangsdaten übernehmen“ legen Sie fest, ob sie zusätzlich in die Vorgangsdaten übernommen werden. Ohne diese Option stehen sie ausschließlich in den Elementdaten bereit.

                ### Was passiert bei der Ausführung?

                Prosuna prüft die HTTP-Methode, das Übertragungsformat, die gegebenenfalls erforderlichen Zugangsdaten und ein hinterlegtes Schema. Ist die Umwandlung mit Low-Code gewählt, wird danach der JavaScript-Code ausgeführt. Erst dann wird ein Vorgang angelegt. Empfangene Angaben und Dateien werden übernommen; danach wird der Vorgang über „Webhook empfangen“ fortgesetzt.

                Abgelehnte Aufrufe erhalten eine Fehlermeldung und legen keinen Vorgang an: fehlerhafte Zugangsdaten mit HTTP 401, Abweichungen vom Schema, Dateinamen mit mehr als 255 Zeichen und Dateien mit Schadsoftware mit HTTP 400, nicht erlaubte Dateiformate, Dateien ohne Dateiendung oder Inhaltstyp und Dateien, deren Inhalt oder Inhaltstyp nicht zur Dateiendung passt, mit HTTP 406 und eine fehlgeschlagene Umwandlung mit HTTP 422. Können Daten oder Dateien nach dem Anlegen nicht gespeichert werden, bleibt der Vorgang fehlgeschlagen; die Ursache steht im Vorgangsverlauf.

                Die Antwort auf den Aufruf bestätigt, dass der Webhook-Aufruf angenommen wurde. Die nachfolgenden Schritte werden anschließend ausgeführt.

                ### Welches Ergebnis steht danach bereit?

                In den Elementdaten stehen die empfangenen Angaben, bei einer Umwandlung mit Low-Code auch deren Ergebnis, sowie Anlageninformationen, Dateiverweise, Anfragedetails und der Eingangszeitpunkt bereit. Bei aktivierter Übernahme stehen die Angaben aus dem Anfrageinhalt beziehungsweise das Ergebnis der Umwandlung zusätzlich in den Vorgangsdaten. Andernfalls bleiben die Vorgangsdaten leer.

                Übermittelte Dateien werden als Anlagen beim Vorgang gespeichert, je Multipart-Feld in einem eigenen Anlagensatz. Gleichnamige Dateien eines Anlagensatzes werden durchnummeriert, zum Beispiel „nachweis-2.pdf“; der ursprüngliche Dateiname bleibt in den Anlageninformationen erhalten. Im Vorgangsverlauf ist erkennbar, wann der Vorgang durch den Webhook ausgelöst wurde. Eine mitgesendete Herkunftsadresse kann ergänzend angezeigt werden.

                ### Wie sieht ein Beispiel aus?

                Ein Fachsystem sendet per POST ein JSON-Objekt mit den Angaben `{"kontakt":{"name":"Ada"}}`. Sie wählen JSON als Datenformat und aktivieren „Daten in Vorgangsdaten übernehmen“. Danach steht der Name in den Vorgangsdaten unter `$.kontakt.name` für den nächsten Schritt bereit.

                ### Was ist zu beachten?

                Die kopierte Adresse enthält bei POST, PUT und PATCH den passenden Zusatz für das Datenformat. GET und DELETE verwenden die Adresse ohne diesen Zusatz und werten keinen Anfrageinhalt aus; ihre Anfrageparameter stehen unter „Anfragedetails“ bereit.

                Für JSON wird ein Objekt mit Feldnamen und Werten erwartet. Ohne hinterlegtes Schema prüft Prosuna keine fachlichen Vorgaben wie Pflichtfelder oder erlaubte Feldwerte. Für Multipart ist keine Schemaprüfung möglich; richten Sie benötigte Prüfungen dort in nachfolgenden Prozesselementen ein. Wird ein Multipart-Textfeld mehrfach übertragen, stehen seine Werte als Liste bereit.

                Ein Token für den Authorization-Header darf nicht mit `prosuna_api_` beginnen, weil Prosuna solche Werte als API-Schlüssel auswertet.

                Ältere Webhooks können Passwort oder Token noch im Klartext enthalten. Veröffentlichte Prozessversionen prüfen diese Werte weiter. Bevor Sie eine neue Prozessversion veröffentlichen, wählen Sie die Zugangsdaten als gespeichertes Geheimnis aus und leeren das Klartextfeld. Eine zurückgezogene Prozessversion mit solchen Klartextwerten können Sie nicht erneut veröffentlichen; verwenden Sie sie als Entwurf und stellen Sie dort die Zugangsdaten um. Beim Export eines Prozesses werden Passwort, Token und die gewählten Geheimnisse nicht übernommen; wählen Sie sie nach dem Import neu aus.

                Verwenden Sie zum Erproben die Testadresse aus dem Testmodus. Ihr Testschlüssel ordnet den Aufruf der Testsitzung zu; eine konfigurierte Webhook-Authentifizierung bleibt zusätzlich erforderlich. Jeder angenommene Aufruf kann einen neuen Vorgang erzeugen.
                """;
    }

    @Nonnull
    @Override
    public List<ProcessNodePort> getPorts(@Nonnull WebhookTriggerConfigV1 configuration) {
        return List.of(
                new ProcessNodePort(
                        PORT_NAME,
                        "Webhook empfangen",
                        "Der Webhook-Aufruf wurde angenommen. Der Vorgang wird hier fortgesetzt."
                )
        );
    }

    @Nonnull
    @Override
    public List<ProcessNodeOutput> getOutputs() {
        return List.of(
                new ProcessNodeOutput(
                        INITIAL_DATA_KEY_PAYLOAD,
                        "Empfangene Daten",
                        "Die Werte aus dem Anfrageinhalt als Objekt mit Feldnamen und Werten. Auf Wunsch werden sie zusätzlich in die Vorgangsdaten übernommen.",
                        "Record<string, unknown>"
                ),
                new ProcessNodeOutput(
                        INITIAL_DATA_KEY_TRANSFORMED,
                        "Umgewandelte Daten",
                        "Das Ergebnis der Umwandlung mit Low-Code. Steht nur bereit, wenn die Datenübernahme mit Low-Code gewählt ist.",
                        "Record<string, unknown>"
                ),
                new ProcessNodeOutput(
                        INITIAL_DATA_KEY_ATTACHMENTS,
                        "Anlagen",
                        "Informationen zu den Dateien, die über den Webhook als Anlagen gespeichert wurden.",
                        OUTPUT_ATTACHMENTS_TYPE_DEFINITION
                ),
                new ProcessNodeOutput(
                        INITIAL_DATA_KEY_FILES,
                        "Dateiverweise",
                        "Die übermittelten Dateien als Verweise zur Weiterverwendung in Anlagenfeldern.",
                        OUTPUT_FILES_TYPE_DEFINITION
                ),
                new ProcessNodeOutput(
                        INITIAL_DATA_KEY_REQUEST,
                        "Anfragedetails",
                        "Die HTTP-Methode, gespeicherte Header (Kopfzeilen) und Anfrageparameter. Bei Multipart können auch die übertragenen Textfelder in den Parametern enthalten sein.",
                        OUTPUT_REQUEST_TYPE_DEFINITION
                ),
                new ProcessNodeOutput(
                        INITIAL_DATA_KEY_STARTED,
                        "Eingegangen am",
                        "Der beim Eingang des Webhook-Aufrufs festgehaltene Zeitpunkt im ISO-Format.",
                        "string"
                )
        );
    }

    @Nonnull
    @Override
    @JsonIgnore
    public ConfigLayoutElement getConfigurationLayout(@Nonnull ProcessNodeDefinitionConfigurationLayoutContext context) throws ResponseException {
        ConfigLayoutElement configLayout;
        try {
            configLayout = ElementPOJOMapper
                    .createFromPOJO(WebhookTriggerConfigV1.class);
        } catch (ElementDataConversionException e) {
            throw ResponseException.internalServerErrorWithDetails(e, "Die Einstellungen für den Webhook konnten nicht geladen werden.", null);
        }

        // Configure the slug input
        configLayout
                .findChild(WebhookTriggerConfigV1.SLUG_CONFIG_KEY, TextInputElement.class)
                .ifPresent(field -> {
                    field.setValidation(ElementValidationFunctions.of(
                            NoCodeExpression.of(
                                    NoCodeRegexMatchOperator.OPERATOR_ID,
                                    NoCodeReference.of(WebhookTriggerConfigV1.SLUG_CONFIG_KEY),
                                    NoCodeStaticValue.of("^[a-z0-9-]+$")
                            ),
                            "Das URL-Segment darf nur Kleinbuchstaben von a bis z, Zahlen und Bindestriche enthalten."
                    ));

                    field.setPrefix(publicUrlService.createProcessNamespaceDisplayPrefix());
                    field.setCopyable(true);
                    field.setCopyValueTemplate(createWebhookCopyValueTemplate(context.processDefinition()));
                    field.setOverride(createWebhookCopyValueTemplateOverride(context.processDefinition()));
                });

        // Add request method select options
        configLayout
                .findChild(WebhookTriggerConfigV1.REQUEST_METHOD_CONFIG_KEY, SelectInputElement.class)
                .ifPresent(field -> {
                    var options = List.of(
                            SelectInputElementOption.of(WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_GET, WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_GET),
                            SelectInputElementOption.of(WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_POST, WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_POST),
                            SelectInputElementOption.of(WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_PATCH, WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_PATCH),
                            SelectInputElementOption.of(WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_PUT, WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_PUT),
                            SelectInputElementOption.of(WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_DELETE, WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_DELETE)
                    );

                    field.setOptions(options);
                });

        // Add authentication method select options
        configLayout
                .findChild(WebhookTriggerConfigV1.AUTH_METHOD_CONFIG_KEY, SelectInputElement.class)
                .ifPresent(field -> {
                    var options = List.of(
                            SelectInputElementOption.of(WebhookTriggerConfigV1.AUTH_METHOD_OPTION_BASIC, "Benutzername und Passwort (Basic Auth)"),
                            SelectInputElementOption.of(WebhookTriggerConfigV1.AUTH_METHOD_OPTION_BEARER, "Token im Authorization-Header (Bearer)"),
                            SelectInputElementOption.of(WebhookTriggerConfigV1.AUTH_METHOD_OPTION_QUERY_PARAM, "Token als URL-Parameter")
                    );

                    field.setOptions(options);
                });

        // Add request body type select options
        configLayout
                .findChild(WebhookTriggerConfigV1.REQUEST_BODY_TYPE_CONFIG_KEY, SelectInputElement.class)
                .ifPresent(field -> {
                    var options = List.of(
                            SelectInputElementOption.of(WebhookTriggerConfigV1.REQUEST_BODY_TYPE_OPTION_JSON, "JSON"),
                            SelectInputElementOption.of(WebhookTriggerConfigV1.REQUEST_BODY_TYPE_OPTION_FORM, "Multipart (Felder und Dateien)"),
                            SelectInputElementOption.of(WebhookTriggerConfigV1.REQUEST_BODY_TYPE_OPTION_XML, "XML")
                    );

                    field.setOptions(options);
                });

        configLayout
                .findChild(WebhookTriggerConfigV1.DATA_TRANSFER_CONFIG_KEY, SelectInputElement.class)
                .ifPresent(field -> field.setOptions(List.of(
                        SelectInputElementOption.of(WebhookTriggerConfigV1.DATA_TRANSFER_OPTION_AUTOMATIC, "Unverändert übernehmen"),
                        SelectInputElementOption.of(WebhookTriggerConfigV1.DATA_TRANSFER_OPTION_LOW_CODE, "Mit Low-Code umwandeln")
                )));

        // Set visibility function for request body config group
        configLayout
                .findChild(WebhookTriggerConfigV1.REQUEST_BODY_CONFIG_GROUP_ID, GroupLayoutElement.class)
                .ifPresent(group -> {
                    var visibilityFunc = ElementVisibilityFunctions
                            .of(new NoCodeExpression(
                                    NoCodeOrOperator.OPERATOR_ID,
                                    new NoCodeExpression(
                                            NoCodeEqualsOperator.OPERATOR_ID,
                                            new NoCodeReference(WebhookTriggerConfigV1.REQUEST_METHOD_CONFIG_KEY),
                                            new NoCodeStaticValue(WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_PATCH)
                                    ),
                                    new NoCodeExpression(
                                            NoCodeEqualsOperator.OPERATOR_ID,
                                            new NoCodeReference(WebhookTriggerConfigV1.REQUEST_METHOD_CONFIG_KEY),
                                            new NoCodeStaticValue(WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_POST)
                                    ),
                                    new NoCodeExpression(
                                            NoCodeEqualsOperator.OPERATOR_ID,
                                            new NoCodeReference(WebhookTriggerConfigV1.REQUEST_METHOD_CONFIG_KEY),
                                            new NoCodeStaticValue(WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_PUT)
                                    )
                            ))
                            .recalculateReferencedIds();
                    group.setVisibility(visibilityFunc);

                    // Each check and the announced file fields only apply to their data format. The schema editors take
                    // much space, so they only show while the schema check is switched on.
                    showWhen(group, WebhookTriggerConfigV1.SCHEMA_CHECK_CONFIG_KEY, NoCodeExpression.of(
                            NoCodeOrOperator.OPERATOR_ID,
                            equalsExpression(WebhookTriggerConfigV1.REQUEST_BODY_TYPE_CONFIG_KEY, WebhookTriggerConfigV1.REQUEST_BODY_TYPE_OPTION_JSON),
                            equalsExpression(WebhookTriggerConfigV1.REQUEST_BODY_TYPE_CONFIG_KEY, WebhookTriggerConfigV1.REQUEST_BODY_TYPE_OPTION_XML)
                    ));
                    showWhen(group, WebhookTriggerConfigV1.JSON_SCHEMA_CONFIG_KEY, NoCodeExpression.of(
                            NoCodeAndOperator.OPERATOR_ID,
                            equalsExpression(WebhookTriggerConfigV1.REQUEST_BODY_TYPE_CONFIG_KEY, WebhookTriggerConfigV1.REQUEST_BODY_TYPE_OPTION_JSON),
                            equalsExpression(WebhookTriggerConfigV1.SCHEMA_CHECK_CONFIG_KEY, true)
                    ));
                    showWhen(group, WebhookTriggerConfigV1.XML_SCHEMA_CONFIG_KEY, NoCodeExpression.of(
                            NoCodeAndOperator.OPERATOR_ID,
                            equalsExpression(WebhookTriggerConfigV1.REQUEST_BODY_TYPE_CONFIG_KEY, WebhookTriggerConfigV1.REQUEST_BODY_TYPE_OPTION_XML),
                            equalsExpression(WebhookTriggerConfigV1.SCHEMA_CHECK_CONFIG_KEY, true)
                    ));
                    showWhenEquals(group, WebhookTriggerConfigV1.FILE_FIELDS_CONFIG_KEY, WebhookTriggerConfigV1.REQUEST_BODY_TYPE_CONFIG_KEY, WebhookTriggerConfigV1.REQUEST_BODY_TYPE_OPTION_FORM);
                    showWhenEquals(group, WebhookTriggerConfigV1.TRANSFORM_CODE_CONFIG_KEY, WebhookTriggerConfigV1.DATA_TRANSFER_CONFIG_KEY, WebhookTriggerConfigV1.DATA_TRANSFER_OPTION_LOW_CODE);
                });

        // Set visibility function for auth config group
        configLayout
                .findChild(WebhookTriggerConfigV1.AUTH_CONFIG_GROUP_ID, GroupLayoutElement.class)
                .ifPresent(group -> {
                    var visibilityFunc = ElementVisibilityFunctions
                            .of(new NoCodeExpression(
                                    NoCodeEqualsOperator.OPERATOR_ID,
                                    new NoCodeReference(WebhookTriggerConfigV1.AUTH_REQUIRED_CONFIG_KEY),
                                    new NoCodeStaticValue(true)
                            ))
                            .recalculateReferencedIds();
                    group.setVisibility(visibilityFunc);

                    // Set visibility for basic auth fields
                    var basicAuthVisibility = ElementVisibilityFunctions
                            .of(new NoCodeExpression(
                                    NoCodeEqualsOperator.OPERATOR_ID,
                                    new NoCodeReference(WebhookTriggerConfigV1.AUTH_METHOD_CONFIG_KEY),
                                    new NoCodeStaticValue(WebhookTriggerConfigV1.AUTH_METHOD_OPTION_BASIC)
                            ))
                            .recalculateReferencedIds();
                    group
                            .findChild(WebhookTriggerConfigV1.AUTH_USERNAME_CONFIG_KEY)
                            .ifPresent(username -> username.setVisibility(basicAuthVisibility));
                    group
                            .findChild(WebhookTriggerConfigV1.AUTH_PASSWORD_SECRET_KEY_CONFIG_KEY)
                            .ifPresent(password -> password.setVisibility(basicAuthVisibility));

                    // Set visibility for token fields (bearer or query param)
                    var keyAuthCondition = NoCodeExpression.of(
                            NoCodeOrOperator.OPERATOR_ID,
                            equalsExpression(WebhookTriggerConfigV1.AUTH_METHOD_CONFIG_KEY, WebhookTriggerConfigV1.AUTH_METHOD_OPTION_BEARER),
                            equalsExpression(WebhookTriggerConfigV1.AUTH_METHOD_CONFIG_KEY, WebhookTriggerConfigV1.AUTH_METHOD_OPTION_QUERY_PARAM)
                    );
                    group
                            .findChild(WebhookTriggerConfigV1.AUTH_TOKEN_SECRET_KEY_CONFIG_KEY)
                            .ifPresent(token -> token.setVisibility(ElementVisibilityFunctions
                                    .of(keyAuthCondition)
                                    .recalculateReferencedIds()));
                });

        var storedConfiguration = context.thisNode().getConfiguration();
        configurePlainTextCredential(configLayout, storedConfiguration,
                WebhookTriggerConfigV1.AUTH_PASSWORD_CONFIG_KEY, WebhookTriggerConfigV1.AUTH_PASSWORD_SECRET_KEY_CONFIG_KEY);
        configurePlainTextCredential(configLayout, storedConfiguration,
                WebhookTriggerConfigV1.AUTH_TOKEN_CONFIG_KEY, WebhookTriggerConfigV1.AUTH_TOKEN_SECRET_KEY_CONFIG_KEY);

        return configLayout;
    }

    private static void showWhenEquals(@Nonnull GroupLayoutElement group,
                                       @Nonnull String fieldId,
                                       @Nonnull String referencedFieldId,
                                       @Nonnull String value) {
        showWhen(group, fieldId, equalsExpression(referencedFieldId, value));
    }

    private static void showWhen(@Nonnull GroupLayoutElement group,
                                 @Nonnull String fieldId,
                                 @Nonnull NoCodeExpression condition) {
        group
                .findChild(fieldId)
                .ifPresent(field -> field.setVisibility(ElementVisibilityFunctions
                        .of(condition)
                        .recalculateReferencedIds()));
    }

    /**
     * Offers a plain-text credential exactly while the stored configuration contains one, independently of the
     * authentication settings. Published webhooks keep working with it, and drafts can clear it, but no webhook can
     * add one. A visibility rule on the field itself could not do this, because its value is not derived yet when the
     * rule is evaluated.
     */
    private static void configurePlainTextCredential(@Nonnull ConfigLayoutElement layout,
                                                     @Nonnull AuthoredElementValues storedConfiguration,
                                                     @Nonnull String plainTextFieldId,
                                                     @Nonnull String secretFieldId) {
        if (hasPlainTextCredential(storedConfiguration, plainTextFieldId)) {
            // Published versions have no secret yet; a missing required value would stop each of their process instances.
            layout
                    .findChild(secretFieldId, SecretSelectInputElement.class)
                    .ifPresent(field -> field.setRequired(false));
        } else {
            layout
                    .findChild(plainTextFieldId)
                    .ifPresent(field -> field.setVisibility(ElementVisibilityFunctions
                            .of(NoCodeStaticValue.of(false))
                            .recalculateReferencedIds()));
        }
    }

    private static boolean hasPlainTextCredential(@Nonnull AuthoredElementValues storedConfiguration,
                                                  @Nonnull String plainTextFieldId) {
        var value = storedConfiguration.getLiteral(plainTextFieldId);
        return value != null && !value.toString().isBlank();
    }

    @Nonnull
    private static NoCodeExpression equalsExpression(@Nonnull String referencedFieldId,
                                                     @Nonnull Object value) {
        return NoCodeExpression.of(
                NoCodeEqualsOperator.OPERATOR_ID,
                new NoCodeReference(referencedFieldId),
                new NoCodeStaticValue(value)
        );
    }

    @Nonnull
    private String createWebhookCopyValueTemplate(@Nonnull ProcessEntity process) {
        return publicUrlService
                .createWebhookUrl(process, COPY_VALUE_TEMPLATE_PATH_SEGMENT)
                .replace(COPY_VALUE_TEMPLATE_PATH_SEGMENT, TextInputElement.COPY_VALUE_TEMPLATE_PLACEHOLDER);
    }

    @Nonnull
    private String createWebhookCopyValueTemplate(@Nonnull ProcessEntity process,
                                                  @Nonnull String requestBodyPathSegment) {
        return publicUrlService
                .createWebhookUrl(process, COPY_VALUE_TEMPLATE_PATH_SEGMENT, requestBodyPathSegment)
                .replace(COPY_VALUE_TEMPLATE_PATH_SEGMENT, TextInputElement.COPY_VALUE_TEMPLATE_PLACEHOLDER);
    }

    @Nonnull
    private ElementOverrideFunctions createWebhookCopyValueTemplateOverride(@Nonnull ProcessEntity process) {
        var bodylessTemplate = escapeJavascriptString(createWebhookCopyValueTemplate(process));
        var requestBodyTemplate = escapeJavascriptString(createWebhookCopyValueTemplate(process, COPY_REQUEST_BODY_PATH_SEGMENT));

        var override = new ElementOverrideFunctions();
        override.setType(OverrideFunctionType.Javascript);
        override.setJavascriptCode(JavascriptCode.of("""
                (function() {
                    const requestMethod = ctx.effectiveValues.%s || '%s';
                    const requestBodyType = ctx.effectiveValues.%s;

                    const requestMethodAllowsBody = requestMethod === '%s' ||
                        requestMethod === '%s' ||
                        requestMethod === '%s';

                    let copyValueTemplate = '%s';
                    if (requestMethodAllowsBody) {
                        let requestBodyPathSegment = 'xml';
                        if (requestBodyType === '%s') {
                            requestBodyPathSegment = 'json';
                        }
                        if (requestBodyType === '%s') {
                            requestBodyPathSegment = 'form-data';
                        }

                        copyValueTemplate = '%s'.replace('%s', requestBodyPathSegment);
                    }

                    return {
                        ...element,
                        copyValueTemplate,
                    };
                })()
                """,
                WebhookTriggerConfigV1.REQUEST_METHOD_CONFIG_KEY,
                WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_POST,
                WebhookTriggerConfigV1.REQUEST_BODY_TYPE_CONFIG_KEY,
                WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_POST,
                WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_PATCH,
                WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_PUT,
                bodylessTemplate,
                WebhookTriggerConfigV1.REQUEST_BODY_TYPE_OPTION_JSON,
                WebhookTriggerConfigV1.REQUEST_BODY_TYPE_OPTION_FORM,
                requestBodyTemplate,
                COPY_REQUEST_BODY_PATH_SEGMENT
        ));
        override.setReferencedIds(List.of(
                WebhookTriggerConfigV1.REQUEST_METHOD_CONFIG_KEY,
                WebhookTriggerConfigV1.REQUEST_BODY_TYPE_CONFIG_KEY
        ));

        return override;
    }

    @Nonnull
    private String escapeJavascriptString(@Nonnull String value) {
        return value
                .replace("\\", "\\\\")
                .replace("'", "\\'")
                .replace("\n", "\\n")
                .replace("\r", "\\r");
    }

    @Nonnull
    @Override
    public Class<WebhookTriggerConfigV1> getNodeConfigurationClass() {
        return WebhookTriggerConfigV1.class;
    }

    @Nullable
    @Override
    public Map<String, List<String>> validateConfiguration(
            @Nonnull ProcessNodeConfigurationValidationContext<WebhookTriggerConfigV1> context
    ) throws ResponseException {
        // Definition-level checks belong to authoring, not to each execution of a published process.
        if (!context.isAuthoring()) {
            return null;
        }
        var processNodeEntity = context.thisNode();
        var configuration = context.configuration();
        var errors = new LinkedHashMap<String, List<String>>();
        var webhookSlug = configuration.slug;

        if (StringUtils.isNotNullOrEmpty(webhookSlug)) {
            if (!webhookSlug.matches("^[a-z0-9-]+$")) {
                addValidationError(
                        errors,
                        WebhookTriggerConfigV1.SLUG_CONFIG_KEY,
                        "Das URL-Segment darf nur Kleinbuchstaben von a bis z, Zahlen und Bindestriche enthalten."
                );
            }

            var duplicateNodeFilter = ProcessNodeFilter
                    .create()
                    .setNotId(processNodeEntity.getId())
                    .setProcessId(processNodeEntity.getProcessId())
                    .setProcessVersion(processNodeEntity.getProcessVersion())
                    .setProcessNodeDefinitionKey(processNodeEntity.getProcessNodeDefinitionKey())
                    .addConfigEquals(WebhookTriggerConfigV1.SLUG_CONFIG_KEY, webhookSlug);

            if (processDefinitionNodeRepository.exists(duplicateNodeFilter.build())) {
                addValidationError(
                        errors,
                        WebhookTriggerConfigV1.SLUG_CONFIG_KEY,
                        "Das URL-Segment wird in dieser Prozessversion bereits von einem anderen Webhook verwendet. Wählen Sie ein anderes Segment."
                );
            }
        }

        // Published versions still accept plain-text credentials, but new versions must not store them again, not even
        // for an authentication method that is no longer selected.
        if (hasPlainTextCredential(processNodeEntity.getConfiguration(), WebhookTriggerConfigV1.AUTH_PASSWORD_CONFIG_KEY)) {
            addValidationError(
                    errors,
                    WebhookTriggerConfigV1.AUTH_PASSWORD_CONFIG_KEY,
                    "Das Passwort ist noch im Klartext gespeichert. Leeren Sie dieses Feld. Wenn der Webhook das Passwort weiterhin benötigt, wählen Sie es unter „Passwort“ als gespeichertes Geheimnis aus."
            );
        }
        if (hasPlainTextCredential(processNodeEntity.getConfiguration(), WebhookTriggerConfigV1.AUTH_TOKEN_CONFIG_KEY)) {
            addValidationError(
                    errors,
                    WebhookTriggerConfigV1.AUTH_TOKEN_CONFIG_KEY,
                    "Das Token ist noch im Klartext gespeichert. Leeren Sie dieses Feld. Wenn der Webhook das Token weiterhin benötigt, wählen Sie es unter „Token“ als gespeichertes Geheimnis aus."
            );
        }
        if (Boolean.TRUE.equals(configuration.authRequired) && configuration.authConfig != null) {
            validateAuthConfiguration(configuration.authConfig, errors);
        }

        var bodyConfig = configuration.requestBodyConfig;
        if (requestMethodAllowsBody(configuration.requestMethod) && bodyConfig != null) {
            validateBodyConfiguration(bodyConfig, errors);
        }

        return errors.isEmpty() ? null : errors;
    }

    private void validateAuthConfiguration(@Nonnull WebhookTriggerConfigV1.WebhookConfigAuth authConfig,
                                           @Nonnull Map<String, List<String>> errors) {
        switch (authConfig.authMethod) {
            case WebhookTriggerConfigV1.AUTH_METHOD_OPTION_BASIC ->
                    readUsableSecret(authConfig.authPasswordSecretKey, WebhookTriggerConfigV1.AUTH_PASSWORD_SECRET_KEY_CONFIG_KEY, errors);
            case WebhookTriggerConfigV1.AUTH_METHOD_OPTION_QUERY_PARAM ->
                    readUsableSecret(authConfig.authTokenSecretKey, WebhookTriggerConfigV1.AUTH_TOKEN_SECRET_KEY_CONFIG_KEY, errors);
            case WebhookTriggerConfigV1.AUTH_METHOD_OPTION_BEARER -> {
                var token = readUsableSecret(authConfig.authTokenSecretKey, WebhookTriggerConfigV1.AUTH_TOKEN_SECRET_KEY_CONFIG_KEY, errors);
                if (token != null && token.startsWith(ApiKeyJwtDecoder.API_KEY_PREFIX)) {
                    // The security configuration authenticates such bearer tokens as API keys and rejects the call
                    // before it reaches the webhook.
                    addValidationError(
                            errors,
                            WebhookTriggerConfigV1.AUTH_TOKEN_SECRET_KEY_CONFIG_KEY,
                            "Das Token darf nicht mit „%s“ beginnen, weil Prosuna solche Werte als API-Schlüssel auswertet.".formatted(ApiKeyJwtDecoder.API_KEY_PREFIX)
                    );
                }
            }
            case null, default -> {
                // The required field already reports a missing method.
            }
        }
    }

    /**
     * Reads the selected secret and reports one that no call could be checked against, for example because it was
     * deleted after its selection. The messages never contain its value or the cause of a failed decryption.
     *
     * @return the value of the secret, or {@code null} if it is not usable or none is selected, which the required
     * field already reports
     */
    @Nullable
    private String readUsableSecret(@Nullable String secretKey,
                                    @Nonnull String fieldId,
                                    @Nonnull Map<String, List<String>> errors) {
        if (StringUtils.toNullableTrimmedString(secretKey) == null) {
            return null;
        }
        var secret = findSecret(secretKey);
        if (secret == null) {
            addValidationError(errors, fieldId, "Das ausgewählte Geheimnis wurde nicht gefunden. Wählen Sie ein anderes Geheimnis aus.");
            return null;
        }
        String value;
        try {
            value = secretService.decrypt(secret);
        } catch (Exception e) {
            addValidationError(errors, fieldId, "Das ausgewählte Geheimnis kann nicht gelesen werden. Wählen Sie ein anderes Geheimnis aus.");
            return null;
        }
        if (value.isBlank()) {
            addValidationError(errors, fieldId, "Das ausgewählte Geheimnis enthält keinen Wert. Wählen Sie ein anderes Geheimnis aus.");
            return null;
        }
        return value;
    }

    @Nullable
    private SecretEntity findSecret(@Nullable String secretKey) {
        var normalizedKey = StringUtils.toNullableTrimmedString(secretKey);
        if (normalizedKey == null) {
            return null;
        }
        try {
            return secretService.retrieve(UUID.fromString(normalizedKey)).orElse(null);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private void validateBodyConfiguration(@Nonnull WebhookTriggerConfigV1.WebhookRequestBodyConfig bodyConfig,
                                           @Nonnull Map<String, List<String>> errors) {
        if (bodyConfig.checksJsonSchema()) {
            try {
                WebhookJsonSchemaSupport.compile(bodyConfig.jsonSchema);
            } catch (RuntimeException e) {
                addValidationError(errors, WebhookTriggerConfigV1.JSON_SCHEMA_CONFIG_KEY,
                        "Das JSON-Schema kann nicht verwendet werden: %s".formatted(e.getMessage()));
            }
        }

        if (bodyConfig.checksXmlSchema()) {
            try {
                WebhookXmlSchemaSupport.compile(bodyConfig.xmlSchema);
            } catch (org.xml.sax.SAXParseException e) {
                addValidationError(errors, WebhookTriggerConfigV1.XML_SCHEMA_CONFIG_KEY,
                        "Das XSD-Schema kann nicht verwendet werden. %s".formatted(WebhookXmlSchemaSupport.format(e)));
            } catch (org.xml.sax.SAXException e) {
                addValidationError(errors, WebhookTriggerConfigV1.XML_SCHEMA_CONFIG_KEY,
                        "Das XSD-Schema kann nicht verwendet werden: %s".formatted(e.getMessage()));
            }
        }

        if (bodyConfig.usesLowCode()) {
            if (StringUtils.isNullOrEmpty(bodyConfig.transformCode)) {
                addValidationError(errors, WebhookTriggerConfigV1.TRANSFORM_CODE_CONFIG_KEY,
                        "Hinterlegen Sie den JavaScript-Code für die Umwandlung.");
            } else {
                try (var engine = javascriptEngineFactoryService.getEngine()) {
                    engine.validateCode(new JavascriptCode().setCode(bodyConfig.transformCode));
                } catch (Exception e) {
                    addValidationError(errors, WebhookTriggerConfigV1.TRANSFORM_CODE_CONFIG_KEY,
                            "Der JavaScript-Code enthält einen Fehler: %s".formatted(e.getMessage()));
                }
            }
        }
    }

    @Nonnull
    @Override
    public ProcessNodeDefinitionMetadata getMetadata(@Nonnull ProcessNodeEntity processNodeEntity,
                                                     @Nonnull WebhookTriggerConfigV1 configuration,
                                                     @Nonnull ProcessNodeDefinitionMetadata previousMetadata) {
        var metadata = ProcessNodeDefinitionMetadata.reuse(previousMetadata);
        var bodyConfig = configuration.requestBodyConfig;
        if (!requestMethodAllowsBody(configuration.requestMethod) || bodyConfig == null) {
            return metadata;
        }

        if (WebhookTriggerConfigV1.REQUEST_BODY_TYPE_OPTION_FORM.equals(bodyConfig.requestBodyType) && bodyConfig.fileFields != null) {
            for (var fileField : bodyConfig.fileFields) {
                var dataKey = WebhookTriggerControllerV1.toAttachmentSetDataKey(fileField);
                if (dataKey != null) {
                    metadata.addForwardedAttachmentSet(
                            dataKey,
                            fileField.strip(),
                            "Dateien aus dem Multipart-Feld „%s“".formatted(fileField.strip()),
                            true,
                            processNodeEntity
                    );
                }
            }
        }

        // Only data taken over unchanged has the shape that the schema describes.
        if (Boolean.TRUE.equals(bodyConfig.copyToProcessData) && !bodyConfig.usesLowCode()) {
            for (var key : deriveSchemaProcessDataKeys(bodyConfig)) {
                metadata.addForwardedProcessDataKey(key.path(), key.label(), key.description(), processNodeEntity);
            }
        }

        return metadata;
    }

    @Nonnull
    private static List<WebhookProcessDataKey> deriveSchemaProcessDataKeys(@Nonnull WebhookTriggerConfigV1.WebhookRequestBodyConfig bodyConfig) {
        try {
            if (bodyConfig.checksJsonSchema()) {
                return WebhookJsonSchemaSupport.deriveProcessDataKeys(bodyConfig.jsonSchema);
            }
            if (bodyConfig.checksXmlSchema()) {
                return WebhookXmlSchemaSupport.deriveProcessDataKeys(bodyConfig.xmlSchema);
            }
        } catch (Exception e) {
            // The configuration validation reports an unusable schema; until it is fixed, no keys are offered.
        }
        return List.of();
    }

    private static void addValidationError(@Nonnull Map<String, List<String>> errors,
                                           @Nonnull String fieldId,
                                           @Nonnull String message) {
        errors
                .computeIfAbsent(fieldId, ignored -> new LinkedList<>())
                .add(message);
    }

    @Nullable
    @Override
    public GroupLayoutElement getTestingLayout(@Nonnull ProcessNodeDefinitionTestingLayoutContext<WebhookTriggerConfigV1> context) throws ResponseException {
        WebhookTriggerConfigV1 config = context.configuration();

        var layout = new GroupLayoutElement();
        layout.setId("layout");
        var instructions = new RichTextContentElement();
        instructions.setId("text");
        layout.addChild(instructions);

        var requestAllowsBody = requestMethodAllowsBody(config.requestMethod);
        var requestBodyType = config.requestBodyConfig == null ? null : config.requestBodyConfig.requestBodyType;
        var requestContentType = requestAllowsBody ? switch (requestBodyType) {
            case WebhookTriggerConfigV1.REQUEST_BODY_TYPE_OPTION_JSON -> "application/json";
            case WebhookTriggerConfigV1.REQUEST_BODY_TYPE_OPTION_FORM -> "multipart/form-data";
            case WebhookTriggerConfigV1.REQUEST_BODY_TYPE_OPTION_XML -> "application/xml";
            case null, default -> null;
        } : null;

        if (requestAllowsBody && requestContentType == null) {
            instructions.setContent("""
                    Mit einer Testanfrage können Sie prüfen, wie der Webhook eingehende Daten verarbeitet. Für die Testadresse und den Beispielaufruf muss ein Datenformat gespeichert sein.
                    """);
            return layout;
        }

        var triggerUrl = appendQueryParameter(
                createWebhookUrl(
                        context.processDefinition(),
                        config.slug,
                        config.requestMethod,
                        requestBodyType
                ),
                WebhookTriggerControllerV1.TEST_CLAIM_QUERY_PARAM,
                context.testClaim().getAccessKey()
        );

        if (usesQueryParamAuthentication(config.authRequired, config.authConfig)) {
            var legacyToken = legacyCredential(config.authToken, config.authConfig.authTokenSecretKey);
            triggerUrl = legacyToken == null
                    ? triggerUrl + (triggerUrl.contains("?") ? "&" : "?") + WebhookTriggerControllerV1.AUTH_TOKEN_QUERY_PARAM + "=" + TOKEN_PLACEHOLDER
                    : appendQueryParameter(triggerUrl, WebhookTriggerControllerV1.AUTH_TOKEN_QUERY_PARAM, legacyToken);
        }

        var sb = new FormattedStringBuilder();

        sb.append("""
                Senden Sie eine HTTP-Anfrage an die Testadresse, um den Webhook für diese Prozessversion zu erproben. Nach einem erfolgreichen Aufruf können Sie den gestarteten Testvorgang in der Übersicht der Vorgänge öffnen und die empfangenen Daten prüfen.

                ##### Testadresse

                Kopieren Sie die vollständige Adresse und verwenden Sie für Ihre Anfrage die HTTP-Methode `%s`.

                ```text
                %s
                ```

                Die Testadresse enthält den Parameter `%s`. Er ordnet den Aufruf Ihrer Testsitzung zu.
                Eine für den Webhook eingerichtete Authentifizierung ist zusätzlich erforderlich.
                """, config.requestMethod, triggerUrl, WebhookTriggerControllerV1.TEST_CLAIM_QUERY_PARAM);

        if (requestContentType != null) {
            sb.appendLine("");
            sb.appendLine(
                    "Übertragen Sie die Daten im Anfrageinhalt mit dem Inhaltstyp `%s`.",
                    requestContentType
            );
            if (WebhookTriggerConfigV1.REQUEST_BODY_TYPE_OPTION_JSON.equals(requestBodyType)) {
                sb.appendLine("Für JSON ist ein Objekt erforderlich, zum Beispiel `{\"key\":\"value\"}`.");
            }
            if (config.requestBodyConfig != null && WebhookTriggerConfigV1.REQUEST_BODY_TYPE_OPTION_FORM.equals(config.requestBodyConfig.requestBodyType)) {
                sb.appendLine(
                        "Dateien werden je Multipart-Feld in einem Anlagensatz gespeichert, dessen Datenschlüssel der Feldname ist (Punkte werden durch Unterstriche ersetzt). " +
                                "Im Beispiel landet die Datei im Anlagensatz `%s`.",
                        WebhookTriggerControllerV1.toAttachmentSetDataKey(exampleFileField(config))
                );
            }
            if (config.requestBodyConfig != null && (config.requestBodyConfig.checksJsonSchema() || config.requestBodyConfig.checksXmlSchema())) {
                sb.appendLine("Die Daten müssen dem hinterlegten Schema entsprechen, sonst wird der Aufruf mit HTTP 400 abgelehnt.");
            }
        }

        if (Boolean.TRUE.equals(config.authRequired) && config.authConfig != null) {
            var auth = config.authConfig;
            if (WebhookTriggerConfigV1.AUTH_METHOD_OPTION_QUERY_PARAM.equals(auth.authMethod)) {
                sb.appendLine("");
                if (legacyCredential(config.authToken, auth.authTokenSecretKey) == null) {
                    sb.appendLine(
                            "Die Testadresse enthält den Parameter `%s`. Ersetzen Sie dort `%s` durch den Wert %s. "
                                    + "Der Wert muss URL-kodiert sein, zum Beispiel `%%2B` anstelle von `+`.",
                            WebhookTriggerControllerV1.AUTH_TOKEN_QUERY_PARAM,
                            TOKEN_PLACEHOLDER,
                            describeSecret(auth.authTokenSecretKey)
                    );
                } else {
                    sb.appendLine(
                            "Die Testadresse enthält bereits den für diesen Webhook eingerichteten Parameter `%s`.",
                            WebhookTriggerControllerV1.AUTH_TOKEN_QUERY_PARAM
                    );
                }
            } else if (WebhookTriggerConfigV1.AUTH_METHOD_OPTION_BASIC.equals(auth.authMethod)) {
                sb.appendLine("");
                sb.appendLine("Senden Sie zusätzlich die für diesen Webhook eingerichteten Zugangsdaten als Basic Auth mit.");
                sb.appendLine(
                        "Das folgende Beispiel enthält den Benutzernamen. Geben Sie %s ein, wenn curl nach dem Passwort fragt.",
                        legacyCredential(config.authPassword, auth.authPasswordSecretKey) == null
                                ? "den Wert " + describeSecret(auth.authPasswordSecretKey)
                                : "das bisherige Passwort"
                );
            } else if (WebhookTriggerConfigV1.AUTH_METHOD_OPTION_BEARER.equals(auth.authMethod)) {
                sb.appendLine("");
                sb.appendLine("Senden Sie zusätzlich das für diesen Webhook eingerichtete Token im Header `Authorization: Bearer …` mit.");
                if (legacyCredential(config.authToken, auth.authTokenSecretKey) == null) {
                    sb.appendLine(
                            "Ersetzen Sie im folgenden Beispiel `%s` durch den Wert %s.",
                            TOKEN_PLACEHOLDER,
                            describeSecret(auth.authTokenSecretKey)
                    );
                } else {
                    sb.appendLine("Das folgende Beispiel enthält den passenden Header.");
                }
            }
        }

        appendTestingExample(config, triggerUrl, requestBodyType, requestContentType, sb);
        instructions.setContent(sb.toString());
        return layout;
    }

    private void appendTestingExample(@Nonnull WebhookTriggerConfigV1 config,
                                      @Nonnull String triggerUrl,
                                      @Nullable String requestBodyType,
                                      @Nullable String requestContentType,
                                      @Nonnull FormattedStringBuilder sb) {
        var curlLines = new LinkedList<String>();
        curlLines.add("--request '" + String.valueOf(config.requestMethod).replace("'", "'\\''") + "'");
        curlLines.add("--url '" + triggerUrl + "'");

        if (requestContentType != null) {
            curlLines.add("--header 'Content-Type: " + requestContentType + "'");

            if (WebhookTriggerConfigV1.REQUEST_BODY_TYPE_OPTION_FORM.equals(requestBodyType)) {
                curlLines.add("--form 'key=value'");
                curlLines.add("--form '" + exampleFileField(config) + "=@/path/to/file'");
            } else if (WebhookTriggerConfigV1.REQUEST_BODY_TYPE_OPTION_JSON.equals(requestBodyType)) {
                curlLines.add("--data '{\"key\": \"value\"}'");
            } else if (WebhookTriggerConfigV1.REQUEST_BODY_TYPE_OPTION_XML.equals(requestBodyType)) {
                curlLines.add("--data '<root><key>value</key></root>'");
            }
        }

        if (Boolean.TRUE.equals(config.authRequired) && config.authConfig != null) {
            var auth = config.authConfig;
            if (WebhookTriggerConfigV1.AUTH_METHOD_OPTION_BASIC.equals(auth.authMethod)) {
                // Without a password curl asks for it, so it needs no quoting and stays out of the shell history.
                curlLines.add("--user '" + String.valueOf(auth.authUsername).replace("'", "'\\''") + "'");
            } else if (WebhookTriggerConfigV1.AUTH_METHOD_OPTION_BEARER.equals(auth.authMethod)) {
                var legacyToken = legacyCredential(config.authToken, auth.authTokenSecretKey);
                curlLines.add("--header 'Authorization: Bearer " + (legacyToken == null ? TOKEN_PLACEHOLDER : legacyToken) + "'");
            }
        }

        sb.appendLine("");
        sb.appendLine("##### Beispielaufruf mit curl");
        sb.appendLine("");
        sb.appendLine(requestContentType == null
                ? "Führen Sie den Beispielaufruf in einem Terminal mit curl aus, um einen Testvorgang zu starten."
                : "Passen Sie die Beispieldaten an Ihre Konfiguration an und führen Sie den Aufruf in einem Terminal mit curl aus.");
        sb.appendLine("");
        sb.appendLine("```sh");
        sb.appendLine("curl \\");
        sb.append("  %s", String.join(" \\\n  ", curlLines));
        sb.appendLine("");
        sb.append("```");
    }

    @Nonnull
    @Override
    public AuthoredElementValues cleanConfigurationForExport(@Nonnull AuthoredElementValues configuration) {
        // Credentials belong to this installation; the importing one selects its own secrets.
        configuration.remove(WebhookTriggerConfigV1.AUTH_PASSWORD_CONFIG_KEY);
        configuration.remove(WebhookTriggerConfigV1.AUTH_PASSWORD_SECRET_KEY_CONFIG_KEY);
        configuration.remove(WebhookTriggerConfigV1.AUTH_TOKEN_CONFIG_KEY);
        configuration.remove(WebhookTriggerConfigV1.AUTH_TOKEN_SECRET_KEY_CONFIG_KEY);
        return configuration;
    }

    @Override
    public ProcessNodeExecutionResult init(@Nonnull ProcessNodeExecutionInitContext<WebhookTriggerConfigV1> context) throws ProcessNodeExecutionException {
        var config = context.getConfigurationOfExecutingNode();

        // Get the initial payload from the process instance.
        // This payload is set by the WebhookTriggerController when the webhook is called and contains the data received via the webhook.
        var initialPayload = context
                .getThisProcessInstance()
                .getInitialPayload();

        // Determine the result of this init execution
        var result = new ProcessNodeExecutionResultTaskCompleted()
                .setViaPort(PORT_NAME)
                .setNodeData(initialPayload);

        // Copy the initial payload, or the result of its Low-Code transformation, to the process data if configured
        if (config.requestBodyConfig != null && Boolean.TRUE.equals(config.requestBodyConfig.copyToProcessData)) {
            Object payloadObj = initialPayload.get(config.requestBodyConfig.usesLowCode()
                    ? INITIAL_DATA_KEY_TRANSFORMED
                    : INITIAL_DATA_KEY_PAYLOAD);

            if (payloadObj == null) {
                // If there is no payload, we can just set an empty map as process data
                result.setProcessData(Map.of());
            } else {
                Map<String, Object> payload;
                try {
                    payload = (Map<String, Object>) payloadObj;
                } catch (ClassCastException e) {
                    throw new ProcessNodeExecutionExceptionUnknown(
                            e,
                            "Die empfangenen Webhook-Daten können nicht in die Vorgangsdaten übernommen werden. Erwartet wird ein Objekt mit Feldnamen und Werten."
                    );
                }
                result.setProcessData(payload);
            }
        } else {
            result.setProcessData(Map.of());
        }

        return result;
    }

    @Nonnull
    private static String exampleFileField(@Nonnull WebhookTriggerConfigV1 config) {
        var fileFields = config.requestBodyConfig == null ? null : config.requestBodyConfig.fileFields;
        return fileFields == null ? "file" : fileFields.stream()
                .map(StringUtils::toNullableTrimmedString)
                .filter(java.util.Objects::nonNull)
                .findFirst()
                .orElse("file");
    }

    private static boolean requestMethodAllowsBody(@Nullable String requestMethod) {
        return WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_POST.equals(requestMethod) ||
                WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_PATCH.equals(requestMethod) ||
                WebhookTriggerConfigV1.REQUEST_METHOD_OPTION_PUT.equals(requestMethod);
    }

    @Nullable
    private String resolveRequestBodyPathSegment(@Nullable String requestMethod,
                                                 @Nullable String requestBodyType) {
        if (!requestMethodAllowsBody(requestMethod)) {
            return null;
        }

        if (WebhookTriggerConfigV1.REQUEST_BODY_TYPE_OPTION_JSON.equals(requestBodyType)) {
            return "json";
        }

        if (WebhookTriggerConfigV1.REQUEST_BODY_TYPE_OPTION_FORM.equals(requestBodyType)) {
            return "form-data";
        }

        return "xml";
    }

    @Nonnull
    private String createWebhookUrl(@Nonnull ProcessEntity process,
                                    @Nullable String slug,
                                    @Nullable String requestMethod,
                                    @Nullable String requestBodyType) {
        return publicUrlService.createWebhookUrl(
                process,
                slug,
                resolveRequestBodyPathSegment(requestMethod, requestBodyType)
        );
    }

    /**
     * @return the plain-text credential of a webhook configured before stored secrets, or {@code null} if a secret is
     * selected or no plain-text value exists
     */
    @Nullable
    private static String legacyCredential(@Nullable String plainTextValue, @Nullable String secretKey) {
        return StringUtils.isNullOrEmpty(StringUtils.toNullableTrimmedString(secretKey)) && StringUtils.isNotNullOrEmpty(plainTextValue)
                ? plainTextValue
                : null;
    }

    @Nonnull
    private String describeSecret(@Nullable String secretKey) {
        var secret = findSecret(secretKey);
        return secret == null ? "des ausgewählten Geheimnisses" : "des Geheimnisses „%s“".formatted(secret.getName());
    }

    private boolean usesQueryParamAuthentication(@Nullable Boolean authRequired,
                                                 @Nullable WebhookTriggerConfigV1.WebhookConfigAuth authConfig) {
        return Boolean.TRUE.equals(authRequired) &&
                authConfig != null &&
                WebhookTriggerConfigV1.AUTH_METHOD_OPTION_QUERY_PARAM.equals(authConfig.authMethod);
    }

    @Nonnull
    private String appendQueryParameter(@Nonnull String url,
                                        @Nonnull String parameterName,
                                        @Nullable Object parameterValue) {
        return url +
                (url.contains("?") ? "&" : "?") +
                parameterName +
                "=" +
                (parameterValue == null ? "" : URLEncoder.encode(parameterValue.toString(), StandardCharsets.UTF_8));
    }
}
