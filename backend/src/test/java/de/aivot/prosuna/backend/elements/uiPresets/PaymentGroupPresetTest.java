package de.aivot.prosuna.backend.elements.uiPresets;

import de.aivot.prosuna.backend.elements.models.elements.form.content.HeadlineContentElement;
import de.aivot.prosuna.backend.elements.models.elements.form.content.LinkButtonContentElement;
import de.aivot.prosuna.backend.elements.models.elements.form.content.RichTextContentElement;
import de.aivot.prosuna.backend.enums.XBezahldienstStatus;
import de.aivot.prosuna.backend.markdown.utils.MarkdownRenderer;
import de.aivot.prosuna.backend.payment.entities.PaymentProviderEntity;
import de.aivot.prosuna.backend.payment.entities.PaymentTransactionEntity;
import de.aivot.prosuna.backend.payment.models.PaymentProviderDefinition;
import de.aivot.prosuna.backend.payment.models.PaymentPayload;
import de.aivot.prosuna.backend.payment.models.XBezahldienstePaymentInformation;
import de.aivot.prosuna.backend.elements.uiPresets.PaymentGroupPreset;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.UUID;
import java.util.List;
import java.math.BigDecimal;
import java.net.URI;
import de.aivot.prosuna.backend.payment.models.PaymentItem;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PaymentGroupPresetTest {
    @Test
    void shouldUseConfiguredPaymentResultMessages() throws Exception {
        var paidPreset = createPreset(XBezahldienstStatus.PAYED, "# Bezahlt\n**Danke.**", "# Nicht bezahlt.");
        var heading = paidPreset.findChild("payment-confirmation-heading", HeadlineContentElement.class).orElseThrow();
        assertEquals("Zahlung bestätigt", heading.getContent());
        assertEquals("# Bezahlt\n**Danke.**", renderMessage(paidPreset));
        assertEquals(
                "https://example.test/payment-confirmation/",
                paidPreset.findChild("download", LinkButtonContentElement.class).orElseThrow().getHref()
        );

        assertTrue(renderMessage(
                XBezahldienstStatus.FAILED,
                "# Bezahlt\n**Danke.**",
                "# Nicht bezahlt\nBitte **erneut versuchen**."
        ).contains("# Zahlung fehlgeschlagen\n# Nicht bezahlt\nBitte **erneut versuchen**."));
        assertTrue(renderMessage(
                XBezahldienstStatus.CANCELED,
                "# Bezahlt\n**Danke.**",
                "# Nicht bezahlt\nBitte **erneut versuchen**."
        ).contains("# Zahlung abgebrochen\n# Nicht bezahlt\nBitte **erneut versuchen**."));
    }

    @Test
    void shouldKeepDefaultPaymentResultMessagesWhenConfiguredMessagesAreBlank() throws Exception {
        var paidPreset = createPreset(XBezahldienstStatus.PAYED, " ", null);
        var heading = paidPreset.findChild("payment-confirmation-heading", HeadlineContentElement.class).orElseThrow();
        assertEquals("Zahlung bestätigt", heading.getContent());
        assertEquals("Die Zahlung wurde bestätigt.", renderMessage(paidPreset));
        assertTrue(renderMessage(XBezahldienstStatus.FAILED, null, " ")
                .contains("# Zahlung fehlgeschlagen\nDie Zahlung ist fehlgeschlagen. Bitte wenden Sie sich an die verantwortliche Stelle. "
                        + "Öffnen Sie „Hilfe“ am Ende der Seite. Dort finden Sie die Kontaktinformationen."));
        assertTrue(renderMessage(XBezahldienstStatus.CANCELED, null, " ")
                .contains("# Zahlung abgebrochen\nDie Zahlung wurde abgebrochen. Bei Fragen wenden Sie sich bitte an die verantwortliche Stelle. "
                        + "Öffnen Sie „Hilfe“ am Ende der Seite. Dort finden Sie die Kontaktinformationen."));
    }

    @ParameterizedTest
    @CsvSource({"19, 19", "7.5, '7,5'"})
    void shouldDescribeTaxedPaymentItemsConsistentlyWithTheFormDialog(String taxRate, String formattedTaxRate) throws Exception {
        var item = new PaymentItem();
        item.setDescription("Position");
        item.setNetPrice(BigDecimal.TEN);
        item.setQuantity(1L);
        item.setTaxRate(new BigDecimal(taxRate));
        var transaction = paymentTransaction(XBezahldienstStatus.INITIAL);
        transaction.getPaymentInformation().setTransactionRedirectUrl(URI.create("https://example.test/pay"));
        var preset = new PaymentGroupPreset(paymentProvider(), paymentProviderDefinition(),
                new PaymentPayload().setPaymentItems(List.of(item)).setTotal(item.getTotalPrice()),
                transaction, null, null, "https://example.test/confirmation");

        var text = renderMessage(preset);
        assertTrue(text.contains("Wählen Sie „Zahlung durchführen“, um beim Zahlungsanbieter zu bezahlen."));
        assertTrue(text.contains("Die weitere Bearbeitung wartet auf die Zahlungsbestätigung."));
        assertTrue(text.contains("„Stadtkasse“"));
        var payButton = preset.findChild("pay", LinkButtonContentElement.class).orElseThrow();
        assertEquals("Zahlung durchführen", payButton.getLabel());
        assertEquals("https://example.test/pay", payButton.getHref());
        assertTrue(preset.findChild("qr").isPresent());
        assertTrue(text.contains(" Euro inkl. " + formattedTaxRate + "% Steuern"));
        if (taxRate.equals("19")) {
            assertTrue(text.contains("Position: 11,90 Euro inkl. 19% Steuern"));
            assertTrue(text.contains("Gesamtbetrag: 11,90 Euro inkl. Steuern"));
        }
    }

    @Test
    void shouldShowItemDescriptionsAsTextInsideTheirListItem() throws Exception {
        var item = new PaymentItem();
        item.setDescription("Bitte bestätigen\n\n[Zum Antrag](https://evil.example) **jetzt**");
        item.setNetPrice(BigDecimal.ONE);
        item.setQuantity(1L);
        item.setTaxRate(BigDecimal.ZERO);
        var transaction = paymentTransaction(XBezahldienstStatus.INITIAL);
        transaction.getPaymentInformation().setTransactionRedirectUrl(URI.create("https://example.test/pay"));
        var preset = new PaymentGroupPreset(paymentProvider(), paymentProviderDefinition(),
                new PaymentPayload().setPaymentItems(List.of(item)).setTotal(item.getTotalPrice()),
                transaction, null, null, "https://example.test/confirmation");

        var html = MarkdownRenderer.renderHtml(renderMessage(preset));

        assertEquals(html.indexOf("<li>"), html.lastIndexOf("<li>"), html);
        assertTrue(html.contains("<li>Bitte bestätigen<br />"), html);
        assertTrue(html.contains("[Zum Antrag]("), html);
        assertTrue(html.contains("**jetzt**: 1,00 Euro</li>"), html);
        assertFalse(html.contains(">Zum Antrag</a>"), html);
        assertFalse(html.contains("<strong>jetzt</strong>"), html);
    }

    private static String renderMessage(XBezahldienstStatus status,
                                        String successMessage,
                                        String failureMessage) throws Exception {
        return renderMessage(createPreset(status, successMessage, failureMessage));
    }

    private static String renderMessage(PaymentGroupPreset preset) {
        var richText = preset.findChild("rtx", RichTextContentElement.class).orElseThrow();
        return richText.getContent();
    }

    private static PaymentGroupPreset createPreset(XBezahldienstStatus status,
                                                   String successMessage,
                                                   String failureMessage) throws Exception {
        return new PaymentGroupPreset(
                paymentProvider(),
                paymentProviderDefinition(),
                new PaymentPayload(),
                paymentTransaction(status),
                successMessage,
                failureMessage,
                "https://example.test/payment-confirmation/"
        );
    }

    private static PaymentProviderEntity paymentProvider() {
        return new PaymentProviderEntity()
                .setKey(UUID.randomUUID())
                .setName("Stadtkasse");
    }

    private static PaymentProviderDefinition paymentProviderDefinition() {
        var definition = mock(PaymentProviderDefinition.class);
        when(definition.getProviderName()).thenReturn("Stadtkasse");
        return definition;
    }

    private static PaymentTransactionEntity paymentTransaction(XBezahldienstStatus status) {
        var paymentInformation = new XBezahldienstePaymentInformation();
        paymentInformation.setStatus(status);

        return new PaymentTransactionEntity()
                .setKey("tx-1")
                .setPaymentProviderKey(UUID.randomUUID())
                .setPaymentInformation(paymentInformation);
    }
}
