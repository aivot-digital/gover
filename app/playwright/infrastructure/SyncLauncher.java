import de.aivot.prosuna.backend.ProsunaBackendApplication;
import de.aivot.prosuna.backend.user.services.UserSyncService;
import org.springframework.boot.SpringApplication;

import java.nio.file.Files;
import java.nio.file.Path;

/** Run the real sync on demand in this disposable JVM, without adding an HTTP endpoint to Prosuna. */
public class SyncLauncher {
    public static void main(String[] args) throws Exception {
        var database = System.getenv("PROSUNA_DB_DATABASE");
        if (database == null || !database.matches("dza_[a-f0-9]{12}") || !database.equals(System.getenv("PROSUNA_ENVIRONMENT"))
                || !database.equals(System.getenv("SPRING_RABBITMQ_VIRTUAL_HOST"))) {
            throw new IllegalStateException("Use an isolated database and RabbitMQ virtual host.");
        }
        var directory = Path.of(System.getenv("PROSUNA_E2E_SYNC_DIR"));
        var request = directory.resolve("sync.request");
        var result = directory.resolve("sync.result");
        try (var context = SpringApplication.run(ProsunaBackendApplication.class, args)) {
            var service = context.getBean(UserSyncService.class);
            while (context.isActive()) {
                if (Files.deleteIfExists(request)) {
                    try {
                        service.syncUsers();
                        Files.writeString(result, "ok");
                    } catch (Exception failure) {
                        Files.writeString(result, "error");
                        failure.printStackTrace();
                    }
                }
                Thread.sleep(100);
            }
        }
    }
}
