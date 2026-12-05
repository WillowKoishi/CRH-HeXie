package willow.train.hexie.core.modelworkbench;

/**
 * Role assigned to a top-level group or model in the Model Workbench outliner.
 * Extensible for future functional component types (lights, pantographs, seats, etc.).
 */
public enum WorkbenchNodeType {
    STATIC("static"),
    DOOR("door");

    private final String id;

    WorkbenchNodeType(String id) {
        this.id = id;
    }

    public String id() {
        return id;
    }

    public static WorkbenchNodeType fromId(String id) {
        if (id != null) {
            for (WorkbenchNodeType t : values()) {
                if (t.id.equalsIgnoreCase(id)) return t;
            }
        }
        return STATIC;
    }

    public WorkbenchNodeType next() {
        WorkbenchNodeType[] all = values();
        return all[(ordinal() + 1) % all.length];
    }
}
