package de.aivot.prosuna.backend.nocode.models;

import com.fasterxml.jackson.annotation.JsonIgnore;
import de.aivot.prosuna.backend.nocode.exceptions.NoCodeException;
import de.aivot.prosuna.backend.nocode.services.NoCodeOperatorProviderService;
import de.aivot.prosuna.backend.utils.SpringContext;
import de.aivot.prosuna.backend.utils.StringUtils;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import java.util.*;
import java.util.function.UnaryOperator;

/**
 * Represents an expression in the NoCode language. An expression consists of an operator and a list of operands.
 */
public class NoCodeExpression extends NoCodeOperand {
    public static final String TYPE_ID = "NoCodeExpression";

    @Nullable
    private String operatorIdentifier;

    @Nullable
    private List<NoCodeOperand> operands;

    public NoCodeExpression() {
        super(TYPE_ID);
    }

    // Jackson also deserializes through this constructor and passes null when the stored JSON omits "operands".
    public NoCodeExpression(@Nonnull String operatorIdentifier, @Nullable NoCodeOperand... operands) {
        super(TYPE_ID);
        this.operatorIdentifier = operatorIdentifier;
        this.operands = operands == null ? null : Arrays.stream(operands).toList();
    }

    public static NoCodeExpression of(@Nonnull String operatorIdentifier, @Nonnull NoCodeOperand... operands) {
        return new NoCodeExpression(operatorIdentifier, operands);
    }

    @Nonnull
    @Override
    public NoCodeExpression copy(@Nonnull UnaryOperator<Object> copyValue) {
        var copy = (NoCodeExpression) super.copy(copyValue);
        if (operands != null) {
            copy.operands = new ArrayList<>(operands.size());
            for (var operand : operands) {
                copy.operands.add((NoCodeOperand) copyValue.apply(operand));
            }
        }
        return copy;
    }

    public boolean isEmpty() {
        return StringUtils.isNullOrEmpty(operatorIdentifier) && (operands == null || operands.isEmpty());
    }

    public boolean isNotEmpty() {
        return !isEmpty();
    }

    @JsonIgnore
    public Set<String> getReferencedIds() {
        if (operands == null || operands.isEmpty()) {
            return new HashSet<>();
        }

        Set<String> referencedIds = new HashSet<>();
        for (NoCodeOperand operand : operands) {
            if (operand != null) {
                switch (operand) {
                    case NoCodeReference reference -> {
                        if (reference.getElementId() != null) {
                            referencedIds.add(reference.getElementId());
                        }
                    }
                    case NoCodeExpression expression -> referencedIds.addAll(expression.getReferencedIds());
                    default -> {
                    }
                }
            }
        }

        return referencedIds;
    }

    @Override
    @Nonnull
    public NoCodeOperandError validate() {
        var subErrors = new LinkedList<NoCodeOperandError>();

        int parameterCount = 0;
        if (operands != null) {
            for (NoCodeOperand operand : operands) {
                if (operand != null) {
                    parameterCount++;

                    subErrors.add(operand.validate());
                } else {
                    subErrors.add(new NoCodeOperandError(null, "Legen Sie einen Ausdruck fest.", List.of()));
                }
            }
        }

        String thisError = null;
        if (StringUtils.isNullOrEmpty(operatorIdentifier)) {
            thisError = "Wählen Sie eine Funktion aus.";
        }

        var op = SpringContext
                .getBean(NoCodeOperatorProviderService.class)
                .getNoCodeOperator(operatorIdentifier)
                .orElse(null);

        if (op == null) {
            thisError = "Die ausgewählte Funktion ist nicht verfügbar.";
        } else {
            var parameterCountMatched = false;
            for (var sig : op.getSignatures()) {
                if (op.acceptsArgumentCount(sig.parameters().length, parameterCount)) {
                    parameterCountMatched = true;
                    break;
                }
            }

            if (!parameterCountMatched) {
                thisError = "Alle Parameter des Ausdrucks müssen konfiguriert sein.";
            } else if (operands != null && operands.size() == parameterCount) {
                try {
                    op.validateLiteralArguments(operands);
                } catch (NoCodeException e) {
                    thisError = "Prüfen Sie die Funktion „%s“. %s".formatted(op.getLabel(), e.getMessage());
                }
            }
        }

        return new NoCodeOperandError(this, thisError, subErrors);
    }

    // region Hash & Equals

    @Override
    public boolean equals(Object o) {
        if (o == null || getClass() != o.getClass()) return false;
        if (!super.equals(o)) return false;

        NoCodeExpression that = (NoCodeExpression) o;
        return Objects.equals(operatorIdentifier, that.operatorIdentifier) && Objects.equals(operands, that.operands);
    }

    @Override
    public int hashCode() {
        int result = super.hashCode();
        result = 31 * result + Objects.hashCode(operatorIdentifier);
        result = 31 * result + Objects.hashCode(operands);
        return result;
    }

    // endregion

    // region Getters & Setters

    @Nullable
    public String getOperatorIdentifier() {
        return operatorIdentifier;
    }

    public NoCodeExpression setOperatorIdentifier(@Nullable String operatorIdentifier) {
        this.operatorIdentifier = operatorIdentifier;
        return this;
    }

    public NoCodeExpression setOperands(@Nullable List<NoCodeOperand> operands) {
        this.operands = operands;
        return this;
    }

    /**
     * This collection may contain null values, which represent null operands.
     *
     * @return The operands of the expression.
     */
    @Nullable
    public Collection<NoCodeOperand> getOperands() {
        return operands;
    }
}
