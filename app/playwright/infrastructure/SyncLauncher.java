import de.aivot.prosuna.backend.ProsunaBackendApplication;
import de.aivot.prosuna.backend.audit.services.AuditService;
import de.aivot.prosuna.backend.core.services.HttpService;
import de.aivot.prosuna.backend.lib.exceptions.ResponseException;
import de.aivot.prosuna.backend.models.config.KeycloakConfig;
import de.aivot.prosuna.backend.user.models.KeycloakUser;
import de.aivot.prosuna.backend.user.repositories.UserRepository;
import de.aivot.prosuna.backend.user.services.ImportedUserSystemRoleService;
import de.aivot.prosuna.backend.user.services.KeyCloakApiService;
import de.aivot.prosuna.backend.user.services.UserPurgeService;
import de.aivot.prosuna.backend.user.services.UserSyncService;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ApplicationContext;

import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Collection;

/** Run the real sync on demand in this disposable JVM, without adding an HTTP endpoint to Prosuna. */
public class SyncLauncher {
    public static void main(String[] args) throws Exception {
        var database = System.getenv("PROSUNA_DB_DATABASE");
        if (database == null || !database.matches("dza_[a-f0-9]{12}") || !database.equals(System.getenv("PROSUNA_ENVIRONMENT"))
                || !database.equals(System.getenv("SPRING_RABBITMQ_VIRTUAL_HOST"))) {
            throw new IllegalStateException("Use an isolated database and RabbitMQ virtual host.");
        }
        var directory = Path.of(System.getenv().getOrDefault("PROSUNA_E2E_SYNC_DIR", ""));
        if (!database.equals(System.getenv("DZA_MARKER")) || !directory.isAbsolute()
                || !directory.equals(Path.of(System.getenv().getOrDefault("DZA_ISOLATED_DIR", "")))
                || !directory.getFileName().toString().matches("prosuna-" + database + "\\.[a-zA-Z0-9]{6}")
                || !Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) {
            throw new IllegalStateException("Use the dedicated synchronization directory of this test run.");
        }
        var request = directory.resolve("sync.request");
        var result = directory.resolve("sync.result");
        try (var context = SpringApplication.run(ProsunaBackendApplication.class, args)) {
            var service = context.getBean(UserSyncService.class);
            KeycloakUser snapshot = null;
            while (context.isActive()) {
                if (Files.isRegularFile(request, LinkOption.NOFOLLOW_LINKS)) {
                    var command = Files.readString(request).split(" ");
                    Files.delete(request);
                    try {
                        if (command.length == 1 && "sync".equals(command[0])) {
                            service.syncUsers();
                        } else if (command.length == 3 && command[1].matches("[a-f0-9-]{36}")
                                && command[2].matches("e2e-[a-f0-9]{12}-[a-f0-9]{8}@example\\.test")) {
                            switch (command[0]) {
                                case "capture" -> snapshot = context.getBean(KeyCloakApiService.class).listUsers().stream()
                                        .filter(user -> command[1].equals(user.getId()) && command[2].equals(user.getEmail()))
                                        .filter(user -> Boolean.TRUE.equals(user.getEnabled()))
                                        .findFirst().orElseThrow();
                                case "replay" -> {
                                    if (snapshot == null || !command[1].equals(snapshot.getId()) || !command[2].equals(snapshot.getEmail())) {
                                        throw new IllegalStateException("Missing snapshot for the requested test account.");
                                    }
                                    var captured = snapshot;
                                    snapshot = null;
                                    syncWithStaleEntry(context, captured);
                                }
                                default -> throw new IllegalArgumentException("Unknown synchronization command.");
                            }
                        } else {
                            throw new IllegalArgumentException("Invalid synchronization request.");
                        }
                        Files.writeString(result, "ok", StandardOpenOption.CREATE_NEW);
                    } catch (Exception failure) {
                        snapshot = null;
                        Files.writeString(result, "error", StandardOpenOption.CREATE_NEW);
                        System.err.println("Account synchronization failed: " + failure.getClass().getSimpleName());
                    }
                }
                Thread.sleep(100);
            }
        }
    }

    // Only this invocation sees the old list entry. Individual lookups and scheduled syncs still use live Keycloak.
    private static void syncWithStaleEntry(ApplicationContext context, KeycloakUser snapshot) {
        var keycloak = new KeyCloakApiService(context.getBean(KeycloakConfig.class), context.getBean(HttpService.class)) {
            @Override
            public Collection<KeycloakUser> listUsers() throws ResponseException {
                var users = new ArrayList<>(super.listUsers());
                if (users.stream().anyMatch(user -> snapshot.getId().equals(user.getId()))) {
                    throw new IllegalStateException("The test account is still in the live list.");
                }
                users.add(snapshot);
                return users;
            }
        };
        new UserSyncService(context.getBean(AuditService.class), context.getBean(UserRepository.class), keycloak,
                context.getBean(ImportedUserSystemRoleService.class), context.getBean(UserPurgeService.class),
                context.getBean(MeterRegistry.class)).syncUsers();
    }
}
