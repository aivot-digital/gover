package de.aivot.prosuna.backend.process.enums;

public enum ProcessInstanceIntervention {
    InstanceLocked(ProcessInstanceEventType.InstanceLocked),
    InstanceUnlocked(ProcessInstanceEventType.InstanceUnlocked),
    InstanceTerminated(ProcessInstanceEventType.InstanceTerminated);

    private final ProcessInstanceEventType eventType;

    ProcessInstanceIntervention(ProcessInstanceEventType eventType) {
        this.eventType = eventType;
    }

    public ProcessInstanceEventType eventType() {
        return eventType;
    }
}
