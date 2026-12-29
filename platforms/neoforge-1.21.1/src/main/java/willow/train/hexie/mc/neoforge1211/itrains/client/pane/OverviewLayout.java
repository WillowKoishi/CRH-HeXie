package willow.train.hexie.mc.neoforge1211.itrains.client.pane;

/**
 * Geometry relative to the overview pane. Rendering, tooltips and input all use the
 * current pane origin and scroll offset, even between two frames.
 */
final class OverviewLayout {
    static final int CARD_H = 26;
    static final int BOARD = -2, NONE = -1;
    private static final int GAP = 4;
    private static final int STEP = CARD_H + GAP;

    final int width, viewport, top, height, innerWidth, boardHeight, cardsTop, hintTop, totalHeight, maxScroll;
    private final int leftWidth, cards;

    OverviewLayout(int width, int height, boolean preview, int boardHeight, int cards, boolean hint,
                   boolean fullscreen) {
        this.width = width;
        this.boardHeight = boardHeight;
        this.cards = cards;
        // At the smallest window sizes leave a complete row below the preview.
        int previewHeight = Math.max(100, height * 64 / 100);
        if (!fullscreen) previewHeight = Math.min(156, previewHeight);
        viewport = preview && height >= 120 ? Math.min(height - GAP - CARD_H - 2, previewHeight) : 0;
        top = viewport > 0 ? viewport + GAP : 0;
        this.height = Math.max(0, height - top);
        cardsTop = boardHeight == 0 ? 0 : boardHeight + 5;
        int bottom = cardsTop + Math.max(0, (cards + 1) / 2 * STEP - GAP);
        hintTop = hint ? bottom + 5 : -1;
        totalHeight = hint ? hintTop + 17 : bottom;
        maxScroll = Math.max(0, totalHeight - this.height);
        innerWidth = width - (maxScroll > 0 ? 8 : 0);
        leftWidth = (innerWidth - GAP) / 2;
    }

    int x(int i) { return i % 2 == 0 ? 0 : leftWidth + GAP; }
    int y(int i) { return cardsTop + i / 2 * STEP; }
    int width(int i) { return i % 2 == 0 ? leftWidth : innerWidth - leftWidth - GAP; }

    boolean inList(double x, double y) {
        return x >= 0 && x < width && y >= top && y < top + height;
    }

    int hit(double x, double y, int scroll) {
        if (!inList(x, y) || x >= innerWidth) return NONE;
        double rowY = y - top + scroll;
        if (rowY < boardHeight) return BOARD;
        rowY -= cardsTop;
        if (rowY < 0 || rowY % STEP >= CARD_H) return NONE;
        if (x >= leftWidth && x < leftWidth + GAP) return NONE;
        int index = (int) (rowY / STEP) * 2 + (x < leftWidth ? 0 : 1);
        return index < cards ? index : NONE;
    }
}
