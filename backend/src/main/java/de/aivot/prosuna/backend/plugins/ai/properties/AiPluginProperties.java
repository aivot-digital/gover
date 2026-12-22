package de.aivot.prosuna.backend.plugins.ai.properties;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.validation.annotation.Validated;

import java.util.List;

/**
 * Configuration properties shared by the AI plugin nodes.
 */
@Component
@ConfigurationProperties(prefix = "prosuna.ai")
@Validated
public class AiPluginProperties {
    public static final String IONOS_BASE_URL = "https://openai.inference.de-txl.ionos.com/v1";
    public static final String HETZNER_BASE_URL = "https://inference.hetzner.com/v1";

    // Only installation-approved hosts may receive a secret when an editor opens a saved node.
    private List<String> modelCatalogBaseUrls = List.of(IONOS_BASE_URL, HETZNER_BASE_URL);

    @Min(1)
    private int readTimeoutSeconds = 300;

    public int getReadTimeoutSeconds() {
        return readTimeoutSeconds;
    }

    public void setReadTimeoutSeconds(int readTimeoutSeconds) {
        this.readTimeoutSeconds = readTimeoutSeconds;
    }

    public List<String> getModelCatalogBaseUrls() {
        return modelCatalogBaseUrls;
    }

    public void setModelCatalogBaseUrls(List<String> modelCatalogBaseUrls) {
        this.modelCatalogBaseUrls = List.copyOf(modelCatalogBaseUrls);
    }

    @Min(1)
    @Nullable
    private Integer defaultMaxTokens;

    @Min(1)
    private int maxOutputTokens = 32768;

    @Min(1)
    private int maxAttachments = 10;

    @Min(1)
    private int maxPdfPages = 20;

    @Min(1)
    @Max(Integer.MAX_VALUE - 1)
    private int maxRequestBytes = 16 * 1024 * 1024;

    @Min(1)
    private int maxResponseBytes = 16 * 1024 * 1024;

    public int getMaxResponseBytes() {
        return maxResponseBytes;
    }

    public void setMaxResponseBytes(int maxResponseBytes) {
        this.maxResponseBytes = maxResponseBytes;
    }

    public int getMaxAttachments() {
        return maxAttachments;
    }

    public void setMaxAttachments(int maxAttachments) {
        this.maxAttachments = maxAttachments;
    }

    public int getMaxPdfPages() {
        return maxPdfPages;
    }

    public void setMaxPdfPages(int maxPdfPages) {
        this.maxPdfPages = maxPdfPages;
    }

    public int getMaxRequestBytes() {
        return maxRequestBytes;
    }

    public void setMaxRequestBytes(int maxRequestBytes) {
        this.maxRequestBytes = maxRequestBytes;
    }

    @Valid
    private CompletionProperties completion = new CompletionProperties();

    @Valid
    private ProcessDataTransformationProperties processDataTransformation = new ProcessDataTransformationProperties();

    @Nonnull
    public Integer getDefaultMaxTokens() {
        return defaultMaxTokens != null ? defaultMaxTokens : 8192;
    }

    public void setDefaultMaxTokens(@Nullable Integer defaultMaxTokens) {
        this.defaultMaxTokens = defaultMaxTokens;
    }

    public int getMaxOutputTokens() {
        return maxOutputTokens;
    }

    public void setMaxOutputTokens(int maxOutputTokens) {
        this.maxOutputTokens = maxOutputTokens;
    }

    public CompletionProperties getCompletion() {
        return completion;
    }

    public void setCompletion(CompletionProperties completion) {
        this.completion = completion != null ? completion : new CompletionProperties();
    }

    public ProcessDataTransformationProperties getProcessDataTransformation() {
        return processDataTransformation;
    }

    public void setProcessDataTransformation(ProcessDataTransformationProperties processDataTransformation) {
        this.processDataTransformation = processDataTransformation != null
                ? processDataTransformation
                : new ProcessDataTransformationProperties();
    }

    public int getCompletionMaxTokens() {
        return effectiveDefault(completion.getMaxTokens(), getDefaultMaxTokens());
    }

    public int getProcessDataTransformationMaxTokens() {
        // Only an explicitly configured common default overrides the larger structured response budget.
        return effectiveDefault(processDataTransformation.getMaxTokens(), defaultMaxTokens != null ? defaultMaxTokens : 16384);
    }

    private int effectiveDefault(@Nullable Integer nodeDefault, int fallback) {
        // A lower installation ceiling also applies to existing nodes with no explicit limit.
        return Math.min(maxOutputTokens, nodeDefault != null ? nodeDefault : fallback);
    }

    public static class CompletionProperties {
        @Min(1)
        private Integer maxTokens;

        public Integer getMaxTokens() {
            return maxTokens;
        }

        public void setMaxTokens(Integer maxTokens) {
            this.maxTokens = maxTokens;
        }
    }

    public static class ProcessDataTransformationProperties {
        @Min(1)
        private Integer maxTokens;

        public Integer getMaxTokens() {
            return maxTokens;
        }

        public void setMaxTokens(Integer maxTokens) {
            this.maxTokens = maxTokens;
        }
    }
}
