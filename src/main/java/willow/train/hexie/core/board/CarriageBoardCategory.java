package willow.train.hexie.core.board;

/** Logical editing groups exposed by the Carriage Management Board (车厢管理板). */
public enum CarriageBoardCategory {
    CARRIAGE_TYPE,
    LACQUERED_BOARD,
    CARRIAGE_NO,
    TRAIN_SPEED,
    MODERN_MARKING,
    PANEL_TEXT,
    ELECTRONIC_NUMBER,
    HEAD_NUMBER,
    ENDFACE_25G,
    APPEARANCE,
    BOGEY;

    public int bit() {
        return 1 << ordinal();
    }

    public boolean inMask(int mask) {
        return (mask & bit()) != 0;
    }

    public static int allMask() {
        return (1 << values().length) - 1;
    }
}
