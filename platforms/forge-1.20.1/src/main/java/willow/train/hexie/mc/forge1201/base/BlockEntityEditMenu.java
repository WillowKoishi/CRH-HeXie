package willow.train.hexie.mc.forge1201.base;

import java.util.Objects;
import java.util.function.BiFunction;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.network.NetworkHooks;

/**
 * Shared MC 1.20.1 server-validated BlockEntity editor menu supporting both static world blocks
 * and moving-carriage captured BlockEntity snapshots (zero HexieBridges).
 */
public abstract class BlockEntityEditMenu<T> extends AbstractContainerMenu {
    /** Handle for committing edits back to a BlockEntity residing inside a running carriage. */
    public interface MovingEditTarget {
        BlockEntity entity();
        boolean stillValid(Player player);
        boolean commit(Player player);
    }

    protected T target;
    private MovingEditTarget movingTarget;
    protected boolean contentOnly;

    protected BlockEntityEditMenu(MenuType<?> type, int id, BlockEntity target, Class<T> targetType) {
        super(type, id);
        this.target = targetType.isInstance(target) ? targetType.cast(target) : null;
    }

    protected BlockEntityEditMenu(MenuType<?> type, int id, Inventory inventory,
                                  FriendlyByteBuf buf, Class<T> targetType) {
        super(type, id);
        BlockPos pos = buf.readBlockPos();
        contentOnly = buf.isReadable() && buf.readBoolean();
        if (contentOnly) {
            BlockState state = Block.stateById(buf.readVarInt());
            CompoundTag tag = Objects.requireNonNull(buf.readNbt(), "moving BE snapshot tag");
            BlockEntity loaded = BlockEntity.loadStatic(pos, state, tag);
            target = targetType.isInstance(loaded) ? targetType.cast(loaded) : null;
        } else {
            BlockEntity be = inventory.player.level().getBlockEntity(pos);
            target = targetType.isInstance(be) ? targetType.cast(be) : null;
        }
    }

    public final BlockEntity editTarget() {
        return target instanceof BlockEntity be ? be : null;
    }

    public final boolean contentOnly() {
        return contentOnly;
    }

    public final void attachTarget(MovingEditTarget moving) {
        if (moving.entity() != target) {
            throw new IllegalArgumentException("Editor target must be its captured entity");
        }
        this.movingTarget = moving;
        this.contentOnly = true;
    }

    public final boolean commitEdit(Player player) {
        return movingTarget != null && movingTarget.commit(player);
    }

    public static boolean openMoving(ServerPlayer player, MovingEditTarget target,
                                     BiFunction<Integer, Inventory, ? extends BlockEntityEditMenu<?>> factory,
                                     Component title) {
        if (!target.stillValid(player)) return false;
        NetworkHooks.openScreen(player, new SimpleMenuProvider((id, inventory, p) -> {
            BlockEntityEditMenu<?> menu = factory.apply(id, inventory);
            menu.attachTarget(target);
            return menu;
        }, title), buf -> writeMovingSnapshot(buf, target.entity()));
        return true;
    }

    public static void writeMovingSnapshot(FriendlyByteBuf buf, BlockEntity entity) {
        buf.writeBlockPos(entity.getBlockPos());
        buf.writeBoolean(true);
        buf.writeVarInt(Block.getId(entity.getBlockState()));
        buf.writeNbt(entity.saveWithFullMetadata());
    }

    @Override
    public boolean stillValid(Player player) {
        BlockEntity be = editTarget();
        if (contentOnly) return movingTarget != null && movingTarget.stillValid(player);
        return be != null && !be.isRemoved() && player.mayBuild() && !player.isSpectator()
                && be.getLevel() == player.level() && player.level().hasChunkAt(be.getBlockPos())
                && player.level().getBlockEntity(be.getBlockPos()) == be
                && player.distanceToSqr(Vec3.atCenterOf(be.getBlockPos())) <= 64.0;
    }

    @Override
    public ItemStack quickMoveStack(Player player, int slot) {
        return ItemStack.EMPTY;
    }
}
