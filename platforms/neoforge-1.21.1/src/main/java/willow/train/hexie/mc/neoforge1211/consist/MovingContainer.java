package willow.train.hexie.mc.neoforge1211.consist;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.CompoundContainer;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.DispenserMenu;
import net.minecraft.world.inventory.HopperMenu;
import net.minecraft.world.inventory.ShulkerBoxMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.entity.BaseContainerBlockEntity;
import net.minecraft.world.level.block.entity.RandomizableContainerBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ChestType;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.consist.sync.CarriageBlockSpace;
import willow.train.hexie.mc.neoforge1211.codec.BlockEntityPayloadCodec;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeHexieServerState;

/** One live inventory per unmounted carriage cell, shared by all viewers on the server thread. */
final class MovingContainer implements Container {
    private record Key(CarriageBlockSpace space, Cell cell) {}
    private static final Map<Key, MovingContainer> OPEN = new HashMap<>();
    private final Key key;
    private final BaseContainerBlockEntity contents;
    private final RegistryAccess registries;
    private BlockStateData saved;
    private int viewers;
    private boolean retired;

    private MovingContainer(Key key, BaseContainerBlockEntity contents, BlockStateData data, RegistryAccess registries) {
        this.key = key;
        this.contents = contents;
        this.saved = data;
        this.registries = registries;
    }

    static boolean supports(Block block) {
        return block instanceof ChestBlock || block instanceof BarrelBlock || block instanceof ShulkerBoxBlock
                || block instanceof HopperBlock || block instanceof DispenserBlock;
    }

    private static MovingContainer read(ServerPlayer player, CarriageLocalLevel level, BlockPos pos, Key key) {
        MovingContainer inventory = getOrLoad(key.space, key.cell, level.registryAccess(), () -> {
            BlockState state = level.getBlockState(pos);
            if (!(state.getBlock() instanceof EntityBlock factory)
                    || !(factory.newBlockEntity(pos, state) instanceof BaseContainerBlockEntity be)) return null;
            level.setBlockEntity(be);
            return be;
        });
        return inventory != null && inventory.contents.canOpen(player) ? inventory : null;
    }

    static MovingContainer getOrLoad(CarriageBlockSpace space, Cell cell, RegistryAccess registries,
                                     Supplier<BaseContainerBlockEntity> factory) {
        Key key = new Key(space, cell);
        BlockStateData data = space.getBlock(cell);
        if (data.isAir()) return null;
        MovingContainer existing = OPEN.get(key);
        if (existing != null) return existing.saved.equals(data) ? existing : null;
        BaseContainerBlockEntity be = factory.get();
        if (be == null) return null;
        if (data.payload().isPresent()) {
            var tag = BlockEntityPayloadCodec.toCompoundTag(data.blockId(), data.payload().get(),
                    be.getBlockState(), be.getBlockPos());
            if (tag.isEmpty()) return null;
            be.loadWithComponents(tag, registries);
        }
        // Untouched loot containers require a real ServerLevel to generate their loot.
        if (be instanceof RandomizableContainerBlockEntity random && random.getLootTable() != null) return null;
        return new MovingContainer(key, be, data, registries);
    }

    static void open(ServerPlayer player, CarriageBlockSpace space, Cell cell, BlockState state) {
        var level = new CarriageLocalLevel(player.serverLevel(), space);
        BlockPos pos = new BlockPos(cell.x(), cell.y(), cell.z());
        MovingContainer first = read(player, level, pos, new Key(space, cell));
        if (first == null) return;
        Container inventory = first;
        if (state.getBlock() instanceof ChestBlock && state.getValue(ChestBlock.TYPE) != ChestType.SINGLE) {
            BlockPos other = pos.relative(ChestBlock.getConnectedDirection(state));
            BlockState pair = level.getBlockState(other);
            if (!pair.is(state.getBlock()) || pair.getValue(ChestBlock.TYPE) == ChestType.SINGLE
                    || pair.getValue(ChestBlock.TYPE) == state.getValue(ChestBlock.TYPE)
                    || !other.relative(ChestBlock.getConnectedDirection(pair)).equals(pos)) return;
            MovingContainer second = read(player, level, other, new Key(space, CarriageLocalLevel.cell(other)));
            if (second == null || first.getContainerSize() != 27 || second.getContainerSize() != 27) return;
            inventory = state.getValue(ChestBlock.TYPE) == ChestType.RIGHT
                    ? new CompoundContainer(first, second) : new CompoundContainer(second, first);
        }
        Container target = inventory;
        player.openMenu(new SimpleMenuProvider((id, inv, viewer) -> switch (target.getContainerSize()) {
            case 5 -> new HopperMenu(id, inv, target);
            case 9 -> new DispenserMenu(id, inv, target);
            case 27 -> state.getBlock() instanceof ShulkerBoxBlock
                    ? new ShulkerBoxMenu(id, inv, target) : ChestMenu.threeRows(id, inv, target);
            case 54 -> ChestMenu.sixRows(id, inv, target);
            default -> null;
        }, first.contents.getDisplayName()));
    }

    @Override public boolean stillValid(Player viewer) {
        return !retired && saved.equals(key.space.getBlock(key.cell))
                && MovingBlockInteractions.reachable(viewer, key.space, key.cell);
    }

    @Override public void startOpen(Player player) {
        viewers++;
        OPEN.put(key, this);
    }

    @Override public void stopOpen(Player player) {
        if (viewers > 0 && --viewers == 0) OPEN.remove(key, this);
    }

    static void retire(CarriageBlockSpace space, Cell cell) {
        MovingContainer previous = OPEN.remove(new Key(space, cell));
        if (previous != null) previous.retired = true;
    }

    static void clearSessions() {
        OPEN.values().forEach(inventory -> inventory.retired = true);
        OPEN.clear();
    }

    @Override public int getContainerSize() { return contents.getContainerSize(); }
    @Override public int getMaxStackSize() { return contents.getMaxStackSize(); }
    @Override public boolean isEmpty() { return contents.isEmpty(); }
    @Override public ItemStack getItem(int slot) { return contents.getItem(slot); }
    @Override public boolean canPlaceItem(int slot, ItemStack stack) { return contents.canPlaceItem(slot, stack); }
    @Override public ItemStack removeItem(int slot, int count) {
        ItemStack result = contents.removeItem(slot, count);
        if (!result.isEmpty()) setChanged();
        return result;
    }
    @Override public ItemStack removeItemNoUpdate(int slot) { return contents.removeItemNoUpdate(slot); }
    @Override public void setItem(int slot, ItemStack stack) {
        contents.setItem(slot, stack);
        setChanged();
    }
    @Override public void clearContent() {
        contents.clearContent();
        setChanged();
    }

    @Override public void setChanged() {
        if (retired || !saved.equals(key.space.getBlock(key.cell))) return;
        var tag = contents.saveWithFullMetadata(registries);
        var payload = BlockEntityPayloadCodec.fromCompoundTag(saved.blockId(), tag,
                contents.getBlockState(), contents.getBlockPos()).orElseThrow();
        BlockStateData next = saved.withPayload(payload);
        if (key.space.setBlock(key.cell, next)) {
            saved = next;
            NeoForgeHexieServerState.markSavedDirty();
        }
    }
}
