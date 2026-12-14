package de.aivot.prosuna.backend.payment.models;

import de.aivot.prosuna.backend.elements.models.DerivedRuntimeElementData;
import de.aivot.prosuna.backend.elements.models.elements.ElementValueFunctions;
import de.aivot.prosuna.backend.elements.models.elements.form.input.SelectInputElement;
import de.aivot.prosuna.backend.elements.models.elements.form.input.SelectInputElementOption;
import de.aivot.prosuna.backend.nocode.models.NoCodeStaticValue;
import jakarta.annotation.Nonnull;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.math.BigDecimal;
import java.util.Arrays;

/**
 * Version of the XBezahldienste standard that a payment provider connection uses.
 * Prosuna keeps its payment requests in the shape of 1.0.0; only the JSON sent to the provider depends on the version.
 * The payment information in the responses is the same in 1.0.0, 1.1.0 and 1.2.0, so reading does not depend on it.
 */
public enum XBezahldiensteVersion {
    V1_0_0("1.0.0"),
    V1_1_0("1.1.0"),
    V1_2_0("1.2.0");

    public static final String CONFIG_FIELD = "xBezahldiensteVersion";
    public static final String HEADER = "X-XBezahldienste-Version";

    private final String value;

    XBezahldiensteVersion(@Nonnull String value) {
        this.value = value;
    }

    @Nonnull
    public String getValue() {
        return value;
    }

    /**
     * Connections saved before this setting existed have no value and keep sending 1.0.0.
     */
    @Nonnull
    public static XBezahldiensteVersion of(@Nonnull DerivedRuntimeElementData config) {
        var configuredValue = config.getEffectiveValues().get(CONFIG_FIELD);
        return Arrays
                .stream(values())
                .filter(version -> version.value.equals(configuredValue))
                .findFirst()
                .orElse(V1_0_0);
    }

    @Nonnull
    public static SelectInputElement createConfigField() {
        var field = new SelectInputElement();
        field.setId(CONFIG_FIELD);
        field.setLabel("XBezahldienste-Version");
        field.setHint("Wählen Sie die Version, die Ihr Zahlungsdienstleister für diese Anbindung vorsieht.");
        field.setRequired(true);
        // Preselects 1.0.0 and gives it to connections saved before this setting existed.
        field.setValue(new ElementValueFunctions().setNoCode(NoCodeStaticValue.of(V1_0_0.value)));
        field.setOptions(Arrays
                .stream(values())
                .map(version -> SelectInputElementOption.of(version.value, version.value))
                .toList());
        return field;
    }

    /**
     * Serializes the payment request as this version expects it.
     * 1.2.0 still accepts the legacy requestor that Prosuna sends, so only the key of the gross amount differs.
     */
    @Nonnull
    public String toRequestBody(@Nonnull JsonMapper mapper, @Nonnull XBezahldienstePaymentRequest request) throws JacksonException {
        ObjectNode body = mapper.valueToTree(request);

        if (this != V1_0_0 && body.has("grosAmount")) {
            body.set("grossAmount", body.remove("grosAmount"));
        }

        // ePayBL rejected payments with an invalid tax amount; tax rates sent as "19.0000" are the suspected cause.
        if (body.get("items") instanceof ArrayNode items) {
            for (var item : items) {
                var taxRate = item.get("taxRate");
                if (taxRate != null && taxRate.isNumber()) {
                    ((ObjectNode) item).put("taxRate", withoutTrailingZeros(taxRate.decimalValue()));
                }
            }
        }

        return mapper.writeValueAsString(body);
    }

    /**
     * Only 1.2.0 defines the version header.
     */
    public boolean sendsHeader() {
        return this == V1_2_0;
    }

    @Nonnull
    private static BigDecimal withoutTrailingZeros(@Nonnull BigDecimal value) {
        var stripped = value.stripTrailingZeros();
        // A negative scale would serialize 10 as "1E+1".
        return stripped.scale() < 0 ? stripped.setScale(0) : stripped;
    }
}
