package de.aivot.prosuna.backend.process.permissions;

import de.aivot.prosuna.backend.permissions.models.PermissionEntry;
import de.aivot.prosuna.backend.permissions.models.PermissionProvider;
import jakarta.annotation.Nonnull;
import org.springframework.stereotype.Component;

import java.util.Optional;

@Component
public class ProcessInstancePermissionProvider implements PermissionProvider {
    public static final String PROCESS_INSTANCE_TRIGGER = "process_instance.trigger";
    public static final String PROCESS_INSTANCE_READ = "process_instance.read";
    public static final String PROCESS_INSTANCE_EXPORT = "process_instance.export";
    public static final String PROCESS_INSTANCE_UPDATE = "process_instance.update";
    public static final String PROCESS_INSTANCE_DELETE = "process_instance.delete";
    public static final String PROCESS_INSTANCE_TERMINATE = "process_instance.terminate";
    public static final String PROCESS_INSTANCE_PAUSE_RESUME = "process_instance.pause_resume";
    public static final String PROCESS_INSTANCE_EDIT_DATA = "process_instance.edit_data";
    public static final String PROCESS_INSTANCE_REASSIGN = "process_instance.reassign";
    public static final String PROCESS_INSTANCE_COMMUNICATION_INTERNAL = "process_instance.communication.internal";
    public static final String PROCESS_INSTANCE_COMMUNICATION_EXTERNAL = "process_instance.communication.external";
    public static final String PROCESS_INSTANCE_EDIT_TASK = "process_instance.edit_task";
    public static final String PROCESS_INSTANCE_RESTART_FAILED = "process_instance.restart_failed";
    public static final String PROCESS_INSTANCE_MIGRATE = "process_instance.migrate";

    @Override
    public String getContextLabel() {
        return "Vorgänge";
    }

    @Override
    public PermissionEntry[] getPermissions() {
        return new PermissionEntry[]{
                PermissionEntry.of(PROCESS_INSTANCE_TRIGGER, "Vorgang starten", "Erlaubt das Starten neuer Vorgänge."),
                PermissionEntry.of(PROCESS_INSTANCE_READ, "Vorgang anzeigen", "Erlaubt das Anzeigen von Vorgängen."),
                PermissionEntry.of(PROCESS_INSTANCE_EXPORT, "Vorgang exportieren", "Erlaubt den Download des Vorgangsverlaufs und der Exportpakete für einsehbare Vorgänge."),
                PermissionEntry.of(PROCESS_INSTANCE_UPDATE, "Vorgang bearbeiten", "Erlaubt das Bearbeiten von Vorgängen."),
                PermissionEntry.of(PROCESS_INSTANCE_DELETE, "Vorgang löschen", "Erlaubt das Löschen von Vorgängen."),
                PermissionEntry.of(PROCESS_INSTANCE_PAUSE_RESUME, "Vorgang sperren und entsperren", "Erlaubt das Sperren und Entsperren von Vorgängen sowie das Anpassen bestehender Fristen beim Entsperren."),
                PermissionEntry.of(PROCESS_INSTANCE_TERMINATE, "Vorgang manuell beenden", "Erlaubt das endgültige Beenden eines Vorgangs einschließlich aller offenen Aufgaben."),
                PermissionEntry.of(PROCESS_INSTANCE_EDIT_DATA, "Vorgangsdaten bearbeiten", "Erlaubt das manuelle Bearbeiten von Daten innerhalb eines Vorgangs."),
                PermissionEntry.of(PROCESS_INSTANCE_REASSIGN, "Vorgang neu zuweisen", "Erlaubt das Zuweisen eines Vorgangs an andere Mitarbeiter:innen."),
                PermissionEntry.of(PROCESS_INSTANCE_COMMUNICATION_INTERNAL, "Interne Kommunikation", "Erlaubt die interne Kommunikation innerhalb eines Vorgangs."),
                PermissionEntry.of(PROCESS_INSTANCE_COMMUNICATION_EXTERNAL, "Externe Kommunikation", "Erlaubt die externe Kommunikation aus einem Vorgang heraus."),
                PermissionEntry.of(PROCESS_INSTANCE_EDIT_TASK, "Aufgaben bearbeiten", "Erlaubt das Bearbeiten von Aufgaben innerhalb eines Vorgangs."),
                PermissionEntry.of(PROCESS_INSTANCE_RESTART_FAILED, "Fehlgeschlagene Vorgänge fortsetzen und Aufgaben erneut ausführen", "Erlaubt das Fortsetzen fehlgeschlagener Vorgänge und das erneute Ausführen fehlgeschlagener Aufgaben."),
                PermissionEntry.of(PROCESS_INSTANCE_MIGRATE, "Vorgang migrieren", "Erlaubt die Migration von Vorgängen auf eine neue Version."),
        };
    }

    @Override
    public boolean supportsDomainRoleAssignment() {
        return true;
    }

    @Nonnull
    @Override
    public Optional<SearchPermission> getSearchPermission() {
        return Optional.of(new PermissionProvider.SearchPermission(
                "process_instances",
                PROCESS_INSTANCE_READ
        ));
    }
}
