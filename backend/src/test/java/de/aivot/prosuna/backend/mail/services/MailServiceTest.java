package de.aivot.prosuna.backend.mail.services;

import de.aivot.prosuna.backend.communication.models.CommunicationMessageCallToAction;
import de.aivot.prosuna.backend.config.entities.SystemConfigEntity;
import de.aivot.prosuna.backend.config.services.SystemConfigService;
import de.aivot.prosuna.backend.config.services.UserConfigService;
import de.aivot.prosuna.backend.core.configs.ProviderNameSystemConfigDefinition;
import de.aivot.prosuna.backend.core.services.ExternalRequestGuard;
import de.aivot.prosuna.backend.department.entities.DepartmentEntity;
import de.aivot.prosuna.backend.department.entities.VDepartmentShadowedEntity;
import de.aivot.prosuna.backend.department.services.DepartmentMembershipService;
import de.aivot.prosuna.backend.department.services.DepartmentService;
import de.aivot.prosuna.backend.department.services.VDepartmentShadowedService;
import de.aivot.prosuna.backend.mail.enums.MailTemplate;
import de.aivot.prosuna.backend.mail.models.MailSendOptions;
import de.aivot.prosuna.backend.models.config.ProsunaConfig;
import de.aivot.prosuna.backend.process.entities.ProcessEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceTaskEntity;
import de.aivot.prosuna.backend.theme.entities.ThemeEntity;
import de.aivot.prosuna.backend.user.dtos.UserInitialCredentialsDTO;
import de.aivot.prosuna.backend.user.services.UserService;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.annotation.Nullable;
import jakarta.mail.BodyPart;
import jakarta.mail.Message;
import jakarta.mail.Multipart;
import jakarta.mail.Session;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.mail.autoconfigure.MailSenderAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.mockito.Mockito.never;

class MailServiceTest {
    @Test
    void sendMailRendersCredentialsContentInTextAndHtml() throws Exception {
        var mail = renderActionMail(MailTemplate.StaffAccountCredentials, null);
        var text = mail.text();
        var html = mail.html();
        assertTrue(text.contains("Name: Erika & Max"));
        assertTrue(text.contains("E-Mail-Adresse: erika@example.org"));
        assertTrue(text.contains("Systemrolle: Sachbearbeitung <intern> & Vertretung"));
        assertTrue(text.contains("Temporäres Passwort: Ab3&!xyz"));
        assertTrue(text.contains("https://prosuna.example.org/staff"));
        assertTrue(text.contains("ein neues Passwort vergeben"));
        assertTrue(text.contains("Ihre E-Mail-Adresse bestätigen"));
        assertTrue(html.contains("Erika &amp; Max"));
        assertTrue(html.contains("erika@example.org"));
        assertTrue(html.contains("Sachbearbeitung &lt;intern&gt; &amp; Vertretung"));
        assertTrue(html.contains("Ab3&amp;!xyz"));
        assertTrue(html.contains("ein neues Passwort vergeben"));
        assertTrue(html.contains("Ihre E-Mail-Adresse"));
    }

    @Test
    void sendMailRendersIdentityEmailCodeInTextAndHtml() throws Exception {
        var mail = renderActionMail(MailTemplate.IdentityEmailCode, null);

        for (var content : List.of(mail.text(), mail.html())) {
            assertTrue(content.contains("042137"));
            assertTrue(content.contains("eine Stunde lang gültig"));
        }
        assertFalse(mail.html().contains(" th:"));
    }

    @ParameterizedTest
    @CsvSource({
            "ProcessTaskAssigned, Aufgabe: Prüfung, Aufgabe öffnen",
            "ProcessInstanceAssigned, Vorgangskennung: CASE-1, Vorgang öffnen"
    })
    void sendMailRendersAssignmentContentInTextAndHtml(MailTemplate template, String detail, String action) throws Exception {
        var mail = renderActionMail(template, null);

        assertTrue(mail.text().contains("Prozess: Beispielprozess"));
        assertTrue(mail.text().contains(detail));
        assertTrue(mail.text().contains(action));
        assertTrue(mail.text().contains("https://prosuna.example.org/staff"));
        assertTrue(mail.html().contains("Beispielprozess"));
        assertTrue(mail.html().contains(action));
    }

    @ParameterizedTest
    @MethodSource("actionThemeCases")
    void sendMailPreservesButtonDefaultsAndAppliesValidThemeColors(MailTemplate template,
                                                                  @Nullable String primaryColor,
                                                                  String backgroundColor,
                                                                  String textColor,
                                                                  @Nullable String borderColor) throws Exception {
        var mail = renderActionMail(template, primaryColor);
        var html = mail.html();

        assertTrue(mail.text().contains("https://prosuna.example.org/staff"));
        assertTrue(html.contains("href=\"https://prosuna.example.org/staff\""));
        assertTrue(html.contains("bgcolor=\"" + backgroundColor + "\""));
        assertTrue(html.contains("background:" + backgroundColor + ";"));
        assertTrue(html.contains("color:" + textColor + ";"));
        assertTrue(html.contains("border:1px solid #c9cdd2;"));
        assertTrue(html.contains("font-size:15px;"));
        assertTrue(html.contains("padding:12px 20px;"));
        if (borderColor == null) {
            assertFalse(html.contains("border-color:"));
            assertFalse(html.contains("color:#000000;"));
        } else {
            assertTrue(html.contains("border-color:" + borderColor + ";"));
        }
        assertFalse(html.contains(" th:"));
    }

    private static Stream<Arguments> actionThemeCases() {
        return Stream.of(MailTemplate.StaffAccountCredentials, MailTemplate.ProcessTaskAssigned,
                MailTemplate.ProcessInstanceAssigned, MailTemplate.GenericEmailMessage).flatMap(template -> Stream.of(
                Arguments.of(template, "#005ea8", "#005ea8", "#ffffff", "#005ea8"),
                Arguments.of(template, "#ffcc00", "#ffcc00", "#000000", "#ffcc00"),
                Arguments.of(template, null, "#e5e7eb", "#242424", null),
                Arguments.of(template, "", "#e5e7eb", "#242424", null),
                Arguments.of(template, "#abc", "#e5e7eb", "#242424", null),
                Arguments.of(template, "invalid", "#e5e7eb", "#242424", null)
        ));
    }

    private RenderedMail renderActionMail(MailTemplate template, @Nullable String primaryColor) throws Exception {
        var prosunaConfig = new ProsunaConfig();
        prosunaConfig.setFromMail("noreply@example.org");
        prosunaConfig.setProsunaHostname("https://prosuna.example.org");
        var mailSender = mock(JavaMailSender.class);
        var message = new MimeMessage(Session.getInstance(new Properties()));
        when(mailSender.createMimeMessage()).thenReturn(message);
        var systemConfigService = mock(SystemConfigService.class);
        when(systemConfigService.retrieve(ProviderNameSystemConfigDefinition.KEY)).thenReturn(
                new SystemConfigEntity()
                        .setKey(ProviderNameSystemConfigDefinition.KEY)
                        .setValue("Musterstadt")
                        .setPublicConfig(true)
        );
        var mailLogoService = mock(MailLogoService.class);
        when(mailLogoService.createSenderLogo(null)).thenReturn(Optional.empty());
        var service = new MailService(
                prosunaConfig,
                mailSender,
                systemConfigService,
                mock(DepartmentService.class),
                mock(VDepartmentShadowedService.class),
                mock(DepartmentMembershipService.class),
                mailLogoService,
                mock(UserService.class),
                mock(UserConfigService.class),
                new SimpleMeterRegistry()
        );
        ReflectionTestUtils.setField(service, "mailHost", "smtp.example.org");
        var context = new HashMap<String, Object>();
        context.put("title", "Ihre Zugangsdaten für Prosuna");
        context.put("initialCredentials", new UserInitialCredentialsDTO(
                "Erika & Max",
                "erika@example.org",
                "Sachbearbeitung <intern> & Vertretung",
                "Ab3&!xyz"
        ));
        context.put("loginUrl", "/staff");
        context.put("code", "042137");
        context.put("processInstanceTask", new ProcessInstanceTaskEntity().setProcessVersion(1));
        context.put("processInstance", new ProcessInstanceEntity().setCaseNumber("CASE-1"));
        context.put("taskPath", "/staff");
        context.put("instancePath", "/staff");
        context.put("assignmentIntro", "Zuweisung");
        context.put("taskName", "Prüfung");
        context.put("startedLabel", "01.10.2026 10:00");
        context.put("assignmentSource", "System");
        context.put("changeSource", "System");
        context.put("intro", "Zuweisung");
        context.put("process", new ProcessEntity().setInternalTitle("Beispielprozess"));

        context.put("messageText", "Status update");
        context.put("messageHtml", "<p>Status update</p>");
        context.put("callToActions", List.of(new CommunicationMessageCallToAction("Open portal", "https://prosuna.example.org/staff")));

        service.sendMail(
                new ThemeEntity().setPrimaryColor(primaryColor),
                "erika@example.org",
                Optional.empty(),
                Optional.empty(),
                "[Prosuna] Ihre Zugangsdaten",
                template,
                context,
                Optional.empty()
        );

        verify(mailSender).send(message);
        message.saveChanges();
        var parts = collectParts(message.getContent());
        var text = parts.stream()
                .filter(part -> contentTypeStartsWith(part, "text/plain"))
                .map(this::readContent)
                .findFirst()
                .orElseThrow();
        var html = parts.stream()
                .filter(part -> contentTypeStartsWith(part, "text/html"))
                .map(this::readContent)
                .findFirst()
                .orElseThrow();

        return new RenderedMail(text, html);
    }

    private record RenderedMail(String text, String html) {}

    @ParameterizedTest
    @CsvSource({
            "Custom Service, custom@example.org, replies@example.org, custom@example.org",
            ", , replies@example.org, noreply@example.org",
            ", , , noreply@example.org"
    })
    void sendMailRendersGenericMessageAndCallToActionsWithEnvelopeHeaders(
            String senderName,
            String senderAddress,
            String replyToAddress,
            String expectedSenderAddress
    ) throws Exception {
        var prosunaConfig = mock(ProsunaConfig.class);
        when(prosunaConfig.getFromMail()).thenReturn("noreply@example.org");
        var mailSender = mock(JavaMailSender.class);
        var message = new MimeMessage(Session.getInstance(new Properties()));
        when(mailSender.createMimeMessage()).thenReturn(message);
        var systemConfigService = mock(SystemConfigService.class);
        when(systemConfigService.retrieve(ProviderNameSystemConfigDefinition.KEY)).thenReturn(
                new SystemConfigEntity()
                        .setKey(ProviderNameSystemConfigDefinition.KEY)
                        .setValue("Musterstadt")
                        .setPublicConfig(true)
        );
        var mailLogoService = mock(MailLogoService.class);
        when(mailLogoService.createSenderLogo(null)).thenReturn(Optional.empty());
        var service = new MailService(
                prosunaConfig,
                mailSender,
                systemConfigService,
                mock(DepartmentService.class),
                mock(VDepartmentShadowedService.class),
                mock(DepartmentMembershipService.class),
                mailLogoService,
                mock(UserService.class),
                mock(UserConfigService.class),
                new SimpleMeterRegistry()
        );
        ReflectionTestUtils.setField(service, "mailHost", "smtp.example.org");
        var context = new HashMap<String, Object>();
        context.put("title", "Status update");
        context.put("messageText", "Hello customer");
        context.put("messageHtml", "<p>Hello <strong>customer</strong></p>");
        context.put("callToActions", List.of(
                new CommunicationMessageCallToAction("Open portal", "https://example.test/action?x=1&y=2"),
                new CommunicationMessageCallToAction("Show status", "https://example.test/status")
        ));

        service.sendMail(
                new ThemeEntity().setPrimaryColor("#005ea8"),
                "recipient@example.org",
                Optional.of("\"Team, Bau\" <team@example.org>, info@example.org"),
                Optional.empty(),
                "Status update",
                MailTemplate.GenericEmailMessage,
                context,
                Optional.empty(),
                Optional.empty(),
                new MailSendOptions(false, senderName, senderAddress, replyToAddress)
        );

        verify(mailSender).send(message);
        message.saveChanges();
        var sender = (InternetAddress) message.getFrom()[0];
        assertEquals(senderName, sender.getPersonal());
        assertEquals(expectedSenderAddress, sender.getAddress());
        assertEquals(replyToAddress, message.getHeader("Reply-To", null));
        var cc = message.getRecipients(Message.RecipientType.CC);
        assertEquals(2, cc.length);
        assertEquals("team@example.org", ((InternetAddress) cc[0]).getAddress());
        assertEquals("Team, Bau", ((InternetAddress) cc[0]).getPersonal());
        assertEquals("info@example.org", ((InternetAddress) cc[1]).getAddress());

        var parts = collectParts(message.getContent());
        var text = parts.stream()
                .filter(part -> contentTypeStartsWith(part, "text/plain"))
                .map(this::readContent)
                .findFirst()
                .orElseThrow();
        var html = parts.stream()
                .filter(part -> contentTypeStartsWith(part, "text/html"))
                .map(this::readContent)
                .findFirst()
                .orElseThrow();

        assertTrue(text.contains("Hello customer"));
        assertTrue(text.contains("Open portal:\r\nhttps://example.test/action?x=1&y=2")
                || text.contains("Open portal:\nhttps://example.test/action?x=1&y=2"));
        assertTrue(text.indexOf("Open portal") < text.indexOf("Show status"));
        assertTrue(html.contains("<strong>customer</strong>"));
        assertTrue(html.contains("href=\"https://example.test/action?x=1&amp;y=2\""));
        assertTrue(html.contains("bgcolor=\"#005ea8\""));
        assertTrue(html.contains("background:#005ea8"));
        assertTrue(html.contains("color:#ffffff"));
        assertTrue(html.indexOf("Open portal") < html.indexOf("Show status"));
        assertFalse(html.contains("cid:sender-logo"));
        assertFalse(html.contains("th:href"));
        assertFalse(html.contains("th:text"));
        assertFalse(html.contains("th:block"));
    }

    @Test
    void sendMailRendersTheProcessEmailTemplateWithTextSignatureAndNeutralHint() throws Exception {
        var prosunaConfig = mock(ProsunaConfig.class);
        when(prosunaConfig.getFromMail()).thenReturn("noreply@example.org");
        var mailSender = mock(JavaMailSender.class);
        var message = new MimeMessage(Session.getInstance(new Properties()));
        when(mailSender.createMimeMessage()).thenReturn(message);
        var systemConfigService = mock(SystemConfigService.class);
        when(systemConfigService.retrieve(ProviderNameSystemConfigDefinition.KEY)).thenReturn(
                new SystemConfigEntity()
                        .setKey(ProviderNameSystemConfigDefinition.KEY)
                        .setValue("Musterstadt")
                        .setPublicConfig(true)
        );
        var mailLogoService = mock(MailLogoService.class);
        when(mailLogoService.createSenderLogo(null)).thenReturn(Optional.empty());
        var service = new MailService(
                prosunaConfig,
                mailSender,
                systemConfigService,
                mock(DepartmentService.class),
                mock(VDepartmentShadowedService.class),
                mock(DepartmentMembershipService.class),
                mailLogoService,
                mock(UserService.class),
                mock(UserConfigService.class),
                new SimpleMeterRegistry()
        );
        ReflectionTestUtils.setField(service, "mailHost", "smtp.example.org");
        var context = new HashMap<String, Object>();
        context.put("title", "Status update");
        context.put("messageText", "Hello **customer**");
        context.put("messageHtml", "<p>Hello <strong>customer</strong></p>");
        context.put("department", new VDepartmentShadowedEntity()
                .setId(42)
                .setDefaultMailSignature("Signatur des Prozessbereichs")
        );
        context.put("signatureDepartment", new VDepartmentShadowedEntity()
                .setId(43)
                .setDefaultMailSignature("Fachbereich Muster")
        );

        service.sendMail(
                new ThemeEntity(),
                "recipient@example.org",
                Optional.empty(),
                Optional.empty(),
                "Status update",
                MailTemplate.ProcessEmail,
                context,
                Optional.empty(),
                Optional.empty(),
                MailSendOptions.defaults()
        );

        verify(mailSender).send(message);
        message.saveChanges();
        assertEquals("noreply@example.org", ((InternetAddress) message.getFrom()[0]).getAddress());

        var parts = collectParts(message.getContent());
        var text = parts.stream()
                .filter(part -> contentTypeStartsWith(part, "text/plain"))
                .map(this::readContent)
                .findFirst()
                .orElseThrow();
        var html = parts.stream()
                .filter(part -> contentTypeStartsWith(part, "text/html"))
                .map(this::readContent)
                .findFirst()
                .orElseThrow();

        assertTrue(text.contains("Hello **customer**"));
        assertTrue(text.contains("Fachbereich Muster"));
        assertFalse(text.contains("Signatur des Prozessbereichs"));
        assertTrue(text.contains("Diese Nachricht wurde über Prosuna versendet."));
        assertTrue(html.contains("<strong>customer</strong>"));
        assertTrue(html.contains("Fachbereich Muster"));
        assertFalse(html.contains("Signatur des Prozessbereichs"));
        assertTrue(html.indexOf("<strong>customer</strong>") < html.indexOf("Fachbereich Muster"));
        assertTrue(html.indexOf("Fachbereich Muster") < html.indexOf("Diese Nachricht wurde über Prosuna versendet."));
        assertTrue(html.contains("Diese Nachricht wurde über Prosuna versendet."));
        assertFalse(html.contains("th:utext"));
        assertFalse(html.contains("th:text"));
        assertFalse(html.contains("th:if"));
    }

    /** Connecting and naming the recipient can take a while, and the reason for the e-mail can end meanwhile. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void sendMailAnnouncesTheContentOnlyIfTheReasonForItRemains(boolean ended) throws Exception {
        var prosunaConfig = mock(ProsunaConfig.class);
        when(prosunaConfig.getFromMail()).thenReturn("noreply@example.org");
        var systemConfigService = mock(SystemConfigService.class);
        when(systemConfigService.retrieve(ProviderNameSystemConfigDefinition.KEY)).thenReturn(
                new SystemConfigEntity().setKey(ProviderNameSystemConfigDefinition.KEY).setValue("Musterstadt").setPublicConfig(true));
        var mailLogoService = mock(MailLogoService.class);
        when(mailLogoService.createSenderLogo(null)).thenReturn(Optional.empty());
        var meters = new SimpleMeterRegistry();
        var context = new HashMap<String, Object>(Map.of("title", "Testversand"));
        var received = new CopyOnWriteArrayList<String>();
        var receivedAtCheck = new CopyOnWriteArrayList<String>();

        try (var server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            Thread.ofVirtual().start(() -> receiveMail(server, received));
            new ApplicationContextRunner()
                    .withConfiguration(AutoConfigurations.of(MailSenderAutoConfiguration.class))
                    .withBean(GuardedMailSender.Installer.class)
                    .withPropertyValues("spring.mail.host=127.0.0.1", "spring.mail.port=" + server.getLocalPort(),
                            // The server supports chunks, which would not need the command that is checked.
                            "spring.mail.properties.mail.smtp.timeout=10000", "spring.mail.properties.mail.smtp.chunksize=100")
                    .run(application -> {
                        var service = new MailService(prosunaConfig, application.getBean(JavaMailSender.class), systemConfigService,
                                mock(DepartmentService.class), mock(VDepartmentShadowedService.class), mock(DepartmentMembershipService.class),
                                mailLogoService, mock(UserService.class), mock(UserConfigService.class), meters);
                        ReflectionTestUtils.setField(service, "mailHost", "127.0.0.1");
                        Executable send = () -> service.sendMail(new ThemeEntity(), "recipient@example.org",
                                Optional.empty(), Optional.empty(), "Test", MailTemplate.SmtpTest, context, Optional.empty());

                        try (var ignored = ExternalRequestGuard.startWith(request -> {
                            receivedAtCheck.addAll(received);
                            if (ended) return false;
                            request.run();
                            return true;
                        })) {
                            if (ended) assertThrows(ExternalRequestGuard.RefusedException.class, send);
                            else send.execute();
                        }
                    });
        }

        assertEquals(List.of("EHLO", "MAIL", "RCPT"), receivedAtCheck);
        assertEquals(ended ? List.of("EHLO", "MAIL", "RCPT", "QUIT") : List.of("EHLO", "MAIL", "RCPT", "DATA", ".", "QUIT"), received);
        // Nothing was sent, so this is not a failed mail either.
        assertEquals(ended ? 0 : 1, meters.getMeters().size());
    }

    private static void receiveMail(ServerSocket server, List<String> received) {
        try (var socket = server.accept();
             var requests = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII))) {
            var reply = "220 Test";
            while (true) {
                socket.getOutputStream().write((reply + "\r\n").getBytes(StandardCharsets.US_ASCII));
                var request = requests.readLine();
                while (reply.startsWith("354") && request != null && !request.equals(".")) request = requests.readLine();
                if (request == null) return;
                var command = request.split(" ")[0];
                received.add(command);
                reply = switch (command) {
                    case "EHLO" -> "250-Test\r\n250 CHUNKING";
                    case "DATA" -> "354 Test";
                    case "QUIT" -> "221 Test";
                    default -> "250 Test";
                };
            }
        } catch (IOException ignored) {
            // The client has closed the connection.
        }
    }

    @Test
    void sendMailEmbedsTheSenderLogoAndKeepsTextAndHtmlAlternatives() throws Exception {
        var prosunaConfig = mock(ProsunaConfig.class);
        when(prosunaConfig.getFromMail()).thenReturn("noreply@example.org");
        var mailSender = mock(JavaMailSender.class);
        var message = new MimeMessage(Session.getInstance(new Properties()));
        when(mailSender.createMimeMessage()).thenReturn(message);
        var systemConfigService = mock(SystemConfigService.class);
        when(systemConfigService.retrieve(ProviderNameSystemConfigDefinition.KEY)).thenReturn(
                new SystemConfigEntity()
                        .setKey(ProviderNameSystemConfigDefinition.KEY)
                        .setValue("Musterstadt")
                        .setPublicConfig(true)
        );
        var mailLogoService = mock(MailLogoService.class);
        var logoKey = UUID.randomUUID();
        when(mailLogoService.createSenderLogo(logoKey)).thenReturn(Optional.of(
                new MailLogoService.SenderLogo(
                        new byte[]{1, 2, 3},
                        "image/png",
                        "sender-logo.png"
                )
        ));
        var theme = new ThemeEntity().setLogoKey(logoKey);
        var service = new MailService(
                prosunaConfig,
                mailSender,
                systemConfigService,
                mock(DepartmentService.class),
                mock(VDepartmentShadowedService.class),
                mock(DepartmentMembershipService.class),
                mailLogoService,
                mock(UserService.class),
                mock(UserConfigService.class),
                new SimpleMeterRegistry()
        );
        ReflectionTestUtils.setField(service, "mailHost", "smtp.example.org");
        var context = new HashMap<String, Object>();
        context.put("title", "Testversand");

        service.sendMail(
                theme,
                "recipient@example.org",
                Optional.empty(),
                Optional.empty(),
                "Test",
                MailTemplate.SmtpTest,
                context,
                Optional.empty()
        );

        verify(mailSender).send(message);
        verify(mailLogoService).createSenderLogo(logoKey);
        message.saveChanges();
        var parts = collectParts(message.getContent());
        assertTrue(parts.stream().anyMatch(part -> contentTypeStartsWith(part, "text/plain")));
        assertTrue(parts.stream().anyMatch(part -> contentTypeStartsWith(part, "text/html")));
        assertTrue(parts.stream().anyMatch(part -> {
            try {
                var contentIds = part.getHeader("Content-ID");
                return contentIds != null
                        && Arrays.asList(contentIds).contains("<sender-logo>")
                        && contentTypeStartsWith(part, "image/png");
            } catch (Exception exception) {
                return false;
            }
        }));
    }

    @Test
    void sendMailIncludesTheInheritedDepartmentSignatureByDefault() throws Exception {
        var message = sendMailWithDepartmentSignature(MailSendOptions.defaults());

        var textParts = collectParts(message.getContent())
                .stream()
                .filter(part -> contentTypeStartsWith(part, "text/plain") || contentTypeStartsWith(part, "text/html"))
                .map(this::readContent)
                .toList();

        assertFalse(textParts.isEmpty());
        assertTrue(textParts.stream().allMatch(content -> content.contains("Amt für Beispielangelegenheiten")));
        assertTrue(textParts.stream().noneMatch(content -> content.contains("Mit freundlichen Grüßen")));
    }

    @Test
    void sendMailCanExcludeTheDepartmentSignature() throws Exception {
        var message = sendMailWithDepartmentSignature(new MailSendOptions(false));

        var textParts = collectParts(message.getContent())
                .stream()
                .filter(part -> contentTypeStartsWith(part, "text/plain") || contentTypeStartsWith(part, "text/html"))
                .map(this::readContent)
                .toList();

        assertFalse(textParts.isEmpty());
        assertTrue(textParts.stream().noneMatch(content -> content.contains("Amt für Beispielangelegenheiten")));
    }

    private MimeMessage sendMailWithDepartmentSignature(MailSendOptions options) throws Exception {
        var prosunaConfig = mock(ProsunaConfig.class);
        when(prosunaConfig.getFromMail()).thenReturn("noreply@example.org");
        var mailSender = mock(JavaMailSender.class);
        var message = new MimeMessage(Session.getInstance(new Properties()));
        when(mailSender.createMimeMessage()).thenReturn(message);
        var systemConfigService = mock(SystemConfigService.class);
        when(systemConfigService.retrieve(ProviderNameSystemConfigDefinition.KEY)).thenReturn(
                new SystemConfigEntity()
                        .setKey(ProviderNameSystemConfigDefinition.KEY)
                        .setValue("Musterstadt")
                        .setPublicConfig(true)
        );
        var shadowedDepartmentService = mock(VDepartmentShadowedService.class);
        when(shadowedDepartmentService.retrieve(42)).thenReturn(Optional.of(
                new VDepartmentShadowedEntity()
                        .setId(42)
                        .setDefaultMailSignature("Amt für Beispielangelegenheiten")
        ));
        var service = new MailService(
                prosunaConfig,
                mailSender,
                systemConfigService,
                mock(DepartmentService.class),
                shadowedDepartmentService,
                mock(DepartmentMembershipService.class),
                mock(MailLogoService.class),
                mock(UserService.class),
                mock(UserConfigService.class),
                new SimpleMeterRegistry()
        );
        ReflectionTestUtils.setField(service, "mailHost", "smtp.example.org");
        var context = new HashMap<String, Object>();
        context.put("title", "Testversand");
        context.put("department", new DepartmentEntity().setId(42));

        service.sendMail(
                new ThemeEntity(),
                "recipient@example.org",
                Optional.empty(),
                Optional.empty(),
                "Test",
                MailTemplate.SmtpTest,
                context,
                Optional.empty(),
                options
        );

        verify(mailSender).send(message);
        message.saveChanges();
        return message;
    }

    private List<BodyPart> collectParts(Object content) throws Exception {
        var parts = new ArrayList<BodyPart>();
        if (!(content instanceof Multipart multipart)) {
            return parts;
        }

        for (var index = 0; index < multipart.getCount(); index++) {
            var part = multipart.getBodyPart(index);
            parts.add(part);
            parts.addAll(collectParts(part.getContent()));
        }
        return parts;
    }

    private boolean contentTypeStartsWith(BodyPart part, String expected) {
        try {
            return part.getContentType().toLowerCase().startsWith(expected);
        } catch (Exception exception) {
            return false;
        }
    }

    private String readContent(BodyPart part) {
        try {
            return part.getContent().toString();
        } catch (Exception exception) {
            throw new RuntimeException(exception);
        }
    }
}
