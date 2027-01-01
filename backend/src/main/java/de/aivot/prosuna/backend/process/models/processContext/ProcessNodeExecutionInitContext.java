package de.aivot.prosuna.backend.process.models.processContext;

import de.aivot.prosuna.backend.core.services.ExternalRequestGuard;
import de.aivot.prosuna.backend.elements.models.EffectiveElementValues;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceEntity;
import de.aivot.prosuna.backend.process.entities.ProcessInstanceTaskEntity;
import de.aivot.prosuna.backend.process.entities.ProcessNodeEntity;
import de.aivot.prosuna.backend.process.entities.ProcessTestClaimEntity;
import de.aivot.prosuna.backend.process.enums.ProcessTaskExecutionStep;
import de.aivot.prosuna.backend.process.exceptions.ProcessNodeExecutionException;
import de.aivot.prosuna.backend.process.models.ProcessExecutionData;
import de.aivot.prosuna.backend.process.models.ProcessNodeExecutionLogger;
import de.aivot.prosuna.backend.process.utils.ProcessHistoryExecutionNotices;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

public class ProcessNodeExecutionInitContext<NodeConfig> extends ProcessNodeExecutionContextBase {
    /**
     * The process data available during the execution of the node.
     */
    @Nonnull
    private final ProcessExecutionData currentProcessExecutionData;

    /**
     * The configuration data available during the execution of the node.
     */
    @Nonnull
    private final NodeConfig configurationOfExecutingNode;

    /**
     * Effective configuration values behind the typed node configuration. Nodes normally use the POJO, but fields
     * added to a layout dynamically cannot always be represented by that static type.
     */
    @Nonnull
    private final EffectiveElementValues effectiveConfigurationValuesOfExecutingNode;

    @Nonnull
    private final ExternalCallStarter externalCallStarter;

    @Nonnull
    private final StepReporter stepReporter;

    @Nonnull
    private final RuntimeDataRecorder runtimeDataRecorder;

    private boolean externalCallStarted;

    public ProcessNodeExecutionInitContext(@Nonnull ProcessNodeExecutionLogger logger,
                                           @Nonnull ProcessNodeEntity thisNode,
                                           @Nonnull ProcessInstanceEntity thisProcessInstance,
                                           @Nonnull ProcessInstanceTaskEntity thisTask,
                                           @Nullable ProcessTestClaimEntity testClaim,
                                           @Nonnull ProcessExecutionData currentProcessExecutionData,
                                           @Nonnull NodeConfig configurationOfExecutingNode) {
        this(
                logger,
                thisNode,
                thisProcessInstance,
                thisTask,
                testClaim,
                currentProcessExecutionData,
                configurationOfExecutingNode,
                new EffectiveElementValues()
        );
    }

    public ProcessNodeExecutionInitContext(@Nonnull ProcessNodeExecutionLogger logger,
                                           @Nonnull ProcessNodeEntity thisNode,
                                           @Nonnull ProcessInstanceEntity thisProcessInstance,
                                           @Nonnull ProcessInstanceTaskEntity thisTask,
                                           @Nullable ProcessTestClaimEntity testClaim,
                                           @Nonnull ProcessExecutionData currentProcessExecutionData,
                                           @Nonnull NodeConfig configurationOfExecutingNode,
                                           @Nonnull EffectiveElementValues effectiveConfigurationValuesOfExecutingNode) {
        this(
                logger,
                thisNode,
                thisProcessInstance,
                thisTask,
                testClaim,
                currentProcessExecutionData,
                configurationOfExecutingNode,
                effectiveConfigurationValuesOfExecutingNode,
                (nodeData, call) -> call.run(),
                (step, current, total) -> {}
        );
    }

    public ProcessNodeExecutionInitContext(@Nonnull ProcessNodeExecutionLogger logger,
                                           @Nonnull ProcessNodeEntity thisNode,
                                           @Nonnull ProcessInstanceEntity thisProcessInstance,
                                           @Nonnull ProcessInstanceTaskEntity thisTask,
                                           @Nullable ProcessTestClaimEntity testClaim,
                                           @Nonnull ProcessExecutionData currentProcessExecutionData,
                                           @Nonnull NodeConfig configurationOfExecutingNode,
                                           @Nonnull EffectiveElementValues effectiveConfigurationValuesOfExecutingNode,
                                           @Nonnull ExternalCallStarter externalCallStarter,
                                           @Nonnull StepReporter stepReporter) {
        this(
                logger,
                thisNode,
                thisProcessInstance,
                thisTask,
                testClaim,
                currentProcessExecutionData,
                configurationOfExecutingNode,
                effectiveConfigurationValuesOfExecutingNode,
                externalCallStarter,
                stepReporter,
                Supplier::get
        );
    }

    public ProcessNodeExecutionInitContext(@Nonnull ProcessNodeExecutionLogger logger,
                                           @Nonnull ProcessNodeEntity thisNode,
                                           @Nonnull ProcessInstanceEntity thisProcessInstance,
                                           @Nonnull ProcessInstanceTaskEntity thisTask,
                                           @Nullable ProcessTestClaimEntity testClaim,
                                           @Nonnull ProcessExecutionData currentProcessExecutionData,
                                           @Nonnull NodeConfig configurationOfExecutingNode,
                                           @Nonnull EffectiveElementValues effectiveConfigurationValuesOfExecutingNode,
                                           @Nonnull ExternalCallStarter externalCallStarter,
                                           @Nonnull StepReporter stepReporter,
                                           @Nonnull RuntimeDataRecorder runtimeDataRecorder) {
        super(logger, thisNode, thisProcessInstance, thisTask, testClaim);
        this.currentProcessExecutionData = currentProcessExecutionData;
        this.configurationOfExecutingNode = configurationOfExecutingNode;
        this.effectiveConfigurationValuesOfExecutingNode = effectiveConfigurationValuesOfExecutingNode;
        this.externalCallStarter = externalCallStarter;
        this.stepReporter = stepReporter;
        this.runtimeDataRecorder = runtimeDataRecorder;
    }

    @Nonnull
    public ProcessExecutionData getCurrentProcessExecutionData() {
        return currentProcessExecutionData;
    }

    @Nonnull
    public NodeConfig getConfigurationOfExecutingNode() {
        return configurationOfExecutingNode;
    }

    @Nonnull
    public EffectiveElementValues getEffectiveConfigurationValuesOfExecutingNode() {
        return effectiveConfigurationValuesOfExecutingNode;
    }

    /**
     * Starts an external call of an element that runs outside a transaction. The element data is stored first, so the
     * request stays traceable if the call fails or its outcome is lost. The result replaces this data. The call then
     * starts under the instance lock, and only if the task has not ended meanwhile. Nothing is sent once staff have
     * terminated the instance.
     *
     * <p>Every call and every repetition of it must go through this method. Prepare the client and the request first. The
     * call must only hand the request to its transport, e.g. with {@code HttpClient.sendAsync}, and leave waiting for the
     * answer to the element. The rules for the transport are described at {@link ExternalRequestGuard}. Use
     * {@link #runExternalCall} for a client that follows them itself but blocks until the answer arrives. Requests that only
     * prepare the call, e.g. to convert an attachment, go through {@link ExternalRequestGuard#dispatch} or a client that
     * uses it. This stores no element data.
     *
     * <p>Elements that run within the transaction cannot store anything early, so this only starts the call for them.
     */
    @Nonnull
    public <T> T startExternalCall(@Nonnull Map<String, Object> nodeData, @Nonnull Supplier<T> call) throws ProcessNodeExecutionException {
        var started = new AtomicReference<T>();
        externalCallStarter.start(nodeData, () -> {
            externalCallStarted = true;
            started.set(call.get());
        });
        return Objects.requireNonNull(started.get());
    }

    /** Whether the element has done anything outside Prosuna. If its result cannot be stored, staff then have to check it. */
    public boolean hasStartedExternalCall() {
        return externalCallStarted;
    }

    /**
     * Runs an external call whose client blocks until the answer arrives. The call starts like with
     * {@link #startExternalCall}, but on a thread of its own, so this thread waits without holding the instance lock.
     * The exceptions of the call are passed on unchanged.
     *
     * <p>Put requests that belong together, e.g. a transfer and the query of its status, into one call. Otherwise staff
     * can end the task between them.
     *
     * @param step  what staff see while the call runs
     * @param limit how long the call may take. It must exceed the limits of the client, because it only covers what they
     *              leave out. Waiting for the instance lock before a request does not count, reporting the step neither
     *              shortens nor extends it
     * @throws TimeoutException     if the limit has expired. The client is interrupted and cannot send further requests. The
     *                              target system can still complete the last one, so the message must ask staff to check
     *                              this before a repetition.
     *                              {@link ProcessHistoryExecutionNotices#DETAILS} keeps it visible after a restart
     * @throws InterruptedException if this thread was interrupted, e.g. at shutdown. The same applies to the call
     */
    @Nullable
    public <T, E extends Exception> T runExternalCall(@Nonnull Map<String, Object> nodeData,
                                                      @Nonnull ProcessTaskExecutionStep step,
                                                      @Nonnull Duration limit,
                                                      @Nonnull ExternalRequestGuard.Request<T, E> call)
            throws E, ProcessNodeExecutionException, InterruptedException, TimeoutException {
        return runExternalCall(nodeData, step, null, null, limit, call);
    }

    /** Runs a call for one of several items, e.g. for the third of seven attachments. */
    @Nullable
    public <T, E extends Exception> T runExternalCall(@Nonnull Map<String, Object> nodeData,
                                                      @Nonnull ProcessTaskExecutionStep step,
                                                      @Nullable Integer current,
                                                      @Nullable Integer total,
                                                      @Nonnull Duration limit,
                                                      @Nonnull ExternalRequestGuard.Request<T, E> call)
            throws E, ProcessNodeExecutionException, InterruptedException, TimeoutException {
        var answer = ExternalRequestGuard.task(call, limit);
        startExternalCall(nodeData, () -> Thread.ofVirtual().name("external-call").start(answer));
        stepReporter.report(step, current, total);
        try {
            return answer.get();
        } catch (CancellationException exception) {
            throw new TimeoutException();
        } catch (ExecutionException exception) {
            if (exception.getCause() instanceof Error error) throw error;
            @SuppressWarnings("unchecked") // The call throws nothing else.
            var failure = (E) exception.getCause();
            throw failure;
        } finally {
            // Interrupts the client if it is still waiting.
            answer.cancel(true);
        }
    }

    /**
     * Adds entries to the stored runtime data of the task before an external call. Use this for a reference that must
     * survive an interrupted call or that a notification of the service needs to find the task. The result replaces the
     * runtime data, so it must contain these entries again.
     *
     * <p>Elements that run within the transaction cannot store anything early, so this does nothing for them.
     *
     * @throws ProcessNodeExecutionException if the task has ended meanwhile
     */
    public void recordRuntimeData(@Nonnull Map<String, Object> runtimeData) throws ProcessNodeExecutionException {
        recordRuntimeData(() -> runtimeData);
    }

    /**
     * Records the entries that the supplier returns. It runs under the instance lock and in the transaction that stores
     * the entries, so it can decide on them with states that others only change under this lock, and store rows that the
     * entries refer to. It must neither wait for another system nor for another thread. Returning no entries is allowed.
     *
     * <p>For elements that run within the transaction, the supplier runs as well, but the entries are not stored early.
     */
    public void recordRuntimeData(@Nonnull Supplier<Map<String, Object>> runtimeData) throws ProcessNodeExecutionException {
        runtimeDataRecorder.record(runtimeData);
    }

    /**
     * Shows staff what an element that runs outside a transaction is currently doing. Reporting is optional and never
     * affects the execution. Reports of an attempt that has ended are ignored.
     *
     * <p>Elements that run within the transaction cannot show anything early, so this does nothing for them.
     */
    public void reportStep(@Nonnull ProcessTaskExecutionStep step) {
        stepReporter.report(step, null, null);
    }

    /** Reports a step that handles several items, e.g. the third of seven attachments. */
    public void reportStep(@Nonnull ProcessTaskExecutionStep step, int current, int total) {
        stepReporter.report(step, current, total);
    }

    @FunctionalInterface
    public interface StepReporter {
        void report(@Nonnull ProcessTaskExecutionStep step, @Nullable Integer current, @Nullable Integer total);
    }

    @FunctionalInterface
    public interface ExternalCallStarter {
        void start(@Nonnull Map<String, Object> nodeData, @Nonnull Runnable call) throws ProcessNodeExecutionException;
    }

    @FunctionalInterface
    public interface RuntimeDataRecorder {
        void record(@Nonnull Supplier<Map<String, Object>> runtimeData) throws ProcessNodeExecutionException;
    }
}
