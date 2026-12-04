package de.aivot.prosuna.backend.security.reporting;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import tools.jackson.databind.JsonNode;

import java.net.URI;
import java.util.Locale;
import java.util.Set;

final class CspReportSanitizer {
    private static final Set<String> DIRECTIVES = Set.of(
            "base-uri", "child-src", "connect-src", "default-src", "fenced-frame-src", "font-src", "form-action",
            "frame-ancestors", "frame-src", "img-src", "manifest-src", "media-src", "object-src",
            "require-trusted-types-for", "sandbox", "script-src", "script-src-attr", "script-src-elem",
            "style-src", "style-src-attr", "style-src-elem", "trusted-types", "worker-src"
    );
    private static final Set<String> DISPOSITIONS = Set.of("report", "enforce");
    private static final Set<String> BROWSER_EXTENSIONS = Set.of(
            "chrome-extension", "moz-extension", "safari-extension", "safari-web-extension"
    );
    private static final Set<String> RESOURCE_CATEGORIES = Set.of(
            "inline", "eval", "wasm-eval", "trusted-types-policy", "trusted-types-sink", "blob", "data"
    );
    private static final Set<String> KNOWN_RESOURCE_ORIGINS = Set.of(
            "https://tile.openstreetmap.org", "https://a.tile.openstreetmap.org",
            "https://b.tile.openstreetmap.org", "https://c.tile.openstreetmap.org",
            "https://nominatim.openstreetmap.org", "https://marketplace.prosuna.de"
    );

    private final String publicOrigin;

    CspReportSanitizer(@Nonnull String publicUrl) {
        publicOrigin = origin(publicUrl);
        if (publicOrigin == null) {
            throw new IllegalArgumentException("Invalid Prosuna origin for CSP reporting");
        }
    }

    @Nullable
    Report sanitize(@Nonnull JsonNode body, boolean reportingApi) {
        var document = body.path(reportingApi ? "documentURL" : "document-uri").asString("");
        var blocked = body.path(reportingApi ? "blockedURL" : "blocked-uri").asString("");
        var source = body.path(reportingApi ? "sourceFile" : "source-file").asString("");
        var directive = body.path(reportingApi ? "effectiveDirective" : "effective-directive").asString("");
        var disposition = body.path("disposition").asString("");
        if (!DIRECTIVES.contains(directive) || !DISPOSITIONS.contains(disposition)
                || BROWSER_EXTENSIONS.contains(scheme(blocked)) || BROWSER_EXTENSIONS.contains(scheme(source))) {
            return null;
        }

        var route = classifyDocument(document);
        if (route == null) {
            return null;
        }

        var status = body.path(reportingApi ? "statusCode" : "status-code").asInt(0);
        return new Report(route.surface, publicOrigin + route.path, resource(blocked), directive,
                disposition, status >= 100 && status <= 599 ? status : 0);
    }

    @Nullable
    private Route classifyDocument(@Nonnull String document) {
        // Local frames can inherit the policy without having an HTTP URL of their own.
        if (Set.of("about", "about:srcdoc", "about:blank", "blob").contains(document)) {
            return Route.LOCAL_DOCUMENT;
        }
        if (!publicOrigin.equals(origin(document))) {
            return null;
        }

        var path = URI.create(document).getRawPath();
        if (path.equals("/staff") || path.startsWith("/staff/")) {
            return Route.STAFF;
        }
        if (path.isEmpty() || path.equals("/")) {
            return Route.CUSTOMER_INDEX;
        }
        // Match route structure. An access key can look like an ordinary word or slug.
        if (path.matches("/process/[^/]+/tasks/[^/]+/?")) {
            return Route.CUSTOMER_TASK;
        }
        if (path.matches("/process/[^/]+/?")) {
            return Route.CUSTOMER_PROCESS;
        }
        if (path.matches("/form/[^/]+/[^/]+/?")) {
            return Route.CUSTOMER_FORM;
        }
        return Route.CUSTOMER_OTHER;
    }

    @Nonnull
    private String resource(@Nonnull String value) {
        var resourceOrigin = origin(value);
        if (resourceOrigin != null) {
            if (publicOrigin.equals(resourceOrigin) || KNOWN_RESOURCE_ORIGINS.contains(resourceOrigin)) {
                return resourceOrigin;
            }
            return "https://external.invalid";
        }

        var category = scheme(value);
        return RESOURCE_CATEGORIES.contains(category) ? category : "";
    }

    @Nonnull
    private static String scheme(@Nonnull String value) {
        int colon = value.indexOf(':');
        return (colon < 0 ? value : value.substring(0, colon)).toLowerCase(Locale.ROOT);
    }

    @Nullable
    private static String origin(@Nonnull String value) {
        try {
            var uri = URI.create(value);
            var scheme = scheme(value);
            if (uri.getHost() == null || uri.getRawUserInfo() != null
                    || !(scheme.equals("https") || scheme.equals("http"))) {
                return null;
            }
            var port = uri.getPort();
            var defaultPort = scheme.equals("https") ? 443 : 80;
            return scheme + "://" + uri.getHost().toLowerCase(Locale.ROOT)
                    + (port == -1 || port == defaultPort ? "" : ":" + port);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    private enum Route {
        STAFF("staff", "/staff/"),
        CUSTOMER_INDEX("customer", "/"),
        CUSTOMER_FORM("customer", "/form/:processSlug/:formSlug"),
        CUSTOMER_PROCESS("customer", "/process/:instanceAccessKey"),
        CUSTOMER_TASK("customer", "/process/:instanceAccessKey/tasks/:taskAccessKey"),
        CUSTOMER_OTHER("customer", "/:path"),
        LOCAL_DOCUMENT("local-document", "/:local-document");

        private final String surface;
        private final String path;

        Route(String surface, String path) {
            this.surface = surface;
            this.path = path;
        }
    }

    record Report(String surface, String documentUrl, String blockedResource, String directive,
                  String disposition, int statusCode) {
    }
}
