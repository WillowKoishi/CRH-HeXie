package willow.train.hexie.core.creative;

import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import javax.annotation.Nullable;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackLinkedSet;

/**
 * Shared 9-column virtual creative grid layout backing both {@link SectionedCreativeTab}
 * and sub-tab filtered views. Keeps banner rows, row-boundary padding, real section items,
 * and sidebar section anchors in one common-safe structure.
 */
public final class SectionedGridLayout {
    public static final int COLUMNS = 9;
    public static final SectionedGridLayout EMPTY = new SectionedGridLayout(
            List.of(), new Int2ObjectOpenHashMap<>(), new Int2ObjectOpenHashMap<>(), List.of());

    public record SectionInput(
            @Nullable BannerSection banner,
            @Nullable ResourceLocation iconItemId,
            @Nullable ResourceLocation iconTexture,
            List<ItemStack> items
    ) {}

    public record GroupInput(
            Component label,
            @Nullable ResourceLocation iconItemId,
            @Nullable ResourceLocation iconTexture,
            List<SectionInput> sections
    ) {}

    public record SectionAnchor(
            int bannerRow,
            @Nullable BannerSection banner,
            @Nullable ResourceLocation iconItemId,
            @Nullable ResourceLocation iconTexture,
            Component label
    ) {}

    private final List<ItemStack> layoutItems;
    private final Int2ObjectMap<BannerSection> bannerRows;
    private final Int2ObjectMap<List<ItemStack>> bannerSectionItems;
    private final List<SectionAnchor> sectionAnchors;

    private SectionedGridLayout(
            List<ItemStack> layoutItems,
            Int2ObjectMap<BannerSection> bannerRows,
            Int2ObjectMap<List<ItemStack>> bannerSectionItems,
            List<SectionAnchor> sectionAnchors
    ) {
        this.layoutItems = Collections.unmodifiableList(layoutItems);
        this.bannerRows = bannerRows;
        this.bannerSectionItems = bannerSectionItems;
        this.sectionAnchors = List.copyOf(sectionAnchors);
    }

    public static SectionedGridLayout build(List<SectionInput> sections) {
        return build(List.of(), sections, null, null, List.of());
    }

    /**
     * Builds one continuous 9-column virtual grid spanning multiple logical groups (e.g. 25B, 25G,
     * 25K, ...). Items are deduplicated within each group so shared sections stay complete under
     * every group, while scrolling flows seamlessly across all groups and {@link #sectionAnchors()}
     * exposes one sidebar anchor per group pointing to that group's first row.
     */
    public static SectionedGridLayout buildContinuousGroups(List<GroupInput> groups) {
        List<ItemStack> items = new ArrayList<>();
        Int2ObjectMap<BannerSection> banners = new Int2ObjectOpenHashMap<>();
        Int2ObjectMap<List<ItemStack>> sectionItemsByRow = new Int2ObjectOpenHashMap<>();
        List<SectionAnchor> anchors = new ArrayList<>();

        for (GroupInput group : groups) {
            padToRowBoundary(items);
            int groupStartRow = items.size() / COLUMNS;
            BannerSection firstBanner = null;
            Set<ItemStack> placedInGroup = ItemStackLinkedSet.createTypeAndComponentsSet();

            for (SectionInput section : group.sections()) {
                BannerSection banner = section.banner();
                int bannerRow = -1;
                if (banner != null) {
                    padToRowBoundary(items);
                    bannerRow = items.size() / COLUMNS;
                    if (firstBanner == null) {
                        firstBanner = banner;
                    }
                    banners.put(bannerRow, banner);
                    for (int i = 0; i < COLUMNS; i++) {
                        items.add(ItemStack.EMPTY);
                    }
                }
                List<ItemStack> resolvedSectionItems = new ArrayList<>();
                for (ItemStack stack : section.items()) {
                    if (isPlaceable(stack, null) && placedInGroup.add(stack)) {
                        items.add(stack);
                        resolvedSectionItems.add(stack);
                    }
                }
                if (banner != null) {
                    sectionItemsByRow.put(bannerRow, List.copyOf(resolvedSectionItems));
                }
            }

            anchors.add(new SectionAnchor(
                    groupStartRow, firstBanner, group.iconItemId(), group.iconTexture(), group.label()));
        }

        return new SectionedGridLayout(items, banners, sectionItemsByRow, anchors);
    }

    public static SectionedGridLayout build(
            List<ItemStack> topItems,
            List<SectionInput> sections,
            @Nullable Set<ItemStack> allowed,
            @Nullable BannerSection extraItemsTargetBanner,
            List<ItemStack> extraItems
    ) {
        Set<ItemStack> placed = ItemStackLinkedSet.createTypeAndComponentsSet();
        List<ItemStack> items = new ArrayList<>();
        Int2ObjectMap<BannerSection> banners = new Int2ObjectOpenHashMap<>();
        Int2ObjectMap<List<ItemStack>> sectionItemsByRow = new Int2ObjectOpenHashMap<>();
        List<SectionAnchor> anchors = new ArrayList<>();

        for (ItemStack stack : topItems) {
            if (isPlaceable(stack, allowed) && placed.add(stack)) {
                items.add(stack);
            }
        }

        boolean extrasMergedIntoSection = false;
        for (SectionInput section : sections) {
            BannerSection banner = section.banner();
            int bannerRow = -1;
            if (banner != null) {
                padToRowBoundary(items);
                bannerRow = items.size() / COLUMNS;
                banners.put(bannerRow, banner);
                for (int i = 0; i < COLUMNS; i++) {
                    items.add(ItemStack.EMPTY);
                }
            }

            List<ItemStack> resolvedSectionItems = new ArrayList<>();
            for (ItemStack stack : section.items()) {
                if (isPlaceable(stack, allowed) && placed.add(stack)) {
                    items.add(stack);
                    resolvedSectionItems.add(stack);
                }
            }

            if (banner != null && !extrasMergedIntoSection && extraItemsTargetBanner != null
                    && extraItemsTargetBanner.equals(banner)) {
                for (ItemStack stack : extraItems) {
                    if (isPlaceable(stack, allowed) && placed.add(stack)) {
                        items.add(stack);
                        resolvedSectionItems.add(stack);
                    }
                }
                extrasMergedIntoSection = true;
            }

            if (banner != null) {
                sectionItemsByRow.put(bannerRow, List.copyOf(resolvedSectionItems));
                anchors.add(new SectionAnchor(
                        bannerRow, banner, section.iconItemId(), section.iconTexture(), banner.title()));
            }
        }

        if (!extrasMergedIntoSection && !extraItems.isEmpty()) {
            List<ItemStack> remainingExtras = new ArrayList<>();
            for (ItemStack stack : extraItems) {
                if (isPlaceable(stack, allowed) && placed.add(stack)) {
                    remainingExtras.add(stack);
                }
            }
            if (!remainingExtras.isEmpty()) {
                padToRowBoundary(items);
                items.addAll(remainingExtras);
            }
        }

        return new SectionedGridLayout(items, banners, sectionItemsByRow, anchors);
    }

    private static boolean isPlaceable(@Nullable ItemStack stack, @Nullable Set<ItemStack> allowed) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        return allowed == null || allowed.contains(stack);
    }

    private static void padToRowBoundary(List<ItemStack> items) {
        int remainder = items.size() % COLUMNS;
        if (remainder != 0) {
            int pad = COLUMNS - remainder;
            for (int i = 0; i < pad; i++) {
                items.add(ItemStack.EMPTY);
            }
        }
    }

    public List<ItemStack> layoutItems() {
        return this.layoutItems;
    }

    @Nullable
    public BannerSection bannerAtRow(int row) {
        return this.bannerRows.get(row);
    }

    public List<ItemStack> sectionItemsAtRow(int row) {
        return this.bannerSectionItems.getOrDefault(row, List.of());
    }

    public boolean isBannerRow(int row) {
        return this.bannerRows.containsKey(row);
    }

    public boolean hasBanners() {
        return !this.bannerRows.isEmpty();
    }

    public List<SectionAnchor> sectionAnchors() {
        return this.sectionAnchors;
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
