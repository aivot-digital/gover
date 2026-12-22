package de.aivot.prosuna.backend.nocode.models;

import de.aivot.prosuna.backend.utils.StringUtils;
import jakarta.annotation.Nullable;

import java.util.List;

public record NoCodeOperandError(
        @Nullable
        NoCodeOperand operand,
        @Nullable
        String error,
        @Nullable
        List<NoCodeOperandError> subErrors
) {
    public boolean isValid() {
        return firstError() == null;
    }

    @Nullable
    public String firstError() {
        if (StringUtils.isNotNullOrEmpty(error)) {
            return error;
        }

        if (subErrors != null) {
            for (var child : subErrors) {
                var message = child.firstError();
                if (message != null) {
                    return message;
                }
            }
        }

        return null;
    }

    public static NoCodeOperandError NO_ERROR(NoCodeOperand operand) {
        return new NoCodeOperandError(operand, null, null);
    }
}
