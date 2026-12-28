package de.aivot.prosuna.backend.user.services;

import de.aivot.prosuna.backend.core.exceptions.HttpConnectionException;
import de.aivot.prosuna.backend.core.models.HttpServiceHeaders;
import de.aivot.prosuna.backend.core.services.HttpService;
import de.aivot.prosuna.backend.core.services.JsonMapperFactory;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.models.config.KeycloakConfig;
import de.aivot.prosuna.backend.user.models.KeycloakUser;
import org.json.JSONObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.core.JacksonException;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.*;

@Component
public class KeyCloakApiService {
    static final int USER_LIST_PAGE_SIZE = 1000;

    private final static Logger logger = LoggerFactory.getLogger(KeyCloakApiService.class);

    private final KeycloakConfig keyCloakOIDCConfig;
    private final HttpService httpService;

    @Autowired
    public KeyCloakApiService(KeycloakConfig keyCloakOIDCConfig, HttpService httpService) {
        this.keyCloakOIDCConfig = keyCloakOIDCConfig;
        this.httpService = httpService;
    }

    public KeycloakUser createUser(KeycloakUser userToCreate) throws ResponseException {
        // Normalize the user object before creating
        userToCreate.setId(null);
        userToCreate.setEmailVerified(false);

        var mapper = JsonMapperFactory
                .getInstance();

        String keycloakUserJson;
        try {
            keycloakUserJson = mapper.writeValueAsString(userToCreate);
        } catch (JacksonException e) {
            throw ResponseException.internalServerError("Das Konto konnte nicht angelegt werden.", e);
        }

        String accessToken;
        try {
            accessToken = getAccessToken();
        } catch (URISyntaxException | IOException | HttpConnectionException e) {
            throw ResponseException
                    .internalServerError("Das Konto konnte nicht angelegt werden, da die Anmeldung beim Identitätsanbieter fehlgeschlagen ist.", e);
        }

        URI uri;
        try {
            uri = new URI(keyCloakOIDCConfig.getInternalHostname() + "/admin/realms/" + keyCloakOIDCConfig.getRealm() + "/users");
        } catch (URISyntaxException e) {
            throw ResponseException
                    .internalServerError("Das Konto konnte nicht angelegt werden, da die Adresse des Identitätsanbieters ungültig ist.", e);
        }

        ResponseEntity<Void> response;
        try {
            response = httpService
                    .postEntity(
                            uri,
                            keycloakUserJson,
                            HttpServiceHeaders
                                    .create()
                                    .withContentType(MediaType.APPLICATION_JSON_VALUE)
                                    .withAuthorizationBearer(accessToken),
                            Void.class
                    );
        } catch (RestClientResponseException e) {
            throw mapUserModificationException("Das Konto konnte nicht angelegt werden.", e);
        }

        if (response.getStatusCode().isError()) {
            throw switch (response.getStatusCode()) {
                case HttpStatus.BAD_REQUEST ->  ResponseException
                        .badRequest("Das Konto konnte nicht angelegt werden. Prüfen Sie die Eingaben.");
                case HttpStatus.FORBIDDEN ->  ResponseException
                        .badRequest("Die Anbindung an den Identitätsanbieter hat keine Berechtigung, Konten anzulegen.");
                default -> ResponseException
                        .internalServerError("Das Konto konnte nicht angelegt werden. Status-Code: " + response.getStatusCode());
            };
        }

        // Extract the created user ID from the Location header because no http body is returned
        var location = response.getHeaders().getFirst("Location");
        if (location == null || location.isEmpty()) {
            throw ResponseException.internalServerError("Die Anfrage zur Kontoanlage wurde an den Identitätsanbieter übermittelt, die Kennung des Kontos konnte jedoch nicht ermittelt werden. Prüfen Sie beim Identitätsanbieter, ob das Konto angelegt wurde, bevor Sie die Anlage erneut ausführen.");
        }

        String createdUserId = location
                .substring(location.lastIndexOf("/") + 1);

        var lookupFailureMessage = "Die Anfrage zur Kontoanlage wurde an den Identitätsanbieter übermittelt, das Konto konnte anschließend jedoch nicht geladen werden. Prüfen Sie beim Identitätsanbieter, ob das Konto angelegt wurde, bevor Sie die Anlage erneut ausführen.";
        final Optional<KeycloakUser> createdUser;
        try {
            createdUser = retrieveUser(createdUserId);
        } catch (ResponseException e) {
            throw ResponseException.internalServerError(lookupFailureMessage, e);
        }
        return createdUser.orElseThrow(() -> ResponseException.internalServerError(lookupFailureMessage));
    }

    /**
     * Lists all users of the realm. Keycloak returns at most one page per request, so the pages are requested until
     * one is not full.
     */
    public Collection<KeycloakUser> listUsers() throws ResponseException {
        var users = new ArrayList<KeycloakUser>();

        var first = 0;
        Collection<KeycloakUser> page;
        do {
            page = listUsersPage(first);
            users.addAll(page);
            first += USER_LIST_PAGE_SIZE;
        } while (page.size() >= USER_LIST_PAGE_SIZE);

        return users;
    }

    private Collection<KeycloakUser> listUsersPage(int first) throws ResponseException {
        HttpResponse<String> response;
        try {
            response = get("/users?first=" + first + "&max=" + USER_LIST_PAGE_SIZE);
        } catch (URISyntaxException | IOException | HttpConnectionException e) {
            throw ResponseException.internalServerError("Die Liste der Mitarbeiter:innen konnte nicht geladen werden.", e);
        }

        if (response.statusCode() != 200) {
            throw ResponseException.internalServerErrorWithDetails("Die Liste der Mitarbeiter:innen konnte nicht geladen werden.", "Status-Code: " + response.statusCode() + " - " + response.body());
        }

        var mapper = JsonMapperFactory
                .getInstance();

        Collection<KeycloakUser> keycloakUsers;
        try {
            keycloakUsers = mapper.readerForListOf(KeycloakUser.class).readValue(response.body());
        } catch (JacksonException e) {
            throw ResponseException.internalServerError("Das Konto konnte nicht geladen werden.", e);
        }

        return keycloakUsers;
    }


    public Optional<KeycloakUser> retrieveUser(String userId) throws ResponseException {
        HttpResponse<String> response;
        try {
            response = get("/users/" + userId);
        } catch (HttpConnectionException | IOException | URISyntaxException e) {
            throw ResponseException.internalServerError("Mitarbeiter:in mit der ID " + userId + " konnte nicht geladen werden.", e);
        }

        if (response.statusCode() != 200) {
            if (response.statusCode() == 404) {
                return Optional.empty();
            } else {
                throw ResponseException.internalServerErrorWithDetails("Mitarbeiter:in mit der ID " + userId + " konnte nicht geladen werden.", "Status-Code: " + response.statusCode() + " - " + response.body());
            }
        }

        var mapper = JsonMapperFactory
                .getInstance();

        KeycloakUser keycloakUser;
        try {
            keycloakUser = mapper.readValue(response.body(), KeycloakUser.class);
        } catch (JacksonException e) {
            throw ResponseException.internalServerError("Das Konto konnte nicht geladen werden.", e);
        }

        return Optional.of(keycloakUser);
    }

    public KeycloakUser updateUser(String userId, KeycloakUser userToUpdate) throws ResponseException {
        // Normalize the user object before updating
        userToUpdate.setId(userId);

        var mapper = JsonMapperFactory
                .getInstance();

        String keycloakUserJson;
        try {
            keycloakUserJson = mapper.writeValueAsString(userToUpdate);
        } catch (JacksonException e) {
            throw ResponseException.internalServerError("Die Kontodaten konnten nicht aktualisiert werden.", e);
        }

        String accessToken;
        try {
            accessToken = getAccessToken();
        } catch (URISyntaxException | IOException | HttpConnectionException e) {
            throw ResponseException
                    .internalServerError("Die Kontodaten konnten nicht aktualisiert werden, da die Anmeldung beim Identitätsanbieter fehlgeschlagen ist.", e);
        }

        URI uri;
        try {
            uri = new URI(keyCloakOIDCConfig.getInternalHostname() + "/admin/realms/" + keyCloakOIDCConfig.getRealm() + "/users/" + userId);
        } catch (URISyntaxException e) {
            throw ResponseException
                    .internalServerError("Die Kontodaten konnten nicht aktualisiert werden, da die Adresse des Identitätsanbieters ungültig ist.", e);
        }

        ResponseEntity<Void> response;
        try {
            response = httpService.put(
                    uri,
                    keycloakUserJson,
                    HttpServiceHeaders
                            .create()
                            .withContentType(MediaType.APPLICATION_JSON_VALUE)
                            .withAuthorizationBearer(accessToken),
                    Void.class
            );
        } catch (RestClientResponseException e) {
            throw mapUserModificationException("Die Kontodaten konnten nicht aktualisiert werden.", e);
        }

        if (response.getStatusCode().isError()) {
            throw ResponseException.internalServerErrorWithDetails("Die Kontodaten konnten nicht aktualisiert werden.", "Status-Code: " + response.getStatusCode());
        }

        return retrieveUser(userId)
                .orElseThrow(() -> ResponseException.internalServerError("Die Kontodaten konnten nach der Aktualisierung nicht geladen werden."));
    }

    public void triggerPasswordReset(String userId) throws ResponseException {
        String accessToken;
        try {
            accessToken = getAccessToken();
        } catch (URISyntaxException | IOException | HttpConnectionException e) {
            throw ResponseException
                    .internalServerError("Das Zurücksetzen des Passworts konnte nicht gestartet werden, da die Anmeldung beim Identitätsanbieter fehlgeschlagen ist.", e);
        }

        URI uri;
        try {
            uri = new URI(keyCloakOIDCConfig.getInternalHostname() + "/admin/realms/" + keyCloakOIDCConfig.getRealm() + "/users/" + userId + "/execute-actions-email");
        } catch (URISyntaxException e) {
            throw ResponseException
                    .internalServerError("Das Zurücksetzen des Passworts konnte nicht gestartet werden, da die Adresse des Identitätsanbieters ungültig ist.", e);
        }

        ResponseEntity<Void> response;
        try {
            response = httpService.put(
                    uri,
                    "[\"UPDATE_PASSWORD\"]",
                    HttpServiceHeaders
                            .create()
                            .withContentType(MediaType.APPLICATION_JSON_VALUE)
                            .withAuthorizationBearer(accessToken),
                    Void.class
            );
        } catch (RestClientResponseException e) {
            throw ResponseException.internalServerError("Das Zurücksetzen des Passworts konnte nicht gestartet werden.", e);
        }

        if (response.getStatusCode().isError()) {
            throw ResponseException.internalServerErrorWithDetails("Das Zurücksetzen des Passworts konnte nicht gestartet werden.", "Status-Code: " + response.getStatusCode());
        }
    }

    public void setUserPassword(String userId, String password, boolean temporary) throws ResponseException {
        var mapper = JsonMapperFactory
                .getInstance();

        String passwordJson;
        try {
            var payload = new LinkedHashMap<String, Object>();
            payload.put("type", "password");
            payload.put("temporary", temporary);
            payload.put("value", password);
            passwordJson = mapper.writeValueAsString(payload);
        } catch (JacksonException e) {
            throw ResponseException.internalServerError("Das Passwort der Mitarbeiter:in konnte nicht gesetzt werden.", e);
        }

        String accessToken;
        try {
            accessToken = getAccessToken();
        } catch (URISyntaxException | IOException | HttpConnectionException e) {
            throw ResponseException
                    .internalServerError("Das Passwort der Mitarbeiter:in konnte nicht gesetzt werden, da die Anmeldung beim Identitätsanbieter fehlgeschlagen ist.", e);
        }

        URI uri;
        try {
            uri = new URI(keyCloakOIDCConfig.getInternalHostname() + "/admin/realms/" + keyCloakOIDCConfig.getRealm() + "/users/" + userId + "/reset-password");
        } catch (URISyntaxException e) {
            throw ResponseException
                    .internalServerError("Das Passwort der Mitarbeiter:in konnte nicht gesetzt werden, da die Adresse des Identitätsanbieters ungültig ist.", e);
        }

        ResponseEntity<Void> response;
        try {
            response = httpService.put(
                    uri,
                    passwordJson,
                    HttpServiceHeaders
                            .create()
                            .withContentType(MediaType.APPLICATION_JSON_VALUE)
                            .withAuthorizationBearer(accessToken),
                    Void.class
            );
        } catch (RestClientResponseException e) {
            throw ResponseException.internalServerError("Das Passwort der Mitarbeiter:in konnte nicht gesetzt werden.", e);
        }

        if (response.getStatusCode().isError()) {
            throw ResponseException.internalServerErrorWithDetails("Das Passwort der Mitarbeiter:in konnte nicht gesetzt werden.", "Status-Code: " + response.getStatusCode());
        }
    }

    private ResponseException mapUserModificationException(String defaultMessage, RestClientResponseException exception) {
        return switch (exception.getStatusCode().value()) {
            case 400 -> {
                var body = exception.getResponseBodyAsString();
                var validationError = parseUserValidationError(body)
                        .map(error -> mapUserValidationMessage(defaultMessage, error))
                        .orElse(defaultMessage + " Ungültige Daten wurden übermittelt.");

                yield ResponseException.badRequestWithDetails(validationError, body);
            }
            case 403 -> ResponseException
                    .badRequestWithDetails("Die Anbindung an den Identitätsanbieter hat keine Berechtigung, Konten zu verwalten.", exception.getResponseBodyAsString());
            default -> ResponseException
                    .internalServerError(defaultMessage, exception);
        };
    }

    private Optional<KeycloakUserValidationError> parseUserValidationError(String body) {
        if (body == null || body.isBlank()) {
            return Optional.empty();
        }

        try {
            return Optional.ofNullable(
                    JsonMapperFactory
                            .getInstance()
                            .readValue(body, KeycloakUserValidationError.class)
            );
        } catch (JacksonException ignored) {
            return Optional.empty();
        }
    }

    private String mapUserValidationMessage(String defaultMessage, KeycloakUserValidationError error) {
        var fieldName = resolveFieldLabel(error);

        return switch (error.errorMessage()) {
            case "error-person-name-invalid-character" ->
                    String.format("Der eingegebene Wert für „%s“ enthält unzulässige Zeichen. Bitte entfernen Sie unzulässige Sonderzeichen und versuchen Sie es erneut.", fieldName);
            case "error-person-name-invalid-length" ->
                    String.format("Der eingegebene Wert für „%s“ ist zu kurz oder zu lang.", fieldName);
            case "error-user-attribute-required" ->
                    String.format("Bitte füllen Sie das Feld „%s“ aus.", fieldName);
            case "error-invalid-email" ->
                    "Bitte geben Sie eine gültige E-Mail-Adresse an.";
            case "error-email-exists", "error-username-exists", "error-user-attribute-duplicate-email" ->
                    "Es existiert bereits eine Mitarbeiter:in mit dieser E-Mail-Adresse.";
            default ->
                    defaultMessage + " Bitte prüfen Sie die Eingaben und versuchen Sie es erneut.";
        };
    }

    private String resolveFieldLabel(KeycloakUserValidationError error) {
        var rawField = error.field();
        if ((rawField == null || rawField.isBlank()) && error.params() != null && !error.params().isEmpty()) {
            rawField = error.params().getFirst();
        }

        if (rawField == null || rawField.isBlank()) {
            return "Eingabe";
        }

        return switch (rawField) {
            case "firstName" -> "Vorname";
            case "lastName" -> "Nachname";
            case "email" -> "E-Mail-Adresse";
            default -> rawField;
        };
    }

    private record KeycloakUserValidationError(
            String field,
            String errorMessage,
            List<String> params
    ) {
    }

    /**
     * Deletes the account in Keycloak. An account that no longer exists there counts as deleted, for example after it
     * was removed directly in Keycloak.
     */
    public void deleteUser(String id) throws ResponseException {
        HttpStatusCode status;
        try {
            status = httpService
                    .delete(new URI(keyCloakOIDCConfig.getInternalHostname() + "/admin/realms/" + keyCloakOIDCConfig.getRealm() + "/users/" + id), HttpServiceHeaders.create().withAuthorizationBearer(getAccessToken()))
                    .getStatusCode();
        } catch (RestClientResponseException e) {
            status = e.getStatusCode();
        } catch (URISyntaxException | IOException | HttpConnectionException e) {
            throw ResponseException.internalServerError("Das Konto konnte beim Identitätsanbieter nicht gelöscht werden.", e);
        }

        if (status.isError() && !status.isSameCodeAs(HttpStatus.NOT_FOUND)) {
            throw ResponseException.internalServerErrorWithDetails("Das Konto konnte beim Identitätsanbieter nicht gelöscht werden.", "Status-Code: " + status);
        }
    }

    /**
     * Get a resource from the keycloak api
     *
     * @param path the path to the resource
     * @return the response from the api
     * @throws URISyntaxException      if the uri is invalid
     * @throws IOException             if the request fails
     * @throws HttpConnectionException if the request is interrupted
     */
    private HttpResponse<String> get(String path) throws URISyntaxException, IOException, HttpConnectionException {
        var accessToken = getAccessToken();

        var uri = new URI(keyCloakOIDCConfig.getInternalHostname() + "/admin/realms/" + keyCloakOIDCConfig.getRealm() + path);

        logger.info("Starting GET request to Keycloak API at {}", uri);

        var res = httpService.get(uri, HttpServiceHeaders.create().withContentType("application/json").withAuthorizationBearer(accessToken));

        logger.info("GET request to Keycloak API at {} finished with status code {}", uri, res.statusCode());

        return res;
    }

    /**
     * Get a resource from the keycloak api
     *
     * @param path the path to the resource
     * @return the response from the api
     * @throws URISyntaxException      if the uri is invalid
     * @throws IOException             if the request fails
     * @throws HttpConnectionException if the request is interrupted
     */
    private <T> ResponseEntity<T> post(String path, String body, Class<T> clazz) throws URISyntaxException, IOException, RestClientResponseException, HttpConnectionException {
        var accessToken = getAccessToken();

        var uri = new URI(keyCloakOIDCConfig.getInternalHostname() + "/admin/realms/" + keyCloakOIDCConfig.getRealm() + path);

        logger.info("Starting POST request to Keycloak API at {}", uri);

        var res = httpService.postEntity(
                uri,
                body,
                HttpServiceHeaders.create().withContentType("application/json").withAuthorizationBearer(accessToken),
                clazz);

        logger.info("POST request to Keycloak API at {} finished with status code {}", uri, res.getStatusCode());

        return res;
    }

    private String accessKeyBuffer;
    private Instant accessKeyBufferExpiry;

    /**
     * Retrieve the access token for the backend from the keycloak server
     *
     * @return the access token
     * @throws URISyntaxException      if the uri is invalid
     * @throws IOException             if the request fails
     * @throws HttpConnectionException if the request is interrupted
     */
    private String getAccessToken() throws URISyntaxException, IOException, HttpConnectionException {
        if (accessKeyBuffer != null && accessKeyBufferExpiry != null && Instant.now().isBefore(accessKeyBufferExpiry)) {
            return accessKeyBuffer;
        }

        // Create the request body for fetching the access token
        var requestBody = Map.of("grant_type", "client_credentials", "client_id", keyCloakOIDCConfig.getBackendClientId(), "client_secret", keyCloakOIDCConfig.getBackendClientSecret());

        // Create the uri for the token endpoint
        var uri = new URI(keyCloakOIDCConfig.getInternalHostname() + "/realms/" + keyCloakOIDCConfig.getRealm() + "/protocol/openid-connect/token");

        // Build the request for fetching the access token

        logger.info("Starting POST request to Keycloak Token Endpoint at {}", uri);

        var res = httpService.postFormUrlEncoded(uri, requestBody);

        logger.info("POST request to Keycloak Token Endpoint at {} finished with status code {}", uri, res.statusCode());

        // Check if the request was successful
        if (res.statusCode() != 200) {
            throw new IOException("Failed to get token from Keycloak: " + res.body());
        }

        // Parse the response and extract the access token
        var jobject = new JSONObject(res.body());

        var expirySeconds = jobject.getInt("expires_in");
        accessKeyBufferExpiry = Instant.now().plusSeconds(expirySeconds - 60); // Refresh the token 60 seconds before it expires
        accessKeyBuffer = jobject.getString("access_token");
        return accessKeyBuffer;
    }
}
