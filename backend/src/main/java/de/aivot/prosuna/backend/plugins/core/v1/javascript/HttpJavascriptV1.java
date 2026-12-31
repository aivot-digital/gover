package de.aivot.prosuna.backend.plugins.core.v1.javascript;

import de.aivot.prosuna.backend.core.exceptions.HttpConnectionException;
import de.aivot.prosuna.backend.core.models.HttpServiceHeaders;
import de.aivot.prosuna.backend.core.services.AuthoredTargetHttpService;
import de.aivot.prosuna.backend.core.services.ExternalRequestGuard;
import de.aivot.prosuna.backend.javascript.providers.JavascriptFunctionProvider;
import de.aivot.prosuna.backend.javascript.services.ScriptChangeGuard;
import de.aivot.prosuna.backend.plugins.core.CorePlugin;
import de.aivot.prosuna.backend.utils.StringUtils;
import jakarta.annotation.Nonnull;
import org.graalvm.polyglot.HostAccess;
import org.graalvm.polyglot.Value;
import org.springframework.boot.http.client.FilteredHostException;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClientException;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpResponse;

/**
 * SPI for providing HTTP functions to the Javascript environment.
 */
@Service
public class HttpJavascriptV1 implements JavascriptFunctionProvider {
    // Scripts call addresses that process authors choose, so internal addresses are blocked.
    private final AuthoredTargetHttpService httpService;

    public HttpJavascriptV1(AuthoredTargetHttpService httpService) {
        this.httpService = httpService;
    }

    @Nonnull
    @Override
    public String getComponentKey() {
        return "http";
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
    public String getName() {
        return "HTTP-Funktionen";
    }

    @Nonnull
    @Override
    public String getAbstract() {
        return "Diese JavaScript-Funktionsbibliothek ermöglicht HTTP-Anfragen an externe Dienste.";
    }

    @Nonnull
    @Override
    public String getDescription() {
        return """
                Ermöglicht HTTP-Aufrufe aus JavaScript-Ausdrücken, um externe Dienste anzusprechen.

                Die Funktionsbibliothek unterstützt GET- und POST-Anfragen mit frei definierbaren Headern. POST-Anfragen können zusätzlich einen Textinhalt übertragen; Status und Antwortinhalt stehen anschließend für die weitere Verarbeitung zur Verfügung. Ist das Ziel nicht erreichbar oder seine Adresse gesperrt, ist der Status 500 und der Antwortinhalt beschreibt den Fehler.

                In der Konfiguration von Prozesselementen, die auf einen externen Dienst warten, zum Beispiel KI-Elementen, „HTTP-Schnittstelle aufrufen“, „Dokument erstellen (PDF)“ und „E-Mail versenden“, sind nur GET-Anfragen möglich. Senden Sie POST-Anfragen dafür in einem vorherigen Prozesselement.
                """;
    }

    @Override
    public String[] getMethodTypeDefinitions() {
        return new String[]{
                "get(url: string, headers: Record<string, string>): {statusCode: number; body: string};",
                "post(url: string, body: string, headers: Record<string, string>): {statusCode: number; body: string};"
        };
    }

    /**
     * Sends a GET request to the given URL with the given headers.
     *
     * @param url         The URL to send the request to.
     * @param headerValue The headers to send with the request.
     * @return The response of the request.
     * @throws IOException          If an I/O error occurs.
     * @throws InterruptedException If the request is interrupted.
     */
    @HostAccess.Export
    public HttpResult get(String url, Value headerValue) throws IOException, InterruptedException {
        var headers = polyglotValueToMap(headerValue);

        HttpResponse<String> response;
        try {
            response = ExternalRequestGuard.send(() -> httpService
                    .get(URI.create(url), HttpServiceHeaders.of(headers)));
        } catch (HttpConnectionException | RestClientException | FilteredHostException | IllegalArgumentException e) {
            // The client reports failed connections and blocked addresses unchecked.
            return failure(e);
        }

        return new HttpResult(response.statusCode(), response.body());
    }

    /**
     * Sends a POST request to the given URL with the given body and headers.
     *
     * @param url         The URL to send the request to.
     * @param body        The body of the request as a String.
     * @param headerValue The headers to send with the request.
     * @return The response of the request.
     * @throws IOException          If an I/O error occurs.
     * @throws InterruptedException If the request is interrupted.s
     */
    @HostAccess.Export
    public HttpResult post(String url, String body, Value headerValue) throws IOException, InterruptedException {
        ScriptChangeGuard.requireChangesAllowed();

        var headers = polyglotValueToMap(headerValue);

        HttpResponse<String> response;
        try {
            response = ExternalRequestGuard.send(() -> httpService
                    .post(URI.create(url), body, HttpServiceHeaders.of(headers)));
        } catch (HttpConnectionException | RestClientException | FilteredHostException | IllegalArgumentException e) {
            // The client reports failed connections and blocked addresses unchecked.
            return failure(e);
        }

        return new HttpResult(response.statusCode(), response.body());
    }

    /**
     * Neither returns nor throws the original message: it can quote the URL and header values, which can hold
     * credentials, and scripts store the result in the process data.
     *
     * @throws IllegalArgumentException if the script passed an invalid URL or header
     */
    @Nonnull
    private static HttpResult failure(@Nonnull Exception e) {
        if (e instanceof IllegalArgumentException) {
            throw new IllegalArgumentException("Die Zieladresse (URL) oder ein Header für den HTTP-Aufruf ist ungültig.");
        }
        return new HttpResult(500, e instanceof FilteredHostException filteredHost
                ? "Die Adresse %s ist für HTTP-Aufrufe aus Prozessen gesperrt.".formatted(StringUtils.quote(filteredHost.getHost()))
                : "Die HTTP-Schnittstelle konnte nicht erreicht werden.");
    }

    /**
     * Represents the result of an HTTP request.
     */
    public static class HttpResult {
        @HostAccess.Export
        public final int statusCode;

        @HostAccess.Export
        public final String body;

        public HttpResult(int statusCode, String body) {
            this.statusCode = statusCode;
            this.body = body;
        }
    }
}
