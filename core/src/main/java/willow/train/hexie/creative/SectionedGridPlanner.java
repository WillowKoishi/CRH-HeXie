package willow.train.hexie.creative;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import willow.train.hexie.base.space.BlockId;

/**
 * Pure-Java 9-column virtual creative grid planner generic over slot payload {@code T}.
 * Preserves exact banner row placement, row-boundary padding, per-section item lists, extra-item
 * routing, per-group continuous layout deduplication, and sidebar anchor tracking.
 */
public final class SectionedGridPlanner {
    public static final int COLUMNS = 9;

    private SectionedGridPlanner() {}

    public record SectionInput<T>(
            BannerSpec banner,
            BlockId iconItemId,
            BlockId iconTexture,
            List<T> items
    ) {
        public SectionInput {
            items = items == null ? List.of() : Collections.unmodifiableList(new ArrayList<>(items));
        }
    }

    public record GroupInput<T>(
            String labelKey,
            BlockId iconItemId,
            BlockId iconTexture,
            List<SectionInput<T>> sections
    ) {
        public GroupInput {
            Objects.requireNonNull(labelKey, "labelKey");
            sections = sections == null ? List.of() : List.copyOf(sections);
        }
    }

    public record SectionAnchor(
            int bannerRow,
            BannerSpec banner,
            BlockId iconItemId,
            BlockId iconTexture,
            String labelKey
    ) {
        public SectionAnchor {
            Objects.requireNonNull(labelKey, "labelKey");
        }
    }

    public record PlannedGrid<T>(
            List<T> layoutItems,
            Map<Integer, BannerSpec> bannerRows,
            Map<Integer, List<T>> bannerSectionItems,
            List<SectionAnchor> sectionAnchors
    ) {
        private static final PlannedGrid<?> EMPTY = new PlannedGrid<>(List.of(), Map.of(), Map.of(), List.of());

        public PlannedGrid {
            layoutItems = layoutItems == null
                    ? List.of()
                    : Collections.unmodifiableList(new ArrayList<>(layoutItems));
            bannerRows = bannerRows == null ? Map.of() : Map.copyOf(bannerRows);
            bannerSectionItems = bannerSectionItems == null ? Map.of() : Map.copyOf(bannerSectionItems);
            sectionAnchors = sectionAnchors == null ? List.of() : List.copyOf(sectionAnchors);
        }

        @SuppressWarnings("unchecked")
        public static <T> PlannedGrid<T> empty() {
            return (PlannedGrid<T>) EMPTY;
        }

        public BannerSpec bannerAtRow(int row) {
            return this.bannerRows.get(row);
        }

        public List<T> sectionItemsAtRow(int row) {
            return this.bannerSectionItems.getOrDefault(row, List.of());
        }

        public boolean isBannerRow(int row) {
            return this.bannerRows.containsKey(row);
        }

        public boolean hasBanners() {
            return !this.bannerRows.isEmpty();
        }

        /**
         * Returns the index into {@link #sectionAnchors()} corresponding to the banner currently
         * active at the top of the creative viewport ({@code startRow}).
         */
        public int activeSectionIndexForStartRow(int startRow) {
            if (this.sectionAnchors.isEmpty()) {
                return -1;
            }
            int active = 0;
            for (int i = 0; i < this.sectionAnchors.size(); i++) {
                if (this.sectionAnchors.get(i).bannerRow() <= startRow) {
                    active = i;
                } else {
                    break;
                }
            }
            return active;
        }
    }

    public static <T> PlannedGrid<T> build(
            List<SectionInput<T>> sections,
            T emptySlot,
            Function<T, Object> dedupKey
    ) {
        return build(List.of(), sections, null, null, List.of(), emptySlot, dedupKey);
    }

    /**
     * Builds one continuous 9-column virtual grid spanning multiple logical groups (e.g. 25B, 25G,
     * 25K, ...). Items are deduplicated within each group so shared sections stay complete under
     * every group, while scrolling flows seamlessly across all groups and
     * {@link PlannedGrid#sectionAnchors()} exposes one sidebar anchor per group pointing to that
     * group's first row.
     */
    public static <T> PlannedGrid<T> buildContinuousGroups(
            List<GroupInput<T>> groups,
            T emptySlot,
            Function<T, Object> dedupKey
    ) {
        return buildContinuousGroups(groups, null, emptySlot, dedupKey);
    }

    public static <T> PlannedGrid<T> buildContinuousGroups(
            List<GroupInput<T>> groups,
            Predicate<T> allowed,
            T emptySlot,
            Function<T, Object> dedupKey
    ) {
        if (groups == null || groups.isEmpty()) {
            return PlannedGrid.empty();
        }
        Function<T, Object> keyFn = dedupKey != null ? dedupKey : item -> item;
        List<T> items = new ArrayList<>();
        Map<Integer, BannerSpec> banners = new LinkedHashMap<>();
        Map<Integer, List<T>> sectionItemsByRow = new LinkedHashMap<>();
        List<SectionAnchor> anchors = new ArrayList<>();

        for (GroupInput<T> group : groups) {
            padToRowBoundary(items, emptySlot);
            int groupStartRow = items.size() / COLUMNS;
            BannerSpec firstBanner = null;
            Set<Object> placedInGroup = new LinkedHashSet<>();

            for (SectionInput<T> section : group.sections()) {
                BannerSpec banner = section.banner();
                int bannerRow = -1;
                if (banner != null) {
                    padToRowBoundary(items, emptySlot);
                    bannerRow = items.size() / COLUMNS;
                    if (firstBanner == null) {
                        firstBanner = banner;
                    }
                    banners.put(bannerRow, banner);
                    for (int i = 0; i < COLUMNS; i++) {
                        items.add(emptySlot);
                    }
                }
                List<T> resolvedSectionItems = new ArrayList<>();
                for (T item : section.items()) {
                    Object key = placeableKey(item, allowed, emptySlot, keyFn);
                    if (key != null && placedInGroup.add(key)) {
                        items.add(item);
                        resolvedSectionItems.add(item);
                    }
                }
                if (banner != null) {
                    sectionItemsByRow.put(bannerRow, List.copyOf(resolvedSectionItems));
                }
            }

            anchors.add(new SectionAnchor(
                    groupStartRow, firstBanner, group.iconItemId(), group.iconTexture(), group.labelKey()));
        }

        return new PlannedGrid<>(items, banners, sectionItemsByRow, anchors);
    }

    public static <T> PlannedGrid<T> build(
            List<T> topItems,
            List<SectionInput<T>> sections,
            Predicate<T> allowed,
            BannerSpec extraTargetBanner,
            List<T> extraItems,
            T emptySlot,
            Function<T, Object> dedupKey
    ) {
        Function<T, Object> keyFn = dedupKey != null ? dedupKey : item -> item;
        Set<Object> placed = new LinkedHashSet<>();
        List<T> items = new ArrayList<>();
        Map<Integer, BannerSpec> banners = new LinkedHashMap<>();
        Map<Integer, List<T>> sectionItemsByRow = new LinkedHashMap<>();
        List<SectionAnchor> anchors = new ArrayList<>();

        if (topItems != null) {
            for (T item : topItems) {
                Object key = placeableKey(item, allowed, emptySlot, keyFn);
                if (key != null && placed.add(key)) {
                    items.add(item);
                }
            }
        }

        boolean extrasMergedIntoSection = false;
        if (sections != null) {
            for (SectionInput<T> section : sections) {
                BannerSpec banner = section.banner();
                int bannerRow = -1;
                if (banner != null) {
                    padToRowBoundary(items, emptySlot);
                    bannerRow = items.size() / COLUMNS;
                    banners.put(bannerRow, banner);
                    for (int i = 0; i < COLUMNS; i++) {
                        items.add(emptySlot);
                    }
                }

                List<T> resolvedSectionItems = new ArrayList<>();
                for (T item : section.items()) {
                    Object key = placeableKey(item, allowed, emptySlot, keyFn);
                    if (key != null && placed.add(key)) {
                        items.add(item);
                        resolvedSectionItems.add(item);
                    }
                }

                if (banner != null && !extrasMergedIntoSection && extraTargetBanner != null
                        && extraTargetBanner.equals(banner)) {
                    if (extraItems != null) {
                        for (T item : extraItems) {
                            Object key = placeableKey(item, allowed, emptySlot, keyFn);
                            if (key != null && placed.add(key)) {
                                items.add(item);
                                resolvedSectionItems.add(item);
                            }
                        }
                    }
                    extrasMergedIntoSection = true;
                }

                if (banner != null) {
                    sectionItemsByRow.put(bannerRow, List.copyOf(resolvedSectionItems));
                    anchors.add(new SectionAnchor(
                            bannerRow, banner, section.iconItemId(), section.iconTexture(), banner.titleKey()));
                }
            }
        }

        if (!extrasMergedIntoSection && extraItems != null && !extraItems.isEmpty()) {
            List<T> remainingExtras = new ArrayList<>();
            for (T item : extraItems) {
                Object key = placeableKey(item, allowed, emptySlot, keyFn);
                if (key != null && placed.add(key)) {
                    remainingExtras.add(item);
                }
            }
            if (!remainingExtras.isEmpty()) {
                padToRowBoundary(items, emptySlot);
                items.addAll(remainingExtras);
            }
        }

        return new PlannedGrid<>(items, banners, sectionItemsByRow, anchors);
    }

    private static <T> Object placeableKey(
            T item,
            Predicate<T> allowed,
            T emptySlot,
            Function<T, Object> keyFn
    ) {
        if (item == null) {
            return null;
        }
        if (emptySlot != null && (item == emptySlot || Objects.equals(item, emptySlot))) {
            return null;
        }
        if (allowed != null && !allowed.test(item)) {
            return null;
        }
        return keyFn.apply(item);
    }

    private static <T> void padToRowBoundary(List<T> items, T emptySlot) {
        int remainder = items.size() % COLUMNS;
        if (remainder != 0) {
            int pad = COLUMNS - remainder;
            for (int i = 0; i < pad; i++) {
                items.add(emptySlot);
            }
        }
    }
}
