package willow.train.hexie.consist.model;

public enum CouplingKind {
    RIGID,
    ARTICULATED;

    public boolean isRigid() {
        return this == RIGID;
    }

    /** For callers that specifically require an ordinary hook and arm. */
    public void requireRigid() {
        if (this != RIGID) {
            throw new UnsupportedOperationException("This operation requires a rigid coupling");
        }
    }
}
