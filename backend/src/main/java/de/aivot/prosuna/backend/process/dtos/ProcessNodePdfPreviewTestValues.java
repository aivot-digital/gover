package de.aivot.prosuna.backend.process.dtos;

import de.aivot.prosuna.backend.process.models.ProcessExecutionData;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import java.util.Map;

/** The evaluated test inputs for a single render. All three roots are independent. */
public record ProcessNodePdfPreviewTestValues(
        @Nullable Map<String, Object> processData,
        @Nullable Map<String, Object> instanceData,
        @Nullable Map<String, Object> nodeData
) {
    @Nonnull
    public ProcessExecutionData toExecutionData() {
        return ProcessExecutionData.of(Map.of(
                ProcessExecutionData.PROCESS_DATA_KEY, processData == null ? Map.of() : processData,
                ProcessExecutionData.PROCESS_METADATA_KEY, instanceData == null ? Map.of() : instanceData,
                ProcessExecutionData.NODE_RESULTS_KEY, nodeData == null ? Map.of() : nodeData
        ));
    }
}
