package de.aivot.prosuna.backend.plugins.ai.v1.nodes;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import java.net.URI;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static de.aivot.prosuna.backend.plugins.ai.v1.nodes.AiRequestConfig.*;

/** A limited projection of the outgoing request for the element data of a completed task. */
final class AiRequestSnapshot {
    static final String TYPE = "{ endpoint: string; model: string; systemPrompt: string; "
            + "contextMode: 'none' | 'selected' | 'all'; context?: Record<string, string>; contextKeys?: string[]; "
            + "attachmentMode?: 'text' | 'images' | 'both'; "
            + "attachments: Array<{ key: string; name: string; mode: 'text' | 'images' | 'both'; pageCount?: number; sha256: string }>; "
            + "parameters: { maxTokens: number; reasoningEffort?: string; temperature?: number; topP?: number }; "
            + "responseFormat?: Record<string, unknown>; sha256: string }";

    private AiRequestSnapshot() {
    }

    @Nonnull
    static Map<String, Object> create(@Nonnull URI endpoint, @Nonnull Map<String, Object> request,
                                      @Nonnull String systemPrompt, @Nullable String contextMode,
                                      @Nonnull Map<String, ?> context, @Nonnull AiAttachmentService.Prepared files,
                                      @Nonnull byte[] body) {
        // Never copy the message list. It includes the full context, extracted text and encoded images.
        var snapshot = new LinkedHashMap<String, Object>();
        snapshot.put("endpoint", endpoint.toString());
        snapshot.put("model", request.get("model"));
        snapshot.put("systemPrompt", systemPrompt);
        snapshot.put("contextMode", Objects.requireNonNullElse(contextMode, NONE));
        if (SELECTED.equals(contextMode)) snapshot.put("context", context);
        if (ALL.equals(contextMode)) snapshot.put("contextKeys", List.copyOf(context.keySet()));
        if (!files.documents.isEmpty()) snapshot.put("attachmentMode", files.mode);
        snapshot.put("attachments", files.documents);

        var parameters = new LinkedHashMap<String, Object>();
        parameters.put("maxTokens", request.get("max_tokens"));
        if (request.containsKey("reasoning_effort")) parameters.put("reasoningEffort", request.get("reasoning_effort"));
        if (request.containsKey("temperature")) parameters.put("temperature", request.get("temperature"));
        if (request.containsKey("top_p")) parameters.put("topP", request.get("top_p"));
        snapshot.put("parameters", parameters);
        if (request.containsKey("response_format")) snapshot.put("responseFormat", request.get("response_format"));
        snapshot.put("sha256", sha256(body));
        return snapshot;
    }

    @Nonnull
    static String sha256(@Nonnull byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }
}
