import de.aivot.prosuna.backend.ProsunaBackendApplication;
import de.aivot.prosuna.backend.lib.services.StoredWorkSignals;
import de.aivot.prosuna.backend.process.services.ProcessTaskExecutionService;
import de.aivot.prosuna.backend.process.services.ProcessWorkRequestService;
import de.aivot.prosuna.backend.process.workers.ProcessWorker;
import de.aivot.prosuna.backend.process.workers.ProcessWorkRequestWorker;
import org.aopalliance.intercept.MethodInterceptor;
import org.aopalliance.intercept.MethodInvocation;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ApplicationListener;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.jdbc.core.JdbcTemplate;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLTransientConnectionException;
import java.time.Instant;

import static java.nio.file.StandardOpenOption.APPEND;
import static java.nio.file.StandardOpenOption.CREATE;

/** Test-only hooks for a disposable database and broker. No additional application endpoints. */
public final class FaultLauncher implements BeanPostProcessor {
    private final Path directory;

    private FaultLauncher(Path directory) {
        this.directory = directory;
    }

    public static void main(String[] args) throws Exception {
        var database = System.getenv("PROSUNA_DB_DATABASE");
        if (database == null || !database.matches("dza_[a-f0-9]{12}") || !database.equals(System.getenv("PROSUNA_ENVIRONMENT"))
                || !database.equals(System.getenv("SPRING_RABBITMQ_VIRTUAL_HOST"))) {
            throw new IllegalStateException("Use an isolated database and RabbitMQ virtual host.");
        }
        var hooks = new FaultLauncher(Path.of(System.getenv("PROSUNA_E2E_FAULT_DIR")));
        var application = new SpringApplication(ProsunaBackendApplication.class);
        application.addInitializers(context -> context.getBeanFactory().addBeanPostProcessor(hooks));
        application.addListeners(new ApplicationListener<ContextClosedEvent>() {
            @Override
            public void onApplicationEvent(ContextClosedEvent event) {
                try {
                    hooks.mark("shutdown");
                } catch (IOException failure) {
                    throw new IllegalStateException(failure);
                }
            }
        });
        try (var context = application.run(args)) {
            while (context.isActive()) {
                hooks.checkInterruptedExecution(context);
                Thread.sleep(100);
            }
        }
    }

    @Override
    public Object postProcessAfterInitialization(Object bean, String name) {
        if (!(bean instanceof StoredWorkSignals || bean instanceof ProcessTaskExecutionService ||
                bean instanceof ProcessWorker)) return bean;
        var proxy = new ProxyFactory(bean);
        proxy.setProxyTargetClass(true);
        proxy.addAdvice((MethodInterceptor) invocation -> {
            if (bean instanceof StoredWorkSignals && invocation.getMethod().getName().equals("publish")
                    && ProcessWorkRequestService.EXECUTION_QUEUE.equals(invocation.getArguments()[0])) {
                return publish(invocation);
            }
            if (bean instanceof ProcessTaskExecutionService && invocation.getMethod().getName().equals("inInstance")) {
                return inInstance(invocation);
            }
            if (bean instanceof ProcessWorker && invocation.getMethod().getName().equals("runExecution")) {
                var pending = (ProcessWorker.PendingExecution<?>) invocation.getArguments()[0];
                try {
                    return invocation.proceed();
                } finally {
                    mark("finished-" + pending.task().getId());
                }
            }
            return invocation.proceed();
        });
        return proxy.getProxy();
    }

    private Object publish(MethodInvocation invocation) throws Throwable {
        if (Files.deleteIfExists(directory.resolve("drop-forward"))) {
            mark("dropped");
            return false;
        }
        var published = invocation.proceed();
        if (Files.deleteIfExists(directory.resolve("duplicate"))) {
            // Both deliveries go through the actual broker and consumers.
            if (!Boolean.TRUE.equals(published) || !Boolean.TRUE.equals(invocation.proceed())) {
                throw new IllegalStateException("Could not publish both deliveries");
            }
            mark("duplicated");
        }
        return published;
    }

    private Object inInstance(MethodInvocation invocation) throws Throwable {
        // Only intercept the two short transactions on the executing worker, never staff actions.
        var caller = StackWalker.getInstance().walk(frames -> frames
                .filter(frame -> frame.getClassName().equals(ProcessWorker.class.getName()))
                .map(StackWalker.StackFrame::getMethodName).findFirst().orElse(""));
        if (caller.equals("recordNodeData")) {
            pause("before-snapshot");
            var result = invocation.proceed();
            pause("after-snapshot");
            return result;
        }
        if (!caller.equals("runExecution")) return invocation.proceed();
        pause("before-result");
        var before = Files.exists(directory.resolve("before-commit-always")) ||
                Files.deleteIfExists(directory.resolve("before-commit"));
        var after = Files.exists(directory.resolve("after-commit")) ||
                Files.deleteIfExists(directory.resolve("after-commit-once"));
        if (before) {
            mark("commit-interrupted");
            var operation = (ProcessTaskExecutionService.Operation<?>) invocation.getArguments()[1];
            invocation.getArguments()[1] = (ProcessTaskExecutionService.Operation<Object>) () -> {
                operation.run();
                throw connectionLost();
            };
        }
        var result = invocation.proceed();
        if (after) {
            mark("commit-ack-lost");
            throw connectionLost();
        }
        return result;
    }

    private static IllegalStateException connectionLost() {
        return new IllegalStateException(new SQLTransientConnectionException("E2E connection loss"));
    }

    private void pause(String point) throws IOException, InterruptedException {
        var gate = directory.resolve(point);
        if (!Files.exists(gate)) return;
        mark(point + "-reached");
        while (Files.exists(gate)) Thread.sleep(50);
    }

    private void mark(String point) throws IOException {
        Files.writeString(directory.resolve(point), "1\n", CREATE, APPEND);
    }

    private void checkInterruptedExecution(ConfigurableApplicationContext context) throws IOException {
        var expire = directory.resolve("expire");
        if (!Files.exists(expire)) return;
        var taskId = Long.parseLong(Files.readString(expire).trim());
        Files.delete(expire);
        if (Files.deleteIfExists(directory.resolve("age"))) {
            if (!"1".equals(System.getenv("PROSUNA_E2E_DB_MUTATIONS"))) {
                throw new IllegalStateException("Missing approval for the test database.");
            }
            // The original JVM has stopped. Age only its last heartbeat and use the scheduled recovery path.
            context.getBean(JdbcTemplate.class).update("""
                    UPDATE process_instance_tasks
                    SET execution_heartbeat = now() - interval '6 minutes'
                    WHERE id = ? AND status = 11
                    """, taskId);
            context.getBean(ProcessWorkRequestWorker.class).checkExecutions();
        } else {
            // Advance the observation time for this one task. The original worker can still return late.
            context.getBean(ProcessWorker.class).failInterruptedExecution(taskId, Instant.now().plusSeconds(1));
        }
        mark("expired");
    }
}
