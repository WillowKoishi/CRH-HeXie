package willow.train.hexie.consist.model;

public enum CouplingKind {
    RIGID,
    ARTICULATED;

    public boolean isRigid() {
        return this == RIGID;
    }

    /**
     * Enforces the verbatim {@code H:\hexie} rigid-only coupling constraint contract, throwing
     * {@link UnsupportedOperationException} for non-{@link #RIGID} endpoints.
     */
    public void requireRigid() {
        if (this != RIGID) {
            throw new UnsupportedOperationException(
                    "Articulated constraints require their own animation/constraint adapter");
        }
    }
}
