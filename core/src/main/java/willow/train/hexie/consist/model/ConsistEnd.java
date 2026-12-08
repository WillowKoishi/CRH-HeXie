package willow.train.hexie.consist.model;

/**
 * Identifies which logical end of an ordered train consist participates in an operation
 * such as 4-way end-to-end coupling ({@code FRONT} = index {@code 0}, {@code REAR} = index {@code size - 1}).
 */
public enum ConsistEnd {
    FRONT,
    REAR;

    /** Returns the opposite end of a consist ({@link #FRONT} &lt;-&gt; {@link #REAR}). */
    public ConsistEnd opposite() {
        return this == FRONT ? REAR : FRONT;
    }

    /** Returns the carriage list index corresponding to this end for a non-empty consist of {@code consistSize} carriages. */
    public int carriageIndex(int consistSize) {
        if (consistSize <= 0) {
            throw new IllegalArgumentException("Consist size must be positive: " + consistSize);
        }
        return this == FRONT ? 0 : consistSize - 1;
    }
}
