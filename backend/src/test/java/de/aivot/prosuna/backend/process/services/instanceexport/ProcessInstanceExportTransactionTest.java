package de.aivot.prosuna.backend.process.services.instanceexport;

import com.zaxxer.hikari.HikariDataSource;
import de.aivot.prosuna.backend.audit.services.AuditLogService;
import de.aivot.prosuna.backend.audit.services.AuditService;
import de.aivot.prosuna.backend.core.jackson.JsonMapperTestUtils;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.permissions.services.PermissionService;
import de.aivot.prosuna.backend.process.dtos.ProcessInstanceEventLogDTO;
import de.aivot.prosuna.backend.process.entities.ProcessEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceAttachmentEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceEntity;
import de.aivot.prosuna.backend.process.enums.ProcessInstanceStatus;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceAttachmentRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessInstanceRepository;
import de.aivot.prosuna.backend.process.repositories.ProcessRepository;
import de.aivot.prosuna.backend.process.services.ProcessInstanceEventLogService;
import de.aivot.prosuna.backend.storage.services.StorageService;
import de.aivot.prosuna.backend.user.entities.UserEntity;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.Page;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.unit.DataSize;

import java.io.ByteArrayInputStream;
import java.sql.Connection;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static de.aivot.prosuna.backend.process.permissions.ProcessInstancePermissionProvider.PROCESS_INSTANCE_EXPORT;
import static de.aivot.prosuna.backend.process.permissions.ProcessInstancePermissionProvider.PROCESS_INSTANCE_READ;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@SpringJUnitConfig
class ProcessInstanceExportTransactionTest {
    @TestConfiguration(proxyBeanMethods = false)
    @EnableTransactionManagement
    @Import({ProcessInstanceExportService.class, ExportDownloadTransactions.class, AuditService.class})
    static class Config {
        @Bean
        HikariDataSource pool() {
            var pool = new HikariDataSource();
            pool.setJdbcUrl("jdbc:h2:mem:" + UUID.randomUUID());
            pool.setMaximumPoolSize(1);
            pool.setConnectionTimeout(1000);
            return pool;
        }

        @Bean
        DataSourceTransactionManager transactionManager(HikariDataSource pool) {
            return new DataSourceTransactionManager(pool);
        }

        @Bean
        ExportSource source(ProcessRepository processes, ProcessInstanceAttachmentRepository files) throws ResponseException {
            var events = mock(ProcessInstanceEventLogService.class);
            var instance = new ProcessInstanceEventLogDTO.InstanceContext(17L, "17", Instant.EPOCH, null, null);
            when(events.getEventLog(eq(17L), isNull(), eq(true), isNull(), eq(false), isNull(), isNull(), isNull(), isNull(), any()))
                    .thenReturn(new ProcessInstanceEventLogDTO(instance, null, Page.empty()));
            return new ExportSource(processes, mock(), mock(), mock(), events, files, mock(), JsonMapperTestUtils.createMapper());
        }

        @Bean
        ExportArchive archive(StorageService storage) {
            return new ExportArchive(JsonMapperTestUtils.createMapper(), storage, DataSize.ofMegabytes(1));
        }
    }

    @Autowired private ProcessInstanceExportService service;
    @Autowired private HikariDataSource pool;
    @MockitoBean private PermissionService permissions;
    @MockitoBean private ProcessInstanceRepository instances;
    @MockitoBean private ProcessRepository processes;
    @MockitoBean private ProcessInstanceAttachmentRepository files;
    @MockitoBean private HistoryPdf pdf;
    @MockitoBean private StorageService storage;
    @MockitoBean private AuditLogService audit;

    private final UserEntity actor = new UserEntity().setId("staff");
    private final ExportRequest request = new ExportRequest(ExportScope.Instance, null, null, null);

    @BeforeEach
    void prepare() throws Exception {
        var instance = new ProcessInstanceEntity().setId(17L).setProcessId(1).setCaseNumber("17")
                .setInitialProcessVersion(1).setStatus(ProcessInstanceStatus.Running).setStarted(Instant.EPOCH);
        when(instances.findById(17L)).thenReturn(Optional.of(instance));
        when(processes.findById(1)).thenReturn(Optional.of(new ProcessEntity().setInternalTitle("Test")));
        var file = ProcessInstanceAttachmentEntity.of("report.pdf", 1, 17L, 1L, new byte[0])
                .setKey(UUID.randomUUID()).setStorageProviderId(3).setStoragePathFromRoot("/report").setAttachmentSetId(1);
        when(files.findAllByProcessInstanceIdAndRemovedAtIsNull(17L)).thenReturn(List.of(file));
        when(pdf.render(any())).thenAnswer(call -> {
            assertConnectionAvailable();
            // The archive must use the storage reference captured before rendering.
            file.setStoragePathFromRoot("/changed");
            return new byte[]{1};
        });
        when(storage.getDocumentContent(3, "/report")).thenAnswer(call -> {
            assertConnectionAvailable();
            return new ByteArrayInputStream(new byte[]{2}) {
                @Override
                public int read(byte[] bytes, int offset, int length) {
                    assertConnectionAvailable();
                    return super.read(bytes, offset, length);
                }
            };
        });
    }

    @Test
    void releasesTheSnapshotConnectionBeforeRenderingAndAuditsAfterReadingFiles() throws Exception {
        when(processes.findById(1)).thenAnswer(call -> {
            assertTrue(TransactionSynchronizationManager.isActualTransactionActive());
            assertTrue(TransactionSynchronizationManager.isCurrentTransactionReadOnly());
            assertEquals(Connection.TRANSACTION_REPEATABLE_READ, TransactionSynchronizationManager.getCurrentTransactionIsolationLevel());
            return Optional.of(new ProcessEntity().setInternalTitle("Test"));
        });
        when(audit.createAndFlush(any())).thenAnswer(call -> {
            assertTrue(TransactionSynchronizationManager.isActualTransactionActive());
            assertFalse(TransactionSynchronizationManager.isCurrentTransactionReadOnly());
            return call.getArgument(0);
        });

        var result = service.download(actor, 17, request);

        assertTrue(result.bytes().length > 0);
        var order = inOrder(permissions, processes, pdf, storage, audit);
        order.verify(permissions).requireProcessInstancePermission("staff", 17L, PROCESS_INSTANCE_READ);
        order.verify(permissions).requireProcessInstancePermission("staff", 17L, PROCESS_INSTANCE_EXPORT);
        order.verify(processes).findById(1);
        order.verify(pdf).render(any());
        order.verify(storage).getDocumentContent(3, "/report");
        order.verify(audit).createAndFlush(any());
        assertConnectionAvailable();
    }

    @Test
    void rollsBackAFailedAuditAndWithholdsTheDownload() throws Exception {
        var sql = new JdbcTemplate(pool);
        sql.execute("create table audit_attempts (id int)");
        var failure = ResponseException.internalServerError();
        when(audit.createAndFlush(any())).thenAnswer(call -> {
            sql.update("insert into audit_attempts values (1)");
            throw failure;
        });

        assertSame(failure, assertThrows(ResponseException.class, () -> service.download(actor, 17, request)));
        assertEquals(0, sql.queryForObject("select count(*) from audit_attempts", Integer.class));
        assertConnectionAvailable();
    }

    private void assertConnectionAvailable() {
        assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
        // Borrow directly from the one-connection pool, independently of Spring's thread-bound connection.
        assertDoesNotThrow(() -> {
            try (var connection = pool.getConnection()) {
                assertTrue(connection.isValid(1));
            }
        });
    }
}
