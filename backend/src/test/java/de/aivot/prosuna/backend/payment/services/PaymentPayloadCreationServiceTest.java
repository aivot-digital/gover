package de.aivot.prosuna.backend.payment.services;

import de.aivot.prosuna.backend.elements.models.elements.form.input.PaymentConfigElementValue;
import de.aivot.prosuna.backend.elements.models.elements.form.input.PaymentConfigElementValueItem;
import de.aivot.prosuna.backend.elements.models.elements.form.input.PaymentConfigElementValueRequestorMapping;
import de.aivot.prosuna.backend.enums.XBezahldienstGender;
import de.aivot.prosuna.backend.javascript.models.JavascriptCode;
import de.aivot.prosuna.backend.javascript.services.JavascriptEngineFactoryService;
import de.aivot.prosuna.backend.nocode.models.NoCodeStaticValue;
import de.aivot.prosuna.backend.nocode.services.NoCodeEvaluationService;
import de.aivot.prosuna.backend.payment.exceptions.PaymentException;
import de.aivot.prosuna.backend.process.enums.TemplateOutputFormat;
import de.aivot.prosuna.backend.process.models.ProcessExecutionData;
import de.aivot.prosuna.backend.process.services.TemplateRenderService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PaymentPayloadCreationServiceTest {
    @ParameterizedTest
    @ValueSource(strings = {"Suite 2", "Suite 2\nBuilding A", "Suite 2\r\nBuilding A", "Suite 2\rBuilding A"})
    void shouldPreserveMappedAddressLines(String addressLine) throws PaymentException {
        var request = createService().createRequest(requestorConfig(new PaymentConfigElementValueRequestorMapping(
                PaymentConfigElementValueRequestorMapping.RequestorSourceType.FixPerson,
                null, null, null, null, null, null, null, "addressLine", null, null, null
        )), null, new ProcessExecutionData().addProcessData("addressLine", addressLine)).orElseThrow();

        assertEquals(addressLine.contains("Building A") ? List.of("Suite 2", "Building A") : List.of("Suite 2"),
                request.getRequestor().getAddress().getAddressLine());
    }

    @Test
    void shouldCreatePaymentRequestFromFixedItemAndRequestorMapping() throws PaymentException {
        var processData = new ProcessExecutionData().addProcessData(Map.of(
                "caseNumber", "AZ-1",
                "name", "Ada",
                "requestor", Map.ofEntries(
                        Map.entry("lastName", "Lovelace"),
                        Map.entry("firstName", "Ada"),
                        Map.entry("gender", "F"),
                        Map.entry("isOrganization", false),
                        Map.entry("organizationName", "Ignored Ltd"),
                        Map.entry("street", "Analytical Engine Road"),
                        Map.entry("houseNumber", "1"),
                        Map.entry("addressLine", "Suite 2"),
                        Map.entry("postalCode", "12345"),
                        Map.entry("city", "London"),
                        Map.entry("country", "gb")
                )
        ));
        var config = new PaymentConfigElementValue(
                null,
                "PAY {{ $.caseNumber }}",
                "Fee for {{ $.name }}",
                true,
                new PaymentConfigElementValueRequestorMapping(
                        PaymentConfigElementValueRequestorMapping.RequestorSourceType.ProcessDataKey,
                        "requestor.lastName",
                        "requestor.firstName",
                        "requestor.gender",
                        "requestor.isOrganization",
                        "requestor.organizationName",
                        "requestor.street",
                        "requestor.houseNumber",
                        "requestor.addressLine",
                        "requestor.postalCode",
                        "requestor.city",
                        "requestor.country"
                ),
                List.of(new PaymentConfigElementValueItem(
                        PaymentConfigElementValueItem.IdType.Predefined,
                        "fee-1",
                        "Description {{ $.name }}",
                        "REF-{{ $.caseNumber }}",
                        PaymentConfigElementValueItem.CostType.FixedCosts,
                        new BigDecimal("10.00"),
                        null,
                        null,
                        null,
                        PaymentConfigElementValueItem.QuantityType.FixedQuantity,
                        2L,
                        null,
                        null,
                        null,
                        new BigDecimal("19.00"),
                        Map.of("case", "{{ $.caseNumber }}")
                )),
                null,
                null
        );

        var request = createService().createRequest(config, null, processData).orElseThrow();

        assertEquals("PAY AZ-1", request.getPurpose());
        assertEquals("Fee for Ada", request.getDescription());
        assertEquals(new BigDecimal("23.80"), request.getTotal());
        assertEquals(false, request.getRequestor().getIsOrganization());
        assertEquals("Lovelace", request.getRequestor().getName());
        assertEquals(XBezahldienstGender.FEMALE, request.getRequestor().getGender());
        assertEquals("London", request.getRequestor().getAddress().getCity());
        assertEquals("GB", request.getRequestor().getAddress().getCountry());

        var item = request.getPaymentItems().getFirst();
        assertEquals("fee-1", item.getId());
        assertEquals("REF-AZ-1", item.getReference());
        assertEquals("Description Ada", item.getDescription());
        assertEquals(2L, item.getQuantity());
        assertEquals(new BigDecimal("10.00"), item.getNetPrice());
        assertEquals(new BigDecimal("23.80"), item.getTotalPrice());
        assertEquals("AZ-1", item.getBookingData().getFirst().value());
    }

    @Test
    void shouldCreateFixedPersonRequestor() throws PaymentException {
        var processData = new ProcessExecutionData().addProcessData(Map.of(
                "person", Map.ofEntries(
                        Map.entry("lastName", "Doe"),
                        Map.entry("firstName", "Jane"),
                        Map.entry("gender", "D"),
                        Map.entry("isOrganization", true),
                        Map.entry("organizationName", "Ignored GmbH"),
                        Map.entry("street", "Main Street"),
                        Map.entry("houseNumber", "1"),
                        Map.entry("addressLine", "Floor 2"),
                        Map.entry("postalCode", "12345"),
                        Map.entry("city", "Berlin"),
                        Map.entry("country", "de")
                )
        ));

        var request = createService().createRequest(requestorConfig(new PaymentConfigElementValueRequestorMapping(
                PaymentConfigElementValueRequestorMapping.RequestorSourceType.FixPerson,
                "person.lastName",
                "person.firstName",
                "person.gender",
                "person.isOrganization",
                "person.organizationName",
                "person.street",
                "person.houseNumber",
                "person.addressLine",
                "person.postalCode",
                "person.city",
                "person.country"
        )), null, processData).orElseThrow();

        var requestor = request.getRequestor();
        assertEquals(false, requestor.getIsOrganization());
        assertEquals("Doe", requestor.getName());
        assertEquals("Jane", requestor.getFirstName());
        assertEquals(XBezahldienstGender.DIVERSE, requestor.getGender());
        assertNull(requestor.getOrganizationName());
        assertEquals("Berlin", requestor.getAddress().getCity());
    }

    @Test
    void shouldCreateFixedPersonRequestorWithoutOptionalFields() throws PaymentException {
        var request = createService()
                .createRequest(
                        requestorConfig(emptyRequestorMapping(PaymentConfigElementValueRequestorMapping.RequestorSourceType.FixPerson, null)),
                        null,
                        new ProcessExecutionData()
                )
                .orElseThrow();

        var requestor = request.getRequestor();
        assertEquals(false, requestor.getIsOrganization());
        assertNull(requestor.getName());
        assertNull(requestor.getFirstName());
        assertNull(requestor.getGender());
        assertNull(requestor.getOrganizationName());
        assertNull(requestor.getAddress());
    }

    @Test
    void shouldNotAddAnEmptyAddressWhenOnlyTheFirstNameIsMapped() throws PaymentException {
        var request = createService().createRequest(requestorConfig(new PaymentConfigElementValueRequestorMapping(
                PaymentConfigElementValueRequestorMapping.RequestorSourceType.FixPerson,
                null, "firstName", null, null, null, null, null, null, null, null, null
        )), null, new ProcessExecutionData().addProcessData("firstName", "Ada")).orElseThrow();

        assertEquals("Ada", request.getRequestor().getFirstName());
        assertNull(request.getRequestor().getName());
        assertNull(request.getRequestor().getAddress());
    }

    @Test
    void shouldCreateFixedOrganizationRequestor() throws PaymentException {
        var processData = new ProcessExecutionData().addProcessData(Map.of(
                "company", Map.of(
                        "lastName", "Ignored",
                        "firstName", "Ignored",
                        "organizationName", "Acme GmbH",
                        "street", "Market Street",
                        "houseNumber", "2",
                        "addressLine", "Building A",
                        "postalCode", "23456",
                        "city", "Hamburg",
                        "country", "de"
                )
        ));

        var request = createService().createRequest(requestorConfig(new PaymentConfigElementValueRequestorMapping(
                PaymentConfigElementValueRequestorMapping.RequestorSourceType.FixOrg,
                "company.lastName",
                "company.firstName",
                null,
                null,
                "company.organizationName",
                "company.street",
                "company.houseNumber",
                "company.addressLine",
                "company.postalCode",
                "company.city",
                "company.country"
        )), null, processData).orElseThrow();

        var requestor = request.getRequestor();
        assertEquals(true, requestor.getIsOrganization());
        assertEquals("Acme GmbH", requestor.getOrganizationName());
        assertNull(requestor.getName());
        assertNull(requestor.getFirstName());
        assertNull(requestor.getGender());
        assertEquals("Hamburg", requestor.getAddress().getCity());
    }

    @Test
    void shouldCreateFixedOrganizationRequestorWithoutOptionalFields() throws PaymentException {
        var request = createService()
                .createRequest(
                        requestorConfig(emptyRequestorMapping(PaymentConfigElementValueRequestorMapping.RequestorSourceType.FixOrg, null)),
                        null,
                        new ProcessExecutionData()
                )
                .orElseThrow();

        var requestor = request.getRequestor();
        assertEquals(true, requestor.getIsOrganization());
        assertNull(requestor.getOrganizationName());
        assertNull(requestor.getName());
        assertNull(requestor.getFirstName());
        assertNull(requestor.getGender());
        assertNull(requestor.getAddress());
    }

    @Test
    void shouldCreateDynamicOrganizationRequestor() throws PaymentException {
        var processData = new ProcessExecutionData().addProcessData(Map.of(
                "requestor", Map.ofEntries(
                        Map.entry("isOrganization", true),
                        Map.entry("lastName", "Ignored"),
                        Map.entry("firstName", "Ignored"),
                        Map.entry("gender", "M"),
                        Map.entry("organizationName", "Dynamic GmbH"),
                        Map.entry("street", "Dynamic Street"),
                        Map.entry("houseNumber", "3"),
                        Map.entry("addressLine", "Unit 4"),
                        Map.entry("postalCode", "34567"),
                        Map.entry("city", "Munich"),
                        Map.entry("country", "de")
                )
        ));

        var request = createService().createRequest(requestorConfig(new PaymentConfigElementValueRequestorMapping(
                PaymentConfigElementValueRequestorMapping.RequestorSourceType.ProcessDataKey,
                "requestor.lastName",
                "requestor.firstName",
                "requestor.gender",
                "requestor.isOrganization",
                "requestor.organizationName",
                "requestor.street",
                "requestor.houseNumber",
                "requestor.addressLine",
                "requestor.postalCode",
                "requestor.city",
                "requestor.country"
        )), null, processData).orElseThrow();

        var requestor = request.getRequestor();
        assertEquals(true, requestor.getIsOrganization());
        assertEquals("Dynamic GmbH", requestor.getOrganizationName());
        assertNull(requestor.getName());
        assertNull(requestor.getFirstName());
        assertEquals("Munich", requestor.getAddress().getCity());
    }

    @Test
    void shouldCreateDynamicRequestorWithOnlyOrganizationFlag() throws PaymentException {
        var processData = new ProcessExecutionData().addProcessData(Map.of(
                "requestor", Map.of("isOrganization", false)
        ));

        var request = createService()
                .createRequest(
                        requestorConfig(emptyRequestorMapping(PaymentConfigElementValueRequestorMapping.RequestorSourceType.ProcessDataKey, "requestor.isOrganization")),
                        null,
                        processData
                )
                .orElseThrow();

        var requestor = request.getRequestor();
        assertEquals(false, requestor.getIsOrganization());
        assertNull(requestor.getName());
        assertNull(requestor.getFirstName());
        assertNull(requestor.getGender());
        assertNull(requestor.getOrganizationName());
        assertNull(requestor.getAddress());
    }

    @Test
    void shouldRejectDynamicRequestorWithoutOrganizationFlag() {
        var processData = new ProcessExecutionData().addProcessData(Map.of(
                "requestor", Map.of(
                        "lastName", "Lovelace",
                        "firstName", "Ada"
                )
        ));

        assertThrows(PaymentException.class, () -> createService().createRequest(requestorConfig(new PaymentConfigElementValueRequestorMapping(
                PaymentConfigElementValueRequestorMapping.RequestorSourceType.ProcessDataKey,
                "requestor.lastName",
                "requestor.firstName",
                "requestor.gender",
                "requestor.isOrganization",
                "requestor.organizationName",
                "requestor.street",
                "requestor.houseNumber",
                "requestor.addressLine",
                "requestor.postalCode",
                "requestor.city",
                "requestor.country"
        )), null, processData));
    }

    @Test
    void shouldEvaluateVariableCostsAndQuantity() throws PaymentException {
        var processData = new ProcessExecutionData().addProcessData(Map.of("count", 2));
        var config = new PaymentConfigElementValue(
                null,
                "Purpose",
                "Description",
                false,
                null,
                List.of(new PaymentConfigElementValueItem(
                        PaymentConfigElementValueItem.IdType.AutoGeneratedUUID,
                        null,
                        "Variable",
                        "VAR",
                        PaymentConfigElementValueItem.CostType.VariableCosts,
                        null,
                        PaymentConfigElementValueItem.VariableValueCalculationType.NoCode,
                        new NoCodeStaticValue(new BigDecimal("7.50")),
                        null,
                        PaymentConfigElementValueItem.QuantityType.VariableQuantity,
                        null,
                        PaymentConfigElementValueItem.VariableValueCalculationType.LowCode,
                        null,
                        JavascriptCode.of("$.count + 1"),
                        BigDecimal.ZERO,
                        null
                )),
                null,
                null
        );

        var request = createService().createRequest(config, null, processData).orElseThrow();

        assertEquals(1, request.getPaymentItems().size());
        assertEquals(3L, request.getPaymentItems().getFirst().getQuantity());
        assertEquals(new BigDecimal("22.50"), request.getTotal());
    }

    @Test
    void shouldCalculateTotalWithPerItemTaxRounding() throws PaymentException {
        var config = new PaymentConfigElementValue(
                null,
                "Purpose",
                "Description",
                false,
                null,
                List.of(new PaymentConfigElementValueItem(
                        PaymentConfigElementValueItem.IdType.Predefined,
                        "rounding",
                        "Rounding",
                        "ROUND",
                        PaymentConfigElementValueItem.CostType.FixedCosts,
                        new BigDecimal("0.01"),
                        null,
                        null,
                        null,
                        PaymentConfigElementValueItem.QuantityType.FixedQuantity,
                        3L,
                        null,
                        null,
                        null,
                        new BigDecimal("19.00"),
                        null
                )),
                null,
                null
        );

        var request = createService().createRequest(config, null, new ProcessExecutionData()).orElseThrow();

        assertEquals(new BigDecimal("0.03"), request.getPaymentItems().getFirst().getTotalPrice());
        assertEquals(new BigDecimal("0.03"), request.getTotal());
    }

    @ParameterizedTest
    @CsvSource({
            "7.25,   7.2500,  725.00,  10725.00",
            "0.01,   0.0100,  1.00,    10001.00",
            "19,     19.0000, 1900.00, 11900.00",
            "7.1000, 7.1000,  710.00,  10710.00"
    })
    void shouldAcceptTaxRatesWithTwoDecimalPlaces(
            BigDecimal taxRate,
            BigDecimal expectedTaxRate,
            BigDecimal expectedTax,
            BigDecimal expectedTotal
    ) throws PaymentException {
        var request = createService().createRequest(taxRateConfig(taxRate), null, new ProcessExecutionData()).orElseThrow();
        var item = request.getPaymentItems().getFirst();
        var providerItem = item.toXBezahldienstePaymentItem().orElseThrow();

        assertAll(
                () -> assertEquals(expectedTaxRate, item.getTaxRate()),
                () -> assertEquals(expectedTaxRate, providerItem.getTaxRate()),
                () -> assertEquals(expectedTax, providerItem.getTotalTaxAmount()),
                () -> assertEquals(expectedTotal, request.getTotal()),
                () -> assertEquals(request.getTotal(), providerItem.getBruttoAmount())
        );
    }

    // Process versions saved before tax rates were limited to two decimal places can still hold more.
    @ParameterizedTest
    @CsvSource({
            "7.125,  '7,125'",
            "7.1234, '7,1234'",
            "0.001,  '0,001'"
    })
    void shouldRejectTaxRatesWithMoreThanTwoDecimalPlaces(BigDecimal taxRate, String shownTaxRate) {
        var exception = assertThrows(
                PaymentException.class,
                () -> createService().createRequest(taxRateConfig(taxRate), null, new ProcessExecutionData())
        );

        assertEquals(
                "Der Steuersatz der Zahlungsposition 1 darf höchstens zwei Nachkommastellen haben. Hinterlegt ist der Wert " + shownTaxRate + " %.",
                exception.getMessage()
        );
    }

    private static PaymentConfigElementValue taxRateConfig(BigDecimal taxRate) {
        return new PaymentConfigElementValue(
                null,
                "Purpose",
                "Description",
                false,
                null,
                List.of(new PaymentConfigElementValueItem(
                        PaymentConfigElementValueItem.IdType.Predefined,
                        "fee",
                        "Fee",
                        "FEE",
                        PaymentConfigElementValueItem.CostType.FixedCosts,
                        new BigDecimal("10000.00"),
                        null,
                        null,
                        null,
                        PaymentConfigElementValueItem.QuantityType.FixedQuantity,
                        1L,
                        null,
                        null,
                        null,
                        taxRate,
                        null
                )),
                null,
                null
        );
    }

    @Test
    void shouldInsertProcessDataAsTextForThePaymentProvider() throws PaymentException {
        var config = new PaymentConfigElementValue(
                null,
                "Antrag von {{ $.name }}",
                "Für {{ $.name }}",
                false,
                null,
                List.of(new PaymentConfigElementValueItem(
                        PaymentConfigElementValueItem.IdType.Predefined,
                        "fee",
                        "Gebühr für {{ $.name }}",
                        "AZ {{ $.name }}",
                        PaymentConfigElementValueItem.CostType.FixedCosts,
                        BigDecimal.TEN,
                        null,
                        null,
                        null,
                        PaymentConfigElementValueItem.QuantityType.FixedQuantity,
                        1L,
                        null,
                        null,
                        null,
                        BigDecimal.ZERO,
                        null
                )),
                null,
                null
        );
        var processData = new ProcessExecutionData().addProcessData("name", "O'Brien & Söhne\nGmbH");

        var payload = createService().createRequest(config, null, processData).orElseThrow();

        // Payment providers receive plain text. Only the descriptions keep their line breaks.
        assertEquals("Antrag von O'Brien & Söhne GmbH", payload.getPurpose());
        assertEquals("Für O'Brien & Söhne\nGmbH", payload.getDescription());
        assertEquals("AZ O'Brien & Söhne GmbH", payload.getPaymentItems().getFirst().getReference());
        assertEquals("Gebühr für O'Brien & Söhne\nGmbH", payload.getPaymentItems().getFirst().getDescription());
    }

    @ParameterizedTest
    @ValueSource(strings = {"2.995", "2,995"})
    void shouldTruncateQuantitiesWithDecimalPointOrComma(String quantity) throws PaymentException {
        var config = new PaymentConfigElementValue(
                null,
                "Purpose",
                "Description",
                false,
                null,
                List.of(new PaymentConfigElementValueItem(
                        PaymentConfigElementValueItem.IdType.AutoGeneratedUUID,
                        null,
                        "Fixed",
                        "FIX",
                        PaymentConfigElementValueItem.CostType.FixedCosts,
                        new BigDecimal("5.00"),
                        null,
                        null,
                        null,
                        PaymentConfigElementValueItem.QuantityType.VariableQuantity,
                        null,
                        PaymentConfigElementValueItem.VariableValueCalculationType.NoCode,
                        new NoCodeStaticValue(quantity),
                        null,
                        BigDecimal.ZERO,
                        null
                )),
                null,
                null
        );

        var request = createService().createRequest(config, null, new ProcessExecutionData()).orElseThrow();

        assertEquals(2L, request.getPaymentItems().getFirst().getQuantity());
    }

    @ParameterizedTest
    @ValueSource(strings = {"1e300000000", "1,5e300000000", "1e-300000000", "1,5e-300000000"})
    void shouldRejectCostsBeyondTheDigitLimitWithoutRoundingThem(String costs) {
        var config = new PaymentConfigElementValue(
                null,
                "Purpose",
                "Description",
                false,
                null,
                List.of(new PaymentConfigElementValueItem(
                        PaymentConfigElementValueItem.IdType.AutoGeneratedUUID,
                        null,
                        "Variable",
                        "VAR",
                        PaymentConfigElementValueItem.CostType.VariableCosts,
                        null,
                        PaymentConfigElementValueItem.VariableValueCalculationType.NoCode,
                        new NoCodeStaticValue(costs),
                        null,
                        PaymentConfigElementValueItem.QuantityType.FixedQuantity,
                        1L,
                        null,
                        null,
                        null,
                        BigDecimal.ZERO,
                        null
                )),
                null,
                null
        );

        var exception = assertTimeoutPreemptively(
                Duration.ofSeconds(5),
                () -> assertThrows(PaymentException.class, () -> createService().createRequest(config, null, new ProcessExecutionData()))
        );
        assertEquals(
                "Der Wert für Kosten der Zahlungsposition 1 darf vor und nach dem Komma jeweils höchstens 100 Stellen haben.",
                exception.getMessage()
        );
    }

    @Test
    void shouldReportTemplateFailureWithoutTemplateContentsAndKeepCause() {
        var renderer = mock(TemplateRenderService.class);
        var processData = new ProcessExecutionData();
        var cause = new IllegalArgumentException("Private template syntax and customer content");
        when(renderer.interpolate(processData, "FEE", TemplateOutputFormat.SingleLineText)).thenThrow(cause);
        var service = new PaymentPayloadCreationService(renderer, null, null);

        var exception = assertThrows(
                PaymentException.class,
                () -> service.createRequest(requestorConfig(null), null, processData)
        );

        assertEquals("Ein Zahlungstext mit Vorlagenausdrücken konnte nicht ausgewertet werden.", exception.getMessage());
        assertSame(cause, exception.getCause());
    }

    @Test
    void shouldRejectRequestsWithoutPayableItems() {
        var config = new PaymentConfigElementValue(
                null,
                "Purpose",
                "Description",
                false,
                null,
                List.of(new PaymentConfigElementValueItem(
                        PaymentConfigElementValueItem.IdType.Predefined,
                        "zero",
                        "Zero",
                        "ZERO",
                        PaymentConfigElementValueItem.CostType.FixedCosts,
                        BigDecimal.TEN,
                        null,
                        null,
                        null,
                        PaymentConfigElementValueItem.QuantityType.FixedQuantity,
                        0L,
                        null,
                        null,
                        null,
                        BigDecimal.ZERO,
                        null
                )),
                null,
                null
        );

        var exception = assertThrows(
                PaymentException.class,
                () -> createService().createRequest(config, null, new ProcessExecutionData())
        );
        assertEquals("Die Zahlungsanforderung enthält keine zahlbaren Positionen.", exception.getMessage());
    }

    private static PaymentConfigElementValueRequestorMapping emptyRequestorMapping(
            PaymentConfigElementValueRequestorMapping.RequestorSourceType sourceType,
            String isOrganizationDestinationKey
    ) {
        return new PaymentConfigElementValueRequestorMapping(
                sourceType,
                null,
                null,
                null,
                isOrganizationDestinationKey,
                null,
                null,
                null,
                null,
                null,
                null,
                null
        );
    }

    private static PaymentConfigElementValue requestorConfig(PaymentConfigElementValueRequestorMapping requestorMapping) {
        return new PaymentConfigElementValue(
                null,
                "Purpose",
                "Description",
                true,
                requestorMapping,
                List.of(new PaymentConfigElementValueItem(
                        PaymentConfigElementValueItem.IdType.Predefined,
                        "fee-1",
                        "Fee",
                        "FEE",
                        PaymentConfigElementValueItem.CostType.FixedCosts,
                        BigDecimal.TEN,
                        null,
                        null,
                        null,
                        PaymentConfigElementValueItem.QuantityType.FixedQuantity,
                        1L,
                        null,
                        null,
                        null,
                        BigDecimal.ZERO,
                        null
                )),
                null,
                null
        );
    }

    private static PaymentPayloadCreationService createService() {
        var javascriptEngineFactoryService = new JavascriptEngineFactoryService(List.of());
        return new PaymentPayloadCreationService(
                new TemplateRenderService(javascriptEngineFactoryService),
                new NoCodeEvaluationService(List.of()),
                javascriptEngineFactoryService
        );
    }
}
