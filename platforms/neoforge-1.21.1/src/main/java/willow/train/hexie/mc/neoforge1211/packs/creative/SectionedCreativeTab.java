package willow.train.hexie.mc.neoforge1211.packs.creative;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Supplier;
import javax.annotation.Nullable;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.flag.FeatureFlagSet;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackLinkedSet;
import net.minecraft.world.level.ItemLike;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.creative.BannerSpec;
import willow.train.hexie.creative.SectionedGridPlanner;

/**
 * A {@link CreativeModeTab} supporting scrollable full-row {@link BannerSpec} headers planned by
 * {@code :core} {@link SectionedGridPlanner}. Real items remain cleanly in vanilla
 * {@code displayItems} and {@code displayItemsSearchTab} without registering placeholder items.
 */
public class SectionedCreativeTab extends CreativeModeTab {
    public static final int COLUMNS = SectionedGridPlanner.COLUMNS;

    private final List<BiConsumer<ItemDisplayParameters, SectionOutput>> topPopulators;
    private final List<SectionDefinition> sectionDefinitions;
    @Nullable
    private final BannerSpec extraItemsTargetBanner;

    private List<ItemStack> rawTopItems = List.of();
    private List<RecordedSection> rawSections = List.of();

    private SectionedGridPlanner.PlannedGrid<ItemStack> layout = SectionedGridPlanner.PlannedGrid.empty();
    @Nullable
    private Collection<ItemStack> layoutDisplaySnapshot;
    private int layoutDisplaySize = -1;

    protected SectionedCreativeTab(
            CreativeModeTab.Builder builder,
            List<BiConsumer<ItemDisplayParameters, SectionOutput>> topPopulators,
            List<SectionDefinition> sectionDefinitions,
            @Nullable BannerSpec extraItemsTargetBanner
    ) {
        super(builder);
        this.topPopulators = List.copyOf(topPopulators);
        this.sectionDefinitions = List.copyOf(sectionDefinitions);
        this.extraItemsTargetBanner = extraItemsTargetBanner;
    }

    public static Builder sectionedBuilder() {
        return new Builder();
    }

    @Override
    public void buildContents(ItemDisplayParameters parameters) {
        super.buildContents(parameters);
        rebuildLayout();
    }

    private void generateContents(ItemDisplayParameters parameters, Output vanillaOutput) {
        List<ItemStack> capturedTop = new ArrayList<>();
        List<RecordedSection> capturedSections = new ArrayList<>();
        Set<ItemStack> emittedParent = ItemStackLinkedSet.createTypeAndComponentsSet();
        Set<ItemStack> emittedSearch = ItemStackLinkedSet.createTypeAndComponentsSet();
        FeatureFlagSet enabledFeatures = parameters.enabledFeatures();

        SectionOutput topOutput = new RecordingOutput(vanillaOutput, capturedTop, emittedParent, emittedSearch, enabledFeatures);
        for (BiConsumer<ItemDisplayParameters, SectionOutput> populator : this.topPopulators) {
            populator.accept(parameters, topOutput);
        }

        for (SectionDefinition definition : this.sectionDefinitions) {
            List<ItemStack> capturedSectionItems = new ArrayList<>();
            SectionOutput sectionOutput = new RecordingOutput(
                    vanillaOutput, capturedSectionItems, emittedParent, emittedSearch, enabledFeatures);
            definition.populator().accept(parameters, sectionOutput);
            capturedSections.add(new RecordedSection(
                    definition.banner(), definition.iconItemId(), definition.iconTexture(), List.copyOf(capturedSectionItems)));
        }

        this.rawTopItems = List.copyOf(capturedTop);
        this.rawSections = List.copyOf(capturedSections);
    }

    /**
     * Rebuilds the virtual 9-column grid layout and banner row index from the current authoritative
     * {@link #getDisplayItems()} (which includes any items added or removed by
     * {@code BuildCreativeModeTabContentsEvent}).
     */
    public void rebuildLayout() {
        Collection<ItemStack> currentDisplayItems = this.getDisplayItems();
        Set<ItemStack> allowed = ItemStackLinkedSet.createTypeAndComponentsSet();
        allowed.addAll(currentDisplayItems);

        Set<ItemStack> declared = ItemStackLinkedSet.createTypeAndComponentsSet();
        for (ItemStack stack : this.rawTopItems) {
            if (!stack.isEmpty() && allowed.contains(stack)) {
                declared.add(stack);
            }
        }
        for (RecordedSection section : this.rawSections) {
            for (ItemStack stack : section.items()) {
                if (!stack.isEmpty() && allowed.contains(stack)) {
                    declared.add(stack);
                }
            }
        }

        List<ItemStack> extraItems = new ArrayList<>();
        for (ItemStack stack : currentDisplayItems) {
            if (!stack.isEmpty() && !declared.contains(stack)) {
                extraItems.add(stack);
            }
        }

        List<SectionedGridPlanner.SectionInput<ItemStack>> inputs = new ArrayList<>(this.rawSections.size());
        for (RecordedSection section : this.rawSections) {
            inputs.add(new SectionedGridPlanner.SectionInput<>(
                    section.banner(), section.iconItemId(), section.iconTexture(), section.items()));
        }

        this.layout = SectionedGridPlanner.build(
                this.rawTopItems,
                inputs,
                allowed::contains,
                this.extraItemsTargetBanner,
                extraItems,
                ItemStack.EMPTY,
                NeoForgeCreativeCatalogAdapter::itemStackDedupKey
        );
        this.layoutDisplaySnapshot = currentDisplayItems;
        this.layoutDisplaySize = currentDisplayItems.size();
    }

    private void ensureLayoutCurrent() {
        Collection<ItemStack> current = this.getDisplayItems();
        if (this.layoutDisplaySnapshot != current || this.layoutDisplaySize != current.size()) {
            rebuildLayout();
        }
    }

    public SectionedGridPlanner.PlannedGrid<ItemStack> getLayout() {
        ensureLayoutCurrent();
        return this.layout;
    }

    public List<ItemStack> getLayoutItems() {
        return getLayout().layoutItems();
    }

    @Nullable
    public BannerSpec getBannerAtRow(int row) {
        return getLayout().bannerAtRow(row);
    }

    public List<ItemStack> getSectionItemsAtRow(int row) {
        return getLayout().sectionItemsAtRow(row);
    }

    public boolean isBannerRow(int row) {
        return getLayout().isBannerRow(row);
    }

    private record SectionDefinition(
            @Nullable BannerSpec banner,
            @Nullable BlockId iconItemId,
            @Nullable BlockId iconTexture,
            BiConsumer<ItemDisplayParameters, SectionOutput> populator
    ) {}

    private record RecordedSection(
            @Nullable BannerSpec banner,
            @Nullable BlockId iconItemId,
            @Nullable BlockId iconTexture,
            List<ItemStack> items
    ) {}

    public interface SectionOutput extends CreativeModeTab.Output {
        default void acceptAllItems(ItemLike... items) {
            for (ItemLike item : items) {
                if (item != null) {
                    accept(item);
                }
            }
        }
    }

    private static final class RecordingOutput implements SectionOutput {
        private final Output delegate;
        private final List<ItemStack> recorded;
        private final Set<ItemStack> emittedParent;
        private final Set<ItemStack> emittedSearch;
        private final FeatureFlagSet enabledFeatures;

        private RecordingOutput(
                Output delegate,
                List<ItemStack> recorded,
                Set<ItemStack> emittedParent,
                Set<ItemStack> emittedSearch,
                FeatureFlagSet enabledFeatures
        ) {
            this.delegate = delegate;
            this.recorded = recorded;
            this.emittedParent = emittedParent;
            this.emittedSearch = emittedSearch;
            this.enabledFeatures = enabledFeatures;
        }

        @Override
        public void accept(ItemStack stack, TabVisibility visibility) {
            if (stack == null || stack.isEmpty()) {
                return;
            }
            boolean wantsParent = visibility != TabVisibility.SEARCH_TAB_ONLY;
            boolean wantsSearch = visibility != TabVisibility.PARENT_TAB_ONLY;

            boolean addParent = wantsParent && this.emittedParent.add(stack);
            boolean addSearch = wantsSearch && this.emittedSearch.add(stack);
            if (!addParent && !addSearch) {
                return;
            }

            TabVisibility effectiveVisibility;
            if (addParent && addSearch) {
                effectiveVisibility = TabVisibility.PARENT_AND_SEARCH_TABS;
            } else if (addParent) {
                effectiveVisibility = TabVisibility.PARENT_TAB_ONLY;
            } else {
                effectiveVisibility = TabVisibility.SEARCH_TAB_ONLY;
            }

            this.delegate.accept(stack, effectiveVisibility);
            if (addParent && stack.getItem().isEnabled(this.enabledFeatures)) {
                this.recorded.add(stack);
            }
        }
    }

    public static final class Builder {
        private final CreativeModeTab.Builder delegate = CreativeModeTab.builder();
        private final List<BiConsumer<ItemDisplayParameters, SectionOutput>> topPopulators = new ArrayList<>();
        private final List<SectionDefinition> sections = new ArrayList<>();
        @Nullable
        private BannerSpec extraItemsTargetBanner;

        public Builder title(Component title) {
            this.delegate.title(title);
            return this;
        }

        public Builder hideTitle() {
            this.delegate.hideTitle();
            return this;
        }

        public Builder icon(Supplier<ItemStack> iconGenerator) {
            this.delegate.icon(iconGenerator);
            return this;
        }

        public Builder withTabsBefore(ResourceLocation... tabs) {
            this.delegate.withTabsBefore(tabs);
            return this;
        }

        @SafeVarargs
        public final Builder withTabsBefore(ResourceKey<CreativeModeTab>... tabs) {
            this.delegate.withTabsBefore(tabs);
            return this;
        }

        public Builder withTabsAfter(ResourceLocation... tabs) {
            this.delegate.withTabsAfter(tabs);
            return this;
        }

        @SafeVarargs
        public final Builder withTabsAfter(ResourceKey<CreativeModeTab>... tabs) {
            this.delegate.withTabsAfter(tabs);
            return this;
        }

        public Builder backgroundTexture(ResourceLocation texture) {
            this.delegate.backgroundTexture(texture);
            return this;
        }

        public Builder withLabelColor(int labelColor) {
            this.delegate.withLabelColor(labelColor);
            return this;
        }

        public Builder withSlotColor(int slotColor) {
            this.delegate.withSlotColor(slotColor);
            return this;
        }

        public Builder configureTab(Consumer<CreativeModeTab.Builder> customizer) {
            Objects.requireNonNull(customizer, "customizer").accept(this.delegate);
            return this;
        }

        public Builder topItems(Consumer<SectionOutput> populator) {
            Objects.requireNonNull(populator, "populator");
            this.topPopulators.add((params, out) -> populator.accept(out));
            return this;
        }

        public Builder topItems(BiConsumer<CreativeModeTab.ItemDisplayParameters, SectionOutput> populator) {
            Objects.requireNonNull(populator, "populator");
            this.topPopulators.add(populator);
            return this;
        }

        public Builder section(@Nullable BannerSpec banner, Consumer<SectionOutput> populator) {
            return section(banner, null, null, populator);
        }

        public Builder section(
                @Nullable BannerSpec banner,
                BiConsumer<CreativeModeTab.ItemDisplayParameters, SectionOutput> populator
        ) {
            return section(banner, null, null, populator);
        }

        public Builder section(
                @Nullable BannerSpec banner,
                @Nullable BlockId iconItemId,
                Consumer<SectionOutput> populator
        ) {
            return section(banner, iconItemId, null, populator);
        }

        public Builder section(
                @Nullable BannerSpec banner,
                @Nullable BlockId iconItemId,
                BiConsumer<CreativeModeTab.ItemDisplayParameters, SectionOutput> populator
        ) {
            return section(banner, iconItemId, null, populator);
        }

        public Builder section(
                @Nullable BannerSpec banner,
                @Nullable BlockId iconItemId,
                @Nullable BlockId iconTexture,
                Consumer<SectionOutput> populator
        ) {
            Objects.requireNonNull(populator, "populator");
            this.sections.add(new SectionDefinition(banner, iconItemId, iconTexture, (params, out) -> populator.accept(out)));
            return this;
        }

        public Builder section(
                @Nullable BannerSpec banner,
                @Nullable BlockId iconItemId,
                @Nullable BlockId iconTexture,
                BiConsumer<CreativeModeTab.ItemDisplayParameters, SectionOutput> populator
        ) {
            Objects.requireNonNull(populator, "populator");
            this.sections.add(new SectionDefinition(banner, iconItemId, iconTexture, populator));
            return this;
        }

        public Builder appendExtraItemsTo(BannerSpec targetBanner) {
            this.extraItemsTargetBanner = Objects.requireNonNull(targetBanner, "targetBanner");
            return this;
        }

        public SectionedCreativeTab build() {
            List<BiConsumer<ItemDisplayParameters, SectionOutput>> topCopy = List.copyOf(this.topPopulators);
            List<SectionDefinition> sectionsCopy = List.copyOf(this.sections);
            BannerSpec extraTarget = this.extraItemsTargetBanner;
            AtomicReference<SectionedCreativeTab> selfRef = new AtomicReference<>();

            this.delegate.displayItems((params, output) -> {
                SectionedCreativeTab tab = selfRef.get();
                if (tab != null) {
                    tab.generateContents(params, output);
                }
            });
            this.delegate.withTabFactory(tabBuilder -> {
                SectionedCreativeTab tab = new SectionedCreativeTab(tabBuilder, topCopy, sectionsCopy, extraTarget);
                selfRef.set(tab);
                return tab;
            });

            return (SectionedCreativeTab) this.delegate.build();
        }
    }
}
