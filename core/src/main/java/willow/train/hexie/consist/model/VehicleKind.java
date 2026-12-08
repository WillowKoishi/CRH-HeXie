package willow.train.hexie.consist.model;

import java.util.Optional;

/** Identifies whether a consist runs purely on HeXie native tracks or also mirrors to an external track layer. */
public enum VehicleKind {
    NATIVE("native", false),
    EXTERNAL_COMPAT("external_compat", true);

    private final String id;
    private final boolean externalCompat;

    VehicleKind(String id, boolean externalCompat) {
        this.id = id;
        this.externalCompat = externalCompat;
    }

    public String id() { return id; }
    public boolean isNative() { return this == NATIVE; }
    public boolean usesExternalCompatProjection() { return externalCompat; }

    public static VehicleKind fromId(String id) {
        return tryFromId(id).orElseThrow(() -> new IllegalArgumentException("Unknown vehicle kind: " + id));
    }

    public static Optional<VehicleKind> tryFromId(String id) {
        for (VehicleKind kind : values()) {
            if (kind.id.equals(id)) return Optional.of(kind);
        }
        return Optional.empty();
    }
}
