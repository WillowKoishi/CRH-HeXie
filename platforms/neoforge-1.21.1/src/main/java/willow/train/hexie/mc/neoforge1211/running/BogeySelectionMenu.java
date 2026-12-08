package willow.train.hexie.mc.neoforge1211.running;

import java.util.List;
import java.util.Optional;
import java.util.TreeMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.space.payload.BogeyAttachmentPayload;
import willow.train.hexie.base.space.payload.BogeyCellData;
import willow.train.hexie.mc.neoforge1211.base.HexieWrenchable;
import willow.train.hexie.mc.neoforge1211.packs.blocks.Crh2aHeadBlocks;
import willow.train.hexie.running.bogey.BogeyTuning;
import willow.train.hexie.running.bogey.BogeyType;

/**
 * Standalone MC 1.21.1 bogey selection &amp; longitudinal-offset container menu opened by
 * {@link BogeyToolItem} on either an arbitrary floor block carrying {@link BogeyAttachmentPayload}
 * or a legacy {@link StandaloneBogeyBlock}.
 */
public final class BogeySelectionMenu extends AbstractContainerMenu {
    private final BlockPos bogeyPos;
    private final StandaloneBogeyBlockEntity standaloneTarget;
    private final boolean attachedTarget;
    private final List<BogeyType> catalog;
    private int initialSelection;
    private boolean initialReversed;
    private int initialFloorHeight = BogeyTuning.DEFAULT_HEIGHT;
    private int initialLongitudinal = 0;
    private String hostFloorBlockKey = "";
    private boolean submitted;

    public BogeySelectionMenu(int containerId, Inventory inv, FriendlyByteBuf extraData) {
        this(containerId, inv, extraData.readBlockPos(), false);
    }

    public BogeySelectionMenu(int containerId, Inventory inv, BlockPos bogeyPos) {
        this(containerId, inv, bogeyPos, true);
    }

    private BogeySelectionMenu(int containerId, Inventory inv, BlockPos bogeyPos, boolean captureTarget) {
        super(NeoForgeRunningRegistries.BOGEY_SELECTION_MENU.get(), containerId);
        this.bogeyPos = bogeyPos.immutable();
        this.catalog = HexieCore.bogeys().selectionCatalog();
        this.initialSelection = 0;

        Level level = inv.player.level();
        BlockState hostState = level.getBlockState(this.bogeyPos);
        StandaloneBogeyBlockEntity resolvedBe =
                level.getBlockEntity(this.bogeyPos) instanceof StandaloneBogeyBlockEntity be ? be : null;
        Optional<BogeyAttachmentPayload> attachedOpt = BogeyAttachmentStore.find(level, this.bogeyPos);

        this.standaloneTarget = captureTarget && !level.isClientSide ? resolvedBe : null;
        this.attachedTarget = attachedOpt.isPresent();

        if (attachedOpt.isPresent()) {
            BogeyCellData bd = attachedOpt.get().bogey();
            initFromBogeyData(bd);
            if (!(hostState.getBlock() instanceof StandaloneBogeyBlock) && !hostState.isAir()) {
                this.hostFloorBlockKey = canonicalBlockStateKey(hostState);
            }
        } else if (resolvedBe != null) {
            initFromBogeyData(resolvedBe.bogeyData());
        }
    }

    private void initFromBogeyData(BogeyCellData bd) {
        if (bd == null) return;
        String cur = bd.bogeyTypeId();
        this.initialReversed = bd.reversed();
        this.initialFloorHeight = bd.floorHeight();
        this.initialLongitudinal = bd.longitudinal();
        for (int i = 0; i < catalog.size(); i++) {
            if (catalog.get(i).id().toString().equals(cur)) {
                this.initialSelection = i;
                break;
            }
        }
    }

    public BlockPos bogeyPos() { return bogeyPos; }
    public List<BogeyType> catalog() { return catalog; }
    public int initialSelection() { return initialSelection; }
    public boolean initialReversed() { return initialReversed; }
    public int initialFloorHeight() { return initialFloorHeight; }
    public int initialLongitudinal() { return initialLongitudinal; }
    public String hostFloorBlockKey() { return hostFloorBlockKey; }

    public static String blockStateKeyForBogeyType(String bogeyTypeId) {
        Block target = resolveBlockForBogeyType(bogeyTypeId);
        if (target == null) return null;
        ResourceLocation id = BuiltInRegistries.BLOCK.getKey(target);
        if (id == null) return null;
        return "blockstate:" + id + "[axis=z,head_mounted=false]";
    }

    @Override
    public boolean clickMenuButton(Player player, int buttonId) {
        if (player == null || player.level().isClientSide || !stillValid(player)) {
            return false;
        }
        if (buttonId < 0 || buttonId >= catalog.size()) {
            return false;
        }
        String chosenId = catalog.get(buttonId).id().toString();
        return applySelectionAndLongitudinal(player, chosenId, initialLongitudinal);
    }

    /** Applies both bogey style AND longitudinal offset ({@code -8..+8}) authoritatively on server. */
    public boolean applySelectionAndLongitudinal(Player player, String chosenId, int longitudinal) {
        return applySelection(player, chosenId, longitudinal, initialReversed);
    }

    /** Applies bogey style, longitudinal offset ({@code -8..+8}), and reversed state authoritatively on server. */
    public boolean applySelection(Player player, String chosenId, int longitudinal, boolean reversed) {
        if (player == null) return false;
        Level level = player.level();
        if (level.isClientSide || !(level instanceof ServerLevel sl) || !stillValid(player)) {
            return false;
        }
        BogeyType chosen = null;
        for (BogeyType bt : catalog) {
            if (bt.id().toString().equals(chosenId)) {
                chosen = bt;
                break;
            }
        }
        if (chosen == null) return false;
        int clampedLong = BogeyTuning.clampLongitudinal(longitudinal);
        String resolvedId = chosen.id().toString();

        // 1. Arbitrary-block BogeyAttachmentPayload target
        Optional<BogeyAttachmentPayload> attachedOpt = BogeyAttachmentStore.find(level, bogeyPos);
        if (attachedOpt.isPresent()) {
            BogeyAttachmentPayload prev = attachedOpt.get();
            BogeyCellData prevData = prev.bogey();
            int nextHeight = resolveNextFloorHeight(prevData.bogeyTypeId(), resolvedId, prevData.floorHeight());
            BogeyCellData nextData = prevData
                    .withBogeyTypeId(resolvedId)
                    .withFloorHeight(nextHeight)
                    .withLongitudinal(clampedLong)
                    .withReversed(reversed);
            BogeyAttachmentStore.upsert(sl, prev.withBogey(nextData));
            HexieWrenchable.playRotateSound(level, bogeyPos);
            submitted = true;
            return true;
        }

        // 2. Legacy StandaloneBogeyBlock target
        StandaloneBogeyBlockEntity be = standaloneTarget;
        if (be == null) return false;
        BlockState current = level.getBlockState(bogeyPos);
        BogeyCellData preserved = be.bogeyData();
        int nextHeight = resolveNextFloorHeight(preserved.bogeyTypeId(), resolvedId, preserved.floorHeight());
        BogeyCellData updated = preserved
                .withBogeyTypeId(resolvedId)
                .withFloorHeight(nextHeight)
                .withLongitudinal(clampedLong)
                .withReversed(reversed);
        Block targetBlock = resolveBlockForBogeyType(resolvedId);
        if (targetBlock instanceof StandaloneBogeyBlock && !current.is(targetBlock)) {
            BlockState replacement = targetBlock.defaultBlockState();
            if (current.hasProperty(StandaloneBogeyBlock.HORIZONTAL_AXIS)
                    && replacement.hasProperty(StandaloneBogeyBlock.HORIZONTAL_AXIS)) {
                replacement = replacement.setValue(StandaloneBogeyBlock.HORIZONTAL_AXIS,
                        current.getValue(StandaloneBogeyBlock.HORIZONTAL_AXIS));
            }
            if (current.hasProperty(StandaloneBogeyBlock.WATERLOGGED)
                    && replacement.hasProperty(StandaloneBogeyBlock.WATERLOGGED)) {
                replacement = replacement.setValue(StandaloneBogeyBlock.WATERLOGGED,
                        current.getValue(StandaloneBogeyBlock.WATERLOGGED));
            }
            if (current.hasProperty(StandaloneBogeyBlock.HEAD_MOUNTED)
                    && replacement.hasProperty(StandaloneBogeyBlock.HEAD_MOUNTED)) {
                replacement = replacement.setValue(StandaloneBogeyBlock.HEAD_MOUNTED,
                        current.getValue(StandaloneBogeyBlock.HEAD_MOUNTED));
            }
            if (!level.setBlock(bogeyPos, replacement, Block.UPDATE_ALL)) {
                return false;
            }
            if (!(level.getBlockEntity(bogeyPos) instanceof StandaloneBogeyBlockEntity nextBe)) {
                return false;
            }
            nextBe.setBogeyData(updated);
        } else {
            be.setBogeyData(updated);
        }
        HexieWrenchable.playRotateSound(level, bogeyPos);
        submitted = true;
        return true;
    }

    /**
     * Preserves custom floor heights when switching styles; if the bogey was still at its previous
     * category's default ({@code 20} for passenger/EMU, {@code 24} for loco), adapts to the new
     * category's default automatically.
     */
    private static int resolveNextFloorHeight(String prevTypeId, String nextTypeId, int currentHeight) {
        int prevDefault = BogeyTuning.defaultFloorHeightFor(prevTypeId);
        int nextDefault = BogeyTuning.defaultFloorHeightFor(nextTypeId);
        return currentHeight == prevDefault ? nextDefault : currentHeight;
    }

    private static Block resolveBlockForBogeyType(String bogeyTypeId) {
        for (Block block : BuiltInRegistries.BLOCK) {
            if (block instanceof StandaloneBogeyBlock sb && sb.defaultBogeyTypeId().equals(bogeyTypeId)) {
                return block;
            }
        }
        ResourceLocation parsed = ResourceLocation.tryParse(bogeyTypeId);
        if (parsed != null && BuiltInRegistries.BLOCK.containsKey(parsed)) {
            Block b = BuiltInRegistries.BLOCK.get(parsed);
            if (b instanceof StandaloneBogeyBlock) return b;
        }
        return null;
    }

    private static String canonicalBlockStateKey(BlockState state) {
        ResourceLocation id = BuiltInRegistries.BLOCK.getKey(state.getBlock());
        if (id == null) return "";
        var props = state.getProperties();
        if (props.isEmpty()) return "block:" + id;
        TreeMap<String, String> sorted = new TreeMap<>();
        for (Property<?> p : props) {
            sorted.put(p.getName(), propertyValueName(state, p));
        }
        StringBuilder sb = new StringBuilder("blockstate:").append(id).append('[');
        boolean first = true;
        for (var e : sorted.entrySet()) {
            if (!first) sb.append(',');
            first = false;
            sb.append(e.getKey()).append('=').append(e.getValue());
        }
        sb.append(']');
        return sb.toString();
    }

    @SuppressWarnings("unchecked")
    private static <T extends Comparable<T>> String propertyValueName(BlockState state, Property<T> prop) {
        return prop.getName(state.getValue(prop));
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        return ItemStack.EMPTY;
    }

    @Override
    public boolean stillValid(Player player) {
        if (player == null) return false;
        Level level = player.level();
        if (level.isClientSide) return true;
        if (submitted) return false;
        if (player.isSpectator() || !player.mayBuild()) return false;
        boolean holdingTool = player.getMainHandItem().getItem() instanceof BogeyToolItem
                || player.getOffhandItem().getItem() instanceof BogeyToolItem;
        if (!holdingTool) return false;
        if (!level.hasChunkAt(bogeyPos) || !level.mayInteract(player, bogeyPos)) return false;
        double reachPad = Crh2aHeadBlocks.owner(level, bogeyPos) != null ? 8.0 : 1.0;
        if (!player.canInteractWithBlock(bogeyPos, reachPad)) return false;
        BlockState state = level.getBlockState(bogeyPos);
        if (state.isAir()) return false;
        if (attachedTarget) {
            return BogeyAttachmentStore.find(level, bogeyPos).isPresent();
        }
        if (standaloneTarget == null || standaloneTarget.isRemoved() || standaloneTarget.getLevel() != level) {
            return false;
        }
        if (level.getBlockEntity(bogeyPos) != standaloneTarget) return false;
        if (!(state.getBlock() instanceof StandaloneBogeyBlock)) return false;
        return !state.hasProperty(StandaloneBogeyBlock.HEAD_MOUNTED)
                || !state.getValue(StandaloneBogeyBlock.HEAD_MOUNTED);
    }
}
