package de.aivot.prosuna.backend.payment.models;

import de.aivot.prosuna.backend.core.jackson.JsonMapperTestUtils;
import de.aivot.prosuna.backend.elements.models.ComputedElementStates;
import de.aivot.prosuna.backend.elements.models.DerivedRuntimeElementData;
import de.aivot.prosuna.backend.elements.models.EffectiveElementValues;
import de.aivot.prosuna.backend.elements.models.elements.form.input.SelectInputElementOption;
import de.aivot.prosuna.backend.nocode.models.NoCodeStaticValue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.util.List;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

// The request bodies are checked as text, because parsing them would hide how numbers are written.
class XBezahldiensteVersionTest {
    private final JsonMapper mapper = JsonMapperTestUtils.createMapper();

    @Test
    void version100KeepsItsGrossAmountKey() throws Exception {
        var body = XBezahldiensteVersion.V1_0_0.toRequestBody(mapper, paymentRequest("19"));

        assertTrue(body.contains("\"grosAmount\":11.90"), body);
        assertFalse(body.contains("grossAmount"), body);
    }

    @ParameterizedTest
    @EnumSource(value = XBezahldiensteVersion.class, names = {"V1_1_0", "V1_2_0"})
    void laterVersionsSendTheGrossAmountAsGrossAmount(XBezahldiensteVersion version) throws Exception {
        var body = version.toRequestBody(mapper, paymentRequest("19"));

        assertTrue(body.contains("\"grossAmount\":11.90"), body);
        assertFalse(body.contains("grosAmount"), body);
    }

    @ParameterizedTest
    @CsvSource({
            "19,   19",
            "10,   10",
            "100,  100",
            "7.5,  7.5",
            "7.25, 7.25",
            "0,    0"
    })
    void sendsTaxRatesWithoutTrailingZeros(String taxRate, String expectedTaxRate) throws Exception {
        for (var version : XBezahldiensteVersion.values()) {
            var body = version.toRequestBody(mapper, paymentRequest(taxRate));

            assertTrue(
                    Pattern.compile("\"taxRate\":" + Pattern.quote(expectedTaxRate) + "[,}]").matcher(body).find(),
                    version + ": " + body
            );
            assertTrue(body.contains("\"singleNetAmount\":10.00"), version + ": " + body);
        }
    }

    @Test
    void usesVersion100WithoutAValidConfiguredVersion() {
        assertEquals(XBezahldiensteVersion.V1_0_0, XBezahldiensteVersion.of(config(null)));
        assertEquals(XBezahldiensteVersion.V1_0_0, XBezahldiensteVersion.of(config("9.9.9")));
        assertEquals(XBezahldiensteVersion.V1_1_0, XBezahldiensteVersion.of(config("1.1.0")));
        assertEquals(XBezahldiensteVersion.V1_2_0, XBezahldiensteVersion.of(config("1.2.0")));
    }

    @Test
    void onlyVersion120SendsTheVersionHeader() {
        assertFalse(XBezahldiensteVersion.V1_0_0.sendsHeader());
        assertFalse(XBezahldiensteVersion.V1_1_0.sendsHeader());
        assertTrue(XBezahldiensteVersion.V1_2_0.sendsHeader());
    }

    @Test
    void configFieldOffersEveryVersionAndPreselects100() {
        var field = XBezahldiensteVersion.createConfigField();

        assertEquals(XBezahldiensteVersion.CONFIG_FIELD, field.getId());
        assertTrue(field.getRequired());
        assertEquals(
                List.of("1.0.0", "1.1.0", "1.2.0"),
                field.getOptions().stream().map(SelectInputElementOption::getValue).toList()
        );
        assertEquals("1.0.0", ((NoCodeStaticValue) field.getValue().getNoCode()).getValue());
    }

    private static XBezahldienstePaymentRequest paymentRequest(String taxRate) throws Exception {
        var item = new PaymentItem();
        item.setId("fee");
        item.setReference("FEE");
        item.setDescription("Gebühr");
        item.setQuantity(1L);
        item.setNetPrice(new BigDecimal("10.00"));
        item.setTaxRate(new BigDecimal(taxRate));

        var request = new XBezahldienstePaymentRequest();
        request.setItemsAndCalculateGrosAmount(List.of(item.toXBezahldienstePaymentItem().orElseThrow()));
        return request;
    }

    private static DerivedRuntimeElementData config(String version) {
        var values = new EffectiveElementValues();
        if (version != null) {
            values.put(XBezahldiensteVersion.CONFIG_FIELD, version);
        }
        return new DerivedRuntimeElementData(values, new ComputedElementStates());
    }
}
