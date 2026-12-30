package de.aivot.prosuna.backend.payment.controllers.staff;

import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.models.config.ProsunaConfig;
import de.aivot.prosuna.backend.payment.entities.PaymentTransactionEntity;
import de.aivot.prosuna.backend.payment.exceptions.PaymentException;
import de.aivot.prosuna.backend.payment.services.PaymentTransactionService;
import de.aivot.prosuna.backend.permissions.services.PermissionService;
import jakarta.servlet.ServletException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// GiroCheckout payment pages return payers with a form post instead of a GET request.
class PaymentTransactionControllerTest {
    private PaymentTransactionService paymentTransactionService;
    private PaymentTransactionEntity transaction;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        transaction = new PaymentTransactionEntity()
                .setKey("tx-1")
                .setRedirectUrl("/forms/payment/");

        paymentTransactionService = mock(PaymentTransactionService.class);
        when(paymentTransactionService.retrieve("tx-1")).thenReturn(Optional.of(transaction));

        var prosunaConfig = mock(ProsunaConfig.class);
        when(prosunaConfig.createUrl("/forms/payment/")).thenReturn("https://prosuna.example/forms/payment/");

        mvc = MockMvcBuilders
                .standaloneSetup(new PaymentTransactionController(prosunaConfig, paymentTransactionService, mock(PermissionService.class)))
                .build();
    }

    @Test
    void processesAFormPostedRedirectAndReturnsThePayer() throws Exception {
        mvc.perform(post("/api/public/payment-transaction-callback/tx-1/redirect/")
                        .formField("gcMerchantTxId", "request-1")
                        .formField("gcResultPayment", "4000"))
                .andExpect(status().isFound())
                .andExpect(redirectedUrl("https://prosuna.example/forms/payment/"));

        verify(paymentTransactionService).processCallback(transaction, Map.of("gcMerchantTxId", "request-1", "gcResultPayment", "4000"));
    }

    @Test
    void processesAFormPostedNotification() throws Exception {
        mvc.perform(post("/api/public/payment-transaction-callback/tx-1/notify/")
                        .formField("gcMerchantTxId", "request-1"))
                .andExpect(status().isOk());

        verify(paymentTransactionService).processCallback(transaction, Map.of("gcMerchantTxId", "request-1"));
    }

    /** GiroCheckout repeats a notification that is answered with another status than 200 or 400. */
    @Test
    void asksForAnotherNotificationWhenTheResultCannotBeProcessedYet() throws Exception {
        doThrow(new PaymentException("Keine Zahlungsinformationen"))
                .when(paymentTransactionService).processCallback(any(), any());

        var error = assertThrows(ServletException.class, () -> mvc.perform(post("/api/public/payment-transaction-callback/tx-1/notify/")
                .formField("gcMerchantTxId", "request-1")));

        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, assertInstanceOf(ResponseException.class, error.getCause()).getStatus());
    }

    @Test
    void answersAFormPostedRedirectOfTheConnectionTest() throws Exception {
        mvc.perform(post("/api/public/payment-transaction-callback/test/redirect/"))
                .andExpect(status().isOk())
                .andExpect(content().string("Test erfolgreich!"));
    }
}
