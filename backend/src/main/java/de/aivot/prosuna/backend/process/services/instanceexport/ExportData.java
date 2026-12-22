package de.aivot.prosuna.backend.process.services.instanceexport;

import de.aivot.prosuna.backend.payment.models.PaymentTaskRuntimeDataKeys;
import de.aivot.prosuna.backend.payment.models.XBezahldienstePaymentInformation;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceTaskEntity;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.process.models.ProcessDataValueUtils;
import de.aivot.prosuna.backend.process.models.ProcessExecutionData;
import de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/** Project stored JSON before comparing it, so removed values cannot reappear in the change log. */
final class ExportData {
    private static final Set<String> INTERNAL_FIELDS = Set.of(
            "accesskey", "taskaccesskey", "processinstanceaccesskey", "inboundreference", "storageroot",
            "storageproviderid", "storagepathfromroot", "storagepathsfromroot", "targetfolderpath",
            "paymenturl", "paymenttransactionkey", "headers",
            "authorization", "cookie", "setcookie", "apikey", "clientsecret", "secret", "password",
            "token", "accesstoken", "refreshtoken", "idtoken");
    private static final Pattern ATTACHMENT_LINK = Pattern.compile(
            "\\[((?:\\\\.|[^\\[\\]\\\\\\r\\n])*+)]\\(/api/process-instance-attachments/([^/]+)/file/\\?download=false\\)");
    private static final Pattern MARKDOWN_ESCAPE = Pattern.compile("\\\\(\\p{Punct})");
    private static final Set<String> PAYMENT_LINK_FIELDS = Set.of("transactionUrl", "transactionRedirectUrl");
    private static final Set<String> HTTP_RESPONSE_FIELDS = Set.of("rawbody", "processedresponse");
    private final JsonMapper json;
    private final Set<String> paymentLinks = new HashSet<>();
    private final Pattern keys;
    private final Map<String, Set<Object>> internalMappings = new HashMap<>();
    private final Map<String, String> mappedJsonResponses = new HashMap<>();

    ExportData(@Nonnull JsonMapper json, @Nullable String instanceAccess, @Nonnull List<ProcessInstanceTaskEntity> tasks,
               @Nonnull Map<Integer, ProcessNodeEntity> nodes) {
        this.json = json;
        var secrets = new HashSet<String>();
        secrets.add(instanceAccess);
        for (var task : tasks) {
            collectMappings(nodes.get(task.getProcessNodeId()), task.getNodeData());
            secrets.add(task.getAccessKey());
            // Form submissions keep the callback key in runtime data. Older events may quote it.
            if (task.getRuntimeData() != null
                    && task.getRuntimeData().get(PaymentTaskRuntimeDataKeys.PAYMENT_TRANSACTION_KEY) instanceof String key) {
                secrets.add(key);
            }
            collectReferences(task.getNodeData(), secrets, true);
            collectReferences(task.getProcessData(), secrets, false);
        }
        secrets.addAll(paymentLinks);
        // The same reference can be plain in an event and escaped in an execution summary.
        secrets.removeIf(value -> value == null || value.isBlank());
        secrets.addAll(secrets.stream().map(ExecutionSummaryMarkdown::text).toList());
        var pattern = secrets.stream().sorted(Comparator.comparingInt(String::length).reversed())
                .map(Pattern::quote).collect(Collectors.joining("|"));
        keys = pattern.isEmpty() ? null : Pattern.compile(pattern);
    }

    private void collectMappings(@Nullable ProcessNodeEntity node, @Nullable Map<String, Object> output) {
        if (node == null || node.getOutputMappings() == null || output == null) return;
        node.getOutputMappings().forEach((key, path) -> {
            if (path == null || path.isBlank()) return;
            var value = output.get(key);
            var field = normalize(key);
            if (value != null && INTERNAL_FIELDS.contains(field)) {
                internalMappings.computeIfAbsent(path.strip(), ignored -> new HashSet<>()).add(value);
            } else if (HTTP_RESPONSE_FIELDS.contains(field) && value instanceof String body) {
                var start = body.stripLeading();
                if (start.startsWith("{") || start.startsWith("[")) {
                    // Delay parsing until a selected task actually includes this text in its export.
                    mappedJsonResponses.put(body, null);
                }
            }
        });
    }

    @Nonnull
    private String projectText(@Nonnull String input) {
        if (!mappedJsonResponses.containsKey(input)) return text(input);
        var result = mappedJsonResponses.get(input);
        if (result == null) {
            result = projectJsonResponse(input);
            mappedJsonResponses.put(input, result);
        }
        return result;
    }

    // A mapped raw body can duplicate credentials removed from the structured HTTP response.
    // Preserve the original text and formatting unless a field or known reference needs redaction.
    @Nonnull
    private String projectJsonResponse(@Nonnull String body) {
        Object parsed;
        try {
            parsed = json.readerFor(Object.class)
                    .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS, DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                    .readValue(body);
        } catch (JacksonException e) {
            return text(body);
        }
        var projected = projectValue(parsed, false);
        return Objects.equals(parsed, projected) ? body : json.writeValueAsString(projected);
    }

    private void collectReferences(@Nullable Object value, @Nonnull Set<String> secrets, boolean nodeData) {
        if (value instanceof XBezahldienstePaymentInformation payment) {
            collectPaymentLink(payment.getTransactionUrl());
            collectPaymentLink(payment.getTransactionRedirectUrl());
        } else if (value instanceof List<?> list) {
            list.forEach(item -> collectReferences(item, secrets, nodeData));
        } else if (value instanceof Map<?, ?> map) {
            // Persisted payment details are maps. Other services may use the same URL field names.
            if (map.get("paymentDetails") instanceof Map<?, ?> details) {
                PAYMENT_LINK_FIELDS.forEach(field -> collectPaymentLink(details.get(field)));
            }
            if (nodeData) {
                for (var field : List.of("paymentUrl", "paymentTransactionKey", "storagePathFromRoot")) {
                    if (map.get(field) instanceof String reference) secrets.add(reference);
                }
                if (map.get("storagePathsFromRoot") instanceof List<?> paths) {
                    for (var path : paths) if (path instanceof String reference) secrets.add(reference);
                }
            }
            map.values().forEach(item -> collectReferences(item, secrets, nodeData));
        }
    }

    private void collectPaymentLink(@Nullable Object value) {
        if (value instanceof URI || value instanceof String) paymentLinks.add(value.toString());
    }

    @Nullable
    String text(@Nullable String input) {
        if (input == null || keys == null) return input;
        if (input.indexOf('\\') >= 0) input = redactMarkdown(input);
        return keys.matcher(input).replaceAll("[entfernt]");
    }

    // Rich text may escape only some punctuation in a key. Match its visible text, but
    // replace the original spans so all other Markdown and literal backslashes survive.
    @Nonnull
    private String redactMarkdown(@Nonnull String input) {
        var escapes = MARKDOWN_ESCAPE.matcher(input);
        var plain = escapes.replaceAll("$1");
        if (plain.length() == input.length()) return input;
        var bounds = keys.matcher(plain).results().flatMapToInt(m -> IntStream.of(m.start(), m.end())).toArray();
        if (bounds.length == 0) return input;

        // Map each match boundary back to the source by counting the escapes before it.
        boolean hasEscape = escapes.reset().find();
        int skipped = 0;
        for (int i = 0; i < bounds.length; i++) {
            while (hasEscape && escapes.start() < bounds[i] + skipped) {
                skipped++;
                hasEscape = escapes.find();
            }
            bounds[i] += skipped;
        }
        var result = new StringBuilder();
        int start = 0;
        for (int i = 0; i < bounds.length; i += 2) {
            result.append(input, start, bounds[i]).append("[entfernt]");
            start = bounds[i + 1];
        }
        return result.append(input, start, input.length()).toString();
    }

    @Nullable
    String summary(@Nullable String input) {
        if (input == null) return null;
        return text(ATTACHMENT_LINK.matcher(input).replaceAll("$1 (Anlage $2)"));
    }

    @Nonnull
    Map<String, Object> projectProcessData(@Nullable Map<String, Object> source) {
        var data = new ProcessExecutionData().addProcessData(project(source, false));
        // A destination can hold business data before or after a technical output is assigned to it.
        // Compare original values, then remove only matching copies from the projected snapshot.
        internalMappings.forEach((path, values) -> {
            for (var match : ProcessDataValueUtils.resolveMatchingProcessDataValues(data, path)) {
                var target = match.destinationKey();
                if (match.value() == null) continue;
                var original = ProcessDataValueUtils.resolveDestinationKeyValue(source, target);
                if (!values.contains(original)) {
                    // A later task can add business fields alongside individual headers that still need protection.
                    if (original instanceof Map<?, ?> fields && match.value() instanceof Map<?, ?> projected) {
                        removeCopiedFields(values, fields, projected);
                    }
                    continue;
                }
                // Removing a list element shifts later mappings and can leave their values in the export.
                if (target.endsWith("]")) {
                    ProcessDataValueUtils.writeProcessDataValue(data, target, null);
                } else {
                    ProcessDataValueUtils.removeProcessDataValue(data, target, false);
                }
            }
        });
        return data.getProcessData();
    }

    private void removeCopiedFields(@Nonnull Set<Object> outputs, @Nonnull Map<?, ?> original, @Nonnull Map<?, ?> projected) {
        for (var output : outputs) {
            if (output instanceof Map<?, ?> fields) {
                fields.forEach((key, value) -> {
                    if (Objects.equals(original.get(key), value)) projected.remove(text(key.toString()));
                });
            }
        }
    }

    @Nonnull
    private static String normalize(@Nonnull String key) {
        return key.replace("-", "").replace("_", "").toLowerCase(Locale.ROOT);
    }

    @Nonnull
    Map<String, Object> projectNodeData(@Nullable Map<?, ?> source) {
        return project(source, true);
    }

    @Nonnull
    private Map<String, Object> project(@Nullable Map<?, ?> source, boolean nodeData) {
        var result = new LinkedHashMap<String, Object>();
        if (source != null) source.forEach((key, value) -> {
            var name = key.toString();
            if (PAYMENT_LINK_FIELDS.contains(name) && paymentLinks.contains(Objects.toString(value, null))) return;
            // Only include HTTP responses the process has adopted as case data.
            var field = normalize(name);
            if (INTERNAL_FIELDS.contains(field) || nodeData && HTTP_RESPONSE_FIELDS.contains(field)) return;
            result.put(text(name), projectValue(value, nodeData));
        });
        return result;
    }

    @Nullable
    private Object projectValue(@Nullable Object value, boolean nodeData) {
        return switch (value) {
            case XBezahldienstePaymentInformation payment -> project(json.convertValue(payment, Map.class), nodeData);
            case URI uri -> text(uri.toString());
            case Map<?, ?> map -> project(map, nodeData);
            case List<?> list -> list.stream().map(item -> projectValue(item, nodeData)).toList();
            case String string -> projectText(string);
            case null, default -> value;
        };
    }

    record Change(@Nonnull List<String> path, @Nonnull String kind, @Nullable Object before, @Nullable Object after) {}

    /** Match process-data-comparison.ts. Lists and newly added or removed objects count as a single field. */
    @Nonnull
    static List<Change> changes(@Nonnull Map<String, Object> before, @Nonnull Map<String, Object> after) {
        var result = new ArrayList<Change>();
        compare(before, after, List.of(), result);
        return result;
    }

    private static void compare(Map<?, ?> before, Map<?, ?> after, List<String> parent, List<Change> result) {
        var keys = new LinkedHashSet<Object>(before.keySet());
        keys.addAll(after.keySet());
        for (var key : keys) {
            var path = new ArrayList<>(parent);
            path.add(key.toString());
            var old = before.get(key);
            var value = after.get(key);
            if (!before.containsKey(key)) result.add(new Change(path, "added", null, value));
            else if (!after.containsKey(key)) result.add(new Change(path, "removed", old, null));
            else if (old instanceof Map<?, ?> a && value instanceof Map<?, ?> b) compare(a, b, path, result);
            else if (!Objects.equals(old, value)) result.add(new Change(path, "changed", old, value));
        }
    }
}
