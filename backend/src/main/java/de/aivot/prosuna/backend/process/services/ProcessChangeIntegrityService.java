package de.aivot.prosuna.backend.process.services;

import de.aivot.prosuna.backend.mail.services.ExceptionMailService;
import de.aivot.prosuna.backend.models.config.ProsunaConfig;
import de.aivot.prosuna.backend.process.models.ProcessChangeIntegrityProblem;
import io.sentry.Sentry;
import jakarta.annotation.Nonnull;
import jakarta.persistence.EntityManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/**
 * Seals new entries of the change history into the hash chain of their process and checks the history for
 * manipulation. The database functions of V1_5_1 do the work; this service schedules them and reports problems.
 */
@Service
@EnableScheduling
public class ProcessChangeIntegrityService {
    private static final Logger logger = LoggerFactory.getLogger(ProcessChangeIntegrityService.class);
    private static final int SEAL_BATCH_SIZE = 500;
    private static final int REPORTED_PROBLEM_LIMIT = 20;
    // Entries are sealed within seconds. Older unsealed entries mean that sealing stopped or its queue was tampered with.
    private static final Duration UNSEALED_GRACE = Duration.ofHours(1);

    private final EntityManager entityManager;
    private final TransactionTemplate sealTransaction;
    private final TransactionTemplate checkTransaction;
    private final ProsunaConfig prosunaConfig;
    private final ExceptionMailService exceptionMailService;

    public ProcessChangeIntegrityService(EntityManager entityManager,
                                         PlatformTransactionManager transactionManager,
                                         ProsunaConfig prosunaConfig,
                                         ExceptionMailService exceptionMailService) {
        this.entityManager = entityManager;
        this.sealTransaction = new TransactionTemplate(transactionManager);
        // The sealer reads the last seal of a chain after taking its lock. Under REPEATABLE READ, it would read a
        // snapshot from before a concurrent sealer committed.
        this.sealTransaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        this.checkTransaction = new TransactionTemplate(transactionManager);
        this.checkTransaction.setReadOnly(true);
        this.prosunaConfig = prosunaConfig;
        this.exceptionMailService = exceptionMailService;
    }

    @Scheduled(fixedDelay = 5, timeUnit = TimeUnit.SECONDS)
    public void sealPendingChanges() {
        try {
            int sealed;
            do {
                sealed = sealTransaction.execute(status -> ((Number) entityManager
                        .createNativeQuery("select fun_seal_process_changes(:limit)")
                        .setParameter("limit", SEAL_BATCH_SIZE)
                        .getSingleResult()).intValue());
            } while (sealed == SEAL_BATCH_SIZE);
        } catch (RuntimeException e) {
            // Not reported on every attempt: the nightly check reports entries that stay unsealed.
            logger.error("Failed to seal the change history of processes.", e);
        }
    }

    @Scheduled(cron = "0 45 3 * * *", zone = "${prosuna.timezone}")
    public void checkNightly() {
        try {
            var problems = findProblems();
            if (!problems.isEmpty()) {
                report(new IllegalStateException(describe(problems)));
            }
        } catch (RuntimeException e) {
            report(new IllegalStateException("The integrity check of the process change history failed.", e));
        }

        logChainHeads();
    }

    /**
     * Writes the latest seal of each process chain to the application log. Operators who keep the log outside the
     * database can detect a history whose chain was recomputed as a whole: the seal with a logged sequence number must
     * still carry the logged hash.
     */
    void logChainHeads() {
        try {
            @SuppressWarnings("unchecked")
            List<Object[]> heads = checkTransaction.execute(status -> entityManager
                    .createNativeQuery("""
                            select distinct on (process_id) process_id, chain_seq, encode(hash, 'hex')
                            from process_change_seals
                            order by process_id, chain_seq desc
                            """)
                    .getResultList());

            for (var head : heads) {
                // The values are also part of the message, because the plain log format drops key-value pairs.
                logger.atInfo()
                        .setMessage("Process change history chain head: process {} has seal {} with hash {}.")
                        .addArgument(head[0])
                        .addArgument(head[1])
                        .addArgument(head[2])
                        .addKeyValue("processId", head[0])
                        .addKeyValue("chainSeq", head[1])
                        .addKeyValue("hash", head[2])
                        .log();
            }
        } catch (RuntimeException e) {
            report(new IllegalStateException("Logging the chain heads of the process change history failed.", e));
        }
    }

    /**
     * Lists the integrity problems of the change history of all processes.
     */
    @Nonnull
    public List<ProcessChangeIntegrityProblem> findProblems() {
        return checkTransaction.execute(status -> {
            @SuppressWarnings("unchecked")
            List<Object[]> rows = entityManager
                    .createNativeQuery("""
                            select process_id, change_id, entity_type, entity_key, problem
                            from fun_find_process_change_problems(null, make_interval(secs => :graceSeconds))
                            order by process_id, change_id nulls last
                            """)
                    .setParameter("graceSeconds", UNSEALED_GRACE.toSeconds())
                    .getResultList();
            return rows.stream()
                    .map(row -> new ProcessChangeIntegrityProblem(
                            ((Number) row[0]).intValue(),
                            row[1] != null ? ((Number) row[1]).longValue() : null,
                            (String) row[2],
                            (String) row[3],
                            (String) row[4]
                    ))
                    .toList();
        });
    }

    @Nonnull
    private static String describe(@Nonnull List<ProcessChangeIntegrityProblem> problems) {
        return "The change history of processes failed its integrity check with " + problems.size() + " problem(s):\n" +
                problems.stream()
                        .limit(REPORTED_PROBLEM_LIMIT)
                        .map(ProcessChangeIntegrityProblem::toString)
                        .collect(Collectors.joining("\n"));
    }

    private void report(@Nonnull IllegalStateException exception) {
        logger.error(exception.getMessage(), exception.getCause());

        if (prosunaConfig.getSentryServer() != null && !prosunaConfig.getSentryServer().isBlank()) {
            Sentry.captureException(exception);
        } else {
            exceptionMailService.send(exception);
        }
    }
}
