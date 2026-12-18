package de.aivot.prosuna.backend.process.services.instanceexport;

import de.aivot.prosuna.backend.payment.models.XBezahldienstePaymentInformation;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceTaskEntity;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.process.models.ProcessDataValueUtils;
import de.aivot.prosuna.backend.process.models.ProcessExecutionData;
import de.aivot.prosuna.backend.process.utils.ExecutionSummaryMarkdown;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** Project stored JSON before comparing it, so removed values cannot reappear in the change log. */
final class ExportData {
    private static final Set<String> INTERNAL_FIELDS = Set.of(
            "accesskey", "taskaccesskey", "processinstanceaccesskey", "inboundreference", "storageroot",
            "storageproviderid", "storagepathfromroot", "storagepathsfromroot", "targetfolderpath",
            "paymenturl", "paymenttransactionkey", "headers", "rawbody", "processedresponse",
            "authorization", "cookie", "setcookie", "apikey", "clientsecret", "secret", "password",
            "token", "accesstoken", "refreshtoken", "idtoken");
    private static final Pattern ATTACHMENT_LINK = Pattern.compile("\\[([^]]*)]\\(/api/process-instance-attachments/([^/]+)/file/\\?download=false\\)");
    private static final Set<String> PAYMENT_LINK_FIELDS = Set.of("transactionUrl", "transactionRedirectUrl");
    private final JsonMapper json;
    private final Set<String> paymentLinks = new HashSet<>();
    private final Pattern keys;
    private final Set<String> internalMappings = new HashSet<>();

    ExportData(@Nonnull JsonMapper json, @Nullable String instanceAccess, @Nonnull List<ProcessInstanceTaskEntity> tasks,
               @Nonnull Collection<ProcessNodeEntity> nodes) {
        this.json = json;
        for (var node : nodes) {
            if (node.getOutputMappings() == null) continue;
            node.getOutputMappings().forEach((key, path) -> {
                if (internal(key) && path != null && !path.isBlank()) internalMappings.add(path.strip());
            });
        }
        var secrets = new HashSet<String>();
        secrets.add(instanceAccess);
        for (var task : tasks) {
            secrets.add(task.getAccessKey());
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
        if (input == null) return null;
        return keys == null ? input : keys.matcher(input).replaceAll("[entfernt]");
    }

    @Nullable
    String summary(@Nullable String input) {
        if (input == null) return null;
        return text(ATTACHMENT_LINK.matcher(input).replaceAll("$1 (Anlage $2)"));
    }

    @Nonnull
    Map<String, Object> projectProcessData(@Nullable Map<String, Object> source) {
        // A node may map a technical output to an unrelated business key, also within repeated groups.
        var data = new ProcessExecutionData().addProcessData(project(source));
        for (var path : internalMappings) {
            if (path.endsWith("]")) {
                // Removing a list element shifts later mappings and can leave their values in the export.
                for (var match : ProcessDataValueUtils.resolveMatchingProcessDataValues(data, path)) {
                    if (match.value() != null) ProcessDataValueUtils.writeProcessDataValue(data, match.destinationKey(), null);
                }
            } else {
                ProcessDataValueUtils.removeProcessDataValue(data, path, false);
            }
        }
        return data.getProcessData();
    }

    private static boolean internal(@Nonnull String key) {
        return INTERNAL_FIELDS.contains(key.replace("-", "").replace("_", "").toLowerCase(Locale.ROOT));
    }

    @Nonnull
    Map<String, Object> project(@Nullable Map<?, ?> source) {
        var result = new LinkedHashMap<String, Object>();
        if (source != null) source.forEach((key, value) -> {
            var name = key.toString();
            if (PAYMENT_LINK_FIELDS.contains(name) && paymentLinks.contains(Objects.toString(value, null))) return;
            if (!internal(name)) {
                result.put(text(name), projectValue(value));
            }
        });
        return result;
    }

    @Nullable
    private Object projectValue(@Nullable Object value) {
        return switch (value) {
            case XBezahldienstePaymentInformation payment -> project(json.convertValue(payment, Map.class));
            case URI uri -> text(uri.toString());
            case Map<?, ?> map -> project(map);
            case List<?> list -> list.stream().map(this::projectValue).toList();
            case String string -> text(string);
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
