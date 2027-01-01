package de.aivot.prosuna.backend.plugins.core.v1.nodes.actions;

import de.aivot.prosuna.backend.core.services.ExternalRequestGuard;
import de.aivot.prosuna.backend.core.services.GuardedOkHttpInterceptor;
import de.aivot.prosuna.backend.elements.annotations.ElementPOJOBindingProperty;
import de.aivot.prosuna.backend.elements.annotations.InputElementPOJOBinding;
import de.aivot.prosuna.backend.elements.annotations.LayoutElementPOJOBinding;
import de.aivot.prosuna.backend.elements.exceptions.ElementDataConversionException;
import de.aivot.prosuna.backend.elements.models.elements.form.input.SelectInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.SelectInputElementOption;
import de.aivot.prosuna.backend.elements.models.elements.layout.ConfigLayoutElement;
import de.aivot.prosuna.backend.elements.utils.ElementPOJOMapper;
import de.aivot.prosuna.backend.enums.ElementType;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.plugins.core.CorePlugin;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.process.enums.ProcessNodeExecutionType;
import de.aivot.prosuna.backend.process.enums.ProcessNodeType;
import de.aivot.prosuna.backend.process.enums.ProcessTaskExecutionStep;
import de.aivot.prosuna.backend.process.exceptions.ExternalServiceResponseException;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionException;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionInvalidConfiguration;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionTimeout;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionUnknown;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionSummaryContext;
import de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown;
import de.aivot.prosuna.backend.process.models.ProcessDataValueUtils;
import de.aivot.prosuna.backend.process.models.ProcessNodeDefinition;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeConfigurationValidationContext;
import de.aivot.prosuna.backend.process.models.ProcessNodePort;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResult;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskCompleted;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeDefinitionConfigurationLayoutContext;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionInitContext;
import de.aivot.prosuna.backend.process.utils.ProcessHistoryExecutionNotices;
import de.aivot.prosuna.backend.secrets.services.SecretService;
import de.aivot.prosuna.backend.utils.StringUtils;
import dev.fitko.fitconnect.core.http.api.HttpService;
import dev.fitko.fitconnect.core.http.api.RestApiException;
import dev.fitko.fitconnect.core.http.config.HttpConfig;
import dev.fitko.fitconnect.core.http.config.UserAgentConfig;
import dev.fitko.fitconnect.core.http.impl.DefaultHttpService;
import dev.fitko.fitconnect.core.http.useragent.UserAgentInterceptor;
import dev.fitko.fitconnect.rest.client.config.FitConnectEnvironment;
import dev.fitko.fitconnect.rest.model.event.EventState;
import dev.fitko.fitconnect.rest.model.submission.SentSubmission;
import dev.fitko.fitconnect.sdk.FitConnectSdk;
import dev.fitko.fitconnect.sdk.api.Addressing;
import dev.fitko.fitconnect.sdk.api.OutgoingSubmission;
import dev.fitko.fitconnect.sdk.api.Participant;
import dev.fitko.fitconnect.sdk.api.SubmissionData;
import dev.fitko.fitconnect.sdk.api.event.CaseEvent;
import dev.fitko.fitconnect.sdk.clients.OnlineService;
import dev.fitko.fitconnect.sdk.config.SdkConfigLoader;
import dev.fitko.fitconnect.sdk.config.settings.SdkSettings;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import okhttp3.Interceptor;
import okhttp3.Response;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import static de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown.detail;

@Component
public class FitConnectSendJsonActionNodeV1 implements ProcessNodeDefinition<FitConnectSendJsonActionNodeV1.SendDataFitConnectActionNodeV1Config> {
    public static final String NODE_KEY = "fit_connect_send_json";
    private static final String PORT_SUCCESS = "success";
    private static final int MAX_REDIRECTS = 4;
    private static final Set<String> SUPPORTED_ENVIRONMENTS = Set.of(
            SendDataFitConnectActionNodeV1Config.ENVIRONMENT_TEST,
            SendDataFitConnectActionNodeV1Config.ENVIRONMENT_STAGE,
            SendDataFitConnectActionNodeV1Config.ENVIRONMENT_PROD
    );

    // Diagnostic element data that describes what was sent, without credentials or contents.
    private static final String NODE_DATA_REQUEST = "request";
    // The SDK limits each request to 30 seconds, but repeats requests, and some of its certificate checks have no limit.
    // It cannot repeat a request once this limit has expired, see createHttpService.
    private static final Duration SEND_LIMIT = Duration.ofMinutes(5);

    private final SecretService secretService;
    private final JsonMapper jsonMapper;

    public FitConnectSendJsonActionNodeV1(SecretService secretService, JsonMapper jsonMapper) {
        this.secretService = secretService;
        this.jsonMapper = jsonMapper;
    }

    @Nonnull
    @Override
    public String generateExecutionSummary(@Nonnull ProcessNodeExecutionSummaryContext<FitConnectSendJsonActionNodeV1.SendDataFitConnectActionNodeV1Config> context) {
        var summary = new ExecutionSummaryMarkdown(context);
        var configuration = context.configurationOfExecutingNode();
        return "Der JSON-Datensatz wurde" + summary.completedAt() + " über FIT-Connect eingereicht."
                + detail("Bezeichnung der Verwaltungsleistung", configuration.serviceName)
                + detail("Empfänger-Zustellpunkt-ID", configuration.destinationId)
                + detail("FIT-Connect-Umgebung", normalizeEnvironment(configuration.environment))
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
    public String getName() {
        return "Daten über FIT-Connect senden";
    }

    @Nonnull
    @Override
    public String getAbstract() {
        return "Sendet JSON-Daten aus den Vorgangsdaten an einen eingerichteten FIT-Connect-Zustellpunkt.";
    }

    @Nonnull
    @Override
    public String getDescription() {
        return """
                ### Wofür verwenden Sie dieses Prozesselement?

                Übermitteln Sie Daten eines Vorgangs über FIT-Connect an eine empfangende Stelle, zum Beispiel an ein Fachsystem einer Behörde. Die Daten werden als JSON-Datensatz in einer FIT-Connect-Einreichung gesendet.

                ### Was richten Sie ein?

                Wählen Sie die FIT-Connect-Umgebung und tragen Sie die Zustellpunkt-ID des empfangenden Systems ein. Für den Versand benötigen Sie außerdem die Zustellpunkt-ID des sendenden Onlinedienstes sowie dessen Client-ID und Client-Secret. Wählen Sie das Client-Secret aus den in Prosuna gespeicherten Geheimnissen aus. Die Zustellpunkte und Zugangsdaten müssen bereits in der passenden FIT-Connect-Umgebung eingerichtet sein. Der Prosuna-Testmodus ändert die ausgewählte Umgebung nicht.

                Geben Sie den Vorgangsdatenpfad der JSON-Daten an, zum Beispiel „fachdaten“. Bereiten Sie den benötigten Datensatz bei Bedarf in einem vorherigen Schritt vor. Stimmen Sie die Kennung und Bezeichnung der Verwaltungsleistung sowie die JSON-Schema-Referenz mit dem empfangenden System ab.

                ### Was passiert bei der Ausführung?

                Prosuna liest die ausgewählten Vorgangsdaten, erstellt daraus einen JSON-Datensatz und übermittelt ihn über FIT-Connect an den Empfänger-Zustellpunkt. Das FIT-Connect-SDK übernimmt dabei die Verschlüsselung und den Versand. Der Vorgangsverlauf zeigt währenddessen den aktuellen Schritt. Sie können den Vorgang in dieser Zeit sperren oder beenden.

                Anschließend fragt Prosuna einmal den aktuellen Einreichungsstatus ab. Meldet FIT-Connect „Eingereicht (SUBMITTED)“ oder „Angenommen (ACCEPTED)“, setzt Prosuna den Vorgang über „Einreichung gesendet“ fort. Bei anderen Zuständen oder Fehlern schlägt die Aufgabe fehl. Für diesen Schritt entsteht keine Mitarbeitendenaufgabe.

                ### Welches Ergebnis steht danach bereit?

                Die Vorgangsdaten bleiben unverändert. Unter „request“ hält Prosuna in den Elementdaten fest, was gesendet wurde: Umgebung, beide Zustellpunkt-IDs, Kennung und Bezeichnung der Verwaltungsleistung, JSON-Schema-Referenz, Vorgangsdatenpfad und Größe des Datensatzes. Client-ID, Client-Secret und den Inhalt des Datensatzes speichert Prosuna dort nicht. Diese Angaben speichert Prosuna unmittelbar vor dem Senden. Sie liegen deshalb auch vor, wenn die Aufgabe danach fehlschlägt, und belegen allein nicht, dass die Einreichung zugestellt wurde.

                Der Vorgangsverlauf zeigt den Abschluss der Einreichung mit Angaben zur Verwaltungsleistung und zum Empfänger-Zustellpunkt.

                Der Abschluss bestätigt die Einreichung über FIT-Connect. Er bestätigt nicht, dass die empfangende Stelle die Daten fachlich geprüft oder das Anliegen abschließend bearbeitet hat. Das Element wartet auch nicht auf eine spätere fachliche Antwort.

                ### Wie sieht ein Beispiel aus?

                Ein Vorgang enthält unter „fachdaten“ die Angaben für eine Meldung an eine Behörde. Sie wählen diesen Vorgangsdatenpfad, den zugehörigen Empfänger-Zustellpunkt und die mit der Behörde abgestimmte Schema-Referenz. Prosuna sendet die Daten als JSON. Meldet FIT-Connect anschließend „Eingereicht (SUBMITTED)“, läuft der Vorgang in Prosuna weiter; die Bearbeitung bei der Behörde kann danach erfolgen.

                ### Was ist zu beachten?

                Dieses Element überträgt JSON-Daten, keine Anlagen. Der Datensatz muss zum vereinbarten Fachdatenschema passen. Die Angabe der Schema-Referenz ersetzt keine Prüfung der Daten gegen die Inhaltsregeln dieses Schemas.

                Ein Fehler beim Senden oder bei der anschließenden Statusabfrage kann auftreten, obwohl die Einreichung bereits zugestellt wurde. Nach fünf Minuten bricht Prosuna den Versand ab. Auch dann und wenn der Vorgangsverlauf „Ergebnis unbekannt“ zeigt, kann die Einreichung zugestellt sein oder noch zugestellt werden. Prosuna wiederholt den Versand nicht automatisch. Prüfen Sie den Versandstand, bevor Sie die Aufgabe erneut ausführen, damit dieselben Daten nicht unbeabsichtigt nochmals eingereicht werden.

                Low-Code-Skripte in der Konfiguration dieses Prozesselements können Daten nur lesen. Führen Sie Änderungen an Anlagensätzen und Datenobjekten sowie HTTP-POST-Anfragen aus Skripten in einem vorherigen Prozesselement aus.
                """;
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
        return new ProcessNodeExecutionType[]{
                ProcessNodeExecutionType.Automatic,
        };
    }

    @Nonnull
    @Override
    public List<ProcessNodePort> getPorts(@Nonnull SendDataFitConnectActionNodeV1Config configuration) {
        return List.of(
                new ProcessNodePort(
                        PORT_SUCCESS,
                        "Einreichung gesendet",
                        "Der Vorgang wird hier fortgesetzt, wenn die Einreichung gesendet wurde und FIT-Connect den Status „Eingereicht (SUBMITTED)“ oder „Angenommen (ACCEPTED)“ meldet."
                )
        );
    }

    @Nonnull
    @Override
    public ConfigLayoutElement getConfigurationLayout(@Nonnull ProcessNodeDefinitionConfigurationLayoutContext context) throws ResponseException {
        ConfigLayoutElement config;
        try {
            config = ElementPOJOMapper.createFromPOJO(SendDataFitConnectActionNodeV1Config.class);
        } catch (ElementDataConversionException e) {
            throw ResponseException.internalServerError("Die Einstellungen für den FIT-Connect-Versand konnten nicht geladen werden.", e);
        }

        config
                .findChild(SendDataFitConnectActionNodeV1Config.ENVIRONMENT_FIELD_ID, SelectInputElement.class)
                .ifPresent(field -> field.setOptions(List.of(
                        SelectInputElementOption.of(
                                SendDataFitConnectActionNodeV1Config.ENVIRONMENT_TEST,
                                SendDataFitConnectActionNodeV1Config.ENVIRONMENT_TEST
                        ),
                        SelectInputElementOption.of(
                                SendDataFitConnectActionNodeV1Config.ENVIRONMENT_STAGE,
                                SendDataFitConnectActionNodeV1Config.ENVIRONMENT_STAGE
                        ),
                        SelectInputElementOption.of(
                                SendDataFitConnectActionNodeV1Config.ENVIRONMENT_PROD,
                                SendDataFitConnectActionNodeV1Config.ENVIRONMENT_PROD
                        )
                )));
        return config;
    }

    @Nullable
    @Override
    public Map<String, List<String>> validateConfiguration(@Nonnull ProcessNodeConfigurationValidationContext<SendDataFitConnectActionNodeV1Config> context) {
        if (!context.isAuthoring()) {
            return null;
        }
        var processNodeEntity = context.thisNode();
        var configuration = context.configuration();
        var errors = new LinkedHashMap<String, List<String>>();
        var environment = normalizeEnvironment(configuration.environment);
        if (environment == null || !SUPPORTED_ENVIRONMENTS.contains(environment)) {
            errors.put(
                    SendDataFitConnectActionNodeV1Config.ENVIRONMENT_FIELD_ID,
                    List.of("Wählen Sie eine unterstützte FIT-Connect-Umgebung aus.")
            );
        }
        validateUuid(
                configuration.destinationId,
                SendDataFitConnectActionNodeV1Config.DESTINATION_ID_FIELD_ID,
                "Geben Sie eine gültige Empfänger-Zustellpunkt-ID im UUID-Format an.",
                errors
        );
        validateUuid(
                configuration.senderDestinationId,
                SendDataFitConnectActionNodeV1Config.SENDER_DESTINATION_ID_FIELD_ID,
                "Geben Sie eine gültige Zustellpunkt-ID des Onlinedienstes im UUID-Format an.",
                errors
        );
        return errors.isEmpty() ? null : errors;
    }

    @Override
    public ProcessNodeExecutionResult init(@Nonnull ProcessNodeExecutionInitContext<SendDataFitConnectActionNodeV1Config> context) throws ProcessNodeExecutionException {
        final SendDataFitConnectActionNodeV1Config config = context.getConfigurationOfExecutingNode();
        final String environmentName = requireEnvironment(config.environment);
        final FitConnectEnvironment environment = resolveEnvironment(environmentName);
        final UUID destinationId = requireUuid(
                config.destinationId,
                "Empfänger-Zustellpunkt-ID"
        );
        final UUID senderDestinationId = requireUuid(
                config.senderDestinationId,
                "Zustellpunkt-ID des Onlinedienstes"
        );

        var jsonData = ProcessDataValueUtils
                .resolveProcessDataValue(
                        context.getCurrentProcessExecutionData(),
                        config.jsonDatasetProcessKey
                );
        var jsonBody = jsonMapper.writeValueAsString(jsonData);

        final URI serviceSchema;
        try {
            serviceSchema = URI.create(config.jsonSchemaLink);
        } catch (Exception e) {
            throw new ProcessNodeExecutionExceptionInvalidConfiguration(
                    e,
                    "Die JSON-Schema-Referenz ist keine gültige URI."
            );
        }

        final OutgoingSubmission submission = OutgoingSubmission
                .to(Participant.of(
                        destinationId,
                        Addressing.toService(config.serviceIdentifier, config.serviceName)
                ))
                .setData(SubmissionData.json(jsonBody, serviceSchema))
                .build();

        final String senderClientSecret = resolveSenderClientSecret(config);

        // Recorded before sending, so it is known what was sent if the result is not. It leaves out the client ID, the
        // secret and the content, and those parts of the schema reference that can hold credentials.
        final var request = new LinkedHashMap<String, Object>();
        request.put("environment", environmentName);
        request.put("destinationId", destinationId.toString());
        request.put("senderDestinationId", senderDestinationId.toString());
        request.put("serviceIdentifier", config.serviceIdentifier);
        request.put("serviceName", config.serviceName);
        request.put("schemaReference", serviceSchema.toString().replaceFirst("[?#].*", "").replaceFirst("//[^/]*@", "//"));
        request.put("processDataPath", config.jsonDatasetProcessKey);
        request.put("bodySizeBytes", jsonBody.getBytes(StandardCharsets.UTF_8).length);
        final Map<String, Object> nodeData = Map.of(NODE_DATA_REQUEST, request);

        final CaseEvent status;
        try {
            // One call for all requests. If the task ends after the submission, the failed status query names the delivery.
            status = context.runExternalCall(nodeData, ProcessTaskExecutionStep.WaitingForResponse, SEND_LIMIT,
                    () -> send(submission, config.senderClientId, senderClientSecret, environment, environmentName,
                            destinationId, senderDestinationId));
        } catch (InterruptedException | TimeoutException e) {
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            throw new ProcessNodeExecutionExceptionTimeout(
                    e,
                    "Der FIT-Connect-Versand an den Zustellpunkt „%s“ in der Umgebung „%s“ wurde %s. Der JSON-Datensatz kann bereits zugestellt sein oder noch zugestellt werden. Prüfen Sie den Versandstand, bevor Sie die Aufgabe erneut ausführen.",
                    destinationId,
                    environmentName,
                    e instanceof TimeoutException ? "nach %d Minuten abgebrochen".formatted(SEND_LIMIT.toMinutes()) : "unterbrochen"
            ).setHistoryDetails(ProcessHistoryExecutionNotices.DETAILS);
        }

        if (status.state() != EventState.ACCEPTED && status.state() != EventState.SUBMITTED) {
            var problems = status.problems() == null ? null : status.problems().stream()
                    .filter(Objects::nonNull)
                    .map(problem -> "%s: %s (%s)".formatted(problem.getTitle(), problem.getDetail(), problem.getType()))
                    .collect(Collectors.joining("; "));
            throw ProcessHistoryExecutionNotices.withAdvice(new ProcessNodeExecutionExceptionUnknown(
                    new ExternalServiceResponseException(problems),
                    "FIT-Connect meldet für die Einreichung an den Zustellpunkt „%s“ in der Umgebung „%s“ den Status „%s“. Dieses Prozesselement setzt den Vorgang nur bei „Eingereicht (SUBMITTED)“ oder „Angenommen (ACCEPTED)“ fort.",
                    destinationId,
                    environmentName,
                    status.state()
            ), "Der JSON-Datensatz wurde bereits übergeben. Prüfen Sie den Versandstand, bevor Sie die Aufgabe erneut ausführen.");
        }

        return ProcessNodeExecutionResultTaskCompleted
                .of(PORT_SUCCESS)
                .setNodeData(nodeData);
    }

    /** Sends the submission and returns its status. */
    @Nonnull
    private CaseEvent send(@Nonnull OutgoingSubmission submission,
                           @Nonnull String clientId,
                           @Nonnull String clientSecret,
                           @Nonnull FitConnectEnvironment environment,
                           @Nonnull String environmentName,
                           @Nonnull UUID destinationId,
                           @Nonnull UUID senderDestinationId) throws ProcessNodeExecutionException {
        // A repeated PUT request can fail after the first one has been delivered.
        final var handedIn = new AtomicBoolean();
        final OnlineService onlineService;
        try {
            onlineService = createOnlineService(clientId, clientSecret, environment, senderDestinationId, () -> handedIn.set(true));
        } catch (Exception e) {
            throw new ProcessNodeExecutionExceptionUnknown(
                    e,
                    "Der FIT-Connect-Versand konnte für den Onlinedienst-Zustellpunkt „%s“ in der Umgebung „%s“ nicht vorbereitet werden.",
                    senderDestinationId,
                    environmentName
            );
        }

        final SentSubmission sentSubmission;
        try {
            sentSubmission = onlineService.send(submission);
        } catch (Exception e) {
            // If the task ended before the submission was handed in, there is nothing to check.
            if (!handedIn.get()) ExternalRequestGuard.requireNoneRefused();
            // Only a PUT hands in the submission. The SDK repeats it, so even its rejection can follow a delivery.
            if (hasRestCause(e, error -> error.isNotFound() && !"PUT".equals(error.getMethod()))) {
                throw new ProcessNodeExecutionExceptionInvalidConfiguration(
                        e,
                        "Eine für den FIT-Connect-Versand benötigte Ressource wurde nicht gefunden. Empfänger-Zustellpunkt: „%s“. Umgebung: „%s“.",
                        destinationId,
                        environmentName
                );
            }
            if (hasRestCause(e, error -> error.isClientError() && !"PUT".equals(error.getMethod()))) {
                throw new ProcessNodeExecutionExceptionUnknown(
                        e,
                        "Beim Senden des JSON-Datensatzes an den FIT-Connect-Zustellpunkt „%s“ in der Umgebung „%s“ ist ein Fehler aufgetreten.",
                        destinationId,
                        environmentName
                );
            }
            throw new ProcessNodeExecutionExceptionUnknown(
                    e,
                    "Beim Senden des JSON-Datensatzes an den FIT-Connect-Zustellpunkt „%s“ in der Umgebung „%s“ ist ein Fehler aufgetreten. Die Einreichung kann trotzdem zugestellt worden sein. Prüfen Sie den Versandstand, bevor Sie die Aufgabe erneut ausführen.",
                    destinationId,
                    environmentName
            ).setHistoryDetails(ProcessHistoryExecutionNotices.DETAILS);
        }

        try {
            return onlineService.cases().logOf(sentSubmission).latest();
        } catch (Exception e) {
            throw new ProcessNodeExecutionExceptionUnknown(
                    e,
                    "Der JSON-Datensatz wurde an FIT-Connect übergeben. Der Status der Einreichung für den Zustellpunkt „%s“ in der Umgebung „%s“ konnte nicht abgefragt werden.",
                    destinationId,
                    environmentName
            ).setHistoryDetails(ProcessHistoryExecutionNotices.DETAILS);
        }
    }

    /** @param onHandIn runs after each PUT request that was sent, because only these hand in the submission */
    @Nonnull
    OnlineService createOnlineService(@Nonnull String clientId,
                                      @Nonnull String clientSecret,
                                      @Nonnull FitConnectEnvironment environment,
                                      @Nonnull UUID senderDestinationId,
                                      @Nonnull Runnable onHandIn) {
        return FitConnectSdk
                .fromConfigBuilder()
                .credentials(clientId, clientSecret)
                .environment(environment)
                .customization()
                .withCustomHttpService(createHttpService(onHandIn))
                .build()
                .onlineService(senderDestinationId);
    }

    /**
     * The default client of the SDK, except that every request is checked and handed over under the lock on the instance.
     * The SDK fetches a token, the destination and the schema first and repeats failed requests, even if its thread was
     * interrupted. OkHttp would also send follow-ups on its own, e.g. a second PUT after {@code Retry-After: 0}.
     */
    @Nonnull
    static HttpService createHttpService(@Nonnull Runnable onHandIn) {
        var sdk = SdkConfigLoader.loadBuildInfo(SdkSettings.BUILD_INFO_NAME);
        return new DefaultHttpService(
                HttpConfig.builder().build(),
                // The SDK would add its interceptor after the guarded one, which replaces the rest of the chain.
                null,
                List.of(
                        new UserAgentInterceptor(new UserAgentConfig(sdk.productName(), sdk.productVersion())),
                        FitConnectSendJsonActionNodeV1::followRedirects,
                        chain -> {
                            var sent = true;
                            try {
                                return chain.proceed(chain.request());
                            } catch (ExternalRequestGuard.RefusedException exception) {
                                sent = false;
                                throw exception;
                            } finally {
                                if (sent && "PUT".equals(chain.request().method())) onHandIn.run();
                            }
                        },
                        new GuardedOkHttpInterceptor()
                ),
                null
        );
    }

    /** The address of a schema can redirect. Each redirect is a request of its own, and only those of GET are followed. */
    @Nonnull
    private static Response followRedirects(@Nonnull Interceptor.Chain chain) throws IOException {
        var request = chain.request();
        var response = chain.proceed(request);
        for (int redirects = 0; redirects < MAX_REDIRECTS && "GET".equals(request.method()) && response.isRedirect(); redirects++) {
            var location = response.header("Location");
            var target = location == null ? null : request.url().resolve(location);
            if (target == null || (request.isHttps() && !target.isHttps())) break;
            response.close();
            var next = request.newBuilder().url(target);
            if (!target.host().equals(request.url().host()) || target.port() != request.url().port()) next.removeHeader("Authorization");
            request = next.build();
            response = chain.proceed(request);
        }
        return response;
    }

    @Nonnull
    private String resolveSenderClientSecret(
            @Nonnull SendDataFitConnectActionNodeV1Config config
    ) throws ProcessNodeExecutionException {
        final UUID senderClientSecretKey;
        try {
            senderClientSecretKey = UUID.fromString(config.senderClientSecret);
        } catch (Exception e) {
            throw new ProcessNodeExecutionExceptionInvalidConfiguration(
                    e,
                    "Wählen Sie ein gültiges gespeichertes Geheimnis mit dem Client-Secret des Onlinedienstes aus."
            );
        }

        final var senderClientSecretEntity = secretService
                .retrieve(senderClientSecretKey)
                .orElseThrow(() -> new ProcessNodeExecutionExceptionInvalidConfiguration("Das ausgewählte Geheimnis mit dem Client-Secret wurde nicht gefunden."));

        final String senderClientSecret;
        try {
            senderClientSecret = secretService.decrypt(senderClientSecretEntity);
        } catch (Exception e) {
            throw new ProcessNodeExecutionExceptionInvalidConfiguration(
                    e,
                    "Das gespeicherte Client-Secret des Onlinedienstes konnte nicht gelesen werden."
            );
        }

        return senderClientSecret;
    }

    private static void validateUuid(@Nullable String rawValue,
                                     @Nonnull String fieldId,
                                     @Nonnull String errorMessage,
                                     @Nonnull Map<String, List<String>> errors) {
        try {
            UUID.fromString(StringUtils.toNullableTrimmedString(rawValue));
        } catch (Exception e) {
            errors.put(fieldId, List.of(errorMessage));
        }
    }

    @Nonnull
    private static UUID requireUuid(@Nullable String rawValue,
                                    @Nonnull String description) throws ProcessNodeExecutionExceptionInvalidConfiguration {
        var value = StringUtils.toNullableTrimmedString(rawValue);
        if (value == null) {
            throw new ProcessNodeExecutionExceptionInvalidConfiguration(
                    "Geben Sie die %s an.",
                    description
            );
        }
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException e) {
            throw new ProcessNodeExecutionExceptionInvalidConfiguration(
                    e,
                    "Die %s „%s“ ist keine gültige UUID.",
                    description,
                    value
            );
        }
    }

    @Nonnull
    private static FitConnectEnvironment resolveEnvironment(@Nonnull String environment) {
        return switch (environment) {
            case SendDataFitConnectActionNodeV1Config.ENVIRONMENT_TEST -> FitConnectEnvironment.TEST;
            case SendDataFitConnectActionNodeV1Config.ENVIRONMENT_STAGE -> FitConnectEnvironment.STAGE;
            case SendDataFitConnectActionNodeV1Config.ENVIRONMENT_PROD -> FitConnectEnvironment.PROD;
            default -> throw new IllegalArgumentException("Nicht unterstützte FIT-Connect-Umgebung: " + environment);
        };
    }

    @Nullable
    private static String normalizeEnvironment(@Nullable String rawEnvironment) {
        var environment = StringUtils.toNullableTrimmedString(rawEnvironment);
        return environment == null ? null : environment.toUpperCase(Locale.ROOT);
    }

    @Nonnull
    private static String requireEnvironment(@Nullable String rawEnvironment) throws ProcessNodeExecutionExceptionInvalidConfiguration {
        var environment = normalizeEnvironment(rawEnvironment);
        if (environment == null || !SUPPORTED_ENVIRONMENTS.contains(environment)) {
            throw new ProcessNodeExecutionExceptionInvalidConfiguration(
                    "Wählen Sie TEST, STAGE oder PROD als FIT-Connect-Umgebung aus."
            );
        }
        return environment;
    }

    private static boolean hasRestCause(@Nonnull Throwable throwable, @Nonnull Predicate<RestApiException> condition) {
        Throwable current = throwable;
        while (current != null) {
            if (current instanceof RestApiException restApiException && condition.test(restApiException)) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    @Nonnull
    @Override
    public Class<SendDataFitConnectActionNodeV1Config> getNodeConfigurationClass() {
        return SendDataFitConnectActionNodeV1Config.class;
    }

    /** Configuration required to transmit JSON process data through FIT-Connect. */
    @LayoutElementPOJOBinding(id = FitConnectSendJsonActionNodeV1.NODE_KEY, type = ElementType.ConfigLayout)
    public static class SendDataFitConnectActionNodeV1Config {
        public static final String ENVIRONMENT_FIELD_ID = "environment";
        public static final String ENVIRONMENT_TEST = "TEST";
        public static final String ENVIRONMENT_STAGE = "STAGE";
        public static final String ENVIRONMENT_PROD = "PROD";
        public static final String SERVICE_IDENTIFIER_FIELD_ID = "serviceIdentifier";
        public static final String SERVICE_NAME_FIELD_ID = "serviceName";
        public static final String DESTINATION_ID_FIELD_ID = "destinationId";
        public static final String SENDER_DESTINATION_ID_FIELD_ID = "senderDestinationId";
        public static final String SENDER_CLIENT_ID_FIELD_ID = "senderClientId";
        public static final String SENDER_CLIENT_SECRET_KEY_FIELD_ID = "senderClientSecret";
        public static final String JSON_DATASET_PROCESS_KEY_FIELD_ID = "jsonDatasetProcessKey";
        public static final String JSON_SCHEMA_LINK_FIELD_ID = "jsonSchemaLink";

        /** FIT-Connect environment used for all sender API calls. */
        @InputElementPOJOBinding(id = ENVIRONMENT_FIELD_ID, type = ElementType.Select, properties = {
                @ElementPOJOBindingProperty(key = "label", strValue = "FIT-Connect-Umgebung"),
                @ElementPOJOBindingProperty(key = "hint", strValue = "Wählen Sie die Umgebung, in der der Zustellpunkt eingerichtet ist. Der Prosuna-Testmodus ändert diese Auswahl nicht."),
                @ElementPOJOBindingProperty(key = "required", boolValue = true),
                @ElementPOJOBindingProperty(key = "weight", doubleValue = 6.0),
        })
        public String environment;

        /** Identifier of the service type assigned to the submission. */
        @InputElementPOJOBinding(id = SERVICE_IDENTIFIER_FIELD_ID, type = ElementType.Text, properties = {
                @ElementPOJOBindingProperty(key = "label", strValue = "Kennung der Verwaltungsleistung"),
                @ElementPOJOBindingProperty(key = "hint", strValue = "Geben Sie die Kennung der Verwaltungsleistung an, der die Einreichung zugeordnet werden soll. Stimmen Sie diese Angabe mit dem empfangenden System ab."),
                @ElementPOJOBindingProperty(key = "required", boolValue = true),
                @ElementPOJOBindingProperty(key = "weight", doubleValue = 6.0),
        })
        public String serviceIdentifier;

        /** Human-readable service name assigned to the submission. */
        @InputElementPOJOBinding(id = SERVICE_NAME_FIELD_ID, type = ElementType.Text, properties = {
                @ElementPOJOBindingProperty(key = "label", strValue = "Bezeichnung der Verwaltungsleistung"),
                @ElementPOJOBindingProperty(key = "hint", strValue = "Geben Sie die Bezeichnung der Verwaltungsleistung für diese Einreichung an."),
                @ElementPOJOBindingProperty(key = "required", boolValue = true),
                @ElementPOJOBindingProperty(key = "weight", doubleValue = 6.0),
        })
        public String serviceName;

        /** UUID of the receiving organisation in the selected FIT-Connect environment. */
        @InputElementPOJOBinding(id = DESTINATION_ID_FIELD_ID, type = ElementType.Text, properties = {
                @ElementPOJOBindingProperty(key = "label", strValue = "Empfänger-Zustellpunkt-ID"),
                @ElementPOJOBindingProperty(key = "hint", strValue = "Geben Sie die Zustellpunkt-ID des empfangenden Systems in der gewählten FIT-Connect-Umgebung an."),
                @ElementPOJOBindingProperty(key = "required", boolValue = true),
                @ElementPOJOBindingProperty(key = "weight", doubleValue = 6.0),
        })
        public String destinationId;

        /** UUID of the type-C online service that sends the submission. */
        @InputElementPOJOBinding(id = SENDER_DESTINATION_ID_FIELD_ID, type = ElementType.Text, properties = {
                @ElementPOJOBindingProperty(key = "label", strValue = "Zustellpunkt-ID des Onlinedienstes"),
                @ElementPOJOBindingProperty(key = "hint", strValue = "Geben Sie die Zustellpunkt-ID des Onlinedienstes an, der die Einreichung sendet."),
                @ElementPOJOBindingProperty(key = "required", boolValue = true),
                @ElementPOJOBindingProperty(key = "weight", doubleValue = 6.0),
        })
        public String senderDestinationId;

        /** Client ID used to authenticate the sender against FIT-Connect. */
        @InputElementPOJOBinding(id = SENDER_CLIENT_ID_FIELD_ID, type = ElementType.Text, properties = {
                @ElementPOJOBindingProperty(key = "label", strValue = "Client-ID"),
                @ElementPOJOBindingProperty(key = "hint", strValue = "Geben Sie die Client-ID der FIT-Connect-Zugangsdaten für diesen Onlinedienst an."),
                @ElementPOJOBindingProperty(key = "required", boolValue = true),
                @ElementPOJOBindingProperty(key = "weight", doubleValue = 6.0),
        })
        public String senderClientId;

        /** Secret reference whose decrypted value is the FIT-Connect sender client secret. */
        @InputElementPOJOBinding(id = SENDER_CLIENT_SECRET_KEY_FIELD_ID, type = ElementType.SecretSelectInput, properties = {
                @ElementPOJOBindingProperty(key = "label", strValue = "Client-Secret"),
                @ElementPOJOBindingProperty(key = "hint", strValue = "Wählen Sie das in Prosuna hinterlegte Geheimnis aus, das das Client-Secret dieser Client-ID enthält."),
                @ElementPOJOBindingProperty(key = "required", boolValue = true),
                @ElementPOJOBindingProperty(key = "weight", doubleValue = 6.0),
        })
        public String senderClientSecret;

        /** Process-data key from which the JSON submission body is read. */
        @InputElementPOJOBinding(id = JSON_DATASET_PROCESS_KEY_FIELD_ID, type = ElementType.ProcessDataKeyInput, properties = {
                @ElementPOJOBindingProperty(key = "label", strValue = "Vorgangsdatenpfad der JSON-Daten"),
                @ElementPOJOBindingProperty(key = "hint", strValue = "Geben Sie den Pfad zu den zu sendenden Daten an, zum Beispiel fachdaten. Das angezeigte Präfix $. steht für die Vorgangsdatenebene."),
                @ElementPOJOBindingProperty(key = "required", boolValue = true),
                @ElementPOJOBindingProperty(key = "weight", doubleValue = 12.0),
        })
        public String jsonDatasetProcessKey;

        /** URI identifying the JSON schema expected by the receiving service. */
        @InputElementPOJOBinding(id = JSON_SCHEMA_LINK_FIELD_ID, type = ElementType.Text, properties = {
                @ElementPOJOBindingProperty(key = "label", strValue = "JSON-Schema-Referenz (URI)"),
                @ElementPOJOBindingProperty(key = "hint", strValue = "Geben Sie die URI des JSON-Schemas an, das der Zustellpunkt für diese Verwaltungsleistung unterstützt. Übernehmen Sie die Angabe aus der FIT-Connect-Konfiguration des Zustellpunkts."),
                @ElementPOJOBindingProperty(key = "required", boolValue = true),
                @ElementPOJOBindingProperty(key = "weight", doubleValue = 12.0),
        })
        public String jsonSchemaLink;
    }
}
