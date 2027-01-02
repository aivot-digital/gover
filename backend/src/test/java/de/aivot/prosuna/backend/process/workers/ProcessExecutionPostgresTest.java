package de.aivot.prosuna.backend.process.workers;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import de.aivot.prosuna.backend.PostgresTestDatabase;
import de.aivot.prosuna.backend.asset.entities.AssetEntity;
import de.aivot.prosuna.backend.asset.entities.VStorageIndexItemWithAssetEntity;
import de.aivot.prosuna.backend.asset.repositories.AssetRepository;
import de.aivot.prosuna.backend.asset.repositories.VStorageIndexItemWithAssetRepository;
import de.aivot.prosuna.backend.asset.services.AssetContentResolverService;
import de.aivot.prosuna.backend.asset.services.AssetService;
import de.aivot.prosuna.backend.audit.models.AuditLogPayload;
import de.aivot.prosuna.backend.audit.services.AuditService;
import de.aivot.prosuna.backend.audit.services.ScopedAuditService;
import de.aivot.prosuna.backend.av.services.AVService;
import de.aivot.prosuna.backend.communication.exceptions.CommunicationException;
import de.aivot.prosuna.backend.communication.models.CommunicationMessage;
import de.aivot.prosuna.backend.communication.services.CommunicationService;
import de.aivot.prosuna.backend.config.entities.SystemConfigEntity;
import de.aivot.prosuna.backend.config.repositories.SystemConfigRepository;
import de.aivot.prosuna.backend.config.services.SystemConfigService;
import de.aivot.prosuna.backend.core.configs.ProviderNameSystemConfigDefinition;
import de.aivot.prosuna.backend.core.exceptions.HttpConnectionException;
import de.aivot.prosuna.backend.core.jackson.JsonMapperTestUtils;
import de.aivot.prosuna.backend.core.models.HttpResponseImpl;
import de.aivot.prosuna.backend.core.models.HttpServiceHeaders;
import de.aivot.prosuna.backend.core.properties.HttpServiceProperties;
import de.aivot.prosuna.backend.core.services.AuthoredTargetHttpService;
import de.aivot.prosuna.backend.core.services.BusinessTime;
import de.aivot.prosuna.backend.core.services.ExternalRequestGuard;
import de.aivot.prosuna.backend.core.services.GuardedHttpClient;
import de.aivot.prosuna.backend.core.services.HttpService;
import de.aivot.prosuna.backend.dataObject.repositories.DataObjectItemRepository;
import de.aivot.prosuna.backend.dataObject.repositories.DataObjectSchemaRepository;
import de.aivot.prosuna.backend.dataObject.services.DataObjectItemService;
import de.aivot.prosuna.backend.dataObject.services.DataObjectSchemaService;
import de.aivot.prosuna.backend.department.entities.DepartmentEntity;
import de.aivot.prosuna.backend.department.entities.VDepartmentShadowedEntity;
import de.aivot.prosuna.backend.department.services.DepartmentService;
import de.aivot.prosuna.backend.department.services.VDepartmentShadowedService;
import de.aivot.prosuna.backend.elements.models.AuthoredElementValues;
import de.aivot.prosuna.backend.elements.models.ComputedElementState;
import de.aivot.prosuna.backend.elements.models.DerivedRuntimeElementData;
import de.aivot.prosuna.backend.elements.models.ElementDerivationRequest;
import de.aivot.prosuna.backend.elements.models.elements.form.input.HtmlTemplateInputElementResolver;
import de.aivot.prosuna.backend.elements.models.elements.form.input.HtmlTemplateInputElementValue;
import de.aivot.prosuna.backend.elements.models.elements.form.input.StoragePathSelectorInputElementValue;
import de.aivot.prosuna.backend.elements.models.elements.layout.GroupLayoutElement;
import de.aivot.prosuna.backend.elements.services.AuthoredInputValueService;
import de.aivot.prosuna.backend.elements.services.ElementDerivationService;
import de.aivot.prosuna.backend.elements.uiPresets.SemiAutomaticMessageConfig;
import de.aivot.prosuna.backend.enums.XBezahldienstStatus;
import de.aivot.prosuna.backend.javascript.exceptions.JavascriptException;
import de.aivot.prosuna.backend.javascript.exceptions.ScriptChangeRejectedException;
import de.aivot.prosuna.backend.javascript.models.JavascriptCode;
import de.aivot.prosuna.backend.javascript.services.JavascriptEngine;
import de.aivot.prosuna.backend.javascript.services.ScriptChangeGuard;
import de.aivot.prosuna.backend.javascript.services.JavascriptEngineFactoryService;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.lib.services.StoredWorkSignals;
import de.aivot.prosuna.backend.mail.services.MailLogoService;
import de.aivot.prosuna.backend.mail.services.MailService;
import de.aivot.prosuna.backend.mail.services.ProcessTaskMailService;
import de.aivot.prosuna.backend.models.config.GotenbergConfig;
import de.aivot.prosuna.backend.models.config.ProsunaConfig;
import de.aivot.prosuna.backend.payment.entities.PaymentProviderEntity;
import de.aivot.prosuna.backend.payment.entities.PaymentTransactionEntity;
import de.aivot.prosuna.backend.payment.exceptions.PaymentException;
import de.aivot.prosuna.backend.payment.models.PaymentPayload;
import de.aivot.prosuna.backend.payment.models.PaymentProviderDefinition;
import de.aivot.prosuna.backend.payment.models.PaymentTaskRuntimeDataKeys;
import de.aivot.prosuna.backend.payment.models.XBezahldienstePaymentInformation;
import de.aivot.prosuna.backend.payment.models.XBezahldienstePaymentRequest;
import de.aivot.prosuna.backend.payment.models.XBezahldienstePaymentTransaction;
import de.aivot.prosuna.backend.payment.repositories.PaymentProviderRepository;
import de.aivot.prosuna.backend.payment.repositories.PaymentTransactionRepository;
import de.aivot.prosuna.backend.payment.services.PaymentProviderConfigurationService;
import de.aivot.prosuna.backend.payment.services.PaymentProviderDefinitionsService;
import de.aivot.prosuna.backend.payment.services.PaymentTaskAttemptService;
import de.aivot.prosuna.backend.payment.services.PaymentTransactionService;
import de.aivot.prosuna.backend.permissions.services.PermissionService;
import de.aivot.prosuna.backend.plugins.ai.properties.AiPluginProperties;
import de.aivot.prosuna.backend.plugins.ai.v1.nodes.AiAttachmentService;
import de.aivot.prosuna.backend.plugins.ai.v1.nodes.AiChatService;
import de.aivot.prosuna.backend.plugins.ai.v1.nodes.AiCompletionActionNodeV1;
import de.aivot.prosuna.backend.plugins.ai.v1.nodes.AiCompletionActionNodeV1Config;
import de.aivot.prosuna.backend.plugins.ai.v1.nodes.AiModelCatalog;
import de.aivot.prosuna.backend.plugins.core.v1.javascript.DataObjectJavascriptV1;
import de.aivot.prosuna.backend.plugins.core.v1.javascript.HttpJavascriptV1;
import de.aivot.prosuna.backend.plugins.core.v1.javascript.ProcessAttachmentSetJavascriptV1;
import de.aivot.prosuna.backend.plugins.core.v1.javascript.XRepositoryCodelistJavascriptV1;
import de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.EMailActionNodeV1;
import de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.HttpActionNodeV1;
import de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.HttpActionNodeV1Config;
import de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.LowCodeActionNodeV1;
import de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.PdfActionNodeV1;
import de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.PdfActionNodeV1Config;
import de.aivot.prosuna.backend.plugins.core.v1.nodes.actions.WriteExternalStorageActionNodeV1;
import de.aivot.prosuna.backend.plugins.core.v1.payment.pmPaymentPaymentProviderDefinitionV1;
import de.aivot.prosuna.backend.plugins.core.v1.storage.WebDavStorageProviderDefinitionV1;
import de.aivot.prosuna.backend.plugins.form.v1.services.FormPaymentTransactionChangeListener;
import de.aivot.prosuna.backend.process.configs.DefaultStorageProcessAttachmentsSystemConfigDefinition;
import de.aivot.prosuna.backend.process.controllers.StaffProcessInstanceTaskViewController;
import de.aivot.prosuna.backend.process.dtos.ProcessInstanceEventLogDTO;
import de.aivot.prosuna.backend.process.dtos.ProcessInstanceInterventionRequest;
import de.aivot.prosuna.backend.process.entities.ProcessEdgeEntity;
import de.aivot.prosuna.backend.process.entities.ProcessEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceAttachmentEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceAttachmentSetEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceTaskEntity;
import de.aivot.prosuna.backend.process.entities.ProcessModelSql;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.process.entities.ProcessVersionEntity;
import de.aivot.prosuna.backend.process.enums.ProcessHistoryEventScope;
import de.aivot.prosuna.backend.process.enums.ProcessInstanceIntervention;
import de.aivot.prosuna.backend.process.enums.ProcessInstanceStatus;
import de.aivot.prosuna.backend.process.enums.ProcessNodeExecutionLogLevel;
import de.aivot.prosuna.backend.process.enums.ProcessNodeExecutionType;
import de.aivot.prosuna.backend.process.enums.ProcessNodeType;
import de.aivot.prosuna.backend.process.enums.ProcessTaskExecutionStep;
import de.aivot.prosuna.backend.process.enums.ProcessTaskStatus;
import de.aivot.prosuna.backend.process.enums.TemplateOutputFormat;
import de.aivot.prosuna.backend.process.filters.ProcessInstanceAttachmentSetFilter;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionException;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionTimeout;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionExceptionUnknown;
import de.aivot.prosuna.backend.process.models.ProcessExecutionData;
import de.aivot.prosuna.backend.process.models.ProcessNodeDeadlineConfiguration;
import de.aivot.prosuna.backend.process.models.ProcessNodeDeadlineDefinition;
import de.aivot.prosuna.backend.process.models.ProcessNodeDefinition;
import de.aivot.prosuna.backend.process.models.ProcessNodeOutput;
import de.aivot.prosuna.backend.process.models.ProcessNodePort;
import de.aivot.prosuna.backend.process.models.ProcessNodePortResolution;
import de.aivot.prosuna.backend.process.models.ProcessNodeStaffView;
import de.aivot.prosuna.backend.process.models.TaskViewEvent;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResult;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultCommunicationRequest;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultExternalCall;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultInstanceCompleted;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultPaymentRequested;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskAssigned;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskCompleted;
import de.aivot.prosuna.backend.process.models.executionResult.ProcessNodeExecutionResultTaskUpdated;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionContextUIStaff;
import de.aivot.prosuna.backend.process.models.processContext.ProcessNodeExecutionInitContext;
import de.aivot.prosuna.backend.process.repositories.ProcessEdgeRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceAttachmentRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceAttachmentSetRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceHistoryEventRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceTaskRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessNodeRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessVersionRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessWorkRequestRepository;
import de.aivot.prosuna.backend.process.services.AssignmentContextAssigneeResolverService;
import de.aivot.prosuna.backend.process.services.CaseNumberGeneratorService;
import de.aivot.prosuna.backend.process.services.FileUploadMultipartInputService;
import de.aivot.prosuna.backend.process.services.ProcessAssignmentService;
import de.aivot.prosuna.backend.process.services.ProcessDataService;
import de.aivot.prosuna.backend.process.services.ProcessInstanceAttachmentService;
import de.aivot.prosuna.backend.process.services.ProcessInstanceAttachmentSetService;
import de.aivot.prosuna.backend.process.services.ProcessInstanceEventLogService;
import de.aivot.prosuna.backend.process.services.ProcessInstanceLifecycleService;
import de.aivot.prosuna.backend.process.services.ProcessInstanceRestartService;
import de.aivot.prosuna.backend.process.services.ProcessInstanceService;
import de.aivot.prosuna.backend.process.services.ProcessInstanceTaskService;
import de.aivot.prosuna.backend.process.services.ProcessInterventionAttachmentService;
import de.aivot.prosuna.backend.process.services.ProcessNodeDefinitionService;
import de.aivot.prosuna.backend.process.services.ProcessNodeExecutionLoggerFactory;
import de.aivot.prosuna.backend.process.services.ProcessNodeService;
import de.aivot.prosuna.backend.process.services.ProcessService;
import de.aivot.prosuna.backend.process.services.ProcessTaskDeadlineService;
import de.aivot.prosuna.backend.process.services.ProcessTaskExecutionService;
import de.aivot.prosuna.backend.process.services.ProcessTaskPaymentService;
import de.aivot.prosuna.backend.process.services.ProcessWorkRequestService;
import de.aivot.prosuna.backend.process.services.TemplateRenderService;
import de.aivot.prosuna.backend.process.utils.ProcessHistoryExecutionNotices;
import de.aivot.prosuna.backend.secrets.entities.SecretEntity;
import de.aivot.prosuna.backend.secrets.services.SecretService;
import de.aivot.prosuna.backend.services.PdfService;
import de.aivot.prosuna.backend.storage.entities.StorageProviderEntity;
import de.aivot.prosuna.backend.storage.enums.StorageProviderType;
import de.aivot.prosuna.backend.storage.exceptions.StorageException;
import de.aivot.prosuna.backend.storage.models.StorageDocument;
import de.aivot.prosuna.backend.storage.models.StorageFolder;
import de.aivot.prosuna.backend.storage.models.StorageItemMetadata;
import de.aivot.prosuna.backend.storage.models.StorageProviderDefinition;
import de.aivot.prosuna.backend.storage.models.StoredFile;
import de.aivot.prosuna.backend.storage.repositories.StorageIndexItemRepository;
import de.aivot.prosuna.backend.storage.repositories.StorageProviderRepository;
import de.aivot.prosuna.backend.storage.services.KnownExtensionsService;
import de.aivot.prosuna.backend.storage.services.StorageProviderConfigurationService;
import de.aivot.prosuna.backend.storage.services.StorageProviderDefinitionService;
import de.aivot.prosuna.backend.storage.services.StorageService;
import de.aivot.prosuna.backend.system.services.SystemService;
import de.aivot.prosuna.backend.theme.entities.ThemeEntity;
import de.aivot.prosuna.backend.user.entities.UserEntity;
import de.aivot.prosuna.backend.user.repositories.UserRepository;
import de.aivot.prosuna.backend.user.services.UserDeputyService;
import de.aivot.prosuna.backend.user.services.UserService;
import de.aivot.prosuna.backend.xrepository.services.XRepositoryCodeListService;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.annotation.Nonnull;
import jakarta.mail.MessagingException;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.stubbing.Answer;
import org.postgresql.PGConnection;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.ssl.SslBundle;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.FilterType;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.unit.DataSize;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.databind.json.JsonMapper;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.stream.IntStream;
import javax.imageio.ImageIO;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeout;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

/** Covers what happens to locks, connections and stored states while an element runs outside a transaction. */
@EnabledIfEnvironmentVariable(named = "PROSUNA_TEST_DB_URL", matches = ".+")
@DataJpaTest(showSql = false, properties = {"spring.flyway.enabled=false", "spring.test.database.replace=none"})
@ContextConfiguration(classes = ProcessExecutionPostgresTest.Config.class)
@DirtiesContext
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Timeout(60)
class ProcessExecutionPostgresTest {
    @Autowired private PostgresTestDatabase database;
    @Autowired private HikariDataSource pool;
    @Autowired private PlatformTransactionManager transactions;
    @Autowired private ProcessInstanceRepository instances;
    @Autowired private ProcessInstanceTaskRepository tasks;
    @Autowired private ProcessWorkRequestRepository requests;
    @Autowired private ProcessInstanceHistoryEventRepository events;
    @Autowired private ProcessInstanceAttachmentRepository attachmentRows;
    @Autowired private ProcessInstanceAttachmentSetRepository attachmentSets;
    @Autowired private PaymentTransactionRepository storedPayments;
    @Autowired private DataObjectSchemaRepository schemas;
    @Autowired private DataObjectItemRepository items;
    @Autowired private ProcessInstanceService instanceService;
    @MockitoBean private ProcessInstanceAttachmentService attachments;
    @MockitoBean private ProcessVersionRepository versions;
    @MockitoBean private CaseNumberGeneratorService caseNumbers;

    // Stand in for the consumers of both queues.
    private final ExecutorService consumers = Executors.newFixedThreadPool(4);
    private final ExecutorService executions = Executors.newFixedThreadPool(4);
    private final ExecutorService staff = Executors.newCachedThreadPool();
    private final List<Long> published = new CopyOnWriteArrayList<>();
    private final List<HttpServer> servers = new CopyOnWriteArrayList<>();
    private final Node slow = new Node("slow", true);
    private final Node quick = new Node("quick", false);
    private final ProcessEdgeRepository edges = mock(ProcessEdgeRepository.class);
    private Map<String, String> outputMappings = Map.of();
    private final ProcessNodeService nodeService = mock(ProcessNodeService.class);
    private final ProcessTaskMailService mails = mock(ProcessTaskMailService.class);
    private final AssignmentContextAssigneeResolverService assignees = mock(AssignmentContextAssigneeResolverService.class);
    private final AssetService assets = mock(AssetService.class);
    private final StorageProviderRepository providers = mock(StorageProviderRepository.class);
    private final StorageProviderDefinitionService definitions = mock(StorageProviderDefinitionService.class);
    @SuppressWarnings("unchecked")
    private final StorageProviderDefinition<Object> definition = mock(StorageProviderDefinition.class);
    private final VStorageIndexItemWithAssetRepository logoAssets = mock(VStorageIndexItemWithAssetRepository.class);
    private final ThemeEntity theme = new ThemeEntity();
    private Duration readLimit = Duration.ofMinutes(10);
    private Duration storeLimit = Duration.ofMinutes(30);
    private ProcessNodeExecutionResultHandler handler;
    private final UserService users = mock(UserService.class);
    private AuthoredTargetHttpService templateHttp = mock(AuthoredTargetHttpService.class);
    private final PaymentTransactionRepository paymentRows = mock(PaymentTransactionRepository.class);
    private final CommunicationService communication = mock(CommunicationService.class);
    private final String userId = UUID.randomUUID().toString();
    private final List<String> targetFiles = new CopyOnWriteArrayList<>();
    // The storage element runs the callback of runElement before it stores this file.
    private String awaitedFile = "2.pdf";
    // Uses its own connections, so the assertions do not take part in the application's pool.
    private JdbcTemplate sql;
    private int processId;
    private int slowNodeId;
    private int quickNodeId;
    private UnacknowledgedCommits commits;
    private ProcessTaskExecutionService execution;
    private ProcessWorkRequestService requestService;
    private ProcessWorker worker;
    private ProcessWorkRequestWorker consumer;
    private ProcessInstanceLifecycleService lifecycle;
    private ProcessInstanceRestartService restarts;
    private ProcessInstanceEventLogService eventLog;
    private ProcessInstanceAttachmentService storedAttachments;
    private static final String CHECK_EXTERNAL_ACTION = "Eine externe Aktion, etwa eine Anfrage oder ein Versand, kann bereits stattgefunden haben. "
            + "Prüfen Sie dies, bevor Sie die Aufgabe erneut ausführen.";
    private volatile Runnable onUpload = () -> {};
    private StaffProcessInstanceTaskViewController staffView;
    /** The service behind the last {@link #requestPayment}. */
    private PaymentTransactionService paymentService;
    private boolean failFirstNotification;
    /** How {@link #storeAttachment} stores its file: together with its set, separately, or with the PDF element. */
    private String storedAs = "together";
    private ProcessNodeDefinition<Object> pdfElement;
    private final Set<String> storedFiles = ConcurrentHashMap.newKeySet();

    @BeforeEach
    void setup() throws Exception {
        sql = new JdbcTemplate(database.dataSource());
        int endNodeId;
        try (var connection = database.connect()) {
            var model = new ProcessModelSql(connection);
            processId = model.createProcess(model.createDepartment());
            model.createDraft(processId, 1);
            slowNodeId = model.createNode(processId, 1, "slow");
            quickNodeId = model.createNode(processId, 1, "quick");
            endNodeId = model.createNode(processId, 1, "end");
        }
        sql.update("insert into users (id, first_name, last_name) values (?::uuid, 'Erika', 'Muster')", userId);

        var nodes = mock(ProcessNodeRepository.class);
        when(nodes.findById(any())).thenAnswer(call -> Optional.of(new ProcessNodeEntity().setId(call.getArgument(0))
                .setProcessId(processId).setProcessVersion(1).setName("Element").setDataKey("element").setDeadlines(Map.of("dispatch", new ProcessNodeDeadlineConfiguration(3, true), "payment", new ProcessNodeDeadlineConfiguration(5, false)))
                .setOutputMappings(outputMappings).setProcessNodeDefinitionKey("test").setProcessNodeDefinitionVersion(1)));
        when(edges.findByFromNodeIdAndViaPort(any(), any())).thenReturn(
                Optional.of(new ProcessEdgeEntity().setToNodeId(endNodeId).setViaPort("default")));
        var definitions = mock(ProcessNodeDefinitionService.class);
        when(definitions.getProcessNodeDefinition(any(ProcessNodeEntity.class))).thenAnswer(call ->
                Optional.of(call.<ProcessNodeEntity>getArgument(0).getId() == slowNodeId ? slow : quick));
        when(nodeService.deriveRuntimeConfiguration(any(), any(), any(), any(), any(), any())).thenReturn(
                new ProcessNodeService.ProcessConfigurationDetails<>(new Object(), DerivedRuntimeElementData.empty()));
        when(nodeService.resolvePorts(any(), any(), any())).thenReturn(
                new ProcessNodePortResolution(List.of(new ProcessNodePort("default", "Weiter", "")), List.of(), List.of(
                        new ProcessNodeDeadlineDefinition("payment", "Zahlung", "", new ProcessNodePort("unpaid", "Nicht bezahlt", "")))));
        when(nodeService.resolvePorts(any())).thenReturn(new ProcessNodePortResolution(
                List.of(new ProcessNodePort("overdue", "Frist überschritten", "", "dispatch")), List.of(),
                List.of(new ProcessNodeDeadlineDefinition("dispatch", "Versand", "", new ProcessNodePort("overdue", "Frist überschritten", "")))));
        var data = mock(ProcessDataService.class);
        when(data.foldProcessInstanceData(any(), any(), any())).thenAnswer(call ->
                new ProcessExecutionData().addProcessData("copy", "read before the call"));

        var rabbit = mock(RabbitTemplate.class);
        doAnswer(call -> {
            Long id = call.getArgument(1);
            if (ProcessWorkRequestService.EXECUTION_QUEUE.equals(call.getArgument(0))) {
                executions.submit(() -> consumer.consumeExecution(id));
            } else {
                published.add(id);
            }
            return null;
        }).when(rabbit).convertAndSend(anyString(), any(Object.class));

        var time = new BusinessTime(ZoneOffset.UTC, Clock.systemUTC());
        requestService = new ProcessWorkRequestService(requests, new StoredWorkSignals(rabbit), time);
        commits = new UnacknowledgedCommits(transactions);
        var deadlines = new ProcessTaskDeadlineService(nodes, nodeService, edges, instances, tasks, new ProcessNodeExecutionLoggerFactory(events, null),
                new ProcessTaskDeadlineResultHandler(tasks, requestService, attachments), time, new SimpleMeterRegistry());
        execution = new ProcessTaskExecutionService(instances, tasks, deadlines, commits);
        var storage = storage();
        storedAttachments = new ProcessInstanceAttachmentService(attachmentRows, storage, storageConfiguration("1"), instances,
                new ProcessNodeExecutionLoggerFactory(events, null), attachmentSets, commits, DataSize.ofMegabytes(1));
        doAnswer(call -> {
            storedAttachments.deleteAttachmentsOfAttempt(call.getArgument(0));
            return null;
        }).when(attachments).deleteAttachmentsOfAttempt(any());
        doAnswer(call -> {
            storedAttachments.publishAttachmentsOfAttempt(call.getArgument(0));
            return null;
        }).when(attachments).publishAttachmentsOfAttempt(any());
        var assignments = mock(ProcessAssignmentService.class);
        doAnswer(call -> {
            ProcessInstanceTaskEntity task = call.getArgument(0);
            tasks.saveAndFlush(task.setStatus(ProcessTaskStatus.AwaitingStaff).setAssignedUserId(call.getArgument(1)));
            return null;
        }).when(assignments).saveRuntimeAssignment(any(), anyString());
        when(users.retrieve(userId)).thenReturn(Optional.of(new UserEntity().setId(userId).setFullName("Erika Muster")));
        var processes = mock(ProcessService.class);
        when(processes.retrieve(processId)).thenReturn(Optional.of(new ProcessEntity().setId(processId).setDepartmentId(1)));
        var departments = mock(DepartmentService.class);
        when(departments.retrieve(1)).thenReturn(Optional.of(new DepartmentEntity()));
        var paymentTransactions = mock(PaymentTransactionService.class);
        when(paymentTransactions.retrieve(anyString())).thenAnswer(call -> storedPayments.findById(call.getArgument(0)));
        handler = new ProcessNodeExecutionResultHandler(assignments, requestService, communication, instances, null, tasks, edges, users, mails,
                nodes, definitions, processes, departments, null, nodeService, time, attachments, mock(UserDeputyService.class), null, null, execution, paymentRows,
                new PaymentTaskAttemptService(tasks, paymentTransactions));
        worker = new ProcessWorker(instances, nodes, definitions, tasks, handler, data,
                new ProcessNodeExecutionLoggerFactory(events, null), nodeService, execution, attachments);
        worker.storeRetryDelays = List.of(Duration.ofMillis(10), Duration.ofMillis(10));
        consumer = new ProcessWorkRequestWorker(requests, requestService, instances, tasks, execution, worker, time,
                mock(ConnectionFactory.class), 100, Duration.ofMinutes(5), new SimpleMeterRegistry());

        var audit = mock(ScopedAuditService.class);
        var audits = mock(AuditService.class);
        when(audits.createScopedAuditService(any(), anyString())).thenReturn(audit);
        when(audit.create()).thenAnswer(call -> AuditLogPayload.create(audit));
        when(versions.findById(any())).thenReturn(Optional.of(new ProcessVersionEntity()));
        var payments = new ProcessTaskPaymentService(storedPayments, mock(ProsunaConfig.class));
        lifecycle = new ProcessInstanceLifecycleService(execution, mock(PermissionService.class), instances, tasks, versions,
                nodes, events, requests, requestService, attachments,
                new ProcessInterventionAttachmentService(mock(FileUploadMultipartInputService.class),
                        new ProcessInstanceAttachmentSetService(attachmentSets), storedAttachments, storage, transactions),
                time, audits, deadlines, payments);
        restarts = new ProcessInstanceRestartService(instances, tasks, requests, requestService, execution,
                new ProcessNodeExecutionLoggerFactory(events, null), audits, attachments);
        eventLog = new ProcessInstanceEventLogService(events, instances, tasks, nodes, definitions, mock(UserRepository.class));

        when(users.fromJWT(any())).thenReturn(Optional.of(new UserEntity().setId(userId)));
        when(definitions.getProcessNodeDefinition("test", 1)).thenReturn(Optional.of(slow));
        when(nodeService.retrieve(slowNodeId)).thenAnswer(call -> nodes.findById(slowNodeId));
        var derivation = mock(ElementDerivationService.class);
        when(derivation.derive(any(ElementDerivationRequest.class))).thenAnswer(call -> DerivedRuntimeElementData.empty());
        var inputs = mock(FileUploadMultipartInputService.class);
        when(inputs.normalizeInputs(any(), any(), any(), any(), any(), any(), any(), any())).thenAnswer(call ->
                new FileUploadMultipartInputService.NormalizationResult(call.getArgument(1), List.of()));
        staffView = new StaffProcessInstanceTaskViewController(instanceService, new ProcessInstanceTaskService(tasks, mock(PermissionService.class)),
                definitions, nodeService, handler, users, new ProcessNodeExecutionLoggerFactory(events, null), derivation, inputs, data,
                execution, worker);
    }

    @AfterEach
    void stopConsumers() throws Exception {
        slow.answer.countDown();
        servers.forEach(server -> server.stop(0));
        for (var executor : List.of(consumers, executions, staff)) {
            executor.shutdownNow();
            assertTrue(executor.awaitTermination(10, TimeUnit.SECONDS));
        }
    }

    @Test
    void slowCallsHoldNeitherConnectionsNorLocksNorOtherWork() throws Exception {
        var waiting = List.of(instance(slowNodeId), instance(slowNodeId), instance(slowNodeId), instance(slowNodeId));
        waiting.forEach(this::deliver);
        assertTrue(slow.entered.tryAcquire(4, 5, TimeUnit.SECONDS));

        await().until(() -> pool.getHikariPoolMXBean().getActiveConnections() == 0);
        for (var id : waiting) {
            assertTrue(canLock(id));
            assertEquals(List.of(ProcessTaskStatus.Executing), taskStatuses(id));
        }
        var other = instance(quickNodeId);
        deliver(other).get(10, TimeUnit.SECONDS);
        assertEquals(List.of(ProcessTaskStatus.Completed), taskStatuses(other));

        finishCalls();
        for (var id : waiting) {
            assertEquals(List.of(ProcessTaskStatus.Completed), taskStatuses(id));
            assertEquals(1, pendingTransitions(id));
        }
        assertEquals(4, slow.runs.get());
        assertFalse(slow.sawTransaction);
        assertTrue(quick.sawTransaction);
    }

    @Test
    void repeatedDeliveriesRunTheElementOnce() throws Exception {
        var id = startSlowCall();

        finishCalls();

        assertEquals(1, slow.runs.get());
        assertEquals(List.of(ProcessTaskStatus.Completed), taskStatuses(id));
    }

    @Test
    void resultContinuesFromProcessDataChangedDuringTheCall() throws Exception {
        var id = startSlowCall();
        sql.update("update process_instances set initial_payload = '{\"changed\": true}' where id = ?", id);

        finishCalls();

        assertEquals(List.of(ProcessTaskStatus.Completed), taskStatuses(id));
        assertEquals("{\"changed\": true}", processData(id));
    }

    @Test
    void rejectsACopyOfTheInputInsteadOfOverwritingNewerProcessData() throws Exception {
        slow.returnCopyOfInput = true;
        var id = startSlowCall();
        makeFollowUpTask(id);
        sql.update("update process_instances set initial_payload = '{\"changed\": true}' where id = ?", id);

        finishCalls();

        assertEquals(List.of(ProcessTaskStatus.Failed), taskStatuses(id));
        assertEquals(ProcessInstanceStatus.Failed, instanceStatus(id));
        assertEquals("{}", processData(id));
        assertEquals(0, pendingTransitions(id));
    }

    @Test
    void resultDuringALockIsKeptAndContinuesAfterUnlockingWithoutAnotherCall() throws Exception {
        var id = startSlowCall();
        intervene(id, ProcessInstanceIntervention.InstanceLocked, ProcessInstanceStatus.Running);

        finishCalls();
        assertEquals(ProcessInstanceStatus.Locked, instanceStatus(id));
        assertEquals(List.of(ProcessTaskStatus.Completed), taskStatuses(id));
        var transition = sql.queryForObject("select id from process_work_requests where process_instance_id = ?", Long.class, id);
        consumer.consume(transition);
        assertEquals(1, pendingTransitions(id));

        published.clear();
        intervene(id, ProcessInstanceIntervention.InstanceUnlocked, ProcessInstanceStatus.Locked);
        assertEquals(List.of(transition), published);
        consumer.consume(transition);
        assertEquals(List.of(ProcessTaskStatus.Completed, ProcessTaskStatus.Completed), taskStatuses(id));
        assertEquals(1, slow.runs.get());
    }

    /** Staff decide after unlocking whether to run the task again, so they need the advice of the element. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void failureDuringALockStaysVisibleAndFailsTheInstanceAfterUnlocking(boolean whileStoringTheResult) throws Exception {
        var message = "Der Dienst hat nicht geantwortet. Eine Wiederholung kann zusätzliche Kosten verursachen.";
        if (whileStoringTheResult) {
            message = "Für den Ausgangsport „Weiter“ des Prozesselements „Element“ fehlt eine Verbindung. Bitte prüfen Sie den Aufbau Ihrer Prozessdefinition. "
                    + CHECK_EXTERNAL_ACTION;
            when(edges.findByFromNodeIdAndViaPort(any(), any())).thenReturn(Optional.empty());
        } else {
            slow.failure = new ProcessNodeExecutionExceptionTimeout(message);
        }
        var id = startSlowCall();
        intervene(id, ProcessInstanceIntervention.InstanceLocked, ProcessInstanceStatus.Running);

        finishCalls();
        assertEquals(ProcessInstanceStatus.Locked, instanceStatus(id));
        assertEquals(List.of(ProcessTaskStatus.Failed), taskStatuses(id));
        // The history shows the latest error of a failed task and lists its history-relevant events below.
        assertEquals(message, sql.queryForObject("""
                select message from process_instance_events
                where process_instance_id = ? and process_instance_task_id is not null and level = ? order by timestamp desc, id desc limit 1
                """, String.class, id, ProcessNodeExecutionLogLevel.Error.ordinal()));
        assertEquals(List.of("Vorgang gesperrt", "Verarbeitungsschritt fehlgeschlagen"), historyTitles(id));

        intervene(id, ProcessInstanceIntervention.InstanceUnlocked, ProcessInstanceStatus.Locked);
        assertEquals(ProcessInstanceStatus.Failed, instanceStatus(id));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 3})
    void resultAfterTerminationIsDiscardedAndNotedOnce(int lostAcknowledgements) throws Exception {
        slow.beforeOutcome = () -> commits.loseAcknowledgements(Thread.currentThread(), lostAcknowledgements);
        var id = startSlowCall();
        intervene(id, ProcessInstanceIntervention.InstanceTerminated, ProcessInstanceStatus.Running);

        finishCalls();

        assertEquals(ProcessInstanceStatus.Aborted, instanceStatus(id));
        assertEquals(List.of(ProcessTaskStatus.Aborted), taskStatuses(id));
        assertEquals(0, pendingTransitions(id));
        assertEquals(0, commits.remaining.get());
        assertEquals(List.of("Vorgang manuell beendet", "Ergebnis nicht übernommen"), historyTitles(id));
        assertEquals("Das Ergebnis des Prozesselements „Element“ ist erst eingetroffen, nachdem die Aufgabe beendet war, und wurde nicht übernommen. "
                + "Eine externe Aktion, etwa ein Versand, kann trotzdem stattgefunden haben.", sql.queryForObject(
                "select message from process_instance_events where process_instance_id = ? and title = 'Ergebnis nicht übernommen'", String.class, id));
        assertEquals(0, sql.queryForObject("select count(*) from process_instance_events where process_instance_id = ? and title = 'Prozessausführungsfehler'", Integer.class, id));
    }

    @Test
    void requestIsStoredBeforeTheCallAndNoCallStartsAfterTermination() throws Exception {
        slow.failure = new ProcessNodeExecutionExceptionUnknown("Der Dienst ist nicht erreichbar.");
        var failed = startSlowCall();
        var stored = "select node_data::text from process_instance_tasks where process_instance_id = ?";
        assertEquals("{\"request\": \"Anfrage\"}", sql.queryForObject(stored, String.class, failed));
        finishCalls();
        assertEquals("{\"request\": \"Anfrage\"}", sql.queryForObject(stored, String.class, failed));

        slow.beforeRecording = () -> intervene(slow.lastInstanceId, ProcessInstanceIntervention.InstanceTerminated, ProcessInstanceStatus.Running);
        var terminated = instance(slowNodeId);
        consumer.consumeExecution(startRequest(terminated));
        assertFalse(slow.entered.tryAcquire());
        assertEquals(List.of(ProcessTaskStatus.Aborted), taskStatuses(terminated));
        assertFalse(historyTitles(terminated).contains("Ergebnis nicht übernommen"));
    }

    /** Case data must not leave Prosuna once staff have ended the instance, even right after the request was stored. */
    @ParameterizedTest
    @ValueSource(strings = {"terminated", "completed", "deleted"})
    void noCallStartsIfTheTaskEndsRightAfterItsRequestWasStored(String end) throws Exception {
        var id = instance(slowNodeId);
        var stored = new AtomicInteger();
        slow.beforeRecording = () -> commits.afterNextCommit(Thread.currentThread(), () -> {
            stored.addAndGet(sql.queryForObject("select count(*) from process_instance_tasks where process_instance_id = ? and node_data ->> 'request' = 'Anfrage'", Integer.class, id));
            switch (end) {
                case "terminated" -> intervene(id, ProcessInstanceIntervention.InstanceTerminated, ProcessInstanceStatus.Running);
                case "completed" -> sql.update("update process_instances set status = ? where id = ?", ProcessInstanceStatus.Completed.ordinal(), id);
                default -> sql.update("delete from process_instances where id = ?", id);
            }
        });

        slow.answer.countDown();
        consumer.consumeExecution(startRequest(id));

        assertEquals(1, stored.get());
        assertEquals(1, slow.runs.get());
        assertEquals(0, slow.calls.get());
        assertEquals(end.equals("deleted") ? List.of() : List.of(ProcessTaskStatus.Aborted), taskStatuses(id));
    }

    /** A script can send case data with every request, and it can hide that a request was refused. */
    @ParameterizedTest
    @ValueSource(strings = {
            "_http_v1.get(server + '/2', {}).body",
            "(() => { try { return _http_v1.get(server + '/2', {}).body } catch (error) { return '' } })()",
            "_xrp_codelists_v1.getValues('urn:de:musterstadt:2').length"
    })
    void noFurtherScriptRequestStartsAfterTermination(String secondRequest) throws Exception {
        var sent = new CopyOnWriteArrayList<String>();
        var id = instance(slowNodeId);
        var server = serve(exchange -> {
            sent.add(exchange.getRequestURI().toString());
            // Staff do not wait for the answer, so the request does not hold the lock.
            if (sent.size() == 1) intervene(id, ProcessInstanceIntervention.InstanceTerminated, ProcessInstanceStatus.Running);
            respond(exchange, 200, "{}");
        });
        var codeListHttp = new HttpService(httpProperties()) {
            @Nonnull
            @Override
            public HttpResponse<String> get(@Nonnull URI uri) throws HttpConnectionException {
                return super.get(URI.create(server + "/2"));
            }
        };
        when(nodeService.deriveRuntimeConfiguration(any(), any(), any(), any(), any(), any())).thenAnswer(call -> {
            var derived = DerivedRuntimeElementData.empty();
            try (var engine = new JavascriptEngine(new HttpJavascriptV1(new AuthoredTargetHttpService(httpProperties())),
                    new XRepositoryCodelistJavascriptV1(new XRepositoryCodeListService(codeListHttp)))) {
                engine.evaluateCode(new JavascriptCode().setCode("const server = '%s'; _http_v1.get(server + '/1', {accept: 'application/json'}).body + %s"
                        .formatted(server, secondRequest)));
            } catch (JavascriptException exception) {
                derived.getElementStates().put("prompt", new ComputedElementState().setError(exception.getMessage()));
            }
            return new ProcessNodeService.ProcessConfigurationDetails<>(new Object(), derived);
        });

        consumer.consumeExecution(startRequest(id));

        assertEquals(List.of("/1"), sent);
        assertEquals(0, slow.runs.get());
        assertEndedBeforeTheNextRequest(id);
    }

    /** A virtual thread takes the lock. It waits for a free carrier thread, and the task can still end until then. */
    @Test
    void noScriptRequestStartsIfTheTaskEndsWhileAllCarrierThreadsAreBusy() throws Exception {
        var id = instance(slowNodeId);
        var sent = new CopyOnWriteArrayList<String>();
        var secondStarts = new CountDownLatch(1);
        var busy = new AtomicBoolean(true);
        var carriers = Runtime.getRuntime().availableProcessors();
        var occupied = new CountDownLatch(carriers);
        var terminated = new AtomicReference<Future<?>>();
        var worker = Thread.currentThread();
        var server = serve(exchange -> {
            sent.add(instanceStatus(id) + " " + exchange.getRequestURI());
            if (sent.size() == 1) {
                for (int i = 0; i < 2 * carriers; i++) {
                    Thread.ofVirtual().start(() -> {
                        occupied.countDown();
                        while (busy.get()) Thread.onSpinWait();
                    });
                }
                terminated.set(staff.submit(() -> {
                    try {
                        secondStarts.await();
                        await().until(() -> worker.getState() == Thread.State.WAITING);
                        intervene(id, ProcessInstanceIntervention.InstanceTerminated, ProcessInstanceStatus.Running);
                    } finally {
                        busy.set(false);
                    }
                    return null;
                }));
            }
            respond(exchange, 200, "{}");
        });
        when(nodeService.deriveRuntimeConfiguration(any(), any(), any(), any(), any(), any())).thenAnswer(call -> {
            var derived = DerivedRuntimeElementData.empty();
            try (var engine = new JavascriptEngine(new HttpJavascriptV1(new AuthoredTargetHttpService(httpProperties())))) {
                engine.evaluateCode(new JavascriptCode().setCode("_http_v1.get('%s/1', {}).body".formatted(server)));
                // The thread that takes the lock must not find a carrier anymore, or it would keep the lock without one.
                occupied.await();
                secondStarts.countDown();
                engine.evaluateCode(new JavascriptCode().setCode("_http_v1.get('%s/2', {}).body".formatted(server)));
            } catch (JavascriptException exception) {
                derived.getElementStates().put("prompt", new ComputedElementState().setError(exception.getMessage()));
            }
            return new ProcessNodeService.ProcessConfigurationDetails<>(new Object(), derived);
        });

        consumer.consumeExecution(startRequest(id));

        terminated.get().get(10, TimeUnit.SECONDS);
        assertEquals(List.of("Running /1"), sent);
        assertEquals(0, slow.runs.get());
        assertEndedBeforeTheNextRequest(id);
    }

    /** The storage provider loads its password before it can send a request, which takes a while. */
    @Test
    void noAttachmentIsReadIfTheTaskEndsWhileTheStorageProviderPreparesItsRequest() throws Exception {
        var id = instance(slowNodeId);
        var sent = new CopyOnWriteArrayList<String>();
        var server = serve(exchange -> {
            sent.add(instanceStatus(id) + " " + exchange.getRequestURI());
            respond(exchange, 200, "");
        });
        var end = new AtomicBoolean();
        var secret = new SecretEntity();
        var secrets = mock(SecretService.class);
        when(secrets.retrieve(any(UUID.class))).thenAnswer(call -> {
            if (end.get()) intervene(id, ProcessInstanceIntervention.InstanceTerminated, ProcessInstanceStatus.Running);
            return Optional.of(secret);
        });
        when(secrets.decrypt(secret)).thenReturn("password");
        var providers = mock(StorageProviderRepository.class);
        var provider = new StorageProviderEntity().setStorageProviderDefinitionKey("webdav").setStorageProviderDefinitionVersion(1);
        when(providers.findById(1)).thenReturn(Optional.of(provider));
        var webDav = new WebDavStorageProviderDefinitionV1(secrets, null, providers, httpProperties());
        var definitions = mock(StorageProviderDefinitionService.class);
        when(definitions.retrieveProviderDefinition("webdav", 1)).thenReturn(Optional.of(webDav));
        var config = new WebDavStorageProviderDefinitionV1.Config();
        config.baseUrl = server;
        config.basePath = "/";
        config.username = "user";
        config.passwordSecret = UUID.randomUUID().toString();
        var configurations = mock(StorageProviderConfigurationService.class);
        when(configurations.mapToConfig(provider, webDav)).thenReturn(config);
        var storage = new StorageService(providers, definitions, configurations, null, null, null, null, transactions, DataSize.ofMegabytes(1));
        slow.beforeRecording = () -> {
            try {
                storage.getDocumentContent(1, "/erste.txt").close();
                end.set(true);
                storage.getDocumentContent(1, "/zweite.txt").close();
            } catch (IOException | ResponseException exception) {
                throw new AssertionError(exception);
            }
        };

        consumer.consumeExecution(startRequest(id));

        assertEquals(List.of("Running /erste.txt"), sent);
        assertEquals(0, slow.calls.get());
        assertEndedBeforeTheNextRequest(id);
    }

    /** Every request to the PDF service sends the whole file again. */
    @Test
    void noFurtherPageIsRenderedAfterTermination() throws Exception {
        var id = instance(slowNodeId);
        var set = attachmentSets.save(new ProcessInstanceAttachmentSetEntity().setDataKey("belege").setName("Belege").setProcessInstanceId(id));
        when(attachments.findAllByAttachmentSetId(set.getId())).thenReturn(List.of(new ProcessInstanceAttachmentEntity()
                .setProcessInstanceId(id).setKey(UUID.randomUUID()).setFileName("beleg.pdf").setStorageProviderId(1).setStoragePathFromRoot("beleg.pdf")));
        var storage = mock(StorageService.class);
        when(storage.readDocument(eq(1), eq("beleg.pdf"), anyInt())).thenReturn("%PDF-".getBytes(StandardCharsets.UTF_8));
        var sent = new CopyOnWriteArrayList<String>();
        var server = URI.create(serve(exchange -> {
            var path = exchange.getRequestURI().getPath();
            sent.add(path);
            if (sent.size() == 2) intervene(id, ProcessInstanceIntervention.InstanceTerminated, ProcessInstanceStatus.Running);
            respond(exchange, 200, path.endsWith("info") ? "{\"document.pdf\": {\"pages\": 2}}" : "\u00ff\u00d8\0\0");
        }));
        var secret = new SecretEntity();
        var secrets = mock(SecretService.class);
        when(secrets.retrieve(any(UUID.class))).thenReturn(Optional.of(secret));
        when(secrets.decrypt(secret)).thenReturn("token");
        var properties = new AiPluginProperties();
        var gotenberg = new GotenbergConfig();
        gotenberg.setHost(server.getHost());
        gotenberg.setPort(String.valueOf(server.getPort()));
        var connection = httpProperties();
        slow.delegate = new AiCompletionActionNodeV1(new AiChatService(connection, secrets, properties,
                new AiAttachmentService(new ProcessInstanceAttachmentSetService(attachmentSets), attachments, storage, new HttpService(connection), gotenberg, properties),
                mock(AiModelCatalog.class)));
        var config = new AiCompletionActionNodeV1Config();
        config.request.endpointUrl = "https://ki.example/v1";
        config.request.apiKeySecret = UUID.randomUUID().toString();
        config.request.model = "model";
        config.request.prompt = "Anfrage";
        config.request.attachmentSetDataKeys = List.of("belege");
        config.request.attachmentMode = "images";
        when(nodeService.deriveRuntimeConfiguration(any(), any(), any(), any(), any(), any())).thenReturn(
                new ProcessNodeService.ProcessConfigurationDetails<>(config, DerivedRuntimeElementData.empty()));

        consumer.consumeExecution(startRequest(id));

        assertEquals(List.of("/forms/pdf/info", "/forms/pdf/render"), sent);
        assertEndedBeforeTheNextRequest(id);
    }

    /**
     * Staff end the task in a transaction of their own, which waits for the same row as the check of the request. The
     * transport must either have accepted the request before this transaction commits or never see it. The transport takes
     * its time here, because a gap between the check and the handoff would only be open for a moment otherwise.
     */
    @Test
    @Timeout(120)
    void noRequestIsHandedOverAfterACompetingTerminationHasCommitted() throws Exception {
        var ended = new AtomicBoolean();
        var inTime = new AtomicInteger();
        var tooLate = new AtomicInteger();
        var transport = mock(HttpClient.class, withSettings().stubOnly());
        when(transport.version()).thenReturn(HttpClient.Version.HTTP_1_1);
        when(transport.followRedirects()).thenReturn(HttpClient.Redirect.NEVER);
        when(transport.authenticator()).thenReturn(Optional.empty());
        when(transport.proxy()).thenReturn(Optional.empty());
        when(transport.sendAsync(any(), any())).thenAnswer(call -> {
            Thread.sleep(2);
            (ended.get() ? tooLate : inTime).incrementAndGet();
            return CompletableFuture.completedFuture(null);
        });
        var client = new GuardedHttpClient(() -> transport, false);
        var request = HttpRequest.newBuilder(URI.create("http://musterstadt.example/")).build();
        var attempts = 300;
        slow.answer.countDown();
        try (var connection = database.connect(); var end = connection.prepareStatement("update process_instances set status = ? where id = ?")) {
            end.setInt(1, ProcessInstanceStatus.Aborted.ordinal());
            for (int attempt = 0; attempt < attempts; attempt++) {
                var id = instance(slowNodeId);
                end.setLong(2, id);
                ended.set(false);
                var termination = new AtomicReference<Future<?>>();
                // Spreads the end over the time which the check and the handoff take.
                var delay = ThreadLocalRandom.current().nextLong(3_000_000);
                slow.beforeRecording = () -> {
                    termination.set(staff.submit(() -> {
                        for (var start = System.nanoTime(); System.nanoTime() - start < delay; ) Thread.onSpinWait();
                        end.executeUpdate();
                        ended.set(true);
                        return null;
                    }));
                    client.sendAsync(request, HttpResponse.BodyHandlers.discarding());
                };

                consumer.consumeExecution(startRequest(id));

                termination.get().get(10, TimeUnit.SECONDS);
            }
        }
        assertEquals(0, tooLate.get(), "of " + attempts + " requests were handed over although the task had ended");
        // Both orders must have occurred, otherwise the transactions did not compete.
        assertTrue(inTime.get() > attempts / 20 && inTime.get() < attempts - attempts / 20, inTime + " requests were sent");
    }

    private void assertEndedBeforeTheNextRequest(long id) {
        assertEndedWithoutAResult(id, "Die Aufgabe wurde beendet, bevor die externe Anfrage gesendet wurde.");
    }

    private void assertEndedWithoutAResult(long id, String reason) {
        assertEquals(List.of(ProcessTaskStatus.Aborted), taskStatuses(id));
        assertEquals(List.of("Vorgang manuell beendet", "Ausführung ohne Ergebnis beendet"), historyTitles(id));
        assertEquals("Die Ausführung des Prozesselements „Element“ endete nach dem Ende der Aufgabe ohne Ergebnis. Grund: " + reason,
                sql.queryForObject("select message from process_instance_events where process_instance_id = ? and title = 'Ausführung ohne Ergebnis beendet'", String.class, id));
        assertEquals(0, sql.queryForObject("select count(*) from process_instance_events where process_instance_id = ? and title = 'Prozessausführungsfehler'", Integer.class, id));
    }

    /** The client of this element blocks until the answer arrives. */
    @Test
    void slowHttpElementsHoldNeitherConnectionsNorLocksNorOtherWork() throws Exception {
        var requested = new Semaphore(0);
        var answer = new CountDownLatch(1);
        var server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setExecutor(staff);
        server.createContext("/", exchange -> {
            requested.release();
            try {
                answer.await();
            } catch (InterruptedException exception) {
                return;
            }
            exchange.sendResponseHeaders(200, 2);
            exchange.getResponseBody().write("ok".getBytes(StandardCharsets.UTF_8));
            exchange.close();
        });
        server.start();
        try {
            var properties = new HttpServiceProperties();
            properties.setAllowedAddresses(List.of("127.0.0.0/8"));
            properties.setConnectionTimeoutSeconds(5);
            properties.setReadTimeoutSeconds(20);
            var config = runHttpElement(properties, new AuthoredTargetHttpService(properties));
            config.url = "http://127.0.0.1:%d/".formatted(server.getAddress().getPort());

            var waiting = List.of(instance(slowNodeId), instance(slowNodeId), instance(slowNodeId), instance(slowNodeId));
            waiting.forEach(this::deliver);
            assertTrue(requested.tryAcquire(4, 10, TimeUnit.SECONDS));
            for (var id : waiting) {
                await().until(() -> runtimeData(id).getFirst().contains("WaitingForResponse"));
                assertEquals("GET", sql.queryForObject("select node_data -> 'request' ->> 'method' from process_instance_tasks where process_instance_id = ?", String.class, id));
            }
            await().until(() -> pool.getHikariPoolMXBean().getActiveConnections() == 0);
            waiting.forEach(id -> assertTrue(canLock(id)));
            var other = instance(quickNodeId);
            deliver(other).get(10, TimeUnit.SECONDS);
            assertEquals(List.of(ProcessTaskStatus.Completed), taskStatuses(other));
            var terminated = waiting.getFirst();
            intervene(terminated, ProcessInstanceIntervention.InstanceTerminated, ProcessInstanceStatus.Running);
            assertEquals(List.of(ProcessTaskStatus.Aborted), taskStatuses(terminated));

            answer.countDown();
            finishCalls();
            assertEquals(List.of("Vorgang manuell beendet", "Ergebnis nicht übernommen"), historyTitles(terminated));
            for (var id : waiting.subList(1, 4)) {
                assertEquals(List.of(ProcessTaskStatus.Completed), taskStatuses(id));
                assertEquals("ok", sql.queryForObject("select node_data ->> 'processedResponse' from process_instance_tasks where process_instance_id = ?", String.class, id));
            }
        } finally {
            answer.countDown();
            server.stop(0);
        }
    }

    /** The element runs these scripts itself and reports their exceptions as another error. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void historyNamesWhyAScriptOfTheElementItselfWasStopped(boolean terminated) throws Exception {
        var id = instance(slowNodeId);
        var sent = new CopyOnWriteArrayList<String>();
        var server = serve(exchange -> {
            sent.add(exchange.getRequestURI().getPath());
            if (terminated) intervene(id, ProcessInstanceIntervention.InstanceTerminated, ProcessInstanceStatus.Running);
            respond(exchange, 200, "{}");
        });
        var config = runHttpElement(httpProperties(), new AuthoredTargetHttpService(httpProperties()));
        config.httpMethod = "POST";
        config.url = server;
        config.requestData = new HttpActionNodeV1Config.RequestData();
        config.requestData.requestContentType = HttpActionNodeV1Config.RequestData.REQUEST_CONTENT_TYPE_OPT_FREIER_INHALT;
        config.requestData.requestBodyLowCode = ("_http_v1.get('%1$s/1', {}).body + "
                + (terminated ? "_http_v1.get('%1$s/2', {}).body" : "_http_v1.post('%1$s/2', '', {}).body")).formatted(server);

        consumer.consumeExecution(startRequest(id));

        assertEquals(List.of("/1"), sent);
        if (terminated) {
            assertEndedBeforeTheNextRequest(id);
        } else {
            assertEquals(List.of(ProcessTaskStatus.Failed), taskStatuses(id));
            assertEquals(ScriptChangeRejectedException.MESSAGE, sql.queryForObject(
                    "select message from process_instance_events where process_instance_id = ? and title = 'Prozessausführungsfehler'", String.class, id));
        }
    }

    /** The client can take a while before it hands the request over, e.g. to wait for a processor. */
    @ParameterizedTest
    @ValueSource(strings = {"POST", "PUT", "PATCH", "DELETE"})
    void httpElementSendsNothingIfTheTaskEndsWhileItsClientPreparesTheRequest(String method) throws Exception {
        var received = new CopyOnWriteArrayList<String>();
        var id = instance(slowNodeId);
        withHttpServer(received, exchange -> exchange.sendResponseHeaders(200, -1), (config, http) -> {
            config.httpMethod = method;
            http.beforeRequest = () -> intervene(id, ProcessInstanceIntervention.InstanceTerminated, ProcessInstanceStatus.Running);

            consumer.consumeExecution(startRequest(id));
        });

        assertEquals(List.of(), received);
        assertEndedBeforeTheNextRequest(id);
    }

    /** The first server has received the request, so the task must not be reported as ended before it was sent. */
    @Test
    void httpElementDoesNotFollowARedirectAfterTheTaskHasEnded() throws Exception {
        var received = new CopyOnWriteArrayList<String>();
        var id = instance(slowNodeId);
        withHttpServer(received, exchange -> {
            intervene(id, ProcessInstanceIntervention.InstanceTerminated, ProcessInstanceStatus.Running);
            exchange.getResponseHeaders().add("Location", "/next");
            exchange.sendResponseHeaders(307, -1);
        }, (config, http) -> {
            config.httpMethod = "POST";
            consumer.consumeExecution(startRequest(id));
        });

        assertEquals(List.of("POST /"), received);
        assertEquals(List.of(ProcessTaskStatus.Aborted), taskStatuses(id));
        assertEquals(List.of("Die Ausführung des Prozesselements „Element“ endete nach dem Ende der Aufgabe ohne Ergebnis. Grund: "
                        + "Die HTTP-Anfrage konnte nicht vorbereitet oder ausgeführt werden. "
                        + "Das Zielsystem kann die Anfrage bereits verarbeitet haben. Prüfen Sie dies, bevor Sie die Aufgabe erneut ausführen."),
                sql.queryForList("select message from process_instance_events where process_instance_id = ? and title = 'Ausführung ohne Ergebnis beendet'", String.class, id));
    }

    private void withHttpServer(List<String> received, HttpHandler handler, HttpCheck check) throws Exception {
        var server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            received.add(exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath());
            handler.handle(exchange);
            exchange.close();
        });
        server.start();
        try {
            var properties = new HttpServiceProperties();
            properties.setAllowedAddresses(List.of("127.0.0.1"));
            properties.setConnectionTimeoutSeconds(5);
            properties.setReadTimeoutSeconds(5);
            var http = new PausingHttpService(properties);
            var config = runHttpElement(properties, http);
            config.url = "http://127.0.0.1:" + server.getAddress().getPort() + "/";
            check.run(config, http);
        } finally {
            server.stop(0);
        }
    }

    private interface HttpCheck {
        void run(HttpActionNodeV1Config config, PausingHttpService http) throws Exception;
    }

    private static final class PausingHttpService extends AuthoredTargetHttpService {
        private volatile Runnable beforeRequest = () -> {};

        private PausingHttpService(HttpServiceProperties properties) {
            super(properties);
        }

        @Nonnull
        @Override
        public ResponseEntity<byte[]> request(@Nonnull HttpMethod method, @Nonnull URI uri, Object body, HttpServiceHeaders headers,
                                              long maxResponseBytes, SslBundle clientCertificate, Runnable onRedirect) throws HttpConnectionException {
            beforeRequest.run();
            return super.request(method, uri, body, headers, maxResponseBytes, clientCertificate, onRedirect);
        }
    }

    /** Staff must still see that they have to check the target system when the next attempt has succeeded. */
    @Test
    void messageOfAnUnknownOutcomeStaysInTheHistoryAfterARestart() throws Exception {
        var id = instance(slowNodeId);
        var caller = Thread.currentThread();
        var requested = new AtomicInteger();
        var config = runHttpElement(new HttpServiceProperties(), mock(AuthoredTargetHttpService.class, call -> {
            if (requested.incrementAndGet() == 1) {
                // At shutdown, the listener interrupts elements that take too long.
                await().until(() -> runtimeData(id).getFirst().contains("WaitingForResponse"));
                caller.interrupt();
                new CountDownLatch(1).await();
            }
            return ResponseEntity.ok("ok".getBytes(StandardCharsets.UTF_8));
        }));
        config.url = "https://example.org/";
        consumer.consumeExecution(startRequest(id));
        assertEquals(List.of(ProcessTaskStatus.Failed), taskStatuses(id));

        assertNoticeStaysAfterARestart(id, "Die HTTP-Anfrage wurde unterbrochen. Das Zielsystem kann sie bereits verarbeitet haben. Prüfen Sie dies, bevor Sie die Aufgabe erneut ausführen.");
    }

    /** The history shows such a message for the next attempt, too. The marker also keeps its text in the export. */
    private void assertNoticeStaysAfterARestart(long id, String message) throws Exception {
        assertEquals(List.of(message), sql.queryForList("select message from process_instance_events where process_instance_id = ? "
                + "and title = 'Prozessausführungsfehler' and details ->> 'executionNotice' = 'true'", String.class, id));

        restarts.restartFailedInstance(id, userId, () -> {});
        consumer.consume(sql.queryForObject("select id from process_work_requests where process_instance_id = ? and kind = 2", Long.class, id));
        finishCalls();

        assertEquals(List.of(ProcessTaskStatus.Restarted, ProcessTaskStatus.Completed), taskStatuses(id));
        var completed = sql.queryForObject("select max(id) from process_instance_tasks where process_instance_id = ?", Long.class, id);
        var messages = eventLog.getHistoryEvents(id, ProcessHistoryEventScope.Task, completed, PageRequest.of(0, 20))
                .map(ProcessInstanceEventLogDTO.Entry::message).getContent();
        assertTrue(messages.contains(message), messages.toString());
    }

    /** The target system has processed the request, although its answer is lost. */
    @Test
    void fileResponseThatCannotBeStoredKeepsTheAdviceAfterARestart() throws Exception {
        var config = runHttpElement(new HttpServiceProperties(), mock(AuthoredTargetHttpService.class,
                call -> ResponseEntity.ok("Antwort".getBytes(StandardCharsets.UTF_8))));
        config.httpMethod = "POST";
        config.url = "https://example.org/";
        config.responseConfig.responseBodyType = "file";
        onUpload = () -> { throw new IllegalStateException("unexpected"); };
        var id = instance(slowNodeId);

        consumer.consumeExecution(startRequest(id));

        assertEquals(List.of(ProcessTaskStatus.Failed), taskStatuses(id));
        assertEquals(Set.of(), storedFiles);
        onUpload = () -> {};
        assertNoticeStaysAfterARestart(id, "Die als Datei empfangene HTTP-Antwort konnte nicht als Anlage zum Vorgang gespeichert werden. "
                + "Das Zielsystem kann die Anfrage bereits verarbeitet haben. Prüfen Sie dies, bevor Sie die Aufgabe erneut ausführen.");
        assertEquals(1, storedFiles.size());
    }

    private HttpActionNodeV1Config runHttpElement(HttpServiceProperties properties, AuthoredTargetHttpService http) throws Exception {
        var templates = mock(TemplateRenderService.class);
        when(templates.interpolate(any(), anyString(), any(TemplateOutputFormat.class))).thenAnswer(call -> call.getArgument(1));
        slow.delegate = new HttpActionNodeV1(http, properties, templates,
                new JavascriptEngineFactoryService(List.of(new HttpJavascriptV1(http))), storedAttachments,
                new ProcessInstanceAttachmentSetService(attachmentSets), mock(StorageService.class), mock(SecretService.class),
                mock(AssetContentResolverService.class));
        var config = new HttpActionNodeV1Config();
        config.httpMethod = "GET";
        config.responseConfig = new HttpActionNodeV1Config.ResponseConfig();
        config.responseConfig.responseBodyType = "text";
        config.responseConfig.responseStatusCode = List.of("200");
        when(nodeService.deriveRuntimeConfiguration(any(), any(), any(), any(), any(), any())).thenReturn(
                new ProcessNodeService.ProcessConfigurationDetails<>(config, DerivedRuntimeElementData.empty()));
        when(nodeService.resolvePorts(any(), any(), any())).thenReturn(new ProcessNodePortResolution(
                List.of(new ProcessNodePort("default", "Weiter", ""), new ProcessNodePort("success", "Weiter", "")), List.of(), List.of()));
        return config;
    }

    /** Only the clients of the PDF service, the mail server and the storage provider stand in for the external service. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '`', value = {
            "pdf | CreatingDocument | {\"fileName\": \"Bescheid.pdf\", \"mimeType\": \"application/pdf\"} | {\"sizeBytes\": 3}",
            "mail | SendingEmail | {\"to\": [\"erika@example.org\"], \"cc\": null, \"bcc\": null, \"replyTo\": null, \"subject\": \"Bescheid\", \"attachmentSetDataKeys\": []} | {\"content\": \"Guten Tag\"}",
            "storage | StoringAttachments | {\"results\": [{\"storageProviderId\": 2, \"attachmentSetDataKey\": \"belege\", \"targetFolderPath\": \"/ablage/\", \"storagePathsFromRoot\": [\"/ablage/1.pdf\", \"/ablage/2.pdf\"], \"fileNames\": [\"1.pdf\", \"2.pdf\"], \"count\": 2}]} | {\"count\": 2}"
    })
    void slowDocumentMailAndStorageElementsHoldNeitherConnectionsNorLocks(String element, String step, String recorded, String completed) throws Exception {
        var waiting = new Semaphore(0);
        var answer = new CountDownLatch(1);
        runElement(element, () -> {
            waiting.release();
            try {
                answer.await();
            } catch (InterruptedException exception) {
                throw new IllegalStateException(exception);
            }
        });
        var interrupted = instance(slowNodeId);
        var finished = instance(slowNodeId);
        for (var id : List.of(interrupted, finished)) {
            storeReceipts(id);
            deliver(id);
        }
        try {
            assertTrue(waiting.tryAcquire(2, 10, TimeUnit.SECONDS));
            for (var id : List.of(interrupted, finished)) {
                await().until(() -> runtimeData(id).getFirst().contains(step));
                assertTrue(nodeDataMatches(id, "=", recorded));
                assertTrue(canLock(id));
            }
            await().until(() -> pool.getHikariPoolMXBean().getActiveConnections() == 0);
            var other = instance(quickNodeId);
            deliver(other).get(10, TimeUnit.SECONDS);
            assertEquals(List.of(ProcessTaskStatus.Completed), taskStatuses(other));
            interrupt(interrupted);
        } finally {
            answer.countDown();
        }
        finishCalls();

        assertEquals(List.of(ProcessTaskStatus.Failed), taskStatuses(interrupted));
        assertTrue(historyTitles(interrupted).contains("Ergebnis unbekannt"));
        assertTrue(nodeDataMatches(interrupted, "=", recorded));
        assertEquals(List.of(ProcessTaskStatus.Completed), taskStatuses(finished));
        assertTrue(nodeDataMatches(finished, "@>", completed));
        // Both attempts have created the document, but only one of them is used.
        assertEquals(element.equals("pdf") ? List.of(finished) : List.of(),
                attachmentRows.findAll().stream().map(ProcessInstanceAttachmentEntity::getProcessInstanceId).toList());
        assertEquals(element.equals("pdf") ? 1 : 0, sql.queryForObject(
                "select count(*) from process_instance_attachment_sets where process_instance_task_id is not null", Integer.class));
    }

    @Test
    void endingTheInstanceLetsTheCurrentFileFinishButStoresNoOther() throws Exception {
        var waiting = new CountDownLatch(1);
        var answer = new CountDownLatch(1);
        awaitedFile = "1.pdf";
        runElement("storage", () -> {
            waiting.countDown();
            try {
                answer.await();
            } catch (InterruptedException exception) {
                throw new IllegalStateException(exception);
            }
        });
        var id = instance(slowNodeId);
        storeReceipts(id);
        deliver(id);
        try {
            assertTrue(waiting.await(10, TimeUnit.SECONDS));
            intervene(id, ProcessInstanceIntervention.InstanceTerminated, ProcessInstanceStatus.Running);
            assertEquals(List.of(), targetFiles);
        } finally {
            answer.countDown();
        }
        finishCalls();

        assertEquals(List.of("/ablage/1.pdf"), targetFiles);
        assertEndedWithoutAResult(id, "Die Aufgabe wurde beendet, bevor alle Anlagen gespeichert waren. "
                + "Bereits angelegte Ordner und gespeicherte Dateien bleiben am Ziel.");
        assertTrue(nodeDataMatches(id, "=", """
                {"results": [{"storageProviderId": 2, "attachmentSetDataKey": "belege", "targetFolderPath": "/ablage/",
                "storagePathsFromRoot": ["/ablage/1.pdf"], "fileNames": ["1.pdf"], "count": 1}]}
                """));
    }

    /** Staff must know that the target can already hold folders and files, although a request was refused. */
    @ParameterizedTest
    @ValueSource(ints = {1, 2})
    void historyNamesWhatRemainsAtTheTargetIfTheTaskEndsBeforeAnUpload(int uploadedFile) throws Exception {
        runElement("storage", () -> {});
        var id = instance(slowNodeId);
        storeReceipts(id);
        var read = new AtomicInteger();
        when(definition.retrieveDocumentContent(any(), anyString())).thenAnswer(call -> {
            if (read.incrementAndGet() == uploadedFile) intervene(id, ProcessInstanceIntervention.InstanceTerminated, ProcessInstanceStatus.Running);
            return new ByteArrayInputStream(new byte[1]);
        });
        deliver(id);
        finishCalls();

        verify(definition).createFolder(any(), eq("/ablage/"));
        assertEquals(uploadedFile == 1 ? List.of() : List.of("/ablage/1.pdf"), targetFiles);
        assertEndedWithoutAResult(id, "Die Aufgabe wurde beendet, bevor alle Anlagen gespeichert waren. "
                + "Bereits angelegte Ordner und gespeicherte Dateien bleiben am Ziel.");
    }

    /** The assignment of the manual mode is stored like before, and staff see the same data. */
    @Test
    void mailElementAssignsItsReviewWithoutSending() throws Exception {
        var sent = new AtomicInteger();
        runManualMailElement(sent::incrementAndGet);
        var id = instance(slowNodeId);

        deliver(id);
        finishCalls();

        assertEquals(List.of(ProcessTaskStatus.AwaitingStaff), taskStatuses(id));
        assertEquals(userId, sql.queryForObject("select assigned_user_id::text from process_instance_tasks where process_instance_id = ?", String.class, id));
        assertEquals("{\"stored\": true}", processData(id));
        assertEquals(List.of("{}"), runtimeData(id));
        assertEquals(List.of("Aufgabe zugewiesen"), historyTitles(id));
        assertEquals(0, sent.get());
        assertEquals(0, pendingTransitions(id));
    }

    /** The mail is prepared within the call, and the element data has already been stored for it. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void mailIsNotHandedToTheMailServerIfTheTaskEndsWhileItsLogoIsLoaded(boolean terminated) throws Exception {
        var sent = new AtomicInteger();
        runElement("mail", sent::incrementAndGet);
        theme.setLogoKey(UUID.randomUUID());
        when(logoAssets.findByAssetKey(theme.getLogoKey())).thenReturn(Optional.of(new VStorageIndexItemWithAssetEntity()
                .setAssetKey(theme.getLogoKey()).setDirectory(false).setMissing(false).setMimeType("image/png").setStorageProviderId(2).setPathFromRoot("/logo.png")));
        var logo = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(10, 10, BufferedImage.TYPE_INT_RGB), "png", logo);
        var loading = new CountDownLatch(1);
        var resume = new CountDownLatch(1);
        when(definition.retrieveDocumentContent(any(), anyString())).thenAnswer(call -> {
            loading.countDown();
            awaitLatch(resume);
            return new ByteArrayInputStream(logo.toByteArray());
        });
        var id = instance(slowNodeId);
        deliver(id);
        assertTrue(loading.await(10, TimeUnit.SECONDS));
        if (terminated) intervene(id, ProcessInstanceIntervention.InstanceTerminated, ProcessInstanceStatus.Running);
        resume.countDown();

        finishCalls();

        assertEquals(terminated ? 0 : 1, sent.get());
        assertTrue(nodeDataMatches(id, "@>", "{\"subject\": \"Bescheid\"}"));
        if (terminated) {
            assertEndedBeforeTheNextRequest(id);
        } else {
            assertEquals(List.of(ProcessTaskStatus.Completed), taskStatuses(id));
        }
    }

    /** The limit of the storage client ends with the first byte of a file. */
    @ParameterizedTest
    @CsvSource({"mail, Die Anlage „1.pdf“ konnte für den E-Mail-Versand nicht geladen werden.",
            "pdf, Der Inhalt der HTML-Dokumentvorlage „3891538b-9058-4c3f-bb5b-0e318c77c70f“ konnte nicht geladen werden."})
    void elementGivesUpAStalledFileAndSendsNothing(String element, String message) throws Exception {
        readLimit = Duration.ofMillis(300);
        var sent = new AtomicInteger();
        var config = runElement(element, sent::incrementAndGet);
        var id = instance(slowNodeId);
        storeReceipts(id);
        if (config instanceof EMailActionNodeV1.EMailActionNodeConfig mail) {
            mail.attachmentSetDataKeys = List.of("belege");
        } else if (config instanceof PdfActionNodeV1Config pdf) {
            var key = UUID.fromString("3891538b-9058-4c3f-bb5b-0e318c77c70f");
            when(assets.retrieve(key)).thenReturn(Optional.of(new AssetEntity().setKey(key).setStorageProviderId(2).setStoragePathFromRoot("/vorlage.html")));
            pdf.contentHtmlSource = PdfActionNodeV1Config.CONTENT_HTML_SOURCE_FIELD_OPTION_ASSET_KEY;
            pdf.contentHtmlTemplate = new HtmlTemplateInputElementValue().setAssetKey(key.toString());
        }
        var closed = new CountDownLatch(1);
        when(definition.retrieveDocumentContent(any(), anyString())).thenReturn(new InputStream() {
            private boolean started;

            @Override
            public int read() throws IOException {
                if (!started) {
                    started = true;
                    return '<';
                }
                // As the HTTP client, this ignores the interruption and only ends once it is closed.
                while (true) {
                    try {
                        closed.await();
                        throw new IOException("closed");
                    } catch (InterruptedException ignored) {
                    }
                }
            }

            @Override
            public void close() {
                closed.countDown();
            }
        });

        assertTimeoutPreemptively(Duration.ofSeconds(20), () -> consumer.consumeExecution(startRequest(id)));

        assertEquals(0, closed.getCount());
        assertEquals(0, sent.get());
        assertEquals(List.of(ProcessTaskStatus.Failed), taskStatuses(id));
        assertEquals(message, sql.queryForObject(
                "select message from process_instance_events where process_instance_id = ? and title = 'Prozessausführungsfehler'", String.class, id));
        assertEquals("Das Lesen der Datei wurde nach 0 Minuten abgebrochen.", sql.queryForObject(
                "select details ->> 'causeMessage' from process_instance_events where process_instance_id = ? and title = 'Prozessausführungsfehler'", String.class, id));
    }

    /** Every element stores its attachments the same way, so a storage that hangs must not keep the execution slot. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void elementGivesUpAnAttachmentThatTheStorageDoesNotAccept(boolean alreadyUploaded) throws Exception {
        storeLimit = Duration.ofMillis(300);
        storedAs = "together";
        storedAttachments = new ProcessInstanceAttachmentService(attachmentRows, files(), storageConfiguration("2"), instances,
                null, attachmentSets, commits, DataSize.ofMegabytes(1));
        when(definition.resolveDocumentPath(anyString())).thenCallRealMethod();
        when(definition.createFolder(any(), anyString())).thenReturn(new StorageFolder("/", "", List.of(), List.of(), false));
        var interrupted = new CountDownLatch(1);
        Answer<?> hang = call -> {
            try {
                return new CompletableFuture<>().get();
            } catch (InterruptedException exception) {
                interrupted.countDown();
                throw new StorageException(exception, "interrupted");
            }
        };
        if (alreadyUploaded) {
            // Its index entry needs another read, because the file has another path than expected.
            when(definition.storeDocument(any(), anyString(), any(), any())).thenReturn(new StorageDocument("/renamed.pdf", "renamed.pdf", 1L, StorageItemMetadata.empty()));
            when(definition.retrieveDocument(any(), anyString())).thenAnswer(hang);
        } else {
            when(definition.storeDocument(any(), anyString(), any(), any())).thenAnswer(hang);
        }
        slow.storing = this::storeAttachment;
        slow.answer.countDown();
        var id = instance(slowNodeId);

        assertTimeoutPreemptively(Duration.ofSeconds(20), () -> consumer.consumeExecution(startRequest(id)));

        assertTrue(interrupted.await(5, TimeUnit.SECONDS));
        assertEquals(List.of(ProcessTaskStatus.Failed), taskStatuses(id));
        assertEquals(0, attachmentRows.count());
        // A part of the file could have arrived.
        verify(definition).deleteDocument(any(), alreadyUploaded ? eq("/renamed.pdf") : anyString());
        // The same thread takes the next job.
        slow.storing = context -> {};
        var next = instance(slowNodeId);
        consumer.consumeExecution(startRequest(next));
        assertEquals(List.of(ProcessTaskStatus.Completed), taskStatuses(next));
    }

    /** A script of the configuration can wait for another system, and staff can reassign the instance meanwhile. */
    @Test
    void mailReviewGoesToThePersonWhoIsResponsibleForTheInstanceByThen() throws Exception {
        var config = runManualMailElement(() -> {});
        // Prefers the person who is responsible for the instance.
        when(assignees.resolveAssignee(any(), any(), any(), any(), any(), any(), any(), any(), any())).thenAnswer(call -> Optional.of(call.getArgument(6)));
        var previousOwner = UUID.randomUUID().toString();
        sql.update("insert into users (id, first_name, last_name) values (?::uuid, 'Max', 'Muster')", previousOwner);
        var id = instance(slowNodeId);
        sql.update("update process_instances set assigned_user_id = ?::uuid where id = ?", previousOwner, id);
        when(nodeService.deriveRuntimeConfiguration(any(), any(), any(), any(), any(), any())).thenAnswer(call -> {
            sql.update("update process_instances set assigned_user_id = ?::uuid where id = ?", userId, id);
            return new ProcessNodeService.ProcessConfigurationDetails<>(config, DerivedRuntimeElementData.empty());
        });

        deliver(id);
        finishCalls();

        assertEquals(List.of(ProcessTaskStatus.AwaitingStaff), taskStatuses(id));
        assertEquals(userId, sql.queryForObject("select assigned_user_id::text from process_instance_tasks where process_instance_id = ?", String.class, id));
        handler.finishAssignmentMails();
        verify(mails).sendAssigned(any(), argThat(user -> userId.equals(user.getId())), any(), any(), any(), any(), anyBoolean(), any());
        verify(mails, never()).sendAssigned(any(), argThat(user -> !userId.equals(user.getId())), any(), any(), any(), any(), anyBoolean(), any());
    }

    /** The mail would only have been sent after the review, so there is nothing for staff to check outside Prosuna. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void mailReviewThatNobodyGetsDoesNotAskToCheckForAnExternalAction(boolean terminated) throws Exception {
        var config = runManualMailElement(() -> {});
        when(assignees.resolveAssignee(any(), any(), any(), any(), any(), any(), any(), any(), any())).thenReturn(Optional.empty());
        var id = instance(slowNodeId);
        when(nodeService.deriveRuntimeConfiguration(any(), any(), any(), any(), any(), any())).thenAnswer(call -> {
            if (terminated) intervene(id, ProcessInstanceIntervention.InstanceTerminated, ProcessInstanceStatus.Running);
            return new ProcessNodeService.ProcessConfigurationDetails<>(config, DerivedRuntimeElementData.empty());
        });

        consumer.consumeExecution(startRequest(id));

        assertEquals(List.of(terminated ? ProcessTaskStatus.Aborted : ProcessTaskStatus.Failed), taskStatuses(id));
        assertEquals(terminated
                        ? "Das Ergebnis des Prozesselements „Element“ ist erst eingetroffen, nachdem die Aufgabe beendet war, und wurde nicht übernommen."
                        : "Für die E-Mail-Aufgabe „Element“ konnte keine berechtigte Person aus dem festgelegten Personenkreis ermittelt werden.",
                sql.queryForObject("select message from process_instance_events where process_instance_id = ? and title = ?", String.class, id,
                        terminated ? "Ergebnis nicht übernommen" : "Prozessausführungsfehler"));
        if (terminated) return;
        // The next attempt has a reviewer, so its history must not repeat the message as a notice.
        assertEquals(0, sql.queryForObject("select count(*) from process_instance_events where process_instance_id = ? and details ->> 'executionNotice' = 'true'",
                Integer.class, id));
    }

    private EMailActionNodeV1.EMailActionNodeConfig runManualMailElement(Runnable request) throws Exception {
        var config = (EMailActionNodeV1.EMailActionNodeConfig) runElement("mail", request);
        config.messageConfig.executionType = SemiAutomaticMessageConfig.LayoutConfig.EXECUTION_TYPE_MANUAL;
        config.messageConfig.manualContent = new SemiAutomaticMessageConfig.ManualContent();
        config.messageConfig.manualContent.subject = "Bescheid";
        config.messageConfig.manualContent.content = "Guten Tag";
        return config;
    }

    /** These elements render templates themselves and report the exceptions of their scripts as other errors. */
    @ParameterizedTest
    @CsvSource({"pdf, true", "pdf, false", "storage, true", "storage, false"})
    void historyNamesWhyATemplateOfTheElementWasStopped(String element, boolean terminated) throws Exception {
        var id = instance(slowNodeId);
        storeReceipts(id);
        var sent = new CopyOnWriteArrayList<String>();
        var server = serve(exchange -> {
            sent.add(exchange.getRequestURI().getPath());
            if (terminated) intervene(id, ProcessInstanceIntervention.InstanceTerminated, ProcessInstanceStatus.Running);
            respond(exchange, 200, "{}");
        });
        templateHttp = new AuthoredTargetHttpService(httpProperties());
        var template = "/{{ _http_v1.get('%1$s/1', {}).body }}/{{ _http_v1.%2$s.body }}/".formatted(server,
                (terminated ? "get('%s/2', {})" : "post('%s/2', '', {})").formatted(server));
        switch (runElement(element, () -> sent.add("element"))) {
            case PdfActionNodeV1Config pdf -> pdf.contentHtml = template;
            case WriteExternalStorageActionNodeV1.WriteExternalStorageActionNodeConfig storage ->
                    storage.attachmentSets.getFirst().storagePath.setPath(template);
            default -> throw new AssertionError(element);
        }

        consumer.consumeExecution(startRequest(id));

        assertEquals(List.of("/1"), sent);
        if (terminated) {
            assertEndedBeforeTheNextRequest(id);
        } else {
            assertEquals(List.of(ProcessTaskStatus.Failed), taskStatuses(id));
            assertEquals(ScriptChangeRejectedException.MESSAGE, sql.queryForObject(
                    "select message from process_instance_events where process_instance_id = ? and title = 'Prozessausführungsfehler'", String.class, id));
        }
    }

    /** Published scripts rely on this, which is why „Low-Code ausführen“ keeps the transaction. */
    @Test
    void lowCodeElementStillChangesAttachmentsAndDataObjectsAndSendsPostRequests() throws Exception {
        sql.update("insert into data_object_schemas (key, name, description, id_gen, schema) values ('bescheide', 'Bescheide', '', '__UUID__', '{\"type\": 3, \"id\": \"root\", \"children\": []}')");
        var derivation = mock(ElementDerivationService.class);
        when(derivation.derive(any(ElementDerivationRequest.class))).thenAnswer(call -> DerivedRuntimeElementData.empty());
        when(templateHttp.post(any(), any(), any())).thenReturn(new HttpResponseImpl<>(200, "token"));
        var id = instance(quickNodeId);
        quick.delegate = new LowCodeActionNodeV1(new JavascriptEngineFactoryService(List.of(new HttpJavascriptV1(templateHttp),
                new ProcessAttachmentSetJavascriptV1(new ProcessInstanceAttachmentSetService(attachmentSets), attachments, instances, tasks),
                new DataObjectJavascriptV1(new DataObjectSchemaService(schemas), new DataObjectItemService(items, schemas, derivation,
                        new AuthoredInputValueService(JsonMapperTestUtils.createMapper()))))));
        when(nodeService.deriveRuntimeConfiguration(any(), any(), any(), any(), any(), any())).thenAnswer(call -> {
            var config = new LowCodeActionNodeV1.LowCodeActionNodeConfig();
            config.code = """
                    _attachments_v1.create('belege', 'Belege', %d, %d);
                    _data_objects_v1.create('bescheide', {});
                    ({ ...$, token: _http_v1.post('https://example.org/token', '', {}).body });
                    """.formatted(id, call.<ProcessInstanceTaskEntity>getArgument(5).getId());
            return new ProcessNodeService.ProcessConfigurationDetails<>(config, DerivedRuntimeElementData.empty());
        });
        when(nodeService.resolvePorts(any(), any(), any())).thenReturn(new ProcessNodePortResolution(
                List.of(new ProcessNodePort("output", "Weiter", "")), List.of(), List.of()));

        deliver(id).get(10, TimeUnit.SECONDS);

        assertEquals(List.of(ProcessTaskStatus.Completed), taskStatuses(id));
        assertEquals("{\"copy\": \"read before the call\", \"token\": \"token\"}", processData(id));
        assertEquals(1, attachmentSets.findAllByProcessInstanceIdAndDataKey(id, "belege").size());
        // The other tests share the database and count all rows.
        assertEquals(1, sql.update("delete from data_object_items where schema_key = 'bescheide'"));
    }

    /**
     * Runs the real element with its real services. The callback runs instead of the last request to the external service,
     * after the check that the real client makes when it hands over this request.
     */
    private Object runElement(String element, Runnable request) throws Exception {
        var templates = new TemplateRenderService(new JavascriptEngineFactoryService(List.of(new HttpJavascriptV1(templateHttp))));
        var sets = new ProcessInstanceAttachmentSetService(attachmentSets);
        var prosuna = new ProsunaConfig();
        prosuna.setProsunaHostname("https://prosuna.example");
        prosuna.setFromMail("prosuna@example.org");
        Object config = switch (element) {
            case "pdf" -> {
                var http = mock(HttpService.class);
                when(http.postMultipart(any(), any())).thenAnswer(call -> {
                    ExternalRequestGuard.dispatch(() -> null);
                    request.run();
                    return new HttpResponseImpl<>(200, new byte[3]);
                });
                var gotenberg = new GotenbergConfig();
                gotenberg.setHost("pdf.example");
                gotenberg.setPort("3000");
                slow.delegate = new PdfActionNodeV1(new PdfService(gotenberg, null, null, null, null, null, null, prosuna,
                        null, null, null, null, http, null, null, new SimpleMeterRegistry()), templates, storedAttachments,
                        new HtmlTemplateInputElementResolver(assets, files(), templates), new HttpServiceProperties());
                var pdf = new PdfActionNodeV1Config();
                pdf.fileName = "Bescheid";
                pdf.contentHtmlSource = PdfActionNodeV1Config.CONTENT_HTML_SOURCE_FIELD_OPTION_CODE;
                pdf.contentHtml = "<p>Bescheid</p>";
                yield pdf;
            }
            case "mail" -> {
                var sender = mock(JavaMailSender.class);
                when(sender.createMimeMessage()).thenAnswer(call -> new MimeMessage(Session.getInstance(new Properties())));
                doAnswer(call -> {
                    ExternalRequestGuard.dispatch(() -> null);
                    request.run();
                    return null;
                }).when(sender).send(any(MimeMessage.class));
                var configuration = mock(SystemConfigService.class);
                when(configuration.retrieve(ProviderNameSystemConfigDefinition.KEY)).thenReturn(
                        new SystemConfigEntity().setKey(ProviderNameSystemConfigDefinition.KEY).setValue("Musterstadt").setPublicConfig(true));
                var logos = new MailLogoService(logoAssets, files());
                var mailService = new MailService(prosuna, sender, configuration, null, null, null, logos, null, null, new SimpleMeterRegistry());
                ReflectionTestUtils.setField(mailService, "mailHost", "smtp.example.org");
                when(assignees.resolveAssignee(any(), any(), any(), any(), any(), any(), any(), any(), any())).thenReturn(Optional.of(userId));
                var processes = mock(ProcessService.class);
                when(processes.retrieve(processId)).thenReturn(Optional.of(new ProcessEntity().setId(processId).setDepartmentId(1)));
                var departments = mock(VDepartmentShadowedService.class);
                when(departments.retrieve(1)).thenReturn(Optional.of(new VDepartmentShadowedEntity().setId(1).setName("Bürgerbüro")));
                var system = mock(SystemService.class);
                when(system.retrieveDefaultTheme()).thenReturn(theme);
                slow.delegate = new EMailActionNodeV1(mailService, attachments, sets, files(), assignees, processes, departments, null, system);
                var mail = new EMailActionNodeV1.EMailActionNodeConfig();
                mail.to = "erika@example.org";
                mail.messageConfig = new SemiAutomaticMessageConfig.LayoutConfig();
                mail.messageConfig.executionType = SemiAutomaticMessageConfig.LayoutConfig.EXECUTION_TYPE_AUTOMATIC;
                mail.messageConfig.automaticContent = new SemiAutomaticMessageConfig.AutomaticContent();
                mail.messageConfig.automaticContent.subject = "Bescheid";
                mail.messageConfig.automaticContent.content = "Guten Tag";
                yield mail;
            }
            default -> {
                var files = files();
                when(definition.retrieveDocumentContent(any(), anyString())).thenAnswer(call -> new ByteArrayInputStream(new byte[1]));
                when(definition.resolveDocumentPath(anyString())).thenCallRealMethod();
                when(definition.createFolder(any(), anyString())).thenAnswer(call -> new StorageFolder(call.getArgument(1), "", List.of(), List.of(), false));
                when(definition.storeDocument(any(), anyString(), any(), any())).thenAnswer(call -> {
                    String path = call.getArgument(1);
                    ExternalRequestGuard.dispatch(() -> null);
                    if (path.endsWith(awaitedFile)) request.run();
                    targetFiles.add(path);
                    return new StorageDocument(path, path.substring(path.lastIndexOf('/') + 1), 1L, StorageItemMetadata.empty());
                });
                slow.delegate = new WriteExternalStorageActionNodeV1(templates, attachments, sets, files, providers, definitions);
                var row = new WriteExternalStorageActionNodeV1.WriteExternalStorageConfig();
                row.attachmentSetDataKeys = List.of("belege");
                row.storagePath = new StoragePathSelectorInputElementValue().setStorageProviderId(2).setPath("/ablage/");
                var storage = new WriteExternalStorageActionNodeV1.WriteExternalStorageActionNodeConfig();
                storage.attachmentSets = List.of(row);
                yield storage;
            }
        };
        when(nodeService.deriveRuntimeConfiguration(any(), any(), any(), any(), any(), any())).thenReturn(
                new ProcessNodeService.ProcessConfigurationDetails<>(config, DerivedRuntimeElementData.empty()));
        when(nodeService.resolvePorts(any(), any(), any())).thenAnswer(call -> new ProcessNodePortResolution(
                List.of(new ProcessNodePort("default", "Weiter", ""), new ProcessNodePort("output", "Weiter", "")), List.of(),
                config instanceof EMailActionNodeV1.EMailActionNodeConfig mail ? ((EMailActionNodeV1) slow.delegate).getDeadlines(mail) : List.of()));
        return config;
    }

    /** The service of the storage provider with the ID 2. */
    private StorageService files() throws Exception {
        var provider = new StorageProviderEntity().setId(2).setName("Ablage").setStorageProviderDefinitionKey("test")
                .setStorageProviderDefinitionVersion(1).setType(StorageProviderType.External).setReadOnlyStorage(false)
                .setMaxFileSizeInBytes(0L).setMetadataAttributes(List.of());
        when(providers.findById(2)).thenReturn(Optional.of(provider));
        when(definitions.retrieveProviderDefinition("test", 1)).thenReturn(Optional.of(definition));
        var configurations = mock(StorageProviderConfigurationService.class);
        when(configurations.mapToConfig(provider, definition)).thenReturn(new Object());
        var index = mock(StorageIndexItemRepository.class);
        when(index.insertIfAbsent(any())).thenReturn(1);
        var files = new StorageService(providers, definitions, configurations, index, mock(AssetRepository.class),
                mock(KnownExtensionsService.class), mock(AVService.class), transactions, DataSize.ofMegabytes(1));
        ReflectionTestUtils.setField(files, "readLimit", readLimit);
        ReflectionTestUtils.setField(files, "storeLimit", storeLimit);
        return files;
    }

    private void storeReceipts(long instanceId) {
        var set = attachmentSets.save(new ProcessInstanceAttachmentSetEntity().setDataKey("belege").setName("Belege").setProcessInstanceId(instanceId));
        when(attachments.findAllByAttachmentSetId(set.getId())).thenReturn(IntStream.of(1, 2).mapToObj(number -> new ProcessInstanceAttachmentEntity()
                .setProcessInstanceId(instanceId).setKey(UUID.randomUUID()).setPosition(number).setFileName(number + ".pdf")
                .setStorageProviderId(2).setStoragePathFromRoot("/vorgang/" + number + ".pdf")).toList());
    }

    private boolean nodeDataMatches(long instanceId, String operator, String json) {
        return Boolean.TRUE.equals(sql.queryForObject("select node_data " + operator + " ?::jsonb from process_instance_tasks where process_instance_id = ?",
                Boolean.class, json, instanceId));
    }

    /** Elements outside the transaction store attachments before their result. */
    @ParameterizedTest
    @CsvSource({"failed, together", "failed while locked, together", "not storable, together", "terminated, together", "terminated and not storable, together",
            "interrupted, together", "failed while locked, pdf", "not storable, pdf", "terminated, pdf", "terminated and not storable, pdf", "interrupted, pdf"})
    void attachmentsAreDeletedIfTheResultIsNotUsed(String end, String storedAs) throws Exception {
        storeAttachmentsAs(storedAs);
        slow.storing = this::storeAttachment;
        if (end.startsWith("failed")) slow.failure = new ProcessNodeExecutionExceptionUnknown("Der Dienst ist nicht erreichbar.");
        slow.beforeOutcome = () -> {
            assertEquals(1, attachmentRows.count());
            var id = slow.lastInstanceId;
            switch (end) {
                case "failed while locked" -> intervene(id, ProcessInstanceIntervention.InstanceLocked, ProcessInstanceStatus.Running);
                case "not storable" -> when(edges.findByFromNodeIdAndViaPort(any(), any())).thenThrow(new IllegalStateException("unexpected"));
                case "terminated" -> intervene(id, ProcessInstanceIntervention.InstanceTerminated, ProcessInstanceStatus.Running);
                case "terminated and not storable" -> {
                    intervene(id, ProcessInstanceIntervention.InstanceTerminated, ProcessInstanceStatus.Running);
                    var unexpected = new IllegalStateException("unexpected");
                    doThrow(unexpected, unexpected, unexpected).doAnswer(call -> {
                        storedAttachments.deleteAttachmentsOfAttempt(call.getArgument(0));
                        return null;
                    }).when(attachments).deleteAttachmentsOfAttempt(any());
                }
                case "interrupted" -> interrupt(id);
                default -> { }
            }
        };
        var id = startSlowCall();

        finishCalls();

        assertEquals(List.of(end.startsWith("terminated") ? ProcessTaskStatus.Aborted : ProcessTaskStatus.Failed), taskStatuses(id));
        assertEquals(1, historyTitles(id).stream().filter("Anlage zur Löschung vorgemerkt"::equals).count());
        assertEquals(0, attachmentRows.count());
        assertEquals(0, attachmentSets.count());
        assertEquals(0, sql.queryForObject("select count(*) from storage_index_items", Integer.class));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 3})
    void attachmentsStayIfTheResultIsUsed(int lostAcknowledgements) throws Exception {
        slow.storing = this::storeAttachment;
        slow.beforeOutcome = () -> commits.loseAcknowledgements(Thread.currentThread(), lostAcknowledgements);
        var id = startSlowCall();
        intervene(id, ProcessInstanceIntervention.InstanceLocked, ProcessInstanceStatus.Running);

        finishCalls();

        assertEquals(List.of(ProcessTaskStatus.Completed), taskStatuses(id));
        assertEquals(0, commits.remaining.get());
        assertEquals(1, eventsTitled(id, "Anlage erstellt"));
        assertEquals(1, storedAttachments.findAllByAttachmentSetId(attachmentSets.findAllByProcessInstanceIdAndDataKey(id, "element").getFirst().getId()).size());
    }

    /** Another element, a script or the attachment list must not use a file before the result it belongs to. */
    @ParameterizedTest
    @ValueSource(strings = {"together", "pdf"})
    void attachmentsBecomeVisibleTogetherWithTheResult(String storedAs) throws Exception {
        storeAttachmentsAs(storedAs);
        var beforeOutcome = new CopyOnWriteArrayList<Integer>();
        slow.storing = this::storeAttachment;
        slow.beforeOutcome = () -> {
            beforeOutcome.add(tasksOfReadableAttachments(slow.lastInstanceId).size());
            beforeOutcome.add(attachmentRows.findAllByProcessInstanceIdAndRemovedAtIsNull(slow.lastInstanceId).size());
            beforeOutcome.add(tasksOfAttachmentsReadableByKey().size());
            beforeOutcome.add(tasksOfReadableSets(slow.lastInstanceId).size());
            beforeOutcome.add(eventsTitled(slow.lastInstanceId, "Anlage erstellt"));
        };
        var id = startSlowCall();

        finishCalls();

        assertEquals(List.of(0, 0, 0, 0, 0), beforeOutcome);
        assertEquals(1, tasksOfReadableSets(id).size());
        assertEquals(1, tasksOfReadableAttachments(id).size());
        assertEquals(1, tasksOfAttachmentsReadableByKey().size());
        assertEquals(1, eventsTitled(id, "Anlage erstellt"));
        assertEquals(1, storedFiles.size());
        // Nothing deletes the file of an accepted result later.
        sql.update("update process_instance_attachments set deletion_due_at = deletion_due_at - interval '2 days'");
        storedAttachments.retryOverdueAttachmentDeletions();
        assertEquals(1, tasksOfReadableAttachments(id).size());
    }

    /** The interrupted attempt still runs here. It stops while it uploads its file, or right after storing it. */
    @ParameterizedTest
    @CsvSource({"false, together", "false, separately", "false, pdf", "true, together", "true, separately", "true, pdf"})
    void lateAttachmentOfAnInterruptedAttemptIsNeverReadable(boolean duringUpload, String storedAs) throws Exception {
        storeAttachmentsAs(storedAs);
        var paused = new CountDownLatch(1);
        var resumed = new CountDownLatch(1);
        var firstAttempt = new AtomicBoolean(true);
        var readableAfterwards = new CopyOnWriteArrayList<Long>();
        Runnable pause = () -> {
            paused.countDown();
            awaitLatch(resumed);
        };
        slow.storing = context -> {
            var first = firstAttempt.getAndSet(false);
            onUpload = first && duringUpload ? pause : () -> {};
            try {
                storeAttachment(context);
                if (first && !duringUpload) pause.run();
            } finally {
                if (first) {
                    readableAfterwards.addAll(tasksOfReadableAttachments(slow.lastInstanceId));
                    readableAfterwards.addAll(tasksOfAttachmentsReadableByKey());
                    readableAfterwards.addAll(tasksOfReadableSets(slow.lastInstanceId));
                }
            }
        };
        slow.answer.countDown();
        var id = instance(slowNodeId);
        deliver(id);
        assertTrue(paused.await(5, TimeUnit.SECONDS));

        // Neither the key, the name of its set nor the history gives the file away before the result is accepted.
        var staged = attachmentRows.findAll().stream().map(ProcessInstanceAttachmentEntity::getKey).toList();
        assertEquals(duringUpload ? 0 : 1, staged.size());
        assertEquals(List.of(), tasksOfAttachmentsReadableByKey());
        // A set created on its own is empty until the upload ends, and empty sets are visible.
        assertEquals(duringUpload && storedAs.equals("separately") ? 1 : 0, tasksOfReadableSets(id).size());
        assertEquals(0, eventsTitled(id, "Anlage erstellt"));
        interrupt(id);
        assertEquals(List.of(), tasksOfReadableAttachments(id));
        assertEquals(List.of(), tasksOfReadableSets(id));
        restarts.restartFailedInstance(id, userId, () -> {});
        consumer.consume(sql.queryForObject("select id from process_work_requests where process_instance_id = ? and kind = 2", Long.class, id));
        await().until(() -> taskStatuses(id).equals(List.of(ProcessTaskStatus.Restarted, ProcessTaskStatus.Completed)));

        var completed = List.of(sql.queryForObject("select max(id) from process_instance_tasks where process_instance_id = ?", Long.class, id));
        assertEquals(completed, tasksOfReadableAttachments(id));
        assertEquals(completed, tasksOfAttachmentsReadableByKey());
        assertEquals(completed, tasksOfReadableSets(id));
        resumed.countDown();
        finishCalls();

        assertEquals(List.of(completed.getFirst(), completed.getFirst(), completed.getFirst()), readableAfterwards);
        assertEquals(completed, tasksOfReadableAttachments(id));
        assertEquals(completed, tasksOfAttachmentsReadableByKey());
        assertEquals(completed, tasksOfReadableSets(id));
        for (var key : staged) assertEquals(Optional.empty(), storedAttachments.retrieve(key));
        assertEquals(completed, sql.queryForList("select process_instance_task_id from process_instance_events where process_instance_id = ? and title = 'Anlage erstellt'", Long.class, id));
        assertEquals(completed, attachmentRows.findAll().stream().map(ProcessInstanceAttachmentEntity::getProcessInstanceTaskId).toList());
        assertEquals(1, attachmentSets.count());
        assertEquals(1, storedFiles.size());
        assertEquals(1, sql.queryForObject("select count(*) from storage_index_items", Integer.class));
        assertEquals(1, historyTitles(id).stream().filter("Ausführung ohne Ergebnis beendet"::equals).count()
                + historyTitles(id).stream().filter("Ergebnis nicht übernommen"::equals).count());
    }

    /** Without an attachment, no later cleanup would find the file. */
    @ParameterizedTest
    @CsvSource({"interrupted, together", "interrupted, separately", "interrupted, pdf", "terminated, together", "terminated, separately", "terminated, pdf",
            "deleted, together", "deleted, separately", "deleted, pdf", "not storable, together", "not storable, pdf"})
    void fileIsDeletedIfItsAttachmentCannotBeStored(String end, String storedAs) throws Exception {
        storeAttachmentsAs(storedAs);
        slow.storing = this::storeAttachment;
        onUpload = () -> {
            switch (end) {
                case "interrupted" -> interrupt(slow.lastInstanceId);
                case "terminated" -> intervene(slow.lastInstanceId, ProcessInstanceIntervention.InstanceTerminated, ProcessInstanceStatus.Running);
                case "deleted" -> sql.update("delete from process_instances where id = ?", slow.lastInstanceId);
                default -> sql.update("alter table process_instance_attachments add constraint test_rejected check (false) not valid");
            }
        };
        startSlowCall();
        try {
            finishCalls();
        } finally {
            sql.update("alter table process_instance_attachments drop constraint if exists test_rejected");
        }

        assertEquals(Set.of(), storedFiles);
        assertEquals(0, sql.queryForObject("select count(*) from storage_index_items", Integer.class));
        assertEquals(0, attachmentRows.count());
        assertEquals(0, attachmentSets.count());
    }

    /** If only the acknowledgement of the commit was lost, the attachment still refers to its file. */
    @Test
    void fileStaysWithAnAttachmentWhoseCommitWasNotAcknowledged() throws Exception {
        slow.storing = context -> {
            commits.loseAcknowledgements(Thread.currentThread(), 1);
            storeAttachment(context);
        };
        var id = startSlowCall();

        finishCalls();

        // The attempt failed, so its attachment and file were deleted together.
        assertEquals(List.of(ProcessTaskStatus.Failed), taskStatuses(id));
        assertEquals(1, eventsTitled(id, "Anlage zur Löschung vorgemerkt"));
        assertEquals(0, attachmentRows.count());
        assertEquals(Set.of(), storedFiles);
    }

    /** The backend can stop before it decides about an attachment of a task that staff have already ended. */
    @Test
    void attachmentThatNobodyDecidedAboutIsDeletedLater() throws Exception {
        slow.storing = this::storeAttachment;
        doThrow(new IllegalStateException("stopped")).when(attachments).deleteAttachmentsOfAttempt(any());
        slow.beforeOutcome = () -> intervene(slow.lastInstanceId, ProcessInstanceIntervention.InstanceTerminated, ProcessInstanceStatus.Running);
        var id = startSlowCall();
        finishCalls();

        assertEquals(List.of(), tasksOfReadableAttachments(id));
        assertEquals(0, eventsTitled(id, "Anlage erstellt"));
        storedAttachments.retryOverdueAttachmentDeletions();
        assertEquals(1, attachmentRows.count());
        assertEquals(List.of(), tasksOfAttachmentsReadableByKey());
        sql.update("update process_instance_attachments set deletion_due_at = deletion_due_at - interval '2 days'");
        storedAttachments.retryOverdueAttachmentDeletions();
        assertEquals(0, attachmentRows.count());
        assertEquals(0, attachmentSets.count());
        assertEquals(Set.of(), storedFiles);
    }

    /** The foreign keys of what an element stores refer to the instance, so storing waits for whoever holds its lock. */
    @ParameterizedTest
    @ValueSource(strings = {"attachment set", "attachment", "history event"})
    void changingTheInstanceOnlyDelaysWhatTheElementStores(String waiting) throws Exception {
        slow.storing = context -> {
            Runnable change = () -> changeInstanceOnceWaitedFor(context.getThisProcessInstance().getId());
            if (waiting.equals("attachment set")) change.run();
            if (waiting.equals("attachment")) onUpload = change;
            storeAttachment(context);
            if (waiting.equals("history event")) change.run();
            context.getLogger().logf(ProcessNodeExecutionLogLevel.Info, true, false, "Anlage gespeichert", "Die Anlage wurde gespeichert.");
        };
        var id = startSlowCall();

        finishCalls();

        assertEquals(List.of(ProcessTaskStatus.Completed), taskStatuses(id));
        assertEquals("Geändert", sql.queryForObject("select status_override from process_instances where id = ?", String.class, id));
        assertEquals(1, attachmentRows.count());
        assertEquals(1, eventsTitled(id, "Anlage erstellt"));
        assertEquals(1, eventsTitled(id, "Anlage gespeichert"));
    }

    @Test
    void elementStoresItsAttachmentWhileStaffLockTheInstanceWithEvidence() throws Exception {
        var locking = new CompletableFuture<Future<?>>();
        slow.storing = context -> {
            var uploading = new CountDownLatch(1);
            onUpload = () -> {
                onUpload = () -> {};
                uploading.countDown();
                awaitWaitingStatement();
            };
            locking.complete(startIntervention(context.getThisProcessInstance().getId(), ProcessInstanceIntervention.InstanceLocked,
                    ProcessInstanceStatus.Running, List.of(), List.of(), new MockMultipartFile("files", "nachweis.pdf", null, new byte[]{1})));
            awaitLatch(uploading);
            storeAttachment(context);
        };
        var id = startSlowCall();

        finishCalls();

        locking.get(5, TimeUnit.SECONDS).get(5, TimeUnit.SECONDS);
        assertEquals(ProcessInstanceStatus.Locked, instanceStatus(id));
        assertEquals(List.of(ProcessTaskStatus.Completed), taskStatuses(id));
        assertEquals(List.of("antwort.pdf", "nachweis.pdf"),
                attachmentRows.findAll().stream().map(ProcessInstanceAttachmentEntity::getFileName).sorted().toList());
        assertEquals(2, eventsTitled(id, "Anlage erstellt"));
    }

    /** Returns once the instance is locked. The change is committed as soon as another statement waits for the lock. */
    private void changeInstanceOnceWaitedFor(long id) {
        var locked = new CountDownLatch(1);
        staff.submit(() -> execution.inInstance(id, () -> {
            instances.save(instances.findById(id).orElseThrow().setStatusOverride("Geändert"));
            locked.countDown();
            awaitWaitingStatement();
            return null;
        }));
        awaitLatch(locked);
    }

    private void awaitWaitingStatement() {
        await().until(() -> sql.queryForObject("select count(*) from pg_stat_activity where datname = current_database() and wait_event_type = 'Lock'",
                Integer.class) > 0);
    }

    private static void awaitLatch(CountDownLatch latch) {
        try {
            assertTrue(latch.await(5, TimeUnit.SECONDS));
        } catch (InterruptedException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private int eventsTitled(long id, String title) {
        return sql.queryForObject("select count(*) from process_instance_events where process_instance_id = ? and title = ?", Integer.class, id, title);
    }

    private void interrupt(long instanceId) {
        sql.update("update process_instance_tasks set execution_heartbeat = now() - interval '6 minutes', started = now() - interval '1 hour' where process_instance_id = ?", instanceId);
        // Never on the thread of the element, whose requests are refused from now on.
        CompletableFuture.runAsync(() -> otherBackend().checkExecutions()).join();
        assertEquals(List.of(ProcessTaskStatus.Failed), taskStatuses(instanceId));
    }

    /** The files that an element or a script gets for the data key of the element. */
    private List<Long> tasksOfReadableAttachments(long instanceId) {
        return new ProcessInstanceAttachmentSetService(attachmentSets).findAllByProcessInstanceIdAndDataKey(instanceId, "element").stream()
                .flatMap(set -> storedAttachments.findAllByAttachmentSetId(set.getId()).stream())
                .map(ProcessInstanceAttachmentEntity::getProcessInstanceTaskId).toList();
    }

    /** The files that staff and customers get by their key. */
    private List<Long> tasksOfAttachmentsReadableByKey() {
        var readable = new ArrayList<Long>();
        try {
            for (var attachment : attachmentRows.findAll()) {
                storedAttachments.retrieve(attachment.getKey()).ifPresent(found -> readable.add(found.getProcessInstanceTaskId()));
            }
        } catch (ResponseException exception) {
            throw new IllegalStateException(exception);
        }
        return readable;
    }

    @SuppressWarnings("unchecked")
    private void storeAttachmentsAs(String how) throws Exception {
        storedAs = how;
        if (!how.equals("pdf")) return;
        runElement("pdf", () -> {});
        pdfElement = (ProcessNodeDefinition<Object>) slow.delegate;
        slow.delegate = null;
    }

    /** The attachment sets that staff see in the list and get by their ID. */
    private List<Long> tasksOfReadableSets(long instanceId) {
        var service = new ProcessInstanceAttachmentSetService(attachmentSets);
        try {
            var listed = service.list(PageRequest.of(0, 10), ProcessInstanceAttachmentSetFilter.create().setProcessInstanceId(instanceId))
                    .map(ProcessInstanceAttachmentSetEntity::getProcessInstanceTaskId).toList();
            var byId = new ArrayList<Long>();
            for (var set : attachmentSets.findAllByProcessInstanceId(instanceId)) {
                service.retrieve(set.getId()).ifPresent(found -> byId.add(found.getProcessInstanceTaskId()));
            }
            assertEquals(listed, byId);
            return listed;
        } catch (ResponseException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private void storeAttachment(ProcessNodeExecutionInitContext<Object> context) {
        var instanceId = context.getThisProcessInstance().getId();
        var taskId = context.getThisTask().getId();
        try {
            if (storedAs.equals("pdf")) {
                pdfElement.init(context);
                return;
            }
            var set = new ProcessInstanceAttachmentSetEntity()
                    .setDataKey("element").setName("Antwort").setProcessInstanceId(instanceId).setProcessInstanceTaskId(taskId);
            var attachment = ProcessInstanceAttachmentEntity.of("antwort.pdf", 1, instanceId, taskId, new byte[]{1});
            if (storedAs.equals("separately")) {
                storedAttachments.create(attachment.setAttachmentSetId(new ProcessInstanceAttachmentSetService(attachmentSets).create(set).getId()));
            } else {
                storedAttachments.create(set, attachment);
            }
        } catch (ResponseException | ProcessNodeExecutionException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static SystemConfigRepository storageConfiguration(String providerId) {
        var configuration = mock(SystemConfigRepository.class);
        when(configuration.findById(DefaultStorageProcessAttachmentsSystemConfigDefinition.KEY))
                .thenReturn(Optional.of(new SystemConfigEntity().setValue(providerId)));
        return configuration;
    }

    /** Only keeps the index, which the attachments refer to. It takes part in the transaction of the caller. */
    private StorageService storage() throws ResponseException {
        sql.update("insert into storage_providers (id, storage_provider_definition_key, storage_provider_definition_version, name, description, type) "
                + "values (1, 'test', 1, 'Test', '', 0) on conflict do nothing");
        sql.update("delete from process_instance_attachments");
        sql.update("delete from process_instance_attachment_sets");
        sql.update("delete from storage_index_items");
        var index = new JdbcTemplate(pool);
        var storage = mock(StorageService.class);
        when(storage.createFolder(any(), anyString())).thenReturn(new StorageFolder("/", "", List.of(), List.of(), false));
        when(storage.storeDocument(any(), anyString(), any(byte[].class), any(), any())).thenAnswer(call -> {
            call.<Consumer<StoredFile>>getArgument(4).accept(new StoredFile(new StorageProviderEntity().setId(1), call.getArgument(1)));
            // Like the clients of the storage providers.
            ExternalRequestGuard.dispatch(() -> null);
            onUpload.run();
            String path = call.getArgument(1);
            storedFiles.add(path);
            index.update("insert into storage_index_items (storage_provider_id, storage_provider_type, path_from_root, directory, filename, metadata) "
                    + "values (1, 0, ?, false, 'antwort.pdf', '{}')", path);
            return new StorageDocument(path, "antwort.pdf", 1L, StorageItemMetadata.empty());
        });
        Answer<?> deletion = call -> {
            ExternalRequestGuard.dispatch(() -> null);
            String path = call.getArgument(0) instanceof StoredFile file ? file.pathFromRoot() : call.getArgument(1);
            storedFiles.remove(path);
            index.update("delete from storage_index_items where path_from_root = ?", path);
            return null;
        };
        doAnswer(deletion).when(storage).deleteDocument(any(), anyString());
        doAnswer(deletion).when(storage).deleteDocument(any());
        return storage;
    }

    /** The lock keeps staff from ending the instance between the last check and the call, but not while it is answered. */
    @Test
    void callStartsUnderTheLockAndSurvivesALostAcknowledgement() throws Exception {
        var id = instance(slowNodeId);
        var unlocked = new CopyOnWriteArrayList<Boolean>();
        Runnable probe = () -> unlocked.add(CompletableFuture.supplyAsync(() -> !sql.queryForList(
                "select id from process_instances where id = ? for update skip locked", id).isEmpty()).join());
        slow.onCall = () -> {
            // A client that hands its request over itself must not wait here for the lock that already protects the call.
            ExternalRequestGuard.dispatch(() -> {
                probe.run();
                return null;
            });
            commits.loseAcknowledgements(thread -> thread.getName().equals("external-request-lock"), 1);
        };
        deliver(id);
        assertTrue(slow.entered.tryAcquire(5, TimeUnit.SECONDS));
        probe.run();
        finishCalls();

        assertEquals(List.of(false, true), unlocked);
        assertEquals(0, commits.remaining.get());
        assertEquals(1, slow.calls.get());
        assertEquals(List.of(ProcessTaskStatus.Completed), taskStatuses(id));
    }

    @Test
    void onlyEndingTheTestSessionDeletesAnInstanceWithARunningCall() throws Exception {
        var id = startSlowCall();
        var entity = instances.findById(id).orElseThrow();
        assertThrows(ResponseException.class, () -> instanceService.deleteEntity(entity));
        assertEquals(List.of(ProcessTaskStatus.Executing), taskStatuses(id));
        assertTrue(instances.hasExecutingTaskOfProcess(processId));

        var claim = sql.queryForObject("""
                insert into process_test_claims (access_key, process_id, process_version, owning_user_id)
                values (gen_random_uuid(), ?, 1, ?::uuid) returning id
                """, Integer.class, processId, userId);
        sql.update("update process_instances set created_for_test_claim_id = ? where id = ?", claim, id);
        instanceService.deleteForTestClaim(id, claim);

        finishCalls();
        assertEquals(List.of(), taskStatuses(id));
    }

    @Test
    void deletionSeesACallThatStartedWhileItWaitedForTheLock() throws Exception {
        var id = instance(slowNodeId);
        var entity = instances.findById(id).orElseThrow();
        Future<?> deletion;
        try (var connection = database.connect(); var statement = connection.createStatement()) {
            connection.setAutoCommit(false);
            statement.execute("select id from process_instances where id = " + id + " for update");
            deletion = staff.submit(() -> instanceService.deleteEntity(entity));
            await().until(() -> sql.queryForObject("select count(*) from pg_locks where not granted", Integer.class) > 0);
            statement.execute("insert into process_instance_tasks (access_key, process_instance_id, process_id, process_version, process_node_id, status) "
                    + "values (gen_random_uuid()::text, " + id + ", " + processId + ", 1, " + slowNodeId + ", 11)");
            connection.commit();
        }
        var failure = assertThrows(ExecutionException.class, () -> deletion.get(10, TimeUnit.SECONDS));
        assertTrue(failure.getCause() instanceof ResponseException);
        assertEquals(List.of(ProcessTaskStatus.Executing), taskStatuses(id));
    }

    @Test
    void onlyACallThatIsNoLongerReportedEndsAsInterrupted() throws Exception {
        var id = startSlowCall();
        sql.update("update process_instance_tasks set started = now() - interval '1 hour' where process_instance_id = ?", id);
        // This backend still runs the call, so it reports the task before looking for interrupted ones.
        consumer.checkExecutions();
        assertEquals(List.of(ProcessTaskStatus.Executing), taskStatuses(id));

        sql.update("update process_instance_tasks set execution_heartbeat = now() - interval '6 minutes' where process_instance_id = ?", id);
        otherBackend().checkExecutions();
        assertEquals(List.of(ProcessTaskStatus.Failed), taskStatuses(id));
        assertEquals(ProcessInstanceStatus.Failed, instanceStatus(id));
        assertTrue(historyTitles(id).contains("Ergebnis unbekannt"));

        finishCalls();
        assertEquals(List.of(ProcessTaskStatus.Failed), taskStatuses(id));
        assertEquals(0, pendingTransitions(id));
    }

    @Test
    void lostConnectionRepeatsOnlyStoringTheResult() throws Exception {
        var id = startSlowCall();
        var attempts = new AtomicInteger();
        var edge = new ProcessEdgeEntity().setToNodeId(quickNodeId).setViaPort("default");
        when(edges.findByFromNodeIdAndViaPort(any(), any())).thenAnswer(call -> {
            if (attempts.getAndIncrement() == 0) {
                sql.queryForList("select pg_terminate_backend(pid) from pg_stat_activity where datname = current_database() and state = 'idle in transaction'");
            }
            return Optional.of(edge);
        });

        finishCalls();

        assertEquals(2, attempts.get());
        assertEquals(1, slow.runs.get());
        assertEquals(List.of(ProcessTaskStatus.Completed), taskStatuses(id));
        assertEquals(1, pendingTransitions(id));
    }

    @Test
    void currentStepIsStoredWhileTheCallRunsAndEndsWithTheOutcome() throws Exception {
        var step = """
                select concat(data ->> 'step', ' ' || (data ->> 'current') || '/' || (data ->> 'total'))
                from (select runtime_data -> 'executionStep' as data from process_instance_tasks where process_instance_id = ?) as progress
                """;
        var id = startSlowCall();
        assertEquals(List.of(ProcessTaskStatus.Executing), taskStatuses(id));
        assertEquals("WaitingForAiProvider", sql.queryForObject(step, String.class, id));
        var reported = new AtomicInteger();
        // The heartbeat does not depend on the step, and the report must not touch the recorded request.
        sql.update("update process_instance_tasks set execution_heartbeat = '2026-01-01' where process_instance_id = ?", id);
        when(edges.findByFromNodeIdAndViaPort(any(), any())).thenAnswer(call -> {
            assertEquals("PreparingAttachments 3/7", sql.queryForObject(step, String.class, id));
            assertEquals(1, sql.queryForObject("select count(*) from process_instance_tasks where process_instance_id = ? and execution_heartbeat = '2026-01-01' and node_data ->> 'request' = 'Anfrage'", Integer.class, id));
            reported.incrementAndGet();
            return Optional.of(new ProcessEdgeEntity().setToNodeId(quickNodeId).setViaPort("default"));
        });

        finishCalls();

        assertEquals(1, reported.get());
        assertEquals(List.of(ProcessTaskStatus.Completed), taskStatuses(id));
        assertEquals(List.of("{}"), runtimeData(id));
    }

    @Test
    void failedStepReportDoesNotAffectTheOutcome() throws Exception {
        slow.beforeProcessing = () -> commits.loseAcknowledgements(Thread.currentThread(), 1);
        var id = startSlowCall();

        finishCalls();

        assertEquals(0, commits.remaining.get());
        assertEquals(List.of(ProcessTaskStatus.Completed), taskStatuses(id));
        assertEquals(List.of(), historyTitles(id));
    }

    @Test
    void restartKeepsTheNoticesOfTheInterruptedAttemptApartFromTheNewOutcome() throws Exception {
        var id = startSlowCall();
        sql.update("update process_instance_tasks set execution_heartbeat = now() - interval '6 minutes', started = now() - interval '1 hour' where process_instance_id = ?", id);
        otherBackend().checkExecutions();
        var interrupted = sql.queryForObject("select id from process_instance_tasks where process_instance_id = ?", Long.class, id);

        var interruptedStep = runtimeData(id);
        restarts.rerunFailedTask(id, interrupted, new UserEntity().setId(userId), () -> {});
        consumer.consume(sql.queryForObject("select id from process_work_requests where process_instance_id = ? and kind = 2", Long.class, id));
        assertTrue(slow.entered.tryAcquire(5, TimeUnit.SECONDS));
        finishCalls();

        assertEquals(List.of(ProcessTaskStatus.Restarted, ProcessTaskStatus.Completed), taskStatuses(id));
        assertEquals(1, pendingTransitions(id));
        var completed = sql.queryForObject("select max(id) from process_instance_tasks where process_instance_id = ?", Long.class, id);
        // The late step report of the interrupted attempt changes neither attempt.
        assertEquals(List.of(interruptedStep.getFirst(), "{}"), runtimeData(id));
        // The request stays with the interrupted attempt, the answer belongs to the new one.
        assertEquals("{\"request\": \"Anfrage\"}", sql.queryForObject("select node_data::text from process_instance_tasks where id = ?", String.class, interrupted));
        assertEquals("{\"answer\": 42}", sql.queryForObject("select node_data::text from process_instance_tasks where id = ?", String.class, completed));

        var history = eventLog.getHistoryEvents(id, ProcessHistoryEventScope.Task, completed, PageRequest.of(0, 20, Sort.by("timestamp")));
        assertEquals(List.of("Ergebnis unbekannt", "Erneute Ausführung der Aufgabe angefordert", "Ergebnis nicht übernommen"),
                history.map(ProcessInstanceEventLogDTO.Entry::title).getContent());
        assertTrue(history.stream().allMatch(event -> interrupted.equals(event.processInstanceTaskId())));
    }

    /** A request reads every set with the selected key, so a script must not leave one behind for the next attempt. */
    @Test
    void onlyScriptsOfElementsWithinTheTransactionStoreAttachments() throws Exception {
        var script = new ProcessAttachmentSetJavascriptV1(new ProcessInstanceAttachmentSetService(attachmentSets), attachments, instances, tasks);
        var rejected = new AtomicInteger();
        when(nodeService.deriveRuntimeConfiguration(any(), any(), any(), any(), any(), any())).thenAnswer(call -> {
            ProcessInstanceTaskEntity task = call.getArgument(5);
            try {
                script.create("belege", "Belege", task.getProcessInstanceId(), task.getId());
            } catch (IllegalStateException exception) {
                rejected.incrementAndGet();
            }
            return new ProcessNodeService.ProcessConfigurationDetails<>(new Object(), DerivedRuntimeElementData.empty());
        });
        var id = startSlowCall();
        sql.update("update process_instance_tasks set started = now() - interval '1 hour' where process_instance_id = ?", id);
        otherBackend().checkExecutions();
        restarts.restartFailedInstance(id, userId, () -> {});
        consumer.consume(sql.queryForObject("select id from process_work_requests where process_instance_id = ? and kind = 2", Long.class, id));
        assertTrue(slow.entered.tryAcquire(5, TimeUnit.SECONDS));
        var other = instance(quickNodeId);
        deliver(other);
        finishCalls();

        assertEquals(List.of(ProcessTaskStatus.Restarted, ProcessTaskStatus.Completed), taskStatuses(id));
        assertEquals(2, rejected.get());
        assertEquals(0, attachmentSets.findAllByProcessInstanceIdAndDataKey(id, "belege").size());
        assertEquals(1, attachmentSets.findAllByProcessInstanceIdAndDataKey(other, "belege").size());
    }

    @Test
    void terminationBeforeARestartKeepsTheNoticeAndTheRequestAvailable() throws Exception {
        var id = startSlowCall();
        sql.update("update process_instance_tasks set execution_heartbeat = now() - interval '6 minutes', started = now() - interval '1 hour' where process_instance_id = ?", id);
        otherBackend().checkExecutions();
        var interrupted = sql.queryForObject("select id from process_instance_tasks where process_instance_id = ?", Long.class, id);
        restarts.rerunFailedTask(id, interrupted, new UserEntity().setId(userId), () -> {});
        var restart = sql.queryForObject("select id from process_work_requests where process_instance_id = ? and kind = 2", Long.class, id);
        intervene(id, ProcessInstanceIntervention.InstanceTerminated, ProcessInstanceStatus.Running);
        consumer.consume(restart);

        assertEquals(1, slow.runs.get());
        assertEquals(List.of(ProcessTaskStatus.Restarted), taskStatuses(id));
        var notices = eventLog.getHistoryEvents(id, ProcessHistoryEventScope.ExecutionNotices, null, PageRequest.of(0, 20)).getContent();
        assertEquals(List.of("Ergebnis unbekannt"), notices.stream().map(ProcessInstanceEventLogDTO.Entry::title).toList());
        assertEquals(interrupted, notices.getFirst().processInstanceTaskId());
        assertEquals("{\"request\": \"Anfrage\"}", sql.queryForObject("select node_data::text from process_instance_tasks where id = ?", String.class, interrupted));
        finishCalls();
    }

    /** A data object that a script changes without a transaction stays changed, and the next attempt changes it again. */
    @Test
    void scriptsOutsideTheTransactionReadDataObjectsButDoNotChangeThem() throws Exception {
        sql.update("insert into data_object_schemas (key, name, description, id_gen, schema) values ('standorte', 'Standorte', '', '__UUID__', '{\"type\": 3, \"id\": \"root\", \"children\": []}')");
        sql.update("insert into data_object_items (schema_key, id, data) values ('standorte', 'a', '{\"name\": \"alt\"}')");
        var derivation = mock(ElementDerivationService.class);
        when(derivation.derive(any(ElementDerivationRequest.class))).thenAnswer(call -> DerivedRuntimeElementData.empty());
        var script = new DataObjectJavascriptV1(new DataObjectSchemaService(schemas),
                new DataObjectItemService(items, schemas, derivation, new AuthoredInputValueService(JsonMapperTestUtils.createMapper())));
        var rejected = new AtomicInteger();
        var read = new CopyOnWriteArrayList<String>();
        when(nodeService.deriveRuntimeConfiguration(any(), any(), any(), any(), any(), any())).thenAnswer(call -> {
            try (var engine = new JavascriptEngine(script)) {
                read.add(engine.evaluateCode(new JavascriptCode().setCode("_data_objects_v1.retrieve('standorte', 'a').name")).asString());
                for (var change : List.of("_data_objects_v1.create('standorte', {})", "_data_objects_v1.update('standorte', 'a', {})")) {
                    try {
                        engine.evaluateCode(new JavascriptCode().setCode(change));
                    } catch (JavascriptException exception) {
                        rejected.incrementAndGet();
                    }
                }
            }
            return new ProcessNodeService.ProcessConfigurationDetails<>(new Object(), DerivedRuntimeElementData.empty());
        });
        var id = startSlowCall();
        sql.update("update process_instance_tasks set started = now() - interval '1 hour' where process_instance_id = ?", id);
        otherBackend().checkExecutions();
        restarts.restartFailedInstance(id, userId, () -> {});
        consumer.consume(sql.queryForObject("select id from process_work_requests where process_instance_id = ? and kind = 2", Long.class, id));
        assertTrue(slow.entered.tryAcquire(5, TimeUnit.SECONDS));

        assertEquals(List.of("alt", "alt"), read);
        assertEquals(List.of("a {\"name\": \"alt\"}"), sql.queryForList("select id || ' ' || data::text from data_object_items", String.class));
        assertEquals(4, rejected.get());

        // Within the transaction of an element, the changes commit or roll back together with its result.
        deliver(instance(quickNodeId)).get(10, TimeUnit.SECONDS);
        assertEquals(4, rejected.get());
        assertEquals(2, sql.queryForObject("select count(*) from data_object_items where data::text not like '%alt%'", Integer.class));
        finishCalls();
    }

    /**
     * Scripts of a submitted form may change data, but the task can end while such a script waits for a response. The
     * change can also wait itself: for a value of the data object from another system or for the upload of the file. That
     * request passes the gate as well, so the change must not hold the lock of the instance yet.
     */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "_data_objects_v1.create('antraege', {}) | never",
            "_data_objects_v1.create('antraege', {}) | before",
            "_data_objects_v1.create('antraege', {}) | during",
            "_data_objects_v1.update('antraege', '1', {}) | never",
            "_data_objects_v1.update('antraege', '1', {}) | before",
            "_data_objects_v1.update('antraege', '1', {}) | during",
            "_attachments_v1.addAttachmentString(SET, 'notiz.txt', 'Notiz') | never",
            "_attachments_v1.addAttachmentString(SET, 'notiz.txt', 'Notiz') | before",
            "_attachments_v1.addAttachmentString(SET, 'notiz.txt', 'Notiz') | during"})
    void permittedScriptChangesAreNotStoredOnceTheTaskHasEnded(String change, String terminated) throws Exception {
        sql.update("insert into data_object_schemas (key, name, description, id_gen, schema) values ('antraege', 'Anträge', '', '__UUID__', '{\"type\": 3, \"id\": \"root\", \"children\": []}') on conflict do nothing");
        sql.update("insert into data_object_items (schema_key, id, data) values ('antraege', '1', '{\"name\": \"alt\"}') on conflict do nothing");
        Consumer<String> request = moment -> {
            if (moment.equals(terminated)) intervene(slow.lastInstanceId, ProcessInstanceIntervention.InstanceTerminated, ProcessInstanceStatus.Running);
        };
        when(templateHttp.get(any(), any())).thenAnswer(call -> {
            request.accept(call.<URI>getArgument(0).getPath().substring(1));
            return new HttpResponseImpl<>(200, "ok");
        });
        onUpload = () -> request.accept("during");
        var http = new HttpJavascriptV1(templateHttp);
        var derivation = mock(ElementDerivationService.class);
        when(derivation.derive(any(ElementDerivationRequest.class))).thenAnswer(call -> {
            try (var engine = new JavascriptEngine(http)) {
                engine.evaluateCode(new JavascriptCode().setCode("_http_v1.get('https://example.org/during', {})"));
            }
            return DerivedRuntimeElementData.empty();
        });
        var dataObjects = new DataObjectJavascriptV1(new DataObjectSchemaService(schemas),
                new DataObjectItemService(items, schemas, derivation, new AuthoredInputValueService(JsonMapperTestUtils.createMapper())));
        var files = new ProcessAttachmentSetJavascriptV1(new ProcessInstanceAttachmentSetService(attachmentSets), storedAttachments, instances, tasks);
        var changed = new CopyOnWriteArrayList<Boolean>();
        slow.storing = context -> {
            var set = attachmentSets.save(new ProcessInstanceAttachmentSetEntity().setDataKey("notizen").setName("Notizen").setProcessInstanceId(slow.lastInstanceId));
            try (var ignored = ScriptChangeGuard.allowChanges(); var engine = new JavascriptEngine(dataObjects, files, http)) {
                engine.evaluateCode(new JavascriptCode().setCode("_http_v1.get('https://example.org/before', {}); " + change.replace("SET", set.getId().toString())));
                changed.add(true);
            } catch (JavascriptException exception) {
                // The derivation of a form only records the error of a script.
                changed.add(false);
            } catch (Exception exception) {
                throw new AssertionError(exception);
            }
            assertThrows(ScriptChangeRejectedException.class, ScriptChangeGuard::requireChangesAllowed);
        };
        var id = startSlowCall();

        finishCalls();

        var stored = terminated.equals("never");
        assertEquals(List.of(stored), changed);
        assertEquals(List.of(stored ? ProcessTaskStatus.Completed : ProcessTaskStatus.Aborted), taskStatuses(id));
        // The other tests share the database and count all rows.
        var changedItems = sql.update("delete from data_object_items where schema_key = 'antraege' and data::text not like '%alt%'");
        sql.update("delete from data_object_items where schema_key = 'antraege'");
        assertEquals(stored ? 1 : 0, changedItems + attachmentRows.count());
        assertEquals(attachmentRows.count(), storedFiles.size());
    }

    /** There are three attempts, so after three lost acknowledgements only the fallback is left. */
    @ParameterizedTest
    @ValueSource(ints = {1, 3})
    void storedResultSurvivesALostCommitAcknowledgement(int lostAcknowledgements) throws Exception {
        var id = startSlowCall();
        slow.beforeOutcome = () -> commits.loseAcknowledgements(Thread.currentThread(), lostAcknowledgements);

        finishCalls();

        assertEquals(0, commits.remaining.get());
        assertEquals(1, slow.runs.get());
        assertEquals(List.of(ProcessTaskStatus.Completed), taskStatuses(id));
        assertEquals(ProcessInstanceStatus.Running, instanceStatus(id));
        assertEquals(1, pendingTransitions(id));
        assertEquals(List.of(), historyTitles(id));
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 3})
    void storedFailureIsReportedOnceAfterALostCommitAcknowledgement(int lostAcknowledgements) throws Exception {
        slow.failure = new ProcessNodeExecutionExceptionUnknown("Der Dienst ist nicht erreichbar.");
        var id = startSlowCall();
        slow.beforeOutcome = () -> commits.loseAcknowledgements(Thread.currentThread(), lostAcknowledgements);

        finishCalls();

        assertEquals(0, commits.remaining.get());
        assertEquals(List.of(ProcessTaskStatus.Failed), taskStatuses(id));
        assertEquals(ProcessInstanceStatus.Failed, instanceStatus(id));
        assertFalse(historyTitles(id).contains("Ausführung ohne Ergebnis beendet"));
        assertEquals(1, sql.queryForObject("select count(*) from process_instance_events where process_instance_id = ? and title = 'Prozessausführungsfehler'",
                Integer.class, id));
    }

    @Test
    void resultThatCannotBeStoredFailsTheTaskWithoutAnotherCall() throws Exception {
        var id = startSlowCall();
        when(edges.findByFromNodeIdAndViaPort(any(), any())).thenThrow(new IllegalStateException("unexpected"));

        finishCalls();

        assertEquals(1, slow.runs.get());
        assertEquals(List.of(ProcessTaskStatus.Failed), taskStatuses(id));
        assertEquals(ProcessInstanceStatus.Failed, instanceStatus(id));
        assertEquals(List.of("Das Ergebnis des Prozesselements „Element“ konnte nicht gespeichert werden. " + CHECK_EXTERNAL_ACTION), sql.queryForList(
                "select message from process_instance_events where process_instance_id = ? and details ->> 'executionNotice' = 'true'", String.class, id));
    }

    /** Only the element knows whether its action has taken place, so the storage error must not replace its message. */
    @Test
    void failureThatCannotBeStoredKeepsItsMessage() throws Exception {
        slow.failure = new ProcessNodeExecutionExceptionUnknown("Der Dienst ist nicht erreichbar.");
        var id = startSlowCall();
        var unexpected = new IllegalStateException("unexpected");
        doThrow(unexpected, unexpected, unexpected).doNothing().when(attachments).deleteAttachmentsOfAttempt(any());

        finishCalls();

        verify(attachments, times(4)).deleteAttachmentsOfAttempt(any());
        assertEquals(List.of(ProcessTaskStatus.Failed), taskStatuses(id));
        assertEquals(List.of("Der Dienst ist nicht erreichbar."), sql.queryForList(
                "select message from process_instance_events where process_instance_id = ? and title = 'Prozessausführungsfehler'", String.class, id));
    }

    /** Repeating to store such a response would only block an execution for a while and hide the reason from staff. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "text | Ant\0wort | | Das Ergebnis des Prozesselements „Element“ enthält ein NUL-Zeichen (\\u0000), das nicht gespeichert werden kann.",
            "json | {\"name\": \"\\u0000\"} | | Das Ergebnis des Prozesselements „Element“ enthält ein NUL-Zeichen (\\u0000), das nicht gespeichert werden kann.",
            "text | Antwort | stored.answer | Die Datenzuordnung „stored.answer“ für den Ausgangswert „processedResponse“ ist ungültig: "
                    + "Der Datenschlüssel erwartet ein Objekt, aber an dieser Stelle ist bereits ein Wert eines anderen Typs vorhanden.",
    })
    void responseThatCanNeverBeStoredFailsTheTaskAtOnce(String responseType, String body, String target, String message) throws Exception {
        worker.storeRetryDelays = List.of(Duration.ofMinutes(1));
        if (target != null) outputMappings = Map.of("processedResponse", target);
        var requested = new AtomicInteger();
        var config = runHttpElement(new HttpServiceProperties(), mock(AuthoredTargetHttpService.class,
                call -> ResponseEntity.ok((requested.incrementAndGet() == 1 ? body : "\"ok\"").getBytes(StandardCharsets.UTF_8))));
        config.httpMethod = "POST";
        config.url = "https://example.org/";
        config.responseConfig.responseBodyType = responseType;
        var id = instance(slowNodeId);

        assertTimeout(Duration.ofSeconds(30), () -> consumer.consumeExecution(startRequest(id)));

        assertEquals(List.of(ProcessTaskStatus.Failed), taskStatuses(id));
        assertEquals(ProcessInstanceStatus.Failed, instanceStatus(id));
        // An invalid mapping does not lose the response.
        assertEquals(target == null ? null : body, sql.queryForObject(
                "select node_data ->> 'processedResponse' from process_instance_tasks where process_instance_id = ?", String.class, id));
        assertEquals("POST", sql.queryForObject("select node_data -> 'request' ->> 'method' from process_instance_tasks where process_instance_id = ?", String.class, id));

        // The target system has answered, so it can have processed the request.
        outputMappings = Map.of();
        assertNoticeStaysAfterARestart(id, message + " " + CHECK_EXTERNAL_ACTION);
    }

    /** The mail server has accepted the mail, so running the task again sends it a second time. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "false | Das Ergebnis des Prozesselements „Element“ konnte nicht gespeichert werden.",
            "true | Die Datenzuordnung „stored.answer“ für den Ausgangswert „subject“ ist ungültig: "
                    + "Der Datenschlüssel erwartet ein Objekt, aber an dieser Stelle ist bereits ein Wert eines anderen Typs vorhanden.",
    })
    void sentMailWhoseResultCannotBeStoredKeepsTheAdviceAfterARestart(boolean invalidMapping, String message) throws Exception {
        var sent = new AtomicInteger();
        runElement("mail", sent::incrementAndGet);
        var next = edges.findByFromNodeIdAndViaPort(slowNodeId, "default");
        if (invalidMapping) {
            outputMappings = Map.of("subject", "stored.answer");
        } else {
            when(edges.findByFromNodeIdAndViaPort(any(), any())).thenThrow(new IllegalStateException("unexpected"));
        }
        var id = instance(slowNodeId);

        consumer.consumeExecution(startRequest(id));

        assertEquals(1, sent.get());
        assertEquals(List.of(ProcessTaskStatus.Failed), taskStatuses(id));
        assertEquals(ProcessInstanceStatus.Failed, instanceStatus(id));
        outputMappings = Map.of();
        doReturn(next).when(edges).findByFromNodeIdAndViaPort(any(), any());
        assertNoticeStaysAfterARestart(id, message + " " + CHECK_EXTERNAL_ACTION);
        assertEquals(2, sent.get());
    }

    private static List<ProcessNodeExecutionResult> rejectedResults() {
        var message = new CommunicationMessage.Builder().subject("Betreff").body("Inhalt").markdownBody("Inhalt").build();
        return List.of(
                new ProcessNodeExecutionResultInstanceCompleted(),
                new ProcessNodeExecutionResultTaskUpdated(),
                ProcessNodeExecutionResultTaskAssigned.of("unused").setProcessData(Map.of()),
                new ProcessNodeExecutionResultPaymentRequested("zahlung-1", "Stadtkasse").setProcessData(Map.of()),
                new ProcessNodeExecutionResultExternalCall(context -> ProcessNodeExecutionResultTaskCompleted.of("default")),
                ProcessNodeExecutionResultTaskAssigned.of("unused").setCommunicationRequest(new ProcessNodeExecutionResultCommunicationRequest("identity", message)),
                ProcessNodeExecutionResultTaskCompleted.of("default").setCommunicationRequest(new ProcessNodeExecutionResultCommunicationRequest("identity", message))
        );
    }

    @ParameterizedTest
    @MethodSource("rejectedResults")
    void rejectsResultsThatAreNotAllowedOutsideTheTransaction(ProcessNodeExecutionResult result) throws Exception {
        slow.result = result;
        var id = startSlowCall();
        makeFollowUpTask(id);

        finishCalls();

        assertEquals(List.of(ProcessTaskStatus.Failed), taskStatuses(id));
        assertEquals(ProcessInstanceStatus.Failed, instanceStatus(id));
        assertEquals("Das Prozesselement „Element“ hat kein verwertbares Ergebnis geliefert. Bitte wenden Sie sich an den technischen Support. " + CHECK_EXTERNAL_ACTION,
                sql.queryForObject("select message from process_instance_events where process_instance_id = ? and title = 'Prozessausführungsfehler'", String.class, id));
    }

    /** There are three attempts. A mail for an attempt that was not committed would name a task that nobody has to do. */
    @ParameterizedTest
    @ValueSource(ints = {0, 1, 3})
    void assigneeIsNotifiedOnceAndOnlyAfterTheCommit(int failedCommits) throws Exception {
        slow.result = ProcessNodeExecutionResultTaskAssigned.of(userId).setNodeData(new HashMap<>(Map.of("answer", 42)));
        slow.beforeOutcome = () -> commits.failCommits(Thread.currentThread(), failedCommits, () -> {});
        var id = startSlowCall();
        sql.update("update process_instances set initial_payload = '{\"changed\": true}' where id = ?", id);
        var notified = new CopyOnWriteArrayList<String>();
        doAnswer(call -> {
            // The mail service reads from the database, too.
            assertTrue(tasks.existsByProcessInstanceId(id));
            notified.add(call.<UserEntity>getArgument(1).getId() + " " + taskStatuses(id) + " " + canLock(id));
            return null;
        }).when(mails).sendAssigned(any(), any(), any(), any(), any(), any(), anyBoolean(), any());

        finishCalls();
        handler.finishAssignmentMails();

        assertEquals(0, commits.failing.get());
        assertEquals(1, slow.runs.get());
        if (failedCommits == 3) {
            assertEquals(List.of(), notified);
            assertEquals(List.of(ProcessTaskStatus.Failed), taskStatuses(id));
            assertEquals(ProcessInstanceStatus.Failed, instanceStatus(id));
        } else {
            assertEquals(List.of(userId + " [AwaitingStaff] true"), notified);
            assertEquals(List.of(ProcessTaskStatus.AwaitingStaff), taskStatuses(id));
            assertEquals(ProcessInstanceStatus.Running, instanceStatus(id));
            assertEquals("{\"changed\": true}", processData(id));
            assertEquals(List.of("Aufgabe zugewiesen"), historyTitles(id));
        }
        assertEquals(0, pendingTransitions(id));
    }

    @Test
    void failedNotificationIsRecordedAlthoughTheAssignmentIsAlreadyCommitted() throws Exception {
        slow.result = ProcessNodeExecutionResultTaskAssigned.of(userId);
        doThrow(new IllegalStateException("unavailable")).when(mails).sendAssigned(any(), any(), any(), any(), any(), any(), anyBoolean(), any());
        var id = startSlowCall();
        intervene(id, ProcessInstanceIntervention.InstanceLocked, ProcessInstanceStatus.Running);

        finishCalls();

        assertEquals(List.of(ProcessTaskStatus.AwaitingStaff), taskStatuses(id));
        assertEquals(ProcessInstanceStatus.Locked, instanceStatus(id));
        assertRecordsTheFailedNotification(id);
    }

    @Test
    void notificationsHoldNoConnectionsWhileTheMailServerIsSlow() throws Exception {
        slow.result = ProcessNodeExecutionResultTaskAssigned.of(userId);
        var sending = new CountDownLatch(4);
        var answer = new CountDownLatch(1);
        doAnswer(call -> {
            // The mail service reads from the database, too.
            tasks.count();
            sending.countDown();
            answer.await();
            throw new IllegalStateException("unavailable");
        }).when(mails).sendAssigned(any(), any(), any(), any(), any(), any(), anyBoolean(), any());
        var ids = List.of(startSlowCall(), startSlowCall(), startSlowCall(), startSlowCall());

        finishCalls();

        assertTrue(sending.await(5, TimeUnit.SECONDS));
        await().until(() -> pool.getHikariPoolMXBean().getActiveConnections() == 0);
        answer.countDown();
        for (var id : ids) {
            assertEquals(List.of(ProcessTaskStatus.AwaitingStaff), taskStatuses(id));
            assertRecordsTheFailedNotification(id);
        }
    }

    /** Staff can reassign or end the task as soon as it is committed. Their own notices would arrive before this one. */
    @ParameterizedTest
    @CsvSource({"unchanged, false, sent", "reassigned, false, dropped", "ended, false, dropped", "deleted, false, dropped",
            "reassigned and back, false, dropped", "removed and assigned again, false, dropped", "assigned to the same person, false, sent",
            "unchanged, true, sent", "assigned back, true, dropped", "assigned back and away, true, dropped"})
    void outdatedNotificationIsDropped(String change, boolean removal, String expected) throws Exception {
        var otherUser = UUID.randomUUID().toString();
        sql.update("insert into users (id, first_name, last_name) values (?::uuid, 'Max', 'Muster')", otherUser);
        when(users.retrieve(otherUser)).thenReturn(Optional.of(new UserEntity().setId(otherUser).setFullName("Max Muster")));
        slow.result = ProcessNodeExecutionResultTaskAssigned.of(userId);
        var preparing = new CountDownLatch(1);
        var resume = new CountDownLatch(1);
        var results = new LinkedBlockingQueue<String>();
        Answer<Void> notice = call -> {
            preparing.countDown();
            resume.await();
            try {
                ExternalRequestGuard.dispatch(() -> results.add("sent"));
            } catch (ExternalRequestGuard.RefusedException exception) {
                results.add("dropped");
                throw exception;
            }
            return null;
        };
        if (removal) {
            doAnswer(notice).when(mails).sendUnassigned(any(), any(), any(), any(), any(), any());
        } else {
            doAnswer(notice).when(mails).sendAssigned(any(), any(), any(), any(), any(), any(), anyBoolean(), any());
        }
        var id = startSlowCall();
        if (removal) sql.update("update process_instance_tasks set assigned_user_id = ?::uuid where process_instance_id = ?", otherUser, id);

        finishCalls();
        assertTrue(preparing.await(5, TimeUnit.SECONDS));
        switch (change) {
            case "reassigned", "assigned back" -> sql.update("update process_instance_tasks set assigned_user_id = ?::uuid where process_instance_id = ?", otherUser, id);
            // The assignee is the same again, but the person has got newer notices about these changes.
            case "reassigned and back" -> recordAssignments(id, "Zuweisung der Aufgabe geändert", otherUser, userId);
            case "removed and assigned again" -> {
                recordAssignments(id, "Aufgabenzuweisung automatisch aufgehoben", userId);
                recordAssignments(id, "Aufgabe zugewiesen", userId);
            }
            case "assigned to the same person" -> recordAssignments(id, "Zuweisung der Aufgabe geändert", userId);
            case "assigned back and away" -> recordAssignments(id, "Zuweisung der Aufgabe geändert", otherUser, userId);
            case "ended" -> intervene(id, ProcessInstanceIntervention.InstanceTerminated, ProcessInstanceStatus.Running);
            case "deleted" -> sql.update("delete from process_instances where id = ?", id);
            default -> { }
        }
        resume.countDown();

        assertEquals(expected, results.poll(5, TimeUnit.SECONDS));
        handler.finishAssignmentMails();
        assertEquals(0, sql.queryForObject("select count(*) from process_instance_events where process_instance_id = ? and title = 'E-Mail-Benachrichtigung nicht versendet'", Integer.class, id));
    }

    private void recordAssignments(long id, String title, String... assignees) {
        var log = new ProcessNodeExecutionLoggerFactory(events, null).create(id, tasks.findAllByProcessInstanceId(id).getFirst().getId(), null, null);
        for (var assignee : assignees) {
            log.logf(ProcessNodeExecutionLogLevel.Info, false, true, true, assignee, null, null, title, Map.of(), "Zuweisung");
        }
    }

    /** Staff can change the deadline while the mail is prepared, also after the assignee has already got theirs. */
    @Test
    void noticeNamesTheDeadlineThatAppliesWhenItIsSent() throws Exception {
        var sent = new CopyOnWriteArrayList<String>();
        var changes = new HashSet<Integer>();
        var id = notifyWithRealService(call -> {
            Map<String, Object> data = call.getArgument(4);
            // Changes once before the mail to the assignee is sent and once before the one to the deputy.
            if (changes.add(sent.size())) {
                sql.update("update process_instance_tasks set deadline = ?::timestamptz, deadline_key = 'review' where assigned_user_id = ?",
                        "2030-04-0%d 10:00:00+00".formatted(changes.size()), userId);
            }
            return ExternalRequestGuard.dispatch(() -> sent.add(data.get("title") + " " + data.get("deadlineLabel")));
        });

        assertEquals(List.of("Ihnen wurde eine Aufgabe zugewiesen 01.04.2030 12:00", "In Vertretung: Aufgabe zugewiesen 02.04.2030 12:00"), sent);
        assertEquals(0, sql.queryForObject("select count(*) from process_instance_events where process_instance_id = ? and title = 'E-Mail-Benachrichtigung nicht versendet'", Integer.class, id));
    }

    /** The copy for the deputy is outdated by then. That must not hide that the assignee was not notified. */
    @Test
    void failedNotificationIsRecordedOnceIfTheCopyForADeputyIsOutdated() throws Exception {
        var id = notifyWithRealService(call -> {
            if (call.getArgument(1).equals(userId)) {
                sql.update("update process_instance_tasks set status = ? where assigned_user_id = ?", ProcessTaskStatus.Completed.getDatabaseValue(), userId);
                throw new MessagingException("unavailable");
            }
            return ExternalRequestGuard.dispatch(() -> true);
        });

        assertRecordsTheFailedNotification(id);
    }

    /** Assigns a task to a person with a deputy. The answer replaces the mail server for both of them. */
    private long notifyWithRealService(Answer<Boolean> mailServer) throws Exception {
        var mailService = mock(MailService.class);
        when(mailService.sendMailToUser(any(), anyString(), any(), any(), any())).thenAnswer(mailServer);
        when(mailService.sendMailToUser(any(), any(UserEntity.class), any(), any(), any())).thenAnswer(mailServer);
        var processes = mock(ProcessService.class);
        when(processes.retrieve(processId)).thenReturn(Optional.of(new ProcessEntity().setId(processId).setDepartmentId(1)));
        var departments = mock(DepartmentService.class);
        when(departments.retrieve(1)).thenReturn(Optional.of(new DepartmentEntity().setId(1)));
        var deputies = mock(UserDeputyService.class);
        when(deputies.findActiveDeputies(Set.of(userId))).thenReturn(Map.of(userId, List.of(new UserEntity().setId("deputy"))));
        var service = new ProcessTaskMailService(mailService, processes, departments, deputies);
        doAnswer(call -> {
            service.sendAssigned(call.getArgument(0), call.getArgument(1), call.getArgument(2), call.getArgument(3), call.getArgument(4),
                    call.getArgument(5), call.getArgument(6), call.getArgument(7));
            return null;
        }).when(mails).sendAssigned(any(), any(), any(), any(), any(), any(), anyBoolean(), any());
        slow.result = ProcessNodeExecutionResultTaskAssigned.of(userId);
        var id = startSlowCall();
        finishCalls();
        handler.finishAssignmentMails();
        return id;
    }

    /** Another thread records the failure. */
    private void assertRecordsTheFailedNotification(long id) {
        await().untilAsserted(() -> assertEquals(List.of("Die E-Mail-Benachrichtigung für die zugewiesene Aufgabe an „Erika Muster“ konnte nicht versendet werden."),
                sql.queryForList("select message from process_instance_events where process_instance_id = ? and title = 'E-Mail-Benachrichtigung nicht versendet' and level = ? and is_history_relevant",
                        String.class, id, ProcessNodeExecutionLogLevel.Warn.ordinal())));
    }

    /** The assignee can continue while the notification is still being sent, and the history shows the latest error of a failed task as its reason. */
    @Test
    void failedNotificationIsNotShownAsTheReasonOfATaskThatFailedMeanwhile() throws Exception {
        slow.result = ProcessNodeExecutionResultTaskAssigned.of(userId);
        doAnswer(call -> {
            ProcessInstanceTaskEntity task = call.getArgument(3);
            sql.update("update process_instance_tasks set status = ? where id = ?", ProcessTaskStatus.Failed.getDatabaseValue(), task.getId());
            new ProcessNodeExecutionLoggerFactory(events, null).create(task.getProcessInstanceId(), task.getId(), null, null)
                    .logException(new ProcessNodeExecutionExceptionUnknown("Das Dokument konnte nicht geprüft werden."));
            throw new IllegalStateException("unavailable");
        }).when(mails).sendAssigned(any(), any(), any(), any(), any(), any(), anyBoolean(), any());
        var id = startSlowCall();

        finishCalls();

        assertRecordsTheFailedNotification(id);
        assertEquals(List.of("Das Dokument konnte nicht geprüft werden."), sql.queryForList(
                "select message from process_instance_events where process_instance_id = ? and process_instance_task_id is not null and level = ?",
                String.class, id, ProcessNodeExecutionLogLevel.Error.ordinal()));
    }

    /** Staff can continue with an assigned task as soon as it is committed, so before the next attempt to store it. */
    @ParameterizedTest
    @CsvSource({"InProgress,1", "Completed,1", "Failed,1", "Restarted,1", "Aborted,1", "DeadlineExceeded,1", "AwaitingPayment,1",
            "InProgress,3", "Completed,3", "Failed,3", "Aborted,3"})
    void assignedTaskThatMovedOnAfterALostCommitAcknowledgementIsLeftAlone(ProcessTaskStatus next, int lostAcknowledgements) throws Exception {
        slow.result = ProcessNodeExecutionResultTaskAssigned.of(userId);
        slow.storing = this::storeAttachment;
        var id = startSlowCall();
        slow.beforeOutcome = () -> commits.afterNextCommit(Thread.currentThread(), () -> {
            sql.update("update process_instance_tasks set status = ? where process_instance_id = ?", next.getDatabaseValue(), id);
            commits.loseAcknowledgements(Thread.currentThread(), lostAcknowledgements - 1);
            throw new TransactionSystemException("Acknowledgement lost");
        });

        finishCalls();

        assertEquals(0, commits.remaining.get());
        assertEquals(List.of(next), taskStatuses(id));
        assertEquals(ProcessInstanceStatus.Running, instanceStatus(id));
        assertEquals(1, attachmentRows.count());
        assertEquals(List.of("Aufgabe zugewiesen"), historyTitles(id));
        assertEquals(0, sql.queryForObject("select count(*) from process_instance_events where process_instance_id = ? and title = 'Prozessausführungsfehler'", Integer.class, id));
    }

    /** The status alone looks the same as if the outcome had been stored and the task had moved on. */
    @ParameterizedTest
    @CsvSource({"Aborted,false", "Failed,false", "Restarted,false", "Aborted,true", "Failed,true", "Restarted,true"})
    void outcomeIsDiscardedIfTheTaskEndsAfterAnAttemptThatWasRolledBack(ProcessTaskStatus end, boolean failure) throws Exception {
        if (failure) slow.failure = new ProcessNodeExecutionExceptionUnknown("Der Dienst ist nicht erreichbar.");
        slow.result = ProcessNodeExecutionResultTaskAssigned.of(userId);
        slow.storing = this::storeAttachment;
        var id = startSlowCall();
        slow.beforeOutcome = () -> commits.failCommits(Thread.currentThread(), 1, () ->
                sql.update("update process_instance_tasks set status = ? where process_instance_id = ?", end.getDatabaseValue(), id));

        finishCalls();

        assertEquals(List.of(end), taskStatuses(id));
        assertEquals(0, attachmentRows.count());
        assertEquals(List.of(failure ? "Ausführung ohne Ergebnis beendet" : "Ergebnis nicht übernommen", "Anlage zur Löschung vorgemerkt"), historyTitles(id));
    }

    /** A form passes its data on as the first process data. There is no earlier data that it could overwrite. */
    @Test
    void firstTaskReturnsTheFirstProcessData() throws Exception {
        slow.returnCopyOfInput = true;
        var id = startSlowCall();

        finishCalls();

        assertEquals(List.of(ProcessTaskStatus.Completed), taskStatuses(id));
        assertEquals("{\"copy\": \"read before the call\"}", processData(id));
    }

    /** There are three attempts to store the result. The message cannot be taken back, so it is only sent by the first. */
    @ParameterizedTest
    @CsvSource({"0,0", "1,0", "2,0", "3,0", "0,1", "0,3"})
    void paymentIsRequestedAndItsMessageSentOnce(int failedCommits, int lostAcknowledgements) throws Exception {
        slow.paymentKey = "zahlung-1";
        slow.result = paymentRequested();
        slow.beforeOutcome = () -> {
            commits.failCommits(Thread.currentThread(), failedCommits, () -> {});
            commits.loseAcknowledgements(Thread.currentThread(), lostAcknowledgements);
        };
        var id = startSlowCall();

        finishCalls();

        assertEquals(0, commits.failing.get());
        assertEquals(0, commits.remaining.get());
        verify(communication, times(1)).sendMessageToEmail(anyString(), any());
        if (failedCommits == 3) {
            assertEquals(List.of(ProcessTaskStatus.Failed), taskStatuses(id));
            assertEquals(ProcessInstanceStatus.Failed, instanceStatus(id));
            assertEquals(List.of("Nachricht versendet", "Nachricht trotz Fehler versendet", "Zahlung prüfen"), historyTitles(id));
            assertNotice(id, "Nachricht trotz Fehler versendet", "noch einmal versendet");
            assertNotice(id, "Zahlung prüfen", "mit der Request-ID „anfrage-1“");
        } else {
            assertEquals(List.of(ProcessTaskStatus.AwaitingPayment), taskStatuses(id));
            assertEquals(ProcessInstanceStatus.Running, instanceStatus(id));
            assertEquals(List.of("Nachricht versendet", "Zahlung angefordert"), historyTitles(id));
            assertEquals("zahlung-1", storedPaymentKey(id));
        }
        assertEquals(0, resumeRequests(id));
    }

    /** The recipient may have got the message before the error, so every further attempt only stores the failure. */
    @ParameterizedTest
    @CsvSource({"0,0", "1,0", "2,0", "3,0", "0,1", "0,3"})
    void failedPaymentMessageIsNotSentAgainIfItsFailureCannotBeStored(int failedCommits, int lostAcknowledgements) throws Exception {
        doThrow(new CommunicationException("unavailable")).when(communication).sendMessageToEmail(anyString(), any());
        slow.paymentKey = "zahlung-1";
        slow.result = paymentRequested();
        slow.beforeOutcome = () -> {
            commits.failCommits(Thread.currentThread(), failedCommits, () -> {});
            commits.loseAcknowledgements(Thread.currentThread(), lostAcknowledgements);
        };
        var id = startSlowCall();

        finishCalls();

        assertEquals(0, commits.failing.get());
        assertEquals(0, commits.remaining.get());
        verify(communication, times(1)).sendMessageToEmail(anyString(), any());
        assertEquals(List.of(ProcessTaskStatus.Failed), taskStatuses(id));
        assertEquals(ProcessInstanceStatus.Failed, instanceStatus(id));
        assertEquals(List.of("Zahlung prüfen"), historyTitles(id));
        assertNotice(id, "Prozessausführungsfehler", CHECK_EXTERNAL_ACTION);
        assertEquals(0, resumeRequests(id));
    }

    /** The connection can already be broken when the unusable result of the action is rolled back. */
    @Test
    void failedMessageOfAStaffActionIsNotSentAgainIfTheRollbackFails() throws Exception {
        doThrow(new CommunicationException("unavailable")).when(communication).sendMessageToEmail(anyString(), any());
        slow.staffCall = context -> {
            commits.failNextRollback(Thread.currentThread());
            return paymentRequested();
        };
        var id = staffTask();

        assertAdvisesStaff(failureOf(send(id)), CHECK_EXTERNAL_ACTION);

        assertNull(commits.rollbackFailure.get());
        verify(communication, times(1)).sendMessageToEmail(anyString(), any());
        assertEquals(List.of(ProcessTaskStatus.AwaitingStaff), taskStatuses(id));
        assertNotice(id, "Prozessausführungsfehler", CHECK_EXTERNAL_ACTION);
    }

    @Test
    void paymentKeyIsStoredBeforeTheCallAndSurvivesReportedSteps() throws Exception {
        slow.paymentKey = "zahlung-1";
        slow.onCall = () -> assertEquals("zahlung-1", storedPaymentKey(slow.lastInstanceId));
        slow.failure = new ProcessNodeExecutionExceptionUnknown("Der Zahlungsanbieter ist nicht erreichbar.");
        var id = startSlowCall();
        assertTrue(runtimeData(id).getFirst().contains("WaitingForAiProvider"));
        assertEquals("zahlung-1", storedPaymentKey(id));

        finishCalls();

        assertEquals(1, slow.calls.get());
        assertEquals(List.of(ProcessTaskStatus.Failed), taskStatuses(id));
        // A notification of the provider and the next attempt find the payment by this key.
        assertEquals("zahlung-1", storedPaymentKey(id));
        assertNotice(id, "Zahlung prüfen", "mit der Request-ID „anfrage-1“");
    }

    /** The notification cannot resume the task while it executes, and nobody would send another one. */
    @ParameterizedTest
    @EnumSource(value = XBezahldienstStatus.class, names = {"INITIAL", "PAYED", "CANCELED"})
    void taskContinuesAtOnceIfThePaymentEndedDuringTheCall(XBezahldienstStatus status) throws Exception {
        var information = new XBezahldienstePaymentInformation();
        information.setStatus(status);
        when(paymentRows.findById("zahlung-1")).thenReturn(Optional.of(new PaymentTransactionEntity().setPaymentInformation(information)));
        slow.result = paymentRequested();
        var id = startSlowCall();

        finishCalls();

        assertEquals(List.of(ProcessTaskStatus.AwaitingPayment), taskStatuses(id));
        assertEquals(status == XBezahldienstStatus.INITIAL ? 0 : 1, resumeRequests(id));
        // Nobody is asked to pay what is already paid or cancelled.
        verify(communication, times(status == XBezahldienstStatus.INITIAL ? 1 : 0)).sendMessageToEmail(anyString(), any());
        assertEquals(status == XBezahldienstStatus.INITIAL ? List.of("Nachricht versendet", "Zahlung angefordert") : List.of("Zahlung angefordert"),
                historyTitles(id));
    }

    /** The attempt failed after its result was stored, e.g. because the payment was cancelled. */
    @Test
    void restartReplacesTheAttachmentsOfThePreviousAttempt() throws Exception {
        slow.storing = this::storeAttachment;
        slow.result = paymentRequested();
        var id = startSlowCall();
        await().until(() -> {
            slow.answer.countDown();
            return taskStatuses(id).equals(List.of(ProcessTaskStatus.AwaitingPayment));
        });
        sql.update("update process_instance_tasks set status = ? where process_instance_id = ?", ProcessTaskStatus.Failed.getDatabaseValue(), id);
        sql.update("update process_instances set status = ? where id = ?", ProcessInstanceStatus.Failed.ordinal(), id);
        assertEquals(1, attachmentRows.count());
        var previous = taskId(id);
        assertTrue(tasks.findFirstByRestartForTaskIdOrderByIdDesc(previous).isEmpty());
        assertTrue(attachmentRows.existsByProcessInstanceTaskIdAndRemovedAtIsNull(previous));

        restarts.restartFailedInstance(id, userId, () -> {});
        consumer.consume(sql.queryForObject("select id from process_work_requests where process_instance_id = ? and kind = 2", Long.class, id));
        finishCalls();

        assertEquals(List.of(ProcessTaskStatus.Restarted, ProcessTaskStatus.AwaitingPayment), taskStatuses(id));
        var current = taskId(id);
        assertEquals(List.of(current), attachmentRows.findAll().stream().map(ProcessInstanceAttachmentEntity::getProcessInstanceTaskId).toList());
        assertEquals(current, tasks.findFirstByRestartForTaskIdOrderByIdDesc(previous).orElseThrow().getId());
        assertFalse(attachmentRows.existsByProcessInstanceTaskIdAndRemovedAtIsNull(previous));
        assertTrue(attachmentRows.existsByProcessInstanceTaskIdAndRemovedAtIsNull(current));
        sql.update("update process_instance_attachments set removed_at = now() where process_instance_task_id = ?", current);
        assertFalse(attachmentRows.existsByProcessInstanceTaskIdAndRemovedAtIsNull(current));
        // If a task was restarted twice, the attempt created last is the current one, whatever its start.
        sql.update("insert into process_instance_tasks (access_key, process_instance_id, process_id, process_version, process_node_id, status, started, restart_for_task_id) "
                + "select gen_random_uuid()::text, process_instance_id, process_id, process_version, process_node_id, status, started - interval '1 day', restart_for_task_id "
                + "from process_instance_tasks where id = ?", current);
        assertEquals(taskId(id), tasks.findFirstByRestartForTaskIdOrderByIdDesc(previous).orElseThrow().getId());
    }

    /** This is the only sign that both payments are paid, so staff must see it although the paid attempt is hidden. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void lateEarlierPaymentIsShownBeforeAndAfterTheNewAttemptStarts(boolean replacementStarted) throws Exception {
        slow.result = paymentRequested();
        var id = startSlowCall();
        slow.answer.countDown();
        await().until(() -> taskStatuses(id).equals(List.of(ProcessTaskStatus.AwaitingPayment)));
        sql.update("update process_instance_tasks set status = ? where process_instance_id = ?", ProcessTaskStatus.Failed.getDatabaseValue(), id);
        sql.update("update process_instances set status = ? where id = ?", ProcessInstanceStatus.Failed.ordinal(), id);
        restarts.restartFailedInstance(id, userId, () -> {});
        var restart = sql.queryForObject("select id from process_work_requests where process_instance_id = ? and kind = 2", Long.class, id);
        if (replacementStarted) {
            slow.result = new ProcessNodeExecutionResultPaymentRequested("zahlung-2", "Stadtkasse")
                    .setRuntimeData(new HashMap<>(Map.of(PaymentTaskRuntimeDataKeys.PAYMENT_TRANSACTION_KEY, "zahlung-2")));
            consumer.consume(restart);
            finishCalls();
            assertEquals(List.of(ProcessTaskStatus.Restarted, ProcessTaskStatus.AwaitingPayment), taskStatuses(id));
        }
        var information = new XBezahldienstePaymentInformation();
        information.setStatus(XBezahldienstStatus.PAYED);
        var request = new XBezahldienstePaymentRequest();
        request.setRequestId("anfrage-1");
        var listener = new FormPaymentTransactionChangeListener(tasks, requestService, new ProcessNodeExecutionLoggerFactory(events, null), instances);

        new TransactionTemplate(transactions).executeWithoutResult(status -> assertDoesNotThrow(() -> listener.onChange(
                new PaymentTransactionEntity().setKey("zahlung-1").setPaymentRequest(request).setPaymentInformation(information))));

        assertNotice(id, "Zahlung für beendete Aufgabe eingegangen", "mit der Request-ID „anfrage-1“");
        assertEquals(0, resumeRequests(id));
        var scope = replacementStarted ? ProcessHistoryEventScope.Task : ProcessHistoryEventScope.ExecutionNotices;
        var shown = eventLog.getHistoryEvents(id, scope, replacementStarted ? taskId(id) : null, PageRequest.of(0, 20));
        assertTrue(shown.stream().anyMatch(event -> event.title().equals("Zahlung für beendete Aufgabe eingegangen")));
    }

    /** The task waited for staff for days, so its start says nothing about whether the call is interrupted. */
    @Test
    void staffActionWaitsWithoutAConnectionOrLockAndNobodyElseCanChangeTheTask() throws Exception {
        slow.result = paymentRequested();
        var id = staffTask();
        var sending = send(id);
        assertTrue(slow.entered.tryAcquire(5, TimeUnit.SECONDS));

        await().until(() -> pool.getHikariPoolMXBean().getActiveConnections() == 0);
        assertTrue(canLock(id));
        assertEquals(List.of(ProcessTaskStatus.Executing), taskStatuses(id));
        otherBackend().checkExecutions();
        assertEquals(List.of(ProcessTaskStatus.Executing), taskStatuses(id));
        assertFalse(sending.isDone());

        var second = assertThrows(ResponseException.class, () -> staffView.update(null, id, taskId(id), "{}", null, null, "send", null));
        assertEquals(HttpStatus.CONFLICT, second.getStatus());
        var reassignment = assertThrows(ResponseException.class, () -> execution.executeOnOpenTask(id, taskId(id), () -> {}, () -> null));
        assertEquals(HttpStatus.CONFLICT, reassignment.getStatus());

        slow.answer.countDown();
        sending.get(10, TimeUnit.SECONDS);
        assertEquals(1, slow.runs.get());
        assertFalse(slow.sawTransaction);
        assertEquals(List.of(ProcessTaskStatus.AwaitingPayment), taskStatuses(id));
        assertEquals(ProcessInstanceStatus.Running, instanceStatus(id));
        assertEquals(List.of("Nachricht versendet", "Zahlung angefordert"), historyTitles(id));
        assertEquals(List.of(userId), sql.queryForList(
                "select distinct triggering_user_id::text from process_instance_events where process_instance_id = ? and is_history_relevant", String.class, id));
    }

    /** The provider can have created the payment in each case, so a repetition must not create another one on its own. */
    @ParameterizedTest
    @ValueSource(strings = {"provider", "provider while locked", "provider without status", "message", "unexpected"})
    void failedStaffActionReturnsTheTaskWithItsInputs(String failure) throws Exception {
        var outcomeKnown = !failure.startsWith("provider");
        var definition = mock(PaymentProviderDefinition.class);
        when(definition.createPaymentRequest(any(), any(), any(), anyString())).thenAnswer(call -> {
            var request = new XBezahldienstePaymentRequest();
            request.setRandomRequestId();
            return request;
        });
        when(definition.initiatePayment(any(), any(), any())).thenAnswer(call -> {
            slow.entered.release();
            awaitLatch(slow.answer);
            if (failure.endsWith("without status")) return paymentAnswer(null);
            if (!outcomeKnown) throw new PaymentException("Der Zahlungsanbieter ist nicht erreichbar.");
            return paymentAnswer(XBezahldienstStatus.INITIAL);
        });
        var requestPayment = requestPayment(paymentProvider(), definition);
        var message = paymentRequested().getCommunicationRequest();
        slow.staffCall = context -> {
            var result = requestPayment.run(context).setCommunicationRequest(message);
            if (failure.equals("unexpected")) throw new IllegalStateException("unexpected");
            return result;
        };
        if (failure.equals("message")) {
            doThrow(new CommunicationException("unavailable")).when(communication).sendMessageToEmail(anyString(), any());
        }
        var id = staffTask();
        var sending = send(id);
        assertTrue(slow.entered.tryAcquire(5, TimeUnit.SECONDS));
        var payment = storedPayments.findById(storedPaymentKey(id)).orElseThrow();
        var requestId = payment.getPaymentRequest().getRequestId();
        var locked = failure.endsWith("locked");
        if (locked) intervene(id, ProcessInstanceIntervention.InstanceLocked, ProcessInstanceStatus.Running);

        slow.answer.countDown();
        if (failure.equals("message")) {
            // The connection can break after the server has accepted the message.
            assertAdvisesStaff(failureOf(sending), CHECK_EXTERNAL_ACTION);
        } else {
            assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, failureOf(sending).getStatus());
        }

        assertEquals(List.of(ProcessTaskStatus.AwaitingStaff), taskStatuses(id));
        assertEquals(locked ? ProcessInstanceStatus.Locked : ProcessInstanceStatus.Running, instanceStatus(id));
        // Of what the call recorded, only the payment stays.
        var returned = tasks.findById(taskId(id)).orElseThrow();
        assertEquals(Map.of("inputs", "Entwurf", PaymentTaskRuntimeDataKeys.PAYMENT_TRANSACTION_KEY, payment.getKey(),
                PaymentTaskRuntimeDataKeys.PAYMENT_REQUEST_ID, requestId), returned.getRuntimeData());
        assertNotice(id, "Zahlung prüfen", "mit der Request-ID „" + requestId + "“");
        assertEquals(1, sql.queryForObject("select count(*) from process_instance_events where process_instance_id = ? and title = 'Prozessausführungsfehler'", Integer.class, id));

        if (locked) return;
        // The payment changed during the call, so its notification still asks to resume the task.
        new TransactionTemplate(transactions).executeWithoutResult(status -> requestService.enqueueResume(id, taskId(id)));
        consumer.consume(sql.queryForObject("select id from process_work_requests where process_instance_id = ? and kind = 3", Long.class, id));
        assertEquals(0, resumeRequests(id));
        assertEquals(List.of(ProcessTaskStatus.AwaitingStaff), taskStatuses(id));
        assertEquals(ProcessInstanceStatus.Running, instanceStatus(id));

        if (failure.equals("message")) {
            // The payment exists already, so this time the message is the only external action.
            assertAdvisesStaff(failureOf(send(id)), CHECK_EXTERNAL_ACTION);
            assertEquals(List.of(ProcessTaskStatus.AwaitingStaff), taskStatuses(id));
            verify(communication, times(2)).sendMessageToEmail(anyString(), any());
        }

        reset(communication);
        slow.staffCall = context -> requestPayment.run(context).setCommunicationRequest(message);
        if (!outcomeKnown) {
            assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, failureOf(send(id)).getStatus());
            assertEquals(List.of(ProcessTaskStatus.AwaitingStaff), taskStatuses(id));
            verify(definition, times(1)).initiatePayment(any(), any(), any());
            verify(communication, never()).sendMessageToEmail(anyString(), any());

            // The element removes the reference once staff have confirmed that they checked the payment.
            sql.update("update process_instance_tasks set runtime_data = '{}' where id = ?", taskId(id));
            doReturn(paymentAnswer(XBezahldienstStatus.INITIAL)).when(definition).initiatePayment(any(), any(), any());
        }
        send(id).get(10, TimeUnit.SECONDS);

        assertEquals(List.of(ProcessTaskStatus.AwaitingPayment), taskStatuses(id));
        verify(definition, times(outcomeKnown ? 1 : 2)).initiatePayment(any(), any(), any());
        assertEquals(outcomeKnown, payment.getKey().equals(storedPaymentKey(id)));
        verify(communication, times(1)).sendMessageToEmail(anyString(), any());
    }

    private static XBezahldienstePaymentTransaction paymentAnswer(XBezahldienstStatus status) {
        var information = new XBezahldienstePaymentInformation();
        information.setStatus(status);
        var answer = new XBezahldienstePaymentTransaction();
        answer.setPaymentInformation(information);
        return answer;
    }

    @Test
    void staffActionFinishesWhileTheInstanceIsLocked() throws Exception {
        slow.result = paymentRequested();
        var id = staffTask();
        var sending = send(id);
        assertTrue(slow.entered.tryAcquire(5, TimeUnit.SECONDS));
        intervene(id, ProcessInstanceIntervention.InstanceLocked, ProcessInstanceStatus.Running);

        slow.answer.countDown();
        sending.get(10, TimeUnit.SECONDS);

        assertEquals(ProcessInstanceStatus.Locked, instanceStatus(id));
        assertEquals(List.of(ProcessTaskStatus.AwaitingPayment), taskStatuses(id));
    }

    /** Staff decide on the deadline of the executing task, although nobody can change the task itself. */
    @Test
    void staffCanUnlockTheInstanceDuringAStaffActionWithADeadline() throws Exception {
        slow.result = paymentRequested();
        var id = staffTask();
        sql.update("update process_instance_tasks set deadline = now() + interval '1 day', deadline_key = 'processing' where process_instance_id = ?", id);
        var sending = send(id);
        assertTrue(slow.entered.tryAcquire(5, TimeUnit.SECONDS));
        intervene(id, ProcessInstanceIntervention.InstanceLocked, ProcessInstanceStatus.Running);

        intervene(id, ProcessInstanceIntervention.InstanceUnlocked, ProcessInstanceStatus.Locked,
                new ProcessInstanceInterventionRequest.DeadlineChange(taskId(id), deadline(id), ProcessInstanceInterventionRequest.Strategy.Keep, null, false));
        assertEquals(ProcessInstanceStatus.Running, instanceStatus(id));
        assertEquals(List.of(ProcessTaskStatus.Executing), taskStatuses(id));

        slow.answer.countDown();
        sending.get(10, TimeUnit.SECONDS);
        assertEquals(List.of(ProcessTaskStatus.AwaitingPayment), taskStatuses(id));
    }

    /** The payment request arrives while the unlock dialog is open and starts the next phase of the same task. */
    @Test
    void unlockRejectsADecisionOnADeadlineThatTheStaffActionHasReplaced() throws Exception {
        slow.result = paymentRequested().setNewDeadlineKey("payment");
        var id = staffTask();
        sql.update("update process_instance_tasks set deadline = now() + interval '1 day', deadline_key = 'dispatch', deadline_strict = true where process_instance_id = ?", id);
        var sending = send(id);
        assertTrue(slow.entered.tryAcquire(5, TimeUnit.SECONDS));
        intervene(id, ProcessInstanceIntervention.InstanceLocked, ProcessInstanceStatus.Running);
        var shown = deadline(id);
        slow.answer.countDown();
        sending.get(10, TimeUnit.SECONDS);
        var current = deadline(id);

        var conflict = failureOf(startIntervention(id, ProcessInstanceIntervention.InstanceUnlocked, ProcessInstanceStatus.Locked, List.of(),
                List.of(new ProcessInstanceInterventionRequest.DeadlineChange(taskId(id), shown, ProcessInstanceInterventionRequest.Strategy.Set,
                        Instant.now().plusSeconds(3600), false))));

        assertEquals(HttpStatus.CONFLICT, conflict.getStatus());
        assertEquals(ProcessInstanceStatus.Locked, instanceStatus(id));
        assertEquals(current, deadline(id));
        intervene(id, ProcessInstanceIntervention.InstanceUnlocked, ProcessInstanceStatus.Locked,
                new ProcessInstanceInterventionRequest.DeadlineChange(taskId(id), current, ProcessInstanceInterventionRequest.Strategy.Keep, null, false));
        assertEquals(List.of(ProcessTaskStatus.AwaitingPayment), taskStatuses(id));
        assertEquals(current, deadline(id));
    }

    /** The next step starts at once, so the late result must neither send its message nor change the ended task. */
    @Test
    void confirmedExpiryOnUnlockEndsTheTaskDuringItsStaffAction() throws Exception {
        slow.paymentKey = "zahlung-1";
        slow.result = paymentRequested();
        var id = staffTask();
        var sending = send(id);
        assertTrue(slow.entered.tryAcquire(5, TimeUnit.SECONDS));
        intervene(id, ProcessInstanceIntervention.InstanceLocked, ProcessInstanceStatus.Running);
        // The action started in time.
        sql.update("update process_instance_tasks set deadline = now() - interval '1 minute', deadline_key = 'dispatch', deadline_strict = true where process_instance_id = ?", id);

        intervene(id, ProcessInstanceIntervention.InstanceUnlocked, ProcessInstanceStatus.Locked,
                new ProcessInstanceInterventionRequest.DeadlineChange(taskId(id), deadline(id), ProcessInstanceInterventionRequest.Strategy.Keep, null, true));
        assertEquals(ProcessInstanceStatus.Running, instanceStatus(id));
        assertEquals(List.of(ProcessTaskStatus.DeadlineExceeded), taskStatuses(id));

        slow.answer.countDown();
        assertEquals(HttpStatus.CONFLICT, failureOf(sending).getStatus());

        assertEquals(List.of(ProcessTaskStatus.DeadlineExceeded), taskStatuses(id));
        assertEquals("dispatch", sql.queryForObject("select deadline_key from process_instance_tasks where process_instance_id = ?", String.class, id));
        assertEquals(1, sql.queryForObject("select count(*) from process_work_requests where process_instance_id = ? and via_port = 'default'", Integer.class, id));
        assertNotice(id, "Zahlung prüfen", "mit der Request-ID „anfrage-1“");
        verify(communication, never()).sendMessageToEmail(anyString(), any());
    }

    /** Everything after the answer must wait for these changes. Under REPEATABLE READ, it would fail once they are committed. */
    @Test
    void paymentOfAStaffActionIsStoredAlthoughStaffLockTheInstanceDuringTheCall() throws Exception {
        var provider = paymentProvider();
        var id = staffTask();
        var changes = new CopyOnWriteArrayList<Future<?>>();
        var definition = mock(PaymentProviderDefinition.class);
        var request = new XBezahldienstePaymentRequest();
        request.setRandomRequestId();
        when(definition.createPaymentRequest(any(), any(), any(), anyString())).thenReturn(request);
        when(definition.initiatePayment(any(), any(), any())).thenAnswer(call -> {
            await().until(() -> pool.getHikariPoolMXBean().getActiveConnections() == 0);
            changes.add(changeUntilAwaited("update payment_transactions set payment_error = 'Abfrage fehlgeschlagen' where key = '" + storedPaymentKey(id) + "'"));
            changes.add(changeUntilAwaited("select id from process_instances where id = " + id + " for update",
                    "update process_instances set status = " + ProcessInstanceStatus.Locked.ordinal() + " where id = " + id));
            var information = new XBezahldienstePaymentInformation();
            information.setStatus(XBezahldienstStatus.INITIAL);
            var answer = new XBezahldienstePaymentTransaction();
            answer.setPaymentInformation(information);
            return answer;
        });
        slow.staffCall = requestPayment(provider, definition);

        send(id).get(20, TimeUnit.SECONDS);

        assertEquals(2, changes.size());
        for (var change : changes) change.get(10, TimeUnit.SECONDS);
        assertEquals(List.of(ProcessTaskStatus.AwaitingPayment), taskStatuses(id));
        assertEquals(ProcessInstanceStatus.Locked, instanceStatus(id));
        assertEquals(List.of("Zahlung angefordert"), historyTitles(id));
        var payment = storedPayments.findById(storedPaymentKey(id)).orElseThrow();
        assertEquals(XBezahldienstStatus.INITIAL, payment.getPaymentInformation().getStatus());
        assertEquals("Abfrage fehlgeschlagen", payment.getPaymentError());
    }

    /** The confirmation holds the lock when this attempt wants to reserve its payment, so only the state after it counts. */
    @Test
    void earlierPaymentConfirmedWhileTheNewOneIsReservedIsUsedInstead() throws Exception {
        var provider = paymentProvider();
        var id = staffTaskAfterAnOpenPayment(provider);
        var confirmation = new AtomicReference<Future<?>>();
        var definition = mock(PaymentProviderDefinition.class);
        when(definition.createPaymentRequest(any(), any(), any(), anyString())).thenAnswer(call -> {
            confirmation.set(changeUntilAwaited("update payment_transactions set payment_information = '{\"status\": \"PAYED\"}' where key = 'erste-zahlung-" + id + "'",
                    "select id from process_instances where id = " + id + " for update"));
            var request = new XBezahldienstePaymentRequest();
            request.setRandomRequestId();
            return request;
        });
        slow.staffCall = requestPayment(provider, definition);

        send(id).get(20, TimeUnit.SECONDS);

        confirmation.get().get(10, TimeUnit.SECONDS);
        verify(definition, never()).initiatePayment(any(), any(), any());
        verify(communication, never()).sendMessageToEmail(anyString(), any());
        assertEquals(List.of(ProcessTaskStatus.Restarted, ProcessTaskStatus.Completed), taskStatuses(id));
        // Nothing remains of the new payment, which staff would have to look for at the provider.
        assertEquals(List.of("erste-zahlung-" + id), sql.queryForList("select key from payment_transactions where payment_provider_key = ?", String.class, provider.getKey()));
        assertEquals(List.of(), sql.queryForList("select id from process_instance_tasks where id = ? and jsonb_exists(runtime_data, ?)",
                Long.class, taskId(id), PaymentTaskRuntimeDataKeys.PAYMENT_TRANSACTION_KEY));
    }

    /** The earlier payment is confirmed while the provider creates the new one, so nobody may be asked to pay that one. */
    @Test
    void nobodyIsAskedToPayAgainOnceAnEarlierPaymentIsConfirmedDuringTheCall() throws Exception {
        var provider = paymentProvider();
        var id = staffTaskAfterAnOpenPayment(provider);
        var definition = mock(PaymentProviderDefinition.class);
        var request = new XBezahldienstePaymentRequest();
        request.setRandomRequestId();
        when(definition.createPaymentRequest(any(), any(), any(), anyString())).thenReturn(request);
        when(definition.initiatePayment(any(), any(), any())).thenAnswer(call -> {
            sql.update("update payment_transactions set payment_information = '{\"status\": \"PAYED\"}' where key = 'erste-zahlung-" + id + "'");
            return paymentAnswer(XBezahldienstStatus.INITIAL);
        });
        var requestPayment = requestPayment(provider, definition);
        var message = paymentRequested().getCommunicationRequest();
        slow.staffCall = context -> requestPayment.run(context) instanceof ProcessNodeExecutionResultPaymentRequested requested
                ? requested.setCommunicationRequest(message) : ProcessNodeExecutionResultTaskCompleted.of("default");

        assertAdvisesStaff(failureOf(send(id)), "Führen Sie die Aufgabe erneut aus, um die frühere Zahlung zu übernehmen.");

        verify(communication, never()).sendMessageToEmail(anyString(), any());
        assertEquals(List.of(ProcessTaskStatus.Restarted, ProcessTaskStatus.AwaitingStaff), taskStatuses(id));
        assertNotice(id, "Prozessausführungsfehler", "Die Zahlung mit der Request-ID „anfrage-1“ aus einem früheren Versuch wurde inzwischen bestätigt.");
        // Staff have to cancel the new payment at the provider.
        assertNotice(id, "Zahlung prüfen", "mit der Request-ID „" + request.getRequestId() + "“");

        send(id).get(10, TimeUnit.SECONDS);

        assertEquals(List.of(ProcessTaskStatus.Restarted, ProcessTaskStatus.Completed), taskStatuses(id));
        verify(definition, times(1)).initiatePayment(any(), any(), any());
        verify(communication, never()).sendMessageToEmail(anyString(), any());
    }

    private PaymentProviderEntity paymentProvider() {
        var provider = new PaymentProviderEntity().setKey(UUID.randomUUID()).setPaymentProviderDefinitionKey("test").setPaymentProviderDefinitionVersion(1);
        sql.update("insert into payment_providers (key, payment_provider_definition_key, name, description, config) values (?, 'test', 'Test', '', '{}')", provider.getKey());
        return provider;
    }

    /** Requests a payment with the real services, like the payment elements do. */
    private ProcessNodeExecutionResultExternalCall.Call requestPayment(PaymentProviderEntity provider, PaymentProviderDefinition definition) throws ResponseException {
        return requestPayment(provider, definition, DerivedRuntimeElementData.empty());
    }

    private ProcessNodeExecutionResultExternalCall.Call requestPayment(PaymentProviderEntity provider, PaymentProviderDefinition definition,
                                                                       DerivedRuntimeElementData configuration) throws ResponseException {
        var configurations = mock(PaymentProviderConfigurationService.class);
        when(configurations.deriveConfiguration(provider, definition)).thenReturn(configuration);
        var definitions = mock(PaymentProviderDefinitionsService.class);
        when(definitions.getProviderDefinition("test", 1)).thenReturn(Optional.of(definition));
        var listener = spy(new FormPaymentTransactionChangeListener(tasks, requestService, new ProcessNodeExecutionLoggerFactory(events, null), instances));
        if (failFirstNotification) {
            // The notice is part of the transaction that fails.
            doAnswer(call -> {
                call.callRealMethod();
                throw new IllegalStateException("Notification failed");
            }).doCallRealMethod().when(listener).onChange(any());
        }
        paymentService = new PaymentTransactionService(List.of(listener), mock(ProsunaConfig.class), storedPayments,
                mock(AuditService.class, RETURNS_DEEP_STUBS), definitions, mock(PaymentProviderRepository.class),
                configurations, transactions, new SimpleMeterRegistry());
        var attempts = new PaymentTaskAttemptService(tasks, paymentService);
        return context -> {
            var payload = new PaymentPayload();
            var payment = attempts.requestPayment(context, provider, payload, "https://prosuna.example/zahlung", prepared -> Map.of(), "Fehlgeschlagen.");
            if (payment.earlier() != null) return ProcessNodeExecutionResultTaskCompleted.of("default");
            return new ProcessNodeExecutionResultPaymentRequested(payment.transaction().getKey(), "Stadtkasse")
                    .setRuntimeData(new HashMap<>(PaymentTaskAttemptService.runtimeData(payload, payment.transaction())));
        };
    }

    @Test
    void terminationDuringAStaffActionLeavesANoticeAndSendsNoMessage() throws Exception {
        slow.paymentKey = "zahlung-1";
        slow.result = paymentRequested();
        var id = staffTask();
        var sending = send(id);
        assertTrue(slow.entered.tryAcquire(5, TimeUnit.SECONDS));
        intervene(id, ProcessInstanceIntervention.InstanceTerminated, ProcessInstanceStatus.Running);

        slow.answer.countDown();
        assertEquals(HttpStatus.CONFLICT, failureOf(sending).getStatus());

        assertEquals(List.of(ProcessTaskStatus.Aborted), taskStatuses(id));
        assertEquals(ProcessInstanceStatus.Aborted, instanceStatus(id));
        assertEquals(List.of("Vorgang manuell beendet", "Ergebnis nicht übernommen", "Zahlung prüfen"), historyTitles(id));
        assertNotice(id, "Zahlung prüfen", "mit der Request-ID „anfrage-1“");
        verify(communication, never()).sendMessageToEmail(anyString(), any());
    }

    /** pmPayment asks for a token first, so its request for the payment follows later on the same client thread. */
    @Test
    void noPaymentIsCreatedIfTheInstanceIsTerminatedDuringTheTokenRequest() throws Exception {
        var received = new CopyOnWriteArrayList<String>();
        var server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/", exchange -> {
            received.add(exchange.getRequestURI().getPath());
            slow.entered.release();
            try {
                slow.answer.await();
            } catch (InterruptedException exception) {
                throw new IllegalStateException(exception);
            }
            var token = "{\"access_token\": \"geheim\"}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, token.length);
            exchange.getResponseBody().write(token);
            exchange.close();
        });
        server.start();
        try {
            var secrets = mock(SecretService.class);
            when(secrets.retrieve(any(UUID.class))).thenReturn(Optional.of(new SecretEntity()));
            when(secrets.decrypt(any())).thenReturn("geheim");
            var properties = new HttpServiceProperties();
            properties.setConnectionTimeoutSeconds(5);
            properties.setReadTimeoutSeconds(20);
            var definition = spy(new pmPaymentPaymentProviderDefinitionV1(secrets, new HttpService(properties) {
                @Nonnull
                @Override
                public HttpResponse<String> post(@Nonnull URI uri, @Nonnull String body, HttpServiceHeaders headers) throws HttpConnectionException {
                    // The provider requires HTTPS, which the test server does not offer.
                    return super.post(URI.create(uri.toString().replace("https:", "http:")), body, headers);
                }
            }));
            var request = new XBezahldienstePaymentRequest();
            request.setRandomRequestId();
            doReturn(request).when(definition).createPaymentRequest(any(), any(), any(), anyString());
            var url = "http://127.0.0.1:" + server.getAddress().getPort();
            var configuration = DerivedRuntimeElementData.empty();
            configuration.getEffectiveValues().putAll(Map.of("oauthUrl", url + "/token", "clientId", "prosuna", "clientSecret", UUID.randomUUID().toString(),
                    "originatorId", "formular", "endpointId", "stadtkasse", "paymentTransactionUrl", url));
            slow.staffCall = requestPayment(paymentProvider(), definition, configuration);
            var id = staffTask();
            var sending = send(id);
            assertTrue(slow.entered.tryAcquire(10, TimeUnit.SECONDS));
            intervene(id, ProcessInstanceIntervention.InstanceTerminated, ProcessInstanceStatus.Running);

            slow.answer.countDown();
            assertEquals(HttpStatus.CONFLICT, failureOf(sending).getStatus());

            assertEquals(List.of("/token"), received);
            assertEquals(List.of(ProcessTaskStatus.Aborted), taskStatuses(id));
            // Nothing was created, so staff do not have to look for a payment.
            assertEquals(List.of("Vorgang manuell beendet", "Ausführung ohne Ergebnis beendet"), historyTitles(id));
        } finally {
            server.stop(0);
        }
    }

    /** The termination sees no payment yet, and the provider sends no other notification for a payment it reports as paid at once. */
    @Test
    void directConfirmationAfterTheTerminationLeavesTheRefundNotice() throws Exception {
        var definition = mock(PaymentProviderDefinition.class);
        var request = new XBezahldienstePaymentRequest();
        request.setRandomRequestId();
        when(definition.createPaymentRequest(any(), any(), any(), anyString())).thenReturn(request);
        when(definition.initiatePayment(any(), any(), any())).thenAnswer(call -> {
            slow.entered.release();
            awaitLatch(slow.answer);
            return paymentAnswer(XBezahldienstStatus.PAYED);
        });
        slow.staffCall = requestPayment(paymentProvider(), definition);
        var id = staffTask();
        var sending = send(id);
        assertTrue(slow.entered.tryAcquire(5, TimeUnit.SECONDS));
        intervene(id, ProcessInstanceIntervention.InstanceTerminated, ProcessInstanceStatus.Running);

        slow.answer.countDown();
        assertEquals(HttpStatus.CONFLICT, failureOf(sending).getStatus());

        assertEquals(List.of(ProcessTaskStatus.Aborted), taskStatuses(id));
        assertEquals(List.of("Vorgang manuell beendet", "Zahlung für beendete Aufgabe eingegangen", "Ergebnis nicht übernommen", "Zahlung prüfen"), historyTitles(id));
        assertEquals(0, resumeRequests(id));
    }

    /** Nothing but the stored mark asks for another notification, and the termination can also come before it. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void failedNotificationOfADirectConfirmationLeavesTheRefundNoticeExactlyOnce(boolean terminatedBefore) throws Exception {
        failFirstNotification = true;
        var definition = mock(PaymentProviderDefinition.class);
        var request = new XBezahldienstePaymentRequest();
        request.setRandomRequestId();
        when(definition.createPaymentRequest(any(), any(), any(), anyString())).thenReturn(request);
        when(definition.initiatePayment(any(), any(), any())).thenAnswer(call -> {
            slow.entered.release();
            awaitLatch(slow.answer);
            return paymentAnswer(XBezahldienstStatus.PAYED);
        });
        slow.staffCall = requestPayment(paymentProvider(), definition);
        var id = staffTask();
        var sending = send(id);
        assertTrue(slow.entered.tryAcquire(5, TimeUnit.SECONDS));
        if (terminatedBefore) intervene(id, ProcessInstanceIntervention.InstanceTerminated, ProcessInstanceStatus.Running);
        slow.answer.countDown();
        failureOf(sending);
        var payment = storedPayments.findById(storedPaymentKey(id)).orElseThrow();
        assertEquals(XBezahldienstStatus.PAYED, payment.getStatus());
        assertTrue(payment.isNotificationPending());
        assertEquals(0, refundNotices(id));
        if (!terminatedBefore) {
            startIntervention(id, ProcessInstanceIntervention.InstanceTerminated, ProcessInstanceStatus.Running, List.of(taskId(id)), List.of()).get(5, TimeUnit.SECONDS);
            assertEquals(1, refundNotices(id));
        }

        paymentService.poll();
        paymentService.poll();

        assertFalse(storedPayments.findById(payment.getKey()).orElseThrow().isNotificationPending());
        assertEquals(1, refundNotices(id));
        assertTrue(historyTitles(id).contains(terminatedBefore ? "Zahlung für beendete Aufgabe eingegangen" : "Bestätigte Zahlung bei manueller Beendigung"));
        assertEquals(0, resumeRequests(id));
        verify(definition, times(1)).initiatePayment(any(), any(), any());
    }

    private int refundNotices(long instanceId) {
        return sql.queryForObject("select count(*) from process_instance_events where process_instance_id = ? and event_type = 'PaymentReviewRequired'",
                Integer.class, instanceId);
    }

    /** The confirmation finds a running instance, and ending the instance removes the request to resume the task. */
    @Test
    void terminationAfterAConfirmationDuringTheCallRequiresReviewAndLeavesTheRefundNotice() throws Exception {
        var provider = paymentProvider();
        var definition = mock(PaymentProviderDefinition.class);
        var request = new XBezahldienstePaymentRequest();
        request.setRandomRequestId();
        when(definition.createPaymentRequest(any(), any(), any(), anyString())).thenReturn(request);
        when(definition.initiatePayment(any(), any(), any())).thenAnswer(call -> {
            var information = new XBezahldienstePaymentInformation();
            information.setStatus(XBezahldienstStatus.INITIAL);
            var answer = new XBezahldienstePaymentTransaction();
            answer.setPaymentInformation(information);
            return answer;
        });
        var requestPayment = requestPayment(provider, definition);
        slow.staffCall = context -> {
            var result = requestPayment.run(context);
            sql.update("update payment_transactions set payment_information = jsonb_set(payment_information, '{status}', '\"PAYED\"') where payment_provider_key = ?", provider.getKey());
            slow.entered.release();
            try {
                slow.answer.await();
            } catch (InterruptedException exception) {
                throw new IllegalStateException(exception);
            }
            return result;
        };
        var id = staffTask();
        var sending = send(id);
        assertTrue(slow.entered.tryAcquire(5, TimeUnit.SECONDS));

        var conflict = failureOf(startIntervention(id, ProcessInstanceIntervention.InstanceTerminated, ProcessInstanceStatus.Running, List.of(), List.of()));
        assertEquals(HttpStatus.CONFLICT, conflict.getStatus());
        assertEquals(Map.of("reason", "payments_changed", "paidTaskIds", List.of(taskId(id)), "pendingPaymentTaskIds", List.of()), conflict.getDetails());
        assertEquals(List.of(ProcessTaskStatus.Executing), taskStatuses(id));

        startIntervention(id, ProcessInstanceIntervention.InstanceTerminated, ProcessInstanceStatus.Running, List.of(taskId(id)), List.of()).get(5, TimeUnit.SECONDS);
        slow.answer.countDown();
        assertEquals(HttpStatus.CONFLICT, failureOf(sending).getStatus());

        assertEquals(List.of(ProcessTaskStatus.Aborted), taskStatuses(id));
        assertEquals(List.of("Bestätigte Zahlung bei manueller Beendigung", "Vorgang manuell beendet", "Ergebnis nicht übernommen", "Zahlung prüfen"), historyTitles(id));
    }

    /** The task was executed and stored before, so the earlier outcome must not be mistaken for the one of this action. */
    @ParameterizedTest
    @CsvSource({"0,1", "0,3", "1,0", "3,0"})
    void resultOfAStaffActionIsStoredOnce(int failedCommits, int lostAcknowledgements) throws Exception {
        slow.result = ProcessNodeExecutionResultTaskAssigned.of(userId);
        var id = startSlowCall();
        await().until(() -> {
            slow.answer.countDown();
            return taskStatuses(id).equals(List.of(ProcessTaskStatus.AwaitingStaff));
        });
        slow.paymentKey = "zahlung-1";
        slow.result = paymentRequested();
        slow.beforeOutcome = () -> {
            commits.failCommits(Thread.currentThread(), failedCommits, () -> {});
            commits.loseAcknowledgements(Thread.currentThread(), lostAcknowledgements);
        };

        var sending = send(id);

        if (failedCommits == 3) {
            assertAdvisesStaff(failureOf(sending), CHECK_EXTERNAL_ACTION);
            assertEquals(List.of(ProcessTaskStatus.Failed), taskStatuses(id));
            assertEquals(ProcessInstanceStatus.Failed, instanceStatus(id));
            assertNotice(id, "Nachricht trotz Fehler versendet", "noch einmal versendet");
            assertNotice(id, "Zahlung prüfen", "mit der Request-ID „anfrage-1“");
        } else {
            sending.get(10, TimeUnit.SECONDS);
            assertEquals(List.of(ProcessTaskStatus.AwaitingPayment), taskStatuses(id));
            assertEquals(List.of("Aufgabe zugewiesen", "Nachricht versendet", "Zahlung angefordert"), historyTitles(id));
        }
        assertEquals(0, commits.failing.get());
        assertEquals(0, commits.remaining.get());
        assertEquals(2, slow.runs.get());
        verify(communication, times(1)).sendMessageToEmail(anyString(), any());
    }

    /** An element that uses a payment requested before starts no call of its own, but the action sends the message again. */
    @Test
    void unstoredMessageWithoutAnExternalCallAdvisesStaff() throws Exception {
        slow.staffCall = context -> {
            commits.failCommits(Thread.currentThread(), 3, () -> {});
            return paymentRequested();
        };
        var id = staffTask();

        assertAdvisesStaff(failureOf(send(id)), CHECK_EXTERNAL_ACTION);

        assertEquals(List.of(ProcessTaskStatus.Failed), taskStatuses(id));
        assertNotice(id, "Nachricht trotz Fehler versendet", "noch einmal versendet");
        assertEquals(0, slow.calls.get());
        verify(communication, times(1)).sendMessageToEmail(anyString(), any());
    }

    @Test
    void interruptedStaffActionNamesThePayment() throws Exception {
        slow.paymentKey = "zahlung-1";
        slow.result = paymentRequested();
        var id = staffTask();
        var sending = send(id);
        assertTrue(slow.entered.tryAcquire(5, TimeUnit.SECONDS));

        interrupt(id);

        assertEquals(ProcessInstanceStatus.Failed, instanceStatus(id));
        assertEquals(List.of("Ergebnis unbekannt"), historyTitles(id));
        assertNotice(id, "Ergebnis unbekannt", "mit der Request-ID „anfrage-1“");
        assertEquals("zahlung-1", storedPaymentKey(id));
        slow.answer.countDown();
        assertEquals(HttpStatus.CONFLICT, failureOf(sending).getStatus());
        assertEquals(List.of(ProcessTaskStatus.Failed), taskStatuses(id));
        verify(communication, never()).sendMessageToEmail(anyString(), any());
    }

    private static ProcessNodeExecutionResult paymentRequested() {
        var message = new CommunicationMessage.Builder().subject("Betreff").body("Inhalt").markdownBody("Inhalt").build();
        return new ProcessNodeExecutionResultPaymentRequested("zahlung-1", "Stadtkasse")
                .setRuntimeData(new HashMap<>(Map.of(PaymentTaskRuntimeDataKeys.PAYMENT_TRANSACTION_KEY, "zahlung-1", PaymentTaskRuntimeDataKeys.PAYMENT_REQUEST_ID, "anfrage-1")))
                .setCommunicationRequest(ProcessNodeExecutionResultCommunicationRequest.toEmail("erika@example.org", message));
    }

    /** An open task of the slow element that has waited for this staff member for days. */
    private long staffTask() {
        var id = instance(slowNodeId);
        sql.update("insert into process_instance_tasks (access_key, process_instance_id, process_id, process_version, process_node_id, status, started, assigned_user_id) "
                + "values (gen_random_uuid()::text, ?, ?, 1, ?, ?, now() - interval '3 days', ?::uuid)",
                id, processId, slowNodeId, ProcessTaskStatus.AwaitingStaff.getDatabaseValue(), userId);
        return id;
    }

    /** An open task whose restarted predecessor has requested a payment that can still be paid. */
    private long staffTaskAfterAnOpenPayment(PaymentProviderEntity provider) {
        var id = staffTask();
        var earlier = taskId(id);
        sql.update("update process_instance_tasks set status = ?, runtime_data = '{\"" + PaymentTaskRuntimeDataKeys.PAYMENT_TRANSACTION_KEY
                + "\": \"erste-zahlung-" + id + "\"}' where id = ?", ProcessTaskStatus.Restarted.getDatabaseValue(), earlier);
        sql.update("insert into payment_transactions (key, payment_provider_key, payment_request, payment_information, redirect_url, created, updated) "
                + "values ('erste-zahlung-" + id + "', ?, '{\"requestId\": \"anfrage-1\"}', '{\"status\": \"INITIAL\"}', '', now(), now())", provider.getKey());
        sql.update("insert into process_instance_tasks (access_key, process_instance_id, process_id, process_version, process_node_id, status, started, assigned_user_id, restart_for_task_id) "
                + "select gen_random_uuid()::text, process_instance_id, process_id, process_version, process_node_id, ?, now(), assigned_user_id, id "
                + "from process_instance_tasks where id = ?", ProcessTaskStatus.AwaitingStaff.getDatabaseValue(), earlier);
        return id;
    }

    private Future<?> send(long instanceId) {
        return staff.submit(() -> staffView.update(null, instanceId, taskId(instanceId), "{}", null, null, "send", null));
    }

    private static ResponseException failureOf(Future<?> action) {
        var failure = assertThrows(ExecutionException.class, () -> action.get(10, TimeUnit.SECONDS));
        return assertInstanceOf(ResponseException.class, failure.getCause());
    }

    /** The open task shows the message of this response, so staff do not have to look for it in the history. */
    private static void assertAdvisesStaff(ResponseException response, String advice) {
        assertEquals(HttpStatus.CONFLICT, response.getStatus());
        assertEquals(Map.of("reason", "check_before_repetition"), response.getDetails());
        assertTrue(response.getTitle().endsWith(advice), response.getTitle());
    }

    private long taskId(long instanceId) {
        return sql.queryForObject("select max(id) from process_instance_tasks where process_instance_id = ?", Long.class, instanceId);
    }

    private Instant deadline(long instanceId) {
        return tasks.findById(taskId(instanceId)).orElseThrow().getDeadline();
    }

    private String storedPaymentKey(long instanceId) {
        return sql.queryForObject("select runtime_data ->> ? from process_instance_tasks where process_instance_id = ?", String.class,
                PaymentTaskRuntimeDataKeys.PAYMENT_TRANSACTION_KEY, instanceId);
    }

    private int resumeRequests(long instanceId) {
        return sql.queryForObject("select count(*) from process_work_requests where process_instance_id = ? and kind = 3", Integer.class, instanceId);
    }

    /** The marker keeps notices visible after a restart, which hides the other events of the failed attempt. */
    private void assertNotice(long instanceId, String title, String content) {
        var messages = sql.queryForList("select message from process_instance_events where process_instance_id = ? and title = ? and details ->> ? = 'true'",
                String.class, instanceId, title, ProcessHistoryExecutionNotices.DETAILS_KEY);
        assertEquals(1, messages.size());
        assertTrue(messages.getFirst().contains(content), messages.getFirst());
        // The payment provider does not know this key, and the export of the instance removes it.
        assertFalse(messages.getFirst().contains("zahlung-1"), messages.getFirst());
    }

    /** Changes rows in another transaction, which commits only once somebody waits for it. */
    private Future<?> changeUntilAwaited(String... changes) throws SQLException {
        var connection = database.connect();
        connection.setAutoCommit(false);
        try (var statement = connection.createStatement()) {
            for (var change : changes) statement.execute(change);
        }
        var backend = connection.unwrap(PGConnection.class).getBackendPID();
        return staff.submit(() -> {
            try (connection) {
                await().until(() -> sql.queryForObject("select count(*) from pg_stat_activity where ? = any(pg_blocking_pids(pid))", Integer.class, backend) > 0);
                connection.commit();
            }
            return null;
        });
    }

    private void makeFollowUpTask(long instanceId) {
        sql.update("update process_instance_tasks set previous_process_node_id = ? where process_instance_id = ?", quickNodeId, instanceId);
    }

    private long startSlowCall() throws InterruptedException {
        var id = instance(slowNodeId);
        deliver(id);
        assertTrue(slow.entered.tryAcquire(5, TimeUnit.SECONDS));
        return id;
    }

    private void finishCalls() throws InterruptedException {
        slow.answer.countDown();
        for (var executor : List.of(consumers, executions)) {
            executor.shutdown();
            assertTrue(executor.awaitTermination(10, TimeUnit.SECONDS));
        }
    }

    private long instance(int initialNodeId) {
        var id = sql.queryForObject("""
                insert into process_instances (case_number, access_key, process_id, initial_process_version, status, initial_node_id, initial_payload)
                values (gen_random_uuid()::text, gen_random_uuid()::text, ?, 1, 1, ?, '{"stored": true}') returning id
                """, Long.class, processId, initialNodeId);
        new TransactionTemplate(transactions).executeWithoutResult(status -> requestService.enqueueStart(id));
        return id;
    }

    private long startRequest(long instanceId) {
        return sql.queryForObject("select id from process_work_requests where process_instance_id = ? and kind = 0", Long.class, instanceId);
    }

    /** Delivers the start request twice, as the broker does after a lost connection. */
    private Future<?> deliver(long instanceId) {
        var request = startRequest(instanceId);
        return consumers.submit(() -> {
            consumer.consume(request);
            consumer.consume(request);
        });
    }

    /** The real intervention behind locking, unlocking and terminating an instance. */
    private void intervene(long id, ProcessInstanceIntervention action, ProcessInstanceStatus expected,
                           ProcessInstanceInterventionRequest.DeadlineChange... deadlines) {
        try {
            // Staff do not wait for the running call.
            startIntervention(id, action, expected, List.of(), List.of(deadlines)).get(5, TimeUnit.SECONDS);
        } catch (Exception exception) {
            throw new AssertionError(exception);
        }
    }

    private Future<?> startIntervention(long id, ProcessInstanceIntervention action, ProcessInstanceStatus expected, List<Long> paidTaskIds,
                                        List<ProcessInstanceInterventionRequest.DeadlineChange> deadlines, MultipartFile... evidence) {
        var lock = sql.queryForList("select max(id) from process_instance_events where process_instance_id = ? and event_type = 'InstanceLocked'",
                Long.class, id).getFirst();
        return staff.submit(() -> lifecycle.intervene(id, new UserEntity().setId(userId),
                new ProcessInstanceInterventionRequest(action, expected, lock, paidTaskIds, List.of(), "Prüfung", deadlines), evidence));
    }

    /** Starts a server that is stopped after the test, and returns its address. */
    private String serve(HttpHandler handler) throws IOException {
        var server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", handler);
        server.start();
        servers.add(server);
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        // Keeps the bytes of an image.
        var bytes = body.getBytes(StandardCharsets.ISO_8859_1);
        exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    private static HttpServiceProperties httpProperties() {
        var properties = new HttpServiceProperties();
        properties.setConnectionTimeoutSeconds(1);
        properties.setReadTimeoutSeconds(5);
        properties.setAllowedAddresses(List.of("127.0.0.1"));
        return properties;
    }

    private ProcessWorkRequestWorker otherBackend() {
        return new ProcessWorkRequestWorker(requests, requestService, instances, tasks, execution, worker,
                new BusinessTime(ZoneOffset.UTC, Clock.systemUTC()), mock(ConnectionFactory.class), 100, Duration.ofMinutes(5),
                new SimpleMeterRegistry());
    }

    private boolean canLock(long instanceId) {
        try {
            sql.queryForObject("select id from process_instances where id = ? for update nowait", Long.class, instanceId);
            return true;
        } catch (DataAccessException exception) {
            return false;
        }
    }

    private List<ProcessTaskStatus> taskStatuses(long instanceId) {
        return sql.queryForList("select status from process_instance_tasks where process_instance_id = ? order by id", Integer.class, instanceId)
                .stream().map(value -> Arrays.stream(ProcessTaskStatus.values())
                        .filter(status -> status.getDatabaseValue() == value).findFirst().orElseThrow()).toList();
    }

    private ProcessInstanceStatus instanceStatus(long instanceId) {
        return instances.findById(instanceId).orElseThrow().getStatus();
    }

    private String processData(long instanceId) {
        return sql.queryForObject("select process_data::text from process_instance_tasks where process_instance_id = ?", String.class, instanceId);
    }

    private List<String> runtimeData(long instanceId) {
        return sql.queryForList("select runtime_data::text from process_instance_tasks where process_instance_id = ? order by id", String.class, instanceId);
    }

    private int pendingTransitions(long instanceId) {
        return sql.queryForObject("select count(*) from process_work_requests where process_instance_id = ? and kind = 1", Integer.class, instanceId);
    }

    private List<String> historyTitles(long instanceId) {
        return sql.queryForList("select title from process_instance_events where process_instance_id = ? and is_history_relevant order by id", String.class, instanceId);
    }

    /**
     * Reports a failure after a commit, as a connection does that breaks before the acknowledgement, rolls back instead of
     * committing, or runs a callback.
     */
    private static final class UnacknowledgedCommits implements PlatformTransactionManager {
        private final PlatformTransactionManager delegate;
        private final AtomicInteger remaining = new AtomicInteger();
        private volatile Predicate<Thread> threads;
        private volatile Runnable afterCommit;
        private final AtomicInteger failing = new AtomicInteger();
        private volatile Runnable afterRollback;
        private final AtomicReference<Thread> rollbackFailure = new AtomicReference<>();

        private UnacknowledgedCommits(PlatformTransactionManager delegate) {
            this.delegate = delegate;
        }

        private void loseAcknowledgements(Thread thread, int count) {
            loseAcknowledgements(thread::equals, count);
        }

        private void loseAcknowledgements(Predicate<Thread> threads, int count) {
            this.threads = threads;
            remaining.set(count);
        }

        private void afterNextCommit(Thread thread, Runnable callback) {
            threads = thread::equals;
            afterCommit = callback;
        }

        private void failCommits(Thread thread, int count, Runnable callback) {
            threads = thread::equals;
            afterRollback = callback;
            failing.set(count);
        }

        @Nonnull
        @Override
        public TransactionStatus getTransaction(TransactionDefinition definition) {
            return delegate.getTransaction(definition);
        }

        @Override
        public void commit(@Nonnull TransactionStatus status) {
            var observed = threads != null && threads.test(Thread.currentThread());
            if (observed && failing.get() > 0) {
                failing.decrementAndGet();
                delegate.rollback(status);
                afterRollback.run();
                throw new TransactionSystemException("Commit failed");
            }
            delegate.commit(status);
            if (!observed) return;
            if (remaining.get() > 0) {
                remaining.decrementAndGet();
                throw new TransactionSystemException("Acknowledgement lost");
            }
            if (afterCommit != null) {
                var callback = afterCommit;
                afterCommit = null;
                callback.run();
            }
        }

        private void failNextRollback(Thread thread) {
            rollbackFailure.set(thread);
        }

        @Override
        public void rollback(@Nonnull TransactionStatus status) {
            delegate.rollback(status);
            if (rollbackFailure.compareAndSet(Thread.currentThread(), null)) throw new TransactionSystemException("Rollback failed");
        }
    }

    /** An automatic element. The slow variant waits for an external answer. */
    private static final class Node implements ProcessNodeDefinition<Object> {
        private final String key;
        private final boolean outside;
        private final AtomicInteger runs = new AtomicInteger();
        private final AtomicInteger calls = new AtomicInteger();
        private final Semaphore entered = new Semaphore(0);
        private final CountDownLatch answer = new CountDownLatch(1);
        private volatile Runnable beforeRecording = () -> {};
        private volatile Runnable onCall = () -> {};
        private volatile Runnable beforeProcessing = () -> {};
        private volatile Consumer<ProcessNodeExecutionInitContext<Object>> storing = context -> {};
        private volatile Runnable beforeOutcome = () -> {};
        private volatile long lastInstanceId;
        private volatile boolean returnCopyOfInput;
        private volatile boolean sawTransaction;
        private volatile ProcessNodeExecutionException failure;
        private volatile ProcessNodeExecutionResult result;
        private volatile ProcessNodeDefinition<?> delegate;
        private volatile String paymentKey;
        @SuppressWarnings("unchecked")
        private volatile ProcessNodeExecutionResultExternalCall.Call staffCall = context -> init((ProcessNodeExecutionInitContext<Object>) context);

        private Node(String key, boolean outside) {
            this.key = key;
            this.outside = outside;
        }

        @Override
        public boolean runsOutsideTransaction() {
            return outside;
        }

        @Nonnull
        @Override
        @SuppressWarnings("unchecked")
        public ProcessNodeExecutionResult init(@Nonnull ProcessNodeExecutionInitContext<Object> context) throws ProcessNodeExecutionException {
            if (delegate != null) return ((ProcessNodeDefinition<Object>) delegate).init(context);
            runs.incrementAndGet();
            sawTransaction |= TransactionSynchronizationManager.isActualTransactionActive();
            // References the instance and the task, so both must be committed before the element runs.
            context.getLogger().logf(ProcessNodeExecutionLogLevel.Info, true, false, "Anfrage", "Die Anfrage wird gesendet.");
            if (outside) {
                lastInstanceId = context.getThisProcessInstance().getId();
                beforeRecording.run();
                if (paymentKey != null) context.recordRuntimeData(Map.of(
                        PaymentTaskRuntimeDataKeys.PAYMENT_TRANSACTION_KEY, paymentKey, PaymentTaskRuntimeDataKeys.PAYMENT_REQUEST_ID, "anfrage-1"));
                context.startExternalCall(Map.of("request", "Anfrage"), () -> {
                    onCall.run();
                    return calls.incrementAndGet();
                });
                context.reportStep(ProcessTaskExecutionStep.WaitingForAiProvider);
                entered.release();
                try {
                    answer.await();
                } catch (InterruptedException exception) {
                    throw new IllegalStateException(exception);
                }
                beforeProcessing.run();
                context.reportStep(ProcessTaskExecutionStep.PreparingAttachments, 3, 7);
                storing.accept(context);
                beforeOutcome.run();
            }
            if (failure != null) throw failure;
            if (result != null) return result;
            return ProcessNodeExecutionResultTaskCompleted.of("default").setNodeData(new HashMap<>(Map.of("answer", 42)))
                    .setProcessData(returnCopyOfInput ? new HashMap<>(context.getCurrentProcessExecutionData().getProcessData()) : null);
        }

        @Nonnull
        @Override
        public ProcessNodeStaffView getStaffTaskView(@Nonnull ProcessNodeExecutionContextUIStaff<Object> context) throws ResponseException {
            var layout = new GroupLayoutElement();
            layout.setId("view");
            return ProcessNodeStaffView.of(context, layout, List.of(new TaskViewEvent("Senden", "send")), new AuthoredElementValues());
        }

        /** By default, the element does the same after an action as when it starts, so both can be tested with the same settings. */
        @Nonnull
        @Override
        public Optional<ProcessNodeExecutionResult> onEventFromStaffTaskView(@Nonnull ProcessNodeExecutionContextUIStaff<Object> context,
                                                                             @Nonnull AuthoredElementValues update, @Nonnull String event) {
            var runtimeData = new HashMap<>(context.getThisTask().getRuntimeData());
            runtimeData.put("inputs", "Entwurf");
            return new ProcessNodeExecutionResultExternalCall(staffCall).setRuntimeData(runtimeData).asOptional();
        }

        @Nonnull @Override public String getKey() { return key; }
        @Nonnull @Override public List<ProcessNodeOutput> getOutputs() { return delegate == null ? List.of() : delegate.getOutputs(); }
        @Nonnull @Override public Class<Object> getNodeConfigurationClass() { return Object.class; }
        @Nonnull @Override public ProcessNodeType getType() { return ProcessNodeType.Action; }
        @Nonnull @Override public ProcessNodeExecutionType[] getExecutionTypes() { return new ProcessNodeExecutionType[]{ProcessNodeExecutionType.Automatic}; }
        @Nonnull @Override public List<ProcessNodePort> getPorts(@Nonnull Object configuration) { return List.of(new ProcessNodePort("default", "Weiter", "")); }
        @Nonnull @Override public String getParentPluginKey() { return "test"; }
        @Nonnull @Override public String getComponentKey() { return key; }
        @Nonnull @Override public String getComponentVersion() { return "1.0.0"; }
        @Nonnull @Override public String getName() { return key; }
        @Nonnull @Override public String getDescription() { return key; }
        @Nonnull @Override public String getAbstract() { return key; }
    }

    @Configuration(proxyBeanMethods = false)
    @EntityScan("de.aivot.prosuna.backend")
    @EnableJpaRepositories(basePackageClasses = {ProcessInstanceRepository.class, DataObjectItemRepository.class, PaymentTransactionRepository.class},
            includeFilters = @ComponentScan.Filter(type = FilterType.ASSIGNABLE_TYPE, classes = {
                    ProcessInstanceRepository.class, ProcessInstanceTaskRepository.class, ProcessWorkRequestRepository.class,
                    ProcessInstanceHistoryEventRepository.class, ProcessInstanceAttachmentRepository.class,
                    ProcessInstanceAttachmentSetRepository.class, DataObjectSchemaRepository.class, DataObjectItemRepository.class,
                    PaymentTransactionRepository.class}))
    @Import(ProcessInstanceService.class)
    static class Config {
        @Bean
        PostgresTestDatabase database() throws SQLException {
            return PostgresTestDatabase.create();
        }

        /** The application's pool size, default isolation level and handling of string parameters. */
        @Bean
        HikariDataSource dataSource(PostgresTestDatabase database) {
            database.migrate(null);
            var config = new HikariConfig();
            var source = (DriverManagerDataSource) database.dataSource();
            var properties = new Properties();
            properties.setProperty("stringtype", "unspecified");
            source.setConnectionProperties(properties);
            config.setDataSource(source);
            config.setMaximumPoolSize(10);
            config.setTransactionIsolation("TRANSACTION_REPEATABLE_READ");
            return new HikariDataSource(config);
        }

        @Bean
        JsonMapper jsonMapper() {
            return JsonMapperTestUtils.createMapper();
        }
    }
}
